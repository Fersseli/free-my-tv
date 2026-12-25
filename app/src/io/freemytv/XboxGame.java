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
    private static final String PREFS = "xbox", INFO = "xbox-data.json", COVER = "xbox-art.img",
            PICTURE = "xbox-picture.img", BADGE = "xbox-badge.img";
    private static final long EVERY = 15 * 60_000L, AFTER_RETURN = 30_000L;
    private static long asked;
    private static boolean busy;

    final String name, progress;
    final File cover;   // wide art when Xbox has it; may not exist
    // Only after a Microsoft sign-in (empty or 0 otherwise).
    final String gamertag, score, achName, achGame;
    final int games, achievements, achScore;
    final File picture, badge;

    private XboxGame(Context c, JSONObject o) {
        name = o.optString("name");
        progress = o.optString("progress");
        gamertag = o.optString("gamertag");
        score = o.optString("score");
        games = o.optInt("games");
        achievements = o.optInt("achievements");
        achName = o.optString("achName");
        achGame = o.optString("achGame");
        achScore = o.optInt("achScore");
        cover = new File(c.getFilesDir(), COVER);
        picture = new File(c.getFilesDir(), PICTURE);
        badge = new File(c.getFilesDir(), BADGE);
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
        for (String file : new String[]{INFO, COVER, PICTURE, BADGE}) new File(c.getFilesDir(), file).delete();
        asked = 0;
    }

    static XboxGame cached(Context c) {
        File info = new File(c.getFilesDir(), INFO);
        if (!info.exists()) return null;
        try (InputStream in = new FileInputStream(info)) {
            XboxGame game = new XboxGame(c, new JSONObject(new String(read(in), StandardCharsets.UTF_8)));
            return hidden(game.name) ? null : game;   // saved before Roblox was left out
        } catch (IOException | org.json.JSONException e) {
            return null;
        }
    }

    /** An image scaled down to about `height` pixels, or null. Off the main thread. */
    static Bitmap bitmap(File file, int height) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getPath(), o);
        o.inSampleSize = 1;
        while (o.outHeight / (o.inSampleSize * 2) >= height) o.inSampleSize *= 2;
        o.inJustDecodeBounds = false;
        o.inPreferredConfig = Bitmap.Config.HARDWARE;   // lives on the GPU: no upload while drawing
        return BitmapFactory.decodeFile(file.getPath(), o);
    }

    /** Never shown on the dashboard. */
    private static boolean hidden(String name) {
        return name.toLowerCase(java.util.Locale.ROOT).contains("roblox");
    }

    /** Back from another screen (the console, say): worth asking again a little sooner. */
    static synchronized void returned() {
        if (System.currentTimeMillis() - asked > AFTER_RETURN) asked = 0;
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
                else {
                    XboxLogin.Session live = XboxLogin.session(c, token);
                    JSONObject answer = live.get("https://titlehub.xboxlive.com/users/xuid(" + live.xuid
                            + ")/titles/titlehistory/decoration/achievement,image", 2);
                    JSONObject data = save(c, answer.optJSONArray("titles"));
                    profile(c, live, data);
                    write(c, data);
                }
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
        write(c, save(c, body == null ? null : body.optJSONArray("titles")));
    }

    /** The most recently played game of a title history (both services answer in the same shape). */
    private static JSONObject save(Context c, JSONArray titles) throws Exception {
        if (titles == null) throw new IOException("resposta sem a lista de jogos");
        JSONObject last = null;
        String when = "";
        int games = 0, earned = 0;
        for (int i = 0; i < titles.length(); i++) {
            JSONObject t = titles.optJSONObject(i);
            if (t == null || !"Game".equalsIgnoreCase(t.optString("type"))) continue;
            games++;
            JSONObject a = t.optJSONObject("achievement");
            if (a != null) earned += a.optInt("currentAchievements");
            JSONObject history = t.optJSONObject("titleHistory");
            String played = history == null ? "" : history.optString("lastTimePlayed");
            if (!hidden(t.optString("name")) && played.compareTo(when) > 0) {
                when = played;
                last = t;
            }
        }
        if (last == null) throw new IOException("nenhum jogo no histórico");
        String progress = "";
        JSONObject a = last.optJSONObject("achievement");
        if (a != null) {
            progress = a.optInt("currentGamerscore") + " de " + a.optInt("totalGamerscore") + " G neste jogo";
        }
        download(c, art(last), COVER);
        return new JSONObject().put("name", last.optString("name")).put("progress", progress)
                .put("games", games).put("achievements", earned);
    }

    /** The widest art the game has: the dashboard banners first, the square box last. */
    private static String art(JSONObject title) {
        JSONArray images = title.optJSONArray("images");
        for (String wanted : new String[]{"SuperHeroArt", "TitledHeroArt", "Screenshot", "BrandedKeyArt"}) {
            for (int i = 0; images != null && i < images.length(); i++) {
                JSONObject image = images.optJSONObject(i);
                if (image != null && wanted.equalsIgnoreCase(image.optString("type"))) return image.optString("url");
            }
        }
        return title.optString("displayImage");
    }

    /** Gamertag, picture, gamerscore and the last achievement. Each is optional: one failing leaves the rest. */
    private static void profile(Context c, XboxLogin.Session live, JSONObject data) {
        try {
            JSONArray settings = live.get("https://profile.xboxlive.com/users/me/profile/settings"
                            + "?settings=Gamertag,Gamerscore,GameDisplayPicRaw", 2)
                    .getJSONArray("profileUsers").getJSONObject(0).getJSONArray("settings");
            for (int i = 0; i < settings.length(); i++) {
                JSONObject one = settings.getJSONObject(i);
                String id = one.optString("id"), value = one.optString("value");
                if (id.equals("Gamertag")) data.put("gamertag", value);
                else if (id.equals("Gamerscore")) data.put("score", value);
                else if (id.equals("GameDisplayPicRaw")) download(c, value, PICTURE);
            }
        } catch (Exception e) {
            AppLog.w("xbox profile: " + e.getMessage());
        }
        try {
            String base = "https://achievements.xboxlive.com/users/xuid(" + live.xuid + ")/";
            JSONArray titles = live.get(base + "history/titles?maxItems=1000", 2).getJSONArray("titles");
            int earned = 0;
            String titleId = "", when = "";
            for (int i = 0; i < titles.length(); i++) {
                JSONObject t = titles.getJSONObject(i);
                earned += t.optInt("earnedAchievements");
                if (t.optInt("earnedAchievements") > 0 && !hidden(t.optString("name"))
                        && t.optString("lastUnlock").compareTo(when) > 0) {
                    when = t.optString("lastUnlock");
                    titleId = t.optString("titleId");
                }
            }
            if (earned > data.optInt("achievements")) data.put("achievements", earned);
            if (titleId.isEmpty()) return;
            JSONArray list = live.get(base + "achievements?titleId=" + titleId
                    + "&unlockedOnly=true&orderBy=UnlockTime&maxItems=1000", 2).getJSONArray("achievements");
            JSONObject last = null;
            String unlocked = "";
            for (int i = 0; i < list.length(); i++) {
                JSONObject one = list.getJSONObject(i);
                JSONObject progression = one.optJSONObject("progression");
                String time = progression == null ? "" : progression.optString("timeUnlocked");
                if (time.compareTo(unlocked) > 0) {
                    unlocked = time;
                    last = one;
                }
            }
            if (last == null) return;
            data.put("achName", last.optString("name"));
            JSONArray games = last.optJSONArray("titleAssociations");
            if (games != null && games.length() > 0) data.put("achGame", games.getJSONObject(0).optString("name"));
            JSONArray rewards = last.optJSONArray("rewards");
            for (int i = 0; rewards != null && i < rewards.length(); i++) {
                JSONObject reward = rewards.getJSONObject(i);
                if ("Gamerscore".equalsIgnoreCase(reward.optString("type"))) {
                    data.put("achScore", reward.optInt("value"));
                }
            }
            JSONArray media = last.optJSONArray("mediaAssets");
            if (media != null && media.length() > 0) download(c, media.getJSONObject(0).optString("url"), BADGE);
        } catch (Exception e) {
            AppLog.w("xbox achievements: " + e.getMessage());
        }
    }

    private static void write(Context c, JSONObject data) throws IOException {
        try (OutputStream out = new FileOutputStream(new File(c.getFilesDir(), INFO))) {
            out.write(data.toString().getBytes(StandardCharsets.UTF_8));
        }
    }

    private static void download(Context c, String url, String name) {
        File target = new File(c.getFilesDir(), name), part = new File(c.getFilesDir(), name + ".part");
        if (url.isEmpty() || "null".equals(url)) {
            target.delete();
            return;
        }
        url = url.replace("http://", "https://").replace("images-eds.xboxlive.com", "images-eds-ssl.xboxlive.com");
        try {
            HttpURLConnection http = (HttpURLConnection) new URL(url).openConnection();   // no key or token here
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
