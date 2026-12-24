package io.freemytv;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.FocusFinder;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Optional home screen in the style of the Xbox 360 dashboard: inputs on the left, a big rotating pick in the middle,
 * shortcuts on the right and the shelf's apps below. Plain Android views, so the D-pad moves the focus by itself.
 */
final class XboxHome extends FrameLayout implements Recs.Listener {
    private static final String PREF = "xboxHome";
    private static final long ROTATE_MS = 60_000L;
    private static final int GREEN = 0xFF7DBB13, DARK = 0xFF2B2F33;

    static boolean enabled(Context c) {
        Prefs.init(c);
        return Prefs.store().getBoolean(PREF, false);
    }

    static void toggle(Context c) {
        boolean now = enabled(c);
        Prefs.store().edit().putBoolean(PREF, !now).commit();
        Prefs.changed();
    }

    /** The classic home's way in: a tile in the bottom drawer. */
    static HomeApps.Item switchItem(Context c) {
        HomeApps.Item it = HomeApps.action(HomeApps.DEVICE, "xbox-layout", "Layout Xbox", "tv");
        it.intent = new Intent(c, XboxToggle.class);
        return it;
    }

    private final Activity activity;
    private final float k;
    private final Recs recs;
    private final LinearLayout inputs, shelf, grid;
    private final FrameLayout homePage, appsPage;
    private final TextView homeTab, appsTab;
    private int page;                 // 0 = home, 1 = apps
    private View homeFocus;           // where the focus was on home, to come back to it
    private boolean away = true;      // not on screen until now: the next resume plays the welcome sound
    private boolean selecting;
    private File shownFile;
    private String appKeys = "";
    private final FrameLayout hero;
    private final ImageView heroImage;
    private final TextView heroTitle;
    private List<Recs.Pick> picks = new ArrayList<>();
    private Recs.Pick shown;
    private int index;
    private String inputKeys = "", shelfKeys = "";

    private final Runnable rotate = new Runnable() {
        @Override public void run() {
            index++;
            showPick();
            postDelayed(this, ROTATE_MS);
        }
    };

