package io.freemytv;

import android.service.dreams.DreamService;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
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

    /** The last Xbox game, small, in the top left corner (only with an OpenXBL key set on the Xbox home). */
    private void addLastGame() {
        XboxGame game = XboxGame.cached(this);
        if (game == null) return;
        float k = getResources().getDisplayMetrics().widthPixels / 1920f;
        LinearLayout card = new LinearLayout(this);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding((int) (16 * k), (int) (16 * k), (int) (28 * k), (int) (16 * k));
        card.setBackgroundColor(0x99000000);
        if (game.cover.exists()) {
            ImageView cover = new ImageView(this);
            cover.setImageBitmap(game.bitmap((int) (96 * k)));
            card.addView(cover, new LinearLayout.LayoutParams((int) (96 * k), (int) (96 * k)));
        }
        TextView text = new TextView(this);
        text.setText("Último jogo\n" + game.name);
        text.setTextColor(0xFFFFFFFF);
        text.setTextSize(TypedValue.COMPLEX_UNIT_PX, 28 * k);
        text.setPadding((int) (20 * k), 0, 0, 0);
        card.addView(text);
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        p.leftMargin = p.topMargin = (int) (64 * k);
        addContentView(card, p);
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
