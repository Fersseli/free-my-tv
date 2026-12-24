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

final class XboxGame {
    private static final String PREFS = "xbox", INFO = "xbox-game.txt", COVER = "xbox-cover.img";
    private static final String BACKDROP_URL = "xbox-backdrop.txt", BACKDROP = "xbox-backdrop.img";
    private static final String PROFILE = "xbox-profile.txt", GAMERPIC = "xbox-gamerpic.img";
    private static final String ACH = "xbox-ach.txt", ACH_IMG = "xbox-ach.img";
    private static final long EVERY = 15 * 60_000L;
    private static long asked;
    private static boolean busy;

    final String name, progress;
    final File cover;

    static String gamertag = "", gamerscore = "", backdropUrl = "";
    static int totalGames = 0, totalAchievements = 0;
    static String lastAchName = "", lastAchGame = "";
    static int lastAchScore = 0;
    static File gamerpicFile, achImageFile;

    private XboxGame(String name, String progress, File cover) {
        this.name = name;
        this.progress = progress;
        this.cover = cover;
    }

    interface Done {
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

    static void keepRefreshToken(Context c, String token) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("refresh", token).apply();
    }

    static boolean connected(Context c) {
        return !key(c).isEmpty() || !refreshToken(c).isEmpty();
    }

    static void connect(Context c, String key, String refresh) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("key", key).putString("refresh", refresh).apply();
        for (String f : new String[]{INFO, COVER, BACKDROP_URL, BACKDROP, PROFILE, GAMERPIC, ACH, ACH_IMG}) {
            new File(c.getFilesDir(), f).delete();
        }
        asked = 0;
        gamertag = ""; gamerscore = ""; backdropUrl = "";
        totalGames = 0; totalAchievements = 0;
        lastAchName = ""; lastAchGame = ""; lastAchScore = 0;
        gamerpicFile = null; achImageFile = null;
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

    static void loadExtras(Context c) {
        try {
            File f = new File(c.getFilesDir(), BACKDROP_URL);
            if (f.exists()) backdropUrl = new String(read(new FileInputStream(f)), StandardCharsets.UTF_8).trim();
        } catch (IOException ignored) {}
        try {
            File f = new File(c.getFilesDir(), PROFILE);
            if (f.exists()) {
                String[] p = new String(read(new FileInputStream(f)), StandardCharsets.UTF_8).split("\n", -1);
                if (p.length > 0) gamertag = p[0];
                if (p.length > 1) gamerscore = p[1];
                if (p.length > 2) try { totalGames = Integer.parseInt(p[2]); } catch (NumberFormatException ignored) {}
                if (p.length > 3) try { totalAchievements = Integer.parseInt(p[3]); } catch (NumberFormatException ignored) {}
            }
        } catch (IOException ignored) {}
        try {
            File f = new File(c.getFilesDir(), ACH);
            if (f.exists()) {
                String[] a = new String(read(new FileInputStream(f)), StandardCharsets.UTF_8).split("\n", -1);
                if (a.length > 0) lastAchName = a[0];
                if (a.length > 1) lastAchGame = a[1];
                if (a.length > 2) try { lastAchScore = Integer.parseInt(a[2]); } catch (NumberFormatException ignored) {}
            }
        } catch (IOException ignored) {}
        File gp = new File(c.getFilesDir(), GAMERPIC);
        gamerpicFile = gp.exists() ? gp : null;
        File ai = new File(c.getFilesDir(), ACH_IMG);
        achImageFile = ai.exists() ? ai : null;
    }