    XboxHome(Activity a) {
        super(a);
        activity = a;
        k = a.getResources().getDisplayMetrics().widthPixels / 1920f;
        recs = Recs.get(a);
        setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xFF6F767D, 0xFFD4D9DE}));
        setClipChildren(false);

        homeTab = text("home", 64, 0xFFFFFFFF);
        add(this, homeTab, 240, 80, 190, 90);
        appsTab = text("apps", 64, 0x73FFFFFF);
        add(this, appsTab, 450, 80, 190, 90);

        homePage = page();
        appsPage = page();
        appsPage.setVisibility(INVISIBLE);
        appsPage.setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);

        add(homePage, new FloorShadow(a), 180, 985, 1560, 90);
        inputs = column();
        add(homePage, inputs, 240, 200, 300, 600);

        hero = tile(DARK);
        heroImage = new ImageView(a);
        heroImage.setScaleType(ImageView.ScaleType.CENTER_CROP);
        hero.addView(heroImage, new FrameLayout.LayoutParams(-1, -1));
        heroTitle = text("", 34, 0xFFFFFFFF);
        heroTitle.setBackgroundColor(0xCC101214);
        heroTitle.setPadding(px(24), px(14), px(24), px(14));
        hero.addView(heroTitle, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        hero.setOnClickListener(v -> openPick());
        add(homePage, hero, 552, 200, 816, 600);

        LinearLayout right = column();
        addTile(right, "Todos os apps", v -> showPage(1));
        addTile(right, "Ajustes da TV", v -> open(HomeApps.tvSettings(), v));
        addTile(right, "Ajustes do início", v -> open(HomeApps.settings(), v));
        addTile(right, "Layout clássico", v -> select(() -> {
            toggle(activity);
            activity.recreate();
        }));
        add(homePage, right, 1380, 200, 300, 600);

        HorizontalScrollView scroll = new HorizontalScrollView(a);
        scroll.setClipChildren(false);
        scroll.setClipToPadding(false);
        scroll.setHorizontalScrollBarEnabled(false);
        shelf = new LinearLayout(a);
        shelf.setClipChildren(false);
        shelf.setPadding(px(20), px(20), px(20), px(20));
        scroll.addView(shelf);
        add(homePage, scroll, 220, 830, 1480, 200);

        add(appsPage, new FloorShadow(a), 180, 985, 1560, 90);
        ScrollView down = new ScrollView(a);
        down.setVerticalScrollBarEnabled(false);
        grid = column();
        grid.setPadding(px(28), px(20), px(28), px(28));
        down.addView(grid);
        add(appsPage, down, 280, 180, 1360, 840);

        loadInputs();
        loadShelf();
        loadApps();
        inputs.post(() -> hero.requestFocus());
    }

    /** Called again on every resume: inputs and apps may have changed. */
    void refresh() {
        if (away) XboxSounds.play(activity, "welcome");
        away = false;
        selecting = false;
        loadInputs();
        loadShelf();
        loadApps();
        recs.refreshIfStale();
        onRecs();
    }

    /** Another screen covers this one (an app, the TV off). */
    void left() {
        away = true;
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        recs.addListener(this);
        recs.refreshIfStale();
        onRecs();
        postDelayed(rotate, ROTATE_MS);
    }

    @Override protected void onDetachedFromWindow() {
        recs.removeListener(this);
        removeCallbacks(rotate);
        super.onDetachedFromWindow();
    }

    @Override public void onRecs() {
        post(() -> {
            picks = recs.now();
            showPick();
        });
    }

    private void showPick() {
        if (picks == null || picks.isEmpty()) {
            shown = null;
            shownFile = null;
            heroImage.setImageDrawable(null);
            heroTitle.setText("Sem recomendações ainda. Confira a chave do TMDB nos ajustes.");
            return;
        }
        Recs.Pick p = picks.get(index % picks.size());
        shown = p;
        String title = p.title == null ? "" : p.title;
        if (p.pkg != null) title = title + "  ·  " + Recs.serviceName(p);
        heroTitle.setText(title);
        // The photo itself, cropped to the tile: the classic home's backdrops are cut for its own cards.
        File file = p.photo != null ? p.photo : recs.readyImage(p);
        if (file == null) {
            shownFile = null;
            heroImage.setImageDrawable(null);
            recs.backdrop(p);   // downloads it; onRecs() comes again when it's there
            return;
        }
        if (file.equals(shownFile)) return;
        shownFile = file;
        int height = px(600);
        new Thread(() -> {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(file.getPath(), o);
            o.inSampleSize = 1;
            while (o.outHeight / (o.inSampleSize * 2) >= height) o.inSampleSize *= 2;
            o.inJustDecodeBounds = false;
            Bitmap bitmap = BitmapFactory.decodeFile(file.getPath(), o);
            post(() -> {
                if (file.equals(shownFile)) heroImage.setImageBitmap(bitmap);
            });
        }, "xbox-pick").start();
    }

    private void openPick() {
        if (shown == null || shown.pkg == null) return;
        open(HomeApps.app(shown.pkg, Recs.serviceName(shown), shown.link), hero);
    }

    private void open(HomeApps.Item item, View from) {
        select(() -> HomeApps.open(activity, item, from, 0, 0, from.getWidth(), from.getHeight()));
    }

    /** The select sound, then the action a moment later so the sound is heard. */
    private void select(Runnable then) {
        if (selecting) return;
        selecting = true;
        XboxSounds.play(activity, "select");
        postDelayed(() -> {
            selecting = false;
            then.run();
        }, 250);
    }

    private void loadInputs() {
        List<HomeApps.Item> list = HomeApps.orderedInputs(activity);
        StringBuilder keys = new StringBuilder("|");
        for (HomeApps.Item it : list) keys.append(it.key).append(it.label).append('|');
        if (keys.toString().equals(inputKeys)) return;
        inputKeys = keys.toString();
        inputs.removeAllViews();
        for (int i = 0; i < Math.min(4, list.size()); i++) {
            HomeApps.Item it = list.get(i);
            addTile(inputs, it.label, v -> open(it, v));
        }
    }

    private void loadShelf() {
        Context app = activity.getApplicationContext();
        new Thread(() -> {
            List<HomeApps.Item> list = HomeApps.shelf(app, true);
            post(() -> setShelf(list));
        }, "xbox-shelf").start();
    }

    private void setShelf(List<HomeApps.Item> list) {
        StringBuilder keys = new StringBuilder("|");
        for (HomeApps.Item it : list) keys.append(it.key).append('|');
        if (keys.toString().equals(shelfKeys)) return;
        shelfKeys = keys.toString();
        shelf.removeAllViews();
        PackageManager pm = activity.getPackageManager();
        for (HomeApps.Item it : list) {
            FrameLayout t = tile(DARK);
            Drawable banner = null;
            if (it.pkg != null) {
                try {
                    banner = pm.getApplicationBanner(it.pkg);
                } catch (PackageManager.NameNotFoundException e) {
                    banner = null;
                }
            }
            Bitmap art = it.tile != null ? it.tile : it.logo;
            if (banner != null || art != null) {
                ImageView image = new ImageView(activity);
                image.setScaleType(ImageView.ScaleType.FIT_CENTER);
                if (banner != null) image.setImageDrawable(banner);
                else image.setImageBitmap(art);
                t.addView(image, new FrameLayout.LayoutParams(-1, -1));
            } else {
                TextView name = text(it.label, 30, 0xFFFFFFFF);
                name.setGravity(Gravity.CENTER);
                t.addView(name, new FrameLayout.LayoutParams(-1, -1));
            }
            t.setContentDescription(it.label);
            t.setOnClickListener(v -> open(it, v));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(px(256), px(144));
            p.setMarginEnd(px(24));
            shelf.addView(t, p);
        }
    }

    // The apps page.

    void showAllApps() {
        showPage(1);
    }

    void showPage(int to) {
        if (to == page) return;
        if (page == 0) homeFocus = homePage.findFocus();
        page = to;
        FrameLayout in = to == 1 ? appsPage : homePage, out = to == 1 ? homePage : appsPage;
        float width = getWidth();
        XboxSounds.play(activity, to == 1 ? "pageright" : "pageleft");
        homeTab.setTextColor(to == 0 ? 0xFFFFFFFF : 0x73FFFFFF);
        appsTab.setTextColor(to == 1 ? 0xFFFFFFFF : 0x73FFFFFF);
        out.animate().cancel();
        in.animate().cancel();
        out.setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
        in.setDescendantFocusability(FOCUS_AFTER_DESCENDANTS);
        in.setVisibility(VISIBLE);
        in.setTranslationX(to == 1 ? width : -width);
        in.animate().translationX(0).setDuration(260);
        out.animate().translationX(to == 1 ? -width : width).setDuration(260)
                .withEndAction(() -> out.setVisibility(INVISIBLE));
        if (to == 0 && homeFocus != null && homeFocus.isAttachedToWindow()) homeFocus.requestFocus();
        else in.requestFocus();
    }

    void onBack() {
        showPage(0);
    }

    /** → past the last tile of home goes to apps, ← past the first tile of apps comes back. */
    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        if (event.getAction() == KeyEvent.ACTION_DOWN
                && (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT)) {
            boolean right = code == KeyEvent.KEYCODE_DPAD_RIGHT;
            ViewGroup current = page == 0 ? homePage : appsPage;
            View focused = current.findFocus();
            View next = focused == null || focused == current ? null
                    : FocusFinder.getInstance().findNextFocus(current, focused, right ? FOCUS_RIGHT : FOCUS_LEFT);
            if (next == null) {
                if (event.getRepeatCount() == 0 && right == (page == 0)) showPage(right ? 1 : 0);
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    private void loadApps() {
        Context app = activity.getApplicationContext();
        new Thread(() -> {
            PackageManager pm = app.getPackageManager();
            // TV apps first, then the ones only made for phones (sideloaded).
            java.util.Map<String, ResolveInfo> found = new java.util.LinkedHashMap<>();
            for (String category : new String[]{Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER}) {
                for (ResolveInfo r : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(category), 0)) {
                    String pkg = r.activityInfo.packageName;
                    if (!pkg.equals(app.getPackageName()) && !found.containsKey(pkg)) found.put(pkg, r);
                }
            }
            List<ResolveInfo> list = new ArrayList<>(found.values());
            Collections.sort(list, new ResolveInfo.DisplayNameComparator(pm));
            List<String> packages = new ArrayList<>(), labels = new ArrayList<>();
            List<Drawable> banners = new ArrayList<>(), icons = new ArrayList<>();
            for (ResolveInfo r : list) {
                packages.add(r.activityInfo.packageName);
                labels.add(String.valueOf(r.loadLabel(pm)));
                Drawable banner = r.activityInfo.loadBanner(pm);
                banners.add(banner);
                icons.add(banner == null ? r.loadIcon(pm) : null);
            }
            post(() -> setApps(packages, labels, banners, icons));
        }, "xbox-apps").start();
    }

    private void setApps(List<String> packages, List<String> labels, List<Drawable> banners, List<Drawable> icons) {
        String keys = packages.toString();
        if (keys.equals(appKeys)) return;
        appKeys = keys;
        grid.removeAllViews();
        LinearLayout row = null;
        for (int i = 0; i < packages.size(); i++) {
            if (i % 4 == 0) {
                row = new LinearLayout(activity);
                row.setClipChildren(false);
                grid.addView(row);
            }
            Drawable banner = banners.get(i);
            FrameLayout t = tile(banner != null ? DARK : GREEN);
            ImageView image = new ImageView(activity);
            image.setImageDrawable(banner != null ? banner : icons.get(i));
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            if (banner == null) image.setPadding(px(30), px(30), px(30), px(30));
            t.addView(image, new FrameLayout.LayoutParams(-1, px(180)));
            TextView name = text(labels.get(i), 26, 0xFFFFFFFF);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            name.setGravity(Gravity.CENTER_VERTICAL);
            name.setPadding(px(16), 0, px(16), 0);
            name.setBackgroundColor(0xE6101214);
            t.addView(name, new FrameLayout.LayoutParams(-1, px(52), Gravity.BOTTOM));
            HomeApps.Item item = HomeApps.app(packages.get(i), labels.get(i));
            t.setOnClickListener(v -> open(item, v));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(px(320), px(232));
            p.setMarginEnd(px(8));
            p.bottomMargin = px(8);
            row.addView(t, p);
        }
        if (page == 1) appsPage.requestFocus();
    }

    // Layout helpers, in the same 1920×1080 space as the classic home.

    private int px(float v) {
        return Math.round(v * k);
    }

    private void add(FrameLayout parent, View v, int x, int y, int w, int h) {
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(px(w), px(h));
        p.leftMargin = px(x);
        p.topMargin = px(y);
        parent.addView(v, p);
    }

    private TextView text(String s, int size, int color) {
        TextView t = new TextView(activity);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * k);
        t.setTextColor(color);
        return t;
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(activity);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setClipChildren(false);
        return l;
    }

    private void addTile(LinearLayout column, String label, View.OnClickListener action) {
        FrameLayout t = tile(GREEN);
        TextView name = text(label, 34, 0xFFFFFFFF);
        name.setGravity(Gravity.BOTTOM | Gravity.START);
        name.setPadding(px(24), px(16), px(16), px(16));
        t.addView(name, new FrameLayout.LayoutParams(-1, -1));
        t.setOnClickListener(action);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, 0, 1);
        p.bottomMargin = px(8);
        column.addView(t, p);
    }

    private FrameLayout page() {
        FrameLayout f = new FrameLayout(activity);
        f.setClipChildren(false);
        addView(f, new FrameLayout.LayoutParams(-1, -1));
        return f;
    }

    /** The soft shadow on the "floor" under the whole dashboard. */
    private static final class FloorShadow extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);

        FloorShadow(Context c) {
            super(c);
        }

        @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
            if (w > 0) paint.setShader(new RadialGradient(0, 0, w / 2f, new int[]{0x66000000, 0x33000000, 0},
                    new float[]{0, 0.55f, 1}, Shader.TileMode.CLAMP));
        }

        @Override protected void onDraw(Canvas c) {
            float radius = getWidth() / 2f;
            if (radius <= 0) return;
            c.translate(radius, getHeight() / 2f);
            c.scale(1, getHeight() / (float) getWidth());
            c.drawCircle(0, 0, radius, paint);
        }
    }

    /** A focusable tile: it grows a little and gets a white border when focused. */
    private FrameLayout tile(int color) {
        FrameLayout t = new FrameLayout(activity);
        t.setBackgroundColor(color);
        t.setFocusable(true);
        t.setClickable(true);
        t.setSoundEffectsEnabled(false);   // the Xbox sound instead of Android's click
        t.setElevation(px(10));
        GradientDrawable border = new GradientDrawable();
        border.setStroke(Math.max(2, px(6)), 0xFFFFFFFF);
        t.setOnFocusChangeListener((v, has) -> {
            t.setForeground(has ? border : null);
            t.setTranslationZ(has ? px(14) : 0);
            t.animate().scaleX(has ? 1.04f : 1f).scaleY(has ? 1.04f : 1f).setDuration(120).start();
        });
        return t;
    }
}
