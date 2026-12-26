package io.freemytv;

import android.content.Context;
import android.graphics.BitmapFactory;
import android.text.Html;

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
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Nature photos for the screensaver, from Wikimedia Commons' featured pictures (no key). A dozen are kept on the TV,
 * with their photographers' names, and changed every few days.
 */
final class NatureWallpapers {
    private static final String INDEX = "index.json";
    private static final int WANTED = 12;
    private static final long FRESH = 3 * 24 * 3600_000L, RETRY = 30 * 60_000L;
    private static boolean busy;
    private static long tried;

    private static File folder(Context c) {
        return new File(c.getFilesDir(), "nature");
    }

    /** The photos on the TV, as screensaver slides; the title is the photographer. */
    static List<Recs.Pick> picks(Context c) {
        List<Recs.Pick> out = new ArrayList<>();
        try (InputStream in = new FileInputStream(new File(folder(c), INDEX))) {
            JSONArray list = new JSONArray(new String(read(in), StandardCharsets.UTF_8));
            for (int i = 0; i < list.length(); i++) {
                JSONObject one = list.getJSONObject(i);
                File file = new File(folder(c), one.getString("file"));
                if (!file.exists()) continue;
                Recs.Pick p = new Recs.Pick();
                p.kind = "nature";
                p.id = one.getString("file").hashCode();
                p.title = one.getString("author");
                p.photo = file;
                out.add(p);
            }
        } catch (IOException | org.json.JSONException e) {
            // none yet
        }
        return out;
    }

    /** Fetches new ones in the background when the kept ones are old. */
    static synchronized void refresh(Context context) {
        Context c = context.getApplicationContext();
        long now = System.currentTimeMillis();
        File index = new File(folder(c), INDEX);
        if (busy || now - tried < RETRY || (index.exists() && now - index.lastModified() < FRESH)) return;
        busy = true;
        tried = now;
        new Thread(() -> {
            try {
                fetch(c);
            } catch (Exception e) {
                AppLog.w("nature photos: " + e.getMessage());
            }
            synchronized (NatureWallpapers.class) {
                busy = false;
            }
        }, "nature").start();
    }

    private static void fetch(Context c) throws Exception {
        String[] themes = {"mountain landscape", "lake landscape", "forest", "waterfall", "coast sea", "valley", "desert dunes"};
        String search = themes[new java.util.Random().nextInt(themes.length)]
                + " filetype:bitmap incategory:\"Featured pictures on Wikimedia Commons\"";
        String url = "https://commons.wikimedia.org/w/api.php?action=query&format=json&generator=search&gsrnamespace=6"
                + "&gsrlimit=50&gsrsearch=" + URLEncoder.encode(search, "UTF-8")
                + "&prop=imageinfo&iiprop=url%7Csize%7Cextmetadata&iiurlwidth=1920&iiextmetadatafilter=Artist";
        ByteArrayOutputStream answer = new ByteArrayOutputStream();
        download(url, answer);
        JSONObject pages = new JSONObject(new String(answer.toByteArray(), StandardCharsets.UTF_8))
                .getJSONObject("query").getJSONObject("pages");
        List<String> ids = new ArrayList<>();
        for (java.util.Iterator<String> it = pages.keys(); it.hasNext(); ) ids.add(it.next());
        Collections.shuffle(ids);

        File folder = folder(c);
        folder.mkdirs();
        JSONArray kept = new JSONArray();
        List<String> names = new ArrayList<>();
        long stamp = System.currentTimeMillis();
        for (String id : ids) {
            if (kept.length() >= WANTED) break;
            JSONObject info = pages.getJSONObject(id).getJSONArray("imageinfo").getJSONObject(0);
            if (info.optInt("width") < info.optInt("height") * 1.4f || info.optInt("width") < 1600) continue;
            JSONObject meta = info.optJSONObject("extmetadata");
            JSONObject artist = meta == null ? null : meta.optJSONObject("Artist");
            if (artist == null) continue;   // a photo without its author's name isn't shown
            String author = Html.fromHtml(artist.optString("value"), Html.FROM_HTML_MODE_LEGACY).toString()
                    .replace('\uFFFC', ' ').trim();
            int line = author.indexOf('\n');
            if (line > 0) author = author.substring(0, line).trim();
            if (author.isEmpty()) continue;
            if (author.length() > 60) author = author.substring(0, 60).trim() + "…";
            String name = stamp + "-" + kept.length() + ".img";
            File file = new File(folder, name);
            try (OutputStream out = new FileOutputStream(file)) {
                download(info.getString("thumburl"), out);
            } catch (IOException e) {
                file.delete();
                continue;
            }
            BitmapFactory.Options size = new BitmapFactory.Options();
            size.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(file.getPath(), size);
            if (size.outWidth <= 0) {
                file.delete();
                continue;
            }
            kept.put(new JSONObject().put("file", name).put("author", author));
            names.add(name);
        }
        if (kept.length() == 0) throw new IOException("nenhuma foto");
        File part = new File(folder, INDEX + ".part");
        try (OutputStream out = new FileOutputStream(part)) {
            out.write(kept.toString().getBytes(StandardCharsets.UTF_8));
        }
        if (!part.renameTo(new File(folder, INDEX))) return;
        File[] old = folder.listFiles();
        for (int i = 0; old != null && i < old.length; i++) {
            if (old[i].getName().endsWith(".img") && !names.contains(old[i].getName())) old[i].delete();
        }
    }

    private static void download(String url, OutputStream out) throws IOException {
        HttpURLConnection http = (HttpURLConnection) new URL(url).openConnection();
        http.setConnectTimeout(10_000);
        http.setReadTimeout(30_000);
        // Wikimedia asks every client to say who it is.
        http.setRequestProperty("User-Agent", "FreeMyTV/1.0 (https://github.com/simbasjungles/free-my-tv)");
        try (InputStream in = http.getInputStream()) {
            byte[] buffer = new byte[8192];
            for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
        } finally {
            http.disconnect();
        }
    }

    private static byte[] read(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
        return out.toByteArray();
    }
}
