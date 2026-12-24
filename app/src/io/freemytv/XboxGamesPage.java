package io.freemytv;

import android.content.Context;
import android.graphics.ImageDecoder;
import android.graphics.drawable.Animatable2;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.widget.ImageView;

import java.util.Random;

/**
 * The avatar on the games page: animated WebP with transparency, from res/raw. It only runs between start() and stop().
 * Idle is its resting state; entering the page it mostly says hello or dozes.
 */
final class XboxGamesPage extends ImageView {
    private static final int IDLE = 0, HELLO = 1, ZZZ = 2;
    private static final int[] ANIMATIONS = {
            R.raw.idle_animation_zero, R.raw.hello, R.raw.zzz,
            R.raw.look_around, R.raw.standing, R.raw.whats_that_down_there
    };

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Random random = new Random();
    private final Runnable next = () -> play(pick(false));
    private AnimatedImageDrawable current;
    private boolean active;
    private int turn;   // tells a late decode it is no longer wanted

    XboxGamesPage(Context c) {
        super(c);
        setScaleType(ScaleType.FIT_CENTER);
    }

    void start() {
        if (active) return;
        active = true;
        play(pick(true));
    }

    void stop() {
        active = false;
        turn++;
        handler.removeCallbacks(next);
        release();
        setImageDrawable(null);
    }

    @Override protected void onDetachedFromWindow() {
        stop();
        super.onDetachedFromWindow();
    }

    /** Entering: hello or ZZZ mostly. Afterwards idle mostly. */
    private int pick(boolean entering) {
        int n = random.nextInt(100);
        if (entering) return n < 45 ? HELLO : n < 75 ? ZZZ : n < 85 ? IDLE : 3 + random.nextInt(3);
        return n < 55 ? IDLE : n < 70 ? ZZZ : n < 75 ? HELLO : 3 + random.nextInt(3);
    }

    private void play(int which) {
        handler.removeCallbacks(next);
        if (!active) return;
        int mine = ++turn;
        int side = getLayoutParams().width;   // decoded at the size shown
        new Thread(() -> {
            try {
                Drawable d = ImageDecoder.decodeDrawable(
                        ImageDecoder.createSource(getResources(), ANIMATIONS[which]),
                        (decoder, info, source) -> decoder.setTargetSize(side, side));
                handler.post(() -> show(mine, which, d));
            } catch (java.io.IOException | RuntimeException e) {
                AppLog.w("xbox avatar: " + e.getMessage());
            }
        }, "xbox-avatar").start();
    }

    private void show(int mine, int which, Drawable d) {
        if (mine != turn || !active || !(d instanceof AnimatedImageDrawable)) return;
        release();
        current = (AnimatedImageDrawable) d;
        setImageDrawable(current);
        if (which == IDLE || which == ZZZ) {   // these loop for a while
            current.setRepeatCount(AnimatedImageDrawable.REPEAT_INFINITE);
            handler.postDelayed(next, which == IDLE ? 25_000 : 20_000);
        } else {
            current.setRepeatCount(0);
            current.registerAnimationCallback(new Animatable2.AnimationCallback() {
                @Override public void onAnimationEnd(Drawable drawable) {
                    if (mine == turn) play(IDLE);
                }
            });
        }
        current.start();
    }

    private void release() {
        if (current == null) return;
        current.clearAnimationCallbacks();
        current.stop();
        current = null;
    }
}
