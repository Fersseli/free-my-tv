package io.freemytv;

import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.service.dreams.DreamService;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

public class Screensaver extends DreamService {
    private DreamView view;

    @Override public void onAttachedToWindow() {
        super.onAttachedToWindow();
        Watchdog.install(this);
        Ui.init(this);
        ImmichPhotos.syncIfDue(this, null);
        setInteractive(Prefs.saverWatch());
        setFullscreen(true);
        setScreenBright(true);
        view = new DreamView(this);
        setContentView(view);
        addLastGameFullscreen();
    }

    private void addLastGameFullscreen() {
        XboxGame game = XboxGame.cached(this);
        XboxGame.loadExtras(this);
        if (game == null) return;
        float k = getResources().getDisplayMetrics().widthPixels / 1920f;

        ImageView bg = new ImageView(this);
        bg.setScaleType(ImageView.ScaleType.CENTER_CROP);
        bg.setBackgroundColor(0xFF000000);
        addContentView(bg, new FrameLayout.LayoutParams(-1, -1));

        final String url = XboxGame.backdropUrl;
        new Thread(() -> {
            Bitmap bmp = XboxGame.downloadBackdrop(getApplicationContext(), url);
            if (bmp == null && game.cover.exists()) {
                bmp = game.bitmap(getResources().getDisplayMetrics().heightPixels);
            }
            if (bmp != null) {
                final Bitmap result = bmp;
                new Handler(Looper.getMainLooper()).post(() -> bg.setImageBitmap(result));
            }
        }, "saver-bg").start();

        LinearLayout overlay = new LinearLayout(this);
        overlay.setOrientation(LinearLayout.VERTICAL);
        overlay.setPadding((int) (64 * k), (int) (24 * k), (int) (64 * k), (int) (64 * k));
        GradientDrawable shade = new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{0xDD000000, 0x55000000, 0x00000000});
        overlay.setBackground(shade);
        TextView title = new TextView(this);
        title.setText(game.name);
        title.setTextColor(0xFFFFFFFF);
        title.setTextSize(TypedValue.COMPLEX_UNIT_PX, 56 * k);
        title.setShadowLayer(8 * k, 0, 2 * k, 0xCC000000);
        overlay.addView(title);
        if (!game.progress.isEmpty()) {
            TextView progress = new TextView(this);
            progress.setText(game.progress);
            progress.setTextColor(0xCCFFFFFF);
            progress.setTextSize(TypedValue.COMPLEX_UNIT_PX, 30 * k);
            progress.setShadowLayer(6 * k, 0, 2 * k, 0xCC000000);
            overlay.addView(progress);
        }
        addContentView(overlay, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (!isInteractive()) return super.dispatchKeyEvent(event);
        int code = event.getKeyCode();
        boolean ok = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER;
        if (ok ? event.getAction() == KeyEvent.ACTION_UP : event.getAction() == KeyEvent.ACTION_DOWN) {
            if (ok && view != null) view.watch();
            finish();
        }
        return true;
    }

    @Override public void onDreamingStarted() {
        super.onDreamingStarted();
        if (view != null) view.start();
    }

    @Override public void onDreamingStopped() {
        if (view != null) view.stop();
        super.onDreamingStopped();
    }

    @Override public void onDetachedFromWindow() {
        if (view != null) view.stop();
        super.onDetachedFromWindow();
    }
}