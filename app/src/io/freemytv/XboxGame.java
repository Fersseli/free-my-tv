package io.freemytv;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * The last game played on the owner's Xbox account. Read from Xbox Live after a Microsoft sign-in with a code (see
 * XboxLogin), or else through OpenXBL (xbl.io, not Microsoft) with a key typed on the TV. Either secret stays in this
 * app's private storage. The result is cached in two files, which the screensaver reads too.
 */
final class XboxGame {
    private static final String PREFS = "xbox", INFO = "xbox-game.txt", COVER = "xbox-cover.img";
    private static final long EVERY = 10 * 60_000L;
    private static long asked;
    private static boolean busy;

    final String name, progress;
    final File cover;   // may not exist

    private XboxGame(String name, String progress, File cover) {
        this.name = name;
        this.progress = progress;
        this.cover = cover;
    }

    interface Done {
        /** `problem` is null when it worked. On the main thread. */
        void done(String problem);
    }

    static String key(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("key", "");
    }

    static void setKey(Context c, String key) {
        connect(c, key.trim(), "");
    }

    static String refreshToken(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("refresh", "");
    }

    /** Microsoft replaces the token on each use: the same account goes on. */
    static void keepRefreshToken(Context c, String token) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("refresh", token).apply();
    }

    static boolean connected(Context c) {
        return !key(c).isEmpty() || !refreshToken(c).isEmpty();
    }

    /** One way in at a time: an OpenXBL key, a Microsoft sign-in, or (both empty) none. */
    static void connect(Context c, String key, String refresh) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("key", key).putString("refresh", refresh).apply();
        // Another account or none: the last one's game goes.
        new File(c.getFilesDir(), INFO).delete();
        new File(c.getFilesDir(), COVER).delete();
        asked = 0;
    }

    static XboxGame cached(Context c) {
        File info = new File(c.getFilesDir(), INFO);
        if (!info.exists()) return null;
        try (InputStream in = new FileInputStream(info)) {
            String[] lines = new String(read(in), StandardCharsets.UTF_8).split("\n", -1);
            return new XboxGame(lines[0], lines.length > 1 ? lines[1] : "", new File(c.getFilesDir(), COVER));
        } catch (IOException e) {
            return null;
        }
    }

    /** The cover, scaled down to about `height` pixels. Off the main thread. */
    Bitmap bitmap(int height) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(cover.getPath(), o);
        o.inSampleSize = 1;
        while (o.outHeight / (o.inSampleSize * 2) >= height) o.inSampleSize *= 2;
        o.inJustDecodeBounds = false;
        return BitmapFactory.decodeFile(cover.getPath(), o);
    }

    static synchronized void refresh(Context context, boolean now, Done done) {
        Context c = context.getApplicationContext();
        String key = key(c), token = refreshToken(c);
        long time = System.currentTimeMillis();
        if (!connected(c) || busy || (!now && time - asked < EVERY && time >= asked)) return;
        busy = true;
        asked = time;
        new Thread(() -> {
            String problem = null;
            try {
                if (token.isEmpty()) fetch(c, key);
                else save(c, XboxLogin.titles(c, token));
            } catch (Exception e) {
                problem = e.getMessage() == null ? "erro de rede" : e.getMessage();
                AppLog.w("xbox game: " + problem);
            }
            synchronized (XboxGame.class) {
                busy = false;
            }
            String result = problem;
            new Handler(Looper.getMainLooper()).post(() -> done.done(result));
        }, "xbox-game").start();
    }

    private static void fetch(Context c, String key) throws Exception {
        HttpURLConnection http = (HttpURLConnection) new URL("https://api.xbl.io/v2/player/titleHistory").openConnection();
        http.setConnectTimeout(10_000);
        http.setReadTimeout(20_000);
        http.setInstanceFollowRedirects(false);   // the key goes to this host only
        http.setRequestProperty("X-Authorization", key);
        http.setRequestProperty("Accept", "application/json");
        http.setRequestProperty("Accept-Language", "pt-BR");
        JSONObject root;
        try {
            int status = http.getResponseCode();
            if (status == 401 || status == 403) throw new IOException("chave recusada");
            if (status == 429) throw new IOException("limite de pedidos da hora atingido");
            if (status != 200) throw new IOException("o xbl.io respondeu " + status);
            try (InputStream in = http.getInputStream()) {
                root = new JSONObject(new String(read(in), StandardCharsets.UTF_8));
            }
        } finally {
            http.disconnect();
        }
        // Answers may come wrapped as {"content": ..., "code": Xbox Live's status}.
        int code = root.optInt("code", 200);
        if (code == 401 || code == 403) throw new IOException("entre de novo na sua conta no site xbl.io");
        JSONObject body = root.has("content") ? root.optJSONObject("content") : root;
        save(c, body == null ? null : body.optJSONArray("titles"));
    }

    /** Keeps the most recently played game of a title history (both services answer in the same shape). */
    private static void save(Context c, JSONArray titles) throws IOException {
        if (titles == null) throw new IOException("resposta sem a lista de jogos");
        JSONObject last = null;
        String when = "";
        for (int i = 0; i < titles.length(); i++) {
            JSONObject t = titles.optJSONObject(i);
            if (t == null || !"Game".equalsIgnoreCase(t.optString("type"))) continue;
            JSONObject history = t.optJSONObject("titleHistory");
            String played = history == null ? "" : history.optString("lastTimePlayed");
            if (played.compareTo(when) > 0) {
                when = played;
                last = t;
            }
        }
        if (last == null) throw new IOException("nenhum jogo no histórico");
        String progress = "";
        JSONObject a = last.optJSONObject("achievement");
        if (a != null) {
            progress = a.optInt("currentAchievements") + " conquistas  ·  " + a.optInt("currentGamerscore")
                    + " de " + a.optInt("totalGamerscore") + " G";
        }
        cover(c, last.optString("displayImage"));
        String info = last.optString("name").replace('\n', ' ') + "\n" + progress;
        try (OutputStream out = new FileOutputStream(new File(c.getFilesDir(), INFO))) {
            out.write(info.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static void cover(Context c, String url) {
        File target = new File(c.getFilesDir(), COVER), part = new File(c.getFilesDir(), COVER + ".part");
        if (url.isEmpty() || "null".equals(url)) {
            target.delete();
            return;
        }
        url = url.replace("http://", "https://").replace("images-eds.xboxlive.com", "images-eds-ssl.xboxlive.com");
        try {
            HttpURLConnection http = (HttpURLConnection) new URL(url).openConnection();   // no key here
            http.setConnectTimeout(10_000);
            http.setReadTimeout(20_000);
            try (InputStream in = http.getInputStream(); OutputStream out = new FileOutputStream(part)) {
                byte[] buffer = new byte[8192];
                for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
            } finally {
                http.disconnect();
            }
            if (!part.renameTo(target)) part.delete();
        } catch (IOException e) {
            target.delete();   // better none than another game's
            part.delete();
        }
    }

    private static byte[] read(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
        return out.toByteArray();
    }
}