    Bitmap bitmap(int height) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(cover.getPath(), o);
        o.inSampleSize = 1;
        while (o.outHeight / (o.inSampleSize * 2) >= height) o.inSampleSize *= 2;
        o.inJustDecodeBounds = false;
        return BitmapFactory.decodeFile(cover.getPath(), o);
    }

    static Bitmap downloadBackdrop(Context c, String url) {
        if (url == null || url.isEmpty()) return null;
        String big = url.replace("http://", "https://")
                .replace("images-eds.xboxlive.com", "images-eds-ssl.xboxlive.com")
                .replaceAll("w=\\d+", "w=1920")
                .replaceAll("h=\\d+", "h=1080");
        File target = new File(c.getFilesDir(), BACKDROP);
        if (target.exists() && target.length() > 20_000) {
            Bitmap b = BitmapFactory.decodeFile(target.getPath());
            if (b != null) return b;
        }
        try {
            HttpURLConnection http = (HttpURLConnection) new URL(big).openConnection();
            http.setConnectTimeout(10_000);
            http.setReadTimeout(20_000);
            try (InputStream in = http.getInputStream(); OutputStream out = new FileOutputStream(target)) {
                byte[] buf = new byte[8192];
                for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            } finally {
                http.disconnect();
            }
            return BitmapFactory.decodeFile(target.getPath());
        } catch (IOException e) {
            return null;
        }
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
                if (token.isEmpty()) {
                    fetch(c, key);
                } else {
                    save(c, XboxLogin.titles(c, token));
                    loadExtras(c);
                    try {
                        fetchExtras(c);
                    } catch (Exception e) {
                        AppLog.w("xbox extras: " + e.getMessage());
                    }
                }
            } catch (Exception e) {
                problem = e.getMessage() == null ? "erro de rede" : e.getMessage();
                AppLog.w("xbox game: " + problem);
            }
            synchronized (XboxGame.class) { busy = false; }
            String result = problem;
            new Handler(Looper.getMainLooper()).post(() -> done.done(result));
        }, "xbox-game").start();
    }

    private static void fetch(Context c, String key) throws Exception {
        HttpURLConnection http = (HttpURLConnection) new URL("https://api.xbl.io/v2/player/titleHistory").openConnection();
        http.setConnectTimeout(10_000);
        http.setReadTimeout(20_000);
        http.setInstanceFollowRedirects(false);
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
        int code = root.optInt("code", 200);
        if (code == 401 || code == 403) throw new IOException("entre de novo na sua conta no site xbl.io");
        JSONObject body = root.has("content") ? root.optJSONObject("content") : root;
        save(c, body == null ? null : body.optJSONArray("titles"));
    }

    private static void save(Context c, JSONArray titles) throws IOException {
        if (titles == null) throw new IOException("resposta sem a lista de jogos");
        JSONObject last = null;
        String when = "";
        int games = 0, ach = 0;
        for (int i = 0; i < titles.length(); i++) {
            JSONObject t = titles.optJSONObject(i);
            if (t == null || !"Game".equalsIgnoreCase(t.optString("type"))) continue;
            games++;
            JSONObject ta = t.optJSONObject("achievement");
            if (ta != null) ach += ta.optInt("currentAchievements", 0);
            JSONObject history = t.optJSONObject("titleHistory");
            String played = history == null ? "" : history.optString("lastTimePlayed");
            if (played.compareTo(when) > 0) { when = played; last = t; }
        }
        if (last == null) throw new IOException("nenhum jogo no histórico");
        totalGames = games;
        totalAchievements = ach;
        String progress = "";
        JSONObject a = last.optJSONObject("achievement");
        if (a != null) {
            progress = a.optInt("currentAchievements") + " conquistas  ·  " + a.optInt("currentGamerscore")
                    + " de " + a.optInt("totalGamerscore") + " G";
        }
        String display = last.optString("displayImage");
        String hero = last.optString("titledHeroArt");
        if (hero.isEmpty() || "null".equals(hero)) hero = last.optString("superHeroArt");
        if (hero.isEmpty() || "null".equals(hero)) hero = last.optString("background");
        if (hero.isEmpty() || "null".equals(hero)) hero = display;
        if (!hero.equals(backdropUrl)) {
            backdropUrl = hero;
            new File(c.getFilesDir(), BACKDROP).delete();
            try (OutputStream out = new FileOutputStream(new File(c.getFilesDir(), BACKDROP_URL))) {
                out.write(hero.getBytes(StandardCharsets.UTF_8));
            }
        }
        cover(c, display);
        String info = last.optString("name").replace('\n', ' ') + "\n" + progress;
        try (OutputStream out = new FileOutputStream(new File(c.getFilesDir(), INFO))) {
            out.write(info.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static void fetchExtras(Context c) throws Exception {
        String refresh = refreshToken(c);
        XboxLogin.Profile profile = XboxLogin.fetchProfile(c, refresh);
        gamertag = profile.gamertag;
        gamerscore = profile.gamerscore;
        if (profile.gamerpicUrl != null && !profile.gamerpicUrl.isEmpty()) {
            gamerpicFile = downloadFile(c, profile.gamerpicUrl, GAMERPIC);
        }
        try (OutputStream out = new FileOutputStream(new File(c.getFilesDir(), PROFILE))) {
            out.write((gamertag + "\n" + gamerscore + "\n" + totalGames + "\n" + totalAchievements)
                    .getBytes(StandardCharsets.UTF_8));
        }
        refresh = refreshToken(c);
        XboxLogin.Achievement ach = XboxLogin.fetchRecentAchievement(c, refresh);
        if (ach != null) {
            lastAchName = ach.name;
            lastAchGame = ach.gameName;
            lastAchScore = ach.score;
            if (ach.imageUrl != null && !ach.imageUrl.isEmpty()) {
                achImageFile = downloadFile(c, ach.imageUrl, ACH_IMG);
            }
            try (OutputStream out = new FileOutputStream(new File(c.getFilesDir(), ACH))) {
                out.write((lastAchName + "\n" + lastAchGame + "\n" + lastAchScore).getBytes(StandardCharsets.UTF_8));
            }
        }
    }

    private static void cover(Context c, String url) {
        File target = new File(c.getFilesDir(), COVER), part = new File(c.getFilesDir(), COVER + ".part");
        if (url.isEmpty() || "null".equals(url)) { target.delete(); return; }
        url = url.replace("http://", "https://").replace("images-eds.xboxlive.com", "images-eds-ssl.xboxlive.com");
        try {
            HttpURLConnection http = (HttpURLConnection) new URL(url).openConnection();
            http.setConnectTimeout(10_000);
            http.setReadTimeout(20_000);
            try (InputStream in = http.getInputStream(); OutputStream out = new FileOutputStream(part)) {
                byte[] buffer = new byte[8192];
                for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
            } finally { http.disconnect(); }
            if (!part.renameTo(target)) part.delete();
        } catch (IOException e) { target.delete(); part.delete(); }
    }

    private static File downloadFile(Context c, String url, String name) {
        url = url.replace("http://", "https://");
        File target = new File(c.getFilesDir(), name), part = new File(c.getFilesDir(), name + ".part");
        try {
            HttpURLConnection http = (HttpURLConnection) new URL(url).openConnection();
            http.setConnectTimeout(10_000);
            http.setReadTimeout(20_000);
            try (InputStream in = http.getInputStream(); OutputStream out = new FileOutputStream(part)) {
                byte[] buf = new byte[8192];
                for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            } finally { http.disconnect(); }
            if (!part.renameTo(target)) part.delete();
            return target.exists() ? target : null;
        } catch (IOException e) { target.delete(); part.delete(); return null; }
    }

    private static byte[] read(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
        return out.toByteArray();
    }
}