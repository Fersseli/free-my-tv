package io.freemytv;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.media.AudioAttributes;
import android.media.SoundPool;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * The Xbox home's sounds, from app/assets/sons/, decoded once into memory so they play at once. Files are matched by
 * name ignoring case, spaces, "_" and "-" ("page right.mp3" is "pageright"). A missing file is just silence.
 */
final class XboxSounds {
    private static final String[] NAMES = {"welcome", "select", "pageright", "pageleft"};
    private static final Map<String, Integer> IDS = new HashMap<>();
    private static final Set<Integer> READY = new HashSet<>();
    private static SoundPool pool;
    private static int pending;   // asked for while still loading: played when ready

    static synchronized void load(Context c) {
        if (pool != null) return;
        pool = new SoundPool.Builder()
                .setMaxStreams(4)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build())
                .build();
        pool.setOnLoadCompleteListener((p, id, status) -> {
            synchronized (XboxSounds.class) {
                if (status != 0) return;
                READY.add(id);
                if (pending == id) {
                    pending = 0;
                    start(id);
                }
            }
        });
        try {
            String[] files = c.getAssets().list("sons");
            if (files == null) return;
            for (String file : files) {
                int dot = file.lastIndexOf('.');
                String base = (dot < 0 ? file : file.substring(0, dot)).toLowerCase(java.util.Locale.ROOT)
                        .replaceAll("[^a-z0-9]", "");
                for (String name : NAMES) if (name.equals(base)) IDS.put(name, load(c, "sons/" + file));
            }
        } catch (IOException | RuntimeException e) {
            AppLog.w("xbox sounds: " + e.getMessage());
        }
    }

    /** Straight from the APK; if it was packed compressed, from a copy in the cache. */
    private static int load(Context c, String file) throws IOException {
        try (AssetFileDescriptor fd = c.getAssets().openFd(file)) {
            return pool.load(fd, 1);
        } catch (IOException compressed) {
            // below
        }
        File copy = new File(c.getCacheDir(), "xbox-" + file.substring(file.indexOf('/') + 1));
        try (InputStream in = c.getAssets().open(file); OutputStream out = new FileOutputStream(copy)) {
            byte[] buffer = new byte[8192];
            for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
        }
        return pool.load(copy.getPath(), 1);
    }

    static synchronized void play(Context c, String name) {
        load(c);
        Integer id = IDS.get(name);
        if (id == null) return;
        if (READY.contains(id)) start(id);
        else pending = id;
    }

    private static void start(int id) {
        Integer select = IDS.get("select");
        float volume = select != null && select == id ? 0.8f : 1f;
        pool.play(id, volume, volume, 1, 0, 1f);
    }
}
