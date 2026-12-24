package io.freemytv;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.media.AudioAttributes;
import android.media.MediaPlayer;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.HashSet;
import java.util.Set;

/**
 * The Xbox home's sounds, from app/assets/sons/. Files are matched by name ignoring case, spaces, "_" and "-"
 * ("page right.mp3" is "pageright"). A missing file is just silence.
 */
final class XboxSounds {
    private static final Set<MediaPlayer> PLAYING = new HashSet<>();   // else one could be collected mid-sound

    static void play(Context c, String name) {
        MediaPlayer player = null;
        try {
            String file = find(c, name);
            if (file == null) return;
            player = new MediaPlayer();
            player.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build());
            source(c, player, file);
            player.setOnPreparedListener(MediaPlayer::start);
            player.setOnCompletionListener(XboxSounds::done);
            player.setOnErrorListener((p, what, extra) -> {
                done(p);
                return true;
            });
            PLAYING.add(player);
            player.prepareAsync();
        } catch (IOException | RuntimeException e) {
            AppLog.w("xbox sound " + name + ": " + e.getMessage());
            if (player != null) done(player);
        }
    }

    private static void done(MediaPlayer p) {
        PLAYING.remove(p);
        p.release();
    }

    private static String find(Context c, String name) throws IOException {
        String[] files = c.getAssets().list("sons");
        if (files == null) return null;
        for (String f : files) {
            int dot = f.lastIndexOf('.');
            String base = (dot < 0 ? f : f.substring(0, dot)).toLowerCase(java.util.Locale.ROOT);
            if (base.replaceAll("[^a-z0-9]", "").equals(name)) return "sons/" + f;
        }
        return null;
    }

    /** Straight from the APK; if it was packed compressed, from a copy in the cache. */
    private static void source(Context c, MediaPlayer player, String file) throws IOException {
        try (AssetFileDescriptor fd = c.getAssets().openFd(file)) {
            player.setDataSource(fd.getFileDescriptor(), fd.getStartOffset(), fd.getLength());
            return;
        } catch (IOException compressed) {
            // below
        }
        File copy = new File(c.getCacheDir(), "xbox-" + file.substring(file.indexOf('/') + 1));
        try (InputStream in = c.getAssets().open(file); OutputStream out = new FileOutputStream(copy)) {
            byte[] buffer = new byte[8192];
            for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
        }
        player.setDataSource(copy.getPath());
    }
}
