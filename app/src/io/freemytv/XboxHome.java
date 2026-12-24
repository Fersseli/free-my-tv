package io.freemytv;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Optional home screen in the style of the Xbox 360 dashboard: inputs on the left, a big rotating pick in the middle,
 * shortcuts on the right and the shelf's apps below. Plain Android views, so the D-pad moves the focus by itself.
 */
final class XboxHome extends FrameLayout implements Recs.Listener {
    private static final String PREF = "xboxHome";
    private static final long ROTATE_MS = 2 * 60_000L;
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
    private final LinearLayout inputs, shelf;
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

        TextView heading = text("home", 64, 0xFFFFFFFF);
        add(this, heading, 240, 80, 400, 90);

        inputs = column();
        add(this, inputs, 240, 200, 300, 600);

        hero = tile(DARK);
        heroImage = new ImageView(a);
        heroImage.setScaleType(ImageView.ScaleType.CENTER_CROP);
        hero.addView(heroImage, new FrameLayout.LayoutParams(-1, -1));
        heroTitle = text("", 34, 0xFFFFFFFF);
        heroTitle.setBackgroundColor(0xCC101214);
        heroTitle.setPadding(px(24), px(14), px(24), px(14));
        hero.addView(heroTitle, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        hero.setOnClickListener(v -> openPick());
        add(this, hero, 552, 200, 816, 600);

        LinearLayout right = column();
        addTile(right, "Todos os apps", v -> showAllApps());
        addTile(right, "Ajustes da TV", v -> open(HomeApps.tvSettings(), v));
        addTile(right, "Ajustes do início", v -> open(HomeApps.settings(), v));
        addTile(right, "Layout clássico", v -> {
            toggle(activity);
            activity.recreate();
        });
        add(this, right, 1380, 200, 300, 600);

        HorizontalScrollView scroll = new HorizontalScrollView(a);
        scroll.setClipChildren(false);
        scroll.setClipToPadding(false);
        scroll.setHorizontalScrollBarEnabled(false);
        shelf = new LinearLayout(a);
        shelf.setClipChildren(false);
        shelf.setPadding(px(20), px(20), px(20), px(20));
        scroll.addView(shelf);
        add(this, scroll, 220, 830, 1480, 200);

        loadInputs();
        loadShelf();
        inputs.post(() -> hero.requestFocus());
    }

    /** Called again on every resume: inputs and apps may have changed. */
    void refresh() {
        loadInputs();
        loadShelf();
        recs.refreshIfStale();
        onRecs();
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
            heroImage.setImageDrawable(null);
            heroTitle.setText("Sem recomendações ainda. Confira a chave do TMDB nos ajustes.");
            return;
        }
        shown = picks.get(index % picks.size());
        String title = shown.title == null ? "" : shown.title;
        if (shown.pkg != null) title = title + "  ·  " + Recs.serviceName(shown);
        heroTitle.setText(title);
        Backdrop b = recs.backdrop(shown);   // null while it loads: onRecs() comes again when it's ready
        heroImage.setImageBitmap(b == null ? null : b.image);
    }

    private void openPick() {
        if (shown == null || shown.pkg == null) return;
        open(HomeApps.app(shown.pkg, Recs.serviceName(shown), shown.link), hero);
    }

    private void open(HomeApps.Item item, View from) {
        HomeApps.open(activity, item, from, 0, 0, from.getWidth(), from.getHeight());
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

    void showAllApps() {
        PackageManager pm = activity.getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
        List<ResolveInfo> found = pm.queryIntentActivities(main, 0);
        Collections.sort(found, new ResolveInfo.DisplayNameComparator(pm));
        String[] names = new String[found.size()];
        for (int i = 0; i < names.length; i++) names[i] = String.valueOf(found.get(i).loadLabel(pm));
        new AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Todos os apps")
                .setItems(names, (dialog, which) -> {
                    String pkg = found.get(which).activityInfo.packageName;
                    Intent launch = pm.getLeanbackLaunchIntentForPackage(pkg);
                    if (launch != null) activity.startActivity(launch);
                })
                .show();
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

    /** A focusable tile: it grows a little and gets a white border when focused. */
    private FrameLayout tile(int color) {
        FrameLayout t = new FrameLayout(activity);
        t.setBackgroundColor(color);
        t.setFocusable(true);
        t.setClickable(true);
        GradientDrawable border = new GradientDrawable();
        border.setStroke(Math.max(2, px(6)), 0xFFFFFFFF);
        t.setOnFocusChangeListener((v, has) -> {
            t.setForeground(has ? border : null);
            t.setTranslationZ(has ? px(12) : 0);
            t.animate().scaleX(has ? 1.04f : 1f).scaleY(has ? 1.04f : 1f).setDuration(120).start();
        });
        return t;
    }
}
