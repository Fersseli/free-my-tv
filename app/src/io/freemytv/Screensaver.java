package io.freemytv;

import android.service.dreams.DreamService;
import android.util.TypedValue;
import android.graphics.Bitmap;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

/**
 * The Free My TV screensaver (enabled in Free My TV mode via `settings put secure screensaver_components`). The system
 * still decides when it starts and when the TV turns off (e.g. after 10 min idle, then 2 h later), as before: the app
 * doesn't change those timings. Any key exits; with Watch from the screensaver on (Home Settings), OK first opens the
 * title on screen in its app.
 */
public class Screensaver extends DreamService {
    private DreamView view;

    @Override public void onAttachedToWindow() {
        super.onAttachedToWindow();
        Watchdog.install(this);
        Ui.init(this);
        // Also here, not only when the home screen resumes: on Android 11 the dream is in the main process, and a TV
        // that idles here would go days without the home screen's check. ScreensaverAlone has reloaded the settings.
        ImmichPhotos.syncIfDue(this, null);
        setInteractive(Prefs.saverWatch());   // interactive: the keys come here instead of waking the TV
        setFullscreen(true);
        setScreenBright(true);
        view = new DreamView(this);
        setContentView(view);
        addLastGame();
    }

    /** The last Xbox game's art, full screen, taking turns with the screensaver (only with an Xbox account set). */
    private void addLastGame() {
        XboxGame game = XboxGame.cached(this);
        if (game == null || !game.cover.exists()) return;
        float k = getResources().getDisplayMetrics().widthPixels / 1920f;
        Bitmap art = XboxGame.bitmap(game.cover, getResources().getDisplayMetrics().heightPixels);
        if (art == null) return;
        FrameLayout screen = new FrameLayout(this);
        screen.setBackgroundColor(0xFF000000);
        ImageView image = new ImageView(this);
        image.setImageBitmap(art);
        image.setScaleType(art.getWidth() > art.getHeight() * 1.3f
                ? ImageView.ScaleType.CENTER_CROP : ImageView.ScaleType.FIT_CENTER);
        screen.addView(image, new FrameLayout.LayoutParams(-1, -1));
        TextView text = new TextView(this);
        text.setText("Último jogo  ·  " + game.name);
        text.setTextColor(0xFFFFFFFF);
        text.setTextSize(TypedValue.COMPLEX_UNIT_PX, 34 * k);
        text.setShadowLayer(12 * k, 0, 2 * k, 0xFF000000);
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
        p.leftMargin = p.bottomMargin = (int) (64 * k);
        screen.addView(text, p);
        screen.setAlpha(0);
        Runnable turn = new Runnable() {
            private boolean on;

            @Override public void run() {
                on = !on;
                screen.animate().alpha(on ? 1 : 0).setDuration(1500);
                screen.postDelayed(this, 60_000);
            }
        };
        screen.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) {
                v.postDelayed(turn, 30_000);
            }

            @Override public void onViewDetachedFromWindow(View v) {
                v.removeCallbacks(turn);
            }
        });
        addContentView(screen, new FrameLayout.LayoutParams(-1, -1));
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (!isInteractive()) return super.dispatchKeyEvent(event);
        int code = event.getKeyCode();
        boolean ok = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER;
        // OK acts when it's released, so the app it opens doesn't get the release; any other key closes at once.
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
