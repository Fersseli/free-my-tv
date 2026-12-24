package io.freemytv;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Random;

final class XboxGamesPage extends FrameLayout {
    private static final int[] AVATARS = {
            R.raw.idle_animation_zero,
            R.raw.hello,
            R.raw.zzz,
            R.raw.look_around,
            R.raw.standing,
            R.raw.whats_that_down_there
    };
    private static final long IDLE_LOOP_MS = 25_000L, ZZZ_LOOP_MS = 20_000L, OTHER_LOOP_MS = 12_000L;

    private final Context context;
    private final float k;
    private final Random random = new Random();
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final ImageView gameCover, gamerpic, achImg;
    private final TextView gameTitle, gameProgress, gamertagText, gamerscoreText,
            gamesCountText, achCountText, achNameText, achScoreText, achGameText;
    private final FrameLayout gameBox;
    private final ImageView avatarView;
    private AnimatedImageDrawable currentAvatar;
    private boolean avatarActive;

    private final Runnable nextAnim = new Runnable() {
        @Override public void run() {
            if (!avatarActive) return;
            playRandom(false);
        }
    };

    XboxGamesPage(Context c) {
        super(c);
        context = c;
        k = c.getResources().getDisplayMetrics().widthPixels / 1920f;
        setClipChildren(false);

        // --- ÚLTIMO JOGO (centro) ---
        gameBox = new FrameLayout(c);
        gameBox.setFocusable(true);
        gameBox.setClickable(true);
        gameBox.setElevation(10 * k);
        LayoutParams gb = new LayoutParams(px(700), px(700));
        gb.leftMargin = px(560);
        gb.topMargin = px(200);
        addView(gameBox, gb);
        gameCover = new ImageView(c);
        gameCover.setScaleType(ImageView.ScaleType.FIT_CENTER);
        gameCover.setPadding(px(30), px(30), px(30), px(30));
        gameBox.addView(gameCover, new LayoutParams(-1, -1));
        View shade = new View(c);
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{0xF0101214, 0x00101214}));
        gameBox.addView(shade, new LayoutParams(-1, px(220), Gravity.BOTTOM));
        LinearLayout gameText = new LinearLayout(c);
        gameText.setOrientation(LinearLayout.VERTICAL);
        gameText.setPadding(px(24), 0, px(24), px(20));
        gameText.setGravity(Gravity.BOTTOM);
        gameTitle = new TextView(c);
        gameTitle.setTextColor(Color.WHITE);
        gameTitle.setTextSize(TypedValue.COMPLEX_UNIT_PX, 40 * k);
        gameTitle.setSingleLine(true);
        gameTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        gameText.addView(gameTitle);
        gameProgress = new TextView(c);
        gameProgress.setTextColor(0xCCFFFFFF);
        gameProgress.setTextSize(TypedValue.COMPLEX_UNIT_PX, 24 * k);
        gameProgress.setSingleLine(true);
        gameText.addView(gameProgress);
        gameBox.addView(gameText, new LayoutParams(-1, -2, Gravity.BOTTOM));

        // --- PERFIL (topo esquerdo) ---
        LinearLayout profile = new LinearLayout(c);
        profile.setOrientation(LinearLayout.VERTICAL);
        profile.setBackgroundColor(0xCC1E1E1E);
        profile.setPadding(px(24), px(24), px(24), px(24));
        LayoutParams pp = new LayoutParams(px(460), px(360));
        pp.leftMargin = px(80);
        pp.topMargin = px(200);
        addView(profile, pp);

        LinearLayout top = new LinearLayout(c);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        gamerpic = new ImageView(c);
        gamerpic.setLayoutParams(new LinearLayout.LayoutParams(px(120), px(120)));
        top.addView(gamerpic);
        LinearLayout nameCol = new LinearLayout(c);
        nameCol.setOrientation(LinearLayout.VERTICAL);
        nameCol.setPadding(px(16), 0, 0, 0);
        gamertagText = new TextView(c);
        gamertagText.setTextColor(Color.WHITE);
        gamertagText.setTextSize(TypedValue.COMPLEX_UNIT_PX, 32 * k);
        gamertagText.setSingleLine(true);
        nameCol.addView(gamertagText);
        LinearLayout gsRow = new LinearLayout(c);
        gsRow.setOrientation(LinearLayout.HORIZONTAL);
        gsRow.setGravity(Gravity.CENTER_VERTICAL);
        GamerscoreIcon gIcon = new GamerscoreIcon(c, 40 * k);
        gsRow.addView(gIcon, new LinearLayout.LayoutParams(px(40), px(40)));
        gamerscoreText = new TextView(c);
        gamerscoreText.setTextColor(0xFF9ACD32);
        gamerscoreText.setTextSize(TypedValue.COMPLEX_UNIT_PX, 38 * k);
        gamerscoreText.setPadding(px(8), 0, 0, 0);
        gsRow.addView(gamerscoreText);
        nameCol.addView(gsRow);
        top.addView(nameCol);
        profile.addView(top);

        View gap = new View(c);
        profile.addView(gap, new LinearLayout.LayoutParams(1, px(24)));

        gamesCountText = new TextView(c);
        gamesCountText.setTextColor(0xCCFFFFFF);
        gamesCountText.setTextSize(TypedValue.COMPLEX_UNIT_PX, 26 * k);
        profile.addView(gamesCountText);
        achCountText = new TextView(c);
        achCountText.setTextColor(0xCCFFFFFF);
        achCountText.setTextSize(TypedValue.COMPLEX_UNIT_PX, 26 * k);
        profile.addView(achCountText);

        // --- ÚLTIMA CONQUISTA (inferior esquerdo) ---
        LinearLayout achPanel = new LinearLayout(c);
        achPanel.setOrientation(LinearLayout.HORIZONTAL);
        achPanel.setBackgroundColor(0xCC1E1E1E);
        achPanel.setPadding(px(20), px(20), px(20), px(20));
        achPanel.setGravity(Gravity.CENTER_VERTICAL);
        LayoutParams ap = new LayoutParams(px(460), px(260));
        ap.leftMargin = px(80);
        ap.topMargin = px(600);
        addView(achPanel, ap);
        achImg = new ImageView(c);
        achImg.setLayoutParams(new LinearLayout.LayoutParams(px(160), px(160)));
        achPanel.addView(achImg);
        LinearLayout achText = new LinearLayout(c);
        achText.setOrientation(LinearLayout.VERTICAL);
        achText.setPadding(px(16), 0, 0, 0);
        achNameText = new TextView(c);
        achNameText.setTextColor(Color.WHITE);
        achNameText.setTextSize(TypedValue.COMPLEX_UNIT_PX, 26 * k);
        achNameText.setMaxLines(2);
        achText.addView(achNameText);
        achScoreText = new TextView(c);
        achScoreText.setTextColor(0xFF9ACD32);
        achScoreText.setTextSize(TypedValue.COMPLEX_UNIT_PX, 28 * k);
        achText.addView(achScoreText);
        achGameText = new TextView(c);
        achGameText.setTextColor(0x99FFFFFF);
        achGameText.setTextSize(TypedValue.COMPLEX_UNIT_PX, 20 * k);
        achGameText.setSingleLine(true);
        achText.addView(achGameText);
        achPanel.addView(achText);

        // --- SOMBRA DO AVATAR ---
        AvatarShadow shadow = new AvatarShadow(c);
        LayoutParams sp = new LayoutParams(px(520), px(110));
        sp.leftMargin = px(1380);
        sp.topMargin = px(850);
        addView(shadow, sp);

        // --- AVATAR (direita) ---
        avatarView = new ImageView(c);
        avatarView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LayoutParams avp = new LayoutParams(px(720), px(720));
        avp.leftMargin = px(1280);
        avp.topMargin = px(160);
        addView(avatarView, avp);

        tint(false);
        refresh();
    }

    void tint(boolean night) {
        setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                night ? new int[]{0xFF000000, 0xFF070A07} : new int[]{0xFF6F767D, 0xFFD4D9DE}));
        gameBox.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                night ? new int[]{0xFF0D5A0D, 0xFF063A06} : new int[]{0xFF1A9E1A, 0xFF0E6B0E}));
    }

    void refresh() {
        XboxGame game = XboxGame.cached(context);
        XboxGame.loadExtras(context);
        if (game != null) {
            gameTitle.setText(game.name);
            gameProgress.setText(game.progress);
            if (game.cover.exists()) {
                new Thread(() -> {
                    Bitmap b = game.bitmap(px(640));
                    if (b != null) post(() -> gameCover.setImageBitmap(b));
                }, "games-cover").start();
            }
        } else {
            gameTitle.setText("Nenhum jogo recente");
            gameProgress.setText("");
            gameCover.setImageDrawable(null);
        }
        gamertagText.setText(XboxGame.gamertag.isEmpty() ? "Xbox" : XboxGame.gamertag);
        gamerscoreText.setText(XboxGame.gamerscore.isEmpty() ? "0" : XboxGame.gamerscore);
        gamesCountText.setText("Jogos: " + XboxGame.totalGames);
        achCountText.setText("Conquistas: " + XboxGame.totalAchievements);
        if (XboxGame.gamerpicFile != null && XboxGame.gamerpicFile.exists()) {
            new Thread(() -> {
                Bitmap b = BitmapFactory.decodeFile(XboxGame.gamerpicFile.getPath());
                if (b != null) post(() -> gamerpic.setImageBitmap(b));
            }).start();
        }
        if (XboxGame.achImageFile != null && XboxGame.achImageFile.exists()) {
            new Thread(() -> {
                Bitmap b = BitmapFactory.decodeFile(XboxGame.achImageFile.getPath());
                if (b != null) post(() -> achImg.setImageBitmap(b));
            }).start();
        }
        achNameText.setText(XboxGame.lastAchName.isEmpty() ? "Sem conquistas" : XboxGame.lastAchName);
        achScoreText.setText(XboxGame.lastAchScore > 0 ? XboxGame.lastAchScore + " G" : "");
        achGameText.setText(XboxGame.lastAchGame);
    }

    View getDefaultFocus() {
        return gameBox;
    }

    void startAvatar() {
        if (avatarActive) return;
        avatarActive = true;
        playRandom(true);
    }

    void stopAvatar() {
        avatarActive = false;
        handler.removeCallbacks(nextAnim);
        if (currentAvatar != null) {
            currentAvatar.stop();
            currentAvatar = null;
        }
        avatarView.setImageDrawable(null);
    }

    private void playRandom(boolean justEntered) {
        handler.removeCallbacks(nextAnim);
        if (!avatarActive) return;
        int idx = pick(justEntered);
        long loopMs = idx == 0 ? IDLE_LOOP_MS : idx == 2 ? ZZZ_LOOP_MS : OTHER_LOOP_MS;
        boolean loop = idx == 0 || idx == 2;
        if (Build.VERSION.SDK_INT >= 28) {
            try {
                ImageDecoder.Source src = ImageDecoder.createSource(context.getResources(), AVATARS[idx]);
                Drawable d = ImageDecoder.decodeDrawable(src);
                if (d instanceof AnimatedImageDrawable) {
                    AnimatedImageDrawable anim = (AnimatedImageDrawable) d;
                    anim.setRepeatCount(loop ? AnimatedImageDrawable.REPEAT_INFINITE : 1);
                    avatarView.setImageDrawable(anim);
                    anim.start();
                    if (currentAvatar != null) currentAvatar.stop();
                    currentAvatar = anim;
                    handler.postDelayed(nextAnim, loopMs);
                    return;
                }
            } catch (Exception e) {
                AppLog.w("avatar: " + e.getMessage());
            }
        }
        handler.postDelayed(nextAnim, 8_000L);
    }

    private int pick(boolean justEntered) {
        int n = random.nextInt(100);
        if (justEntered) {
            if (n < 35) return 1;
            if (n < 55) return 2;
            if (n < 80) return 0;
            if (n < 90) return 3;
            if (n < 95) return 4;
            return 5;
        }
        if (n < 55) return 0;
        if (n < 68) return 2;
        if (n < 80) return 3;
        if (n < 90) return 4;
        if (n < 97) return 5;
        return 1;
    }

    private int px(float v) {
        return Math.round(v * k);
    }

    private static final class GamerscoreIcon extends View {
        private final Paint circle = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float size;

        GamerscoreIcon(Context c, float size) {
            super(c);
            this.size = size;
            circle.setStyle(Paint.Style.STROKE);
            circle.setStrokeWidth(size * 0.12f);
            circle.setColor(0xFF9ACD32);
            text.setColor(0xFF9ACD32);
            text.setTextAlign(Paint.Align.CENTER);
            text.setTextSize(size * 0.55f);
            text.setFakeBoldText(true);
        }

        @Override protected void onDraw(Canvas c) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f, r = size * 0.4f;
            c.drawCircle(cx, cy, r, circle);
            Paint.FontMetrics fm = text.getFontMetrics();
            c.drawText("G", cx, cy - (fm.ascent + fm.descent) / 2f, text);
        }
    }

    private static final class AvatarShadow extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);

        AvatarShadow(Context c) {
            super(c);
        }

        @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
            if (w <= 0) return;
            paint.setShader(new RadialGradient(w / 2f, h / 2f, w / 2f,
                    new int[]{0x99000000, 0x55000000, 0x00000000},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        }

        @Override protected void onDraw(Canvas c) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            c.save();
            c.translate(cx, cy);
            c.scale(1f, getHeight() / (float) Math.max(1, getWidth()));
            c.drawCircle(0, 0, getWidth() / 2f, paint);
            c.restore();
        }
    }
}