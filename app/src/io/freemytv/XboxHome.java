package io.freemytv;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.LinearGradient;
import android.graphics.Rect;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.provider.Settings;
import android.text.InputType;
import android.widget.EditText;
import android.widget.Toast;
import android.media.AudioManager;
import android.os.SystemClock;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.text.NumberFormat;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Optional home screen in the style of the Xbox 360 dashboard: inputs on the left, a big rotating pick in the middle,
 * settings on the right and the shelf's apps below; a second page with every app. The D-pad is handled here (onKey),
 * so every move has its sound and the pages turn exactly at their edges.
 */
final class XboxHome extends FrameLayout implements Recs.Listener, HomeData.Listener {
    private static final String PREF = "xboxHome";
    private static final long ROTATE_MS = 90_000L;
    private static final int GREEN = 0xFF107C10, NIGHT_GREEN = 0xFF107C10, DARK = 0xFF2B2F33, XBOX = 0xFF107C10;
    private static final int NIGHT_FROM = 18, NIGHT_TO = 6;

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

    private static final int COLUMNS = 4, VISIBLE_ROWS = 3;
    private static final float APP_W = 355.5f, APP_H = 232, APP_GAP = 6, APP_X = 240, APP_Y = 212;
    private static final float SHELF_W = 283.2f, SHELF_STEP = 289.2f;
    private static final int SHELF_VISIBLE = 5;
    private static final long WEATHER_MS = 120_000L, PRICES_MS = 20_000L;

    private final Activity activity;
    private final float k;
    private final Recs recs;
    private final HomeData data;
    private final LinearLayout left, right, shelf, grid;
    private final FrameLayout homePage, gamesPage, appsPage;
    private final Tile gameTile, achievementTile, profileTile;
    private final ImageView gameArt, picture, badge;
    private final TextView gameTitle, gamertag, gamerscore, counts, achievementText, achievementScore,
            gamesTab, dateText;
    private final LinearLayout scoreRow;
    private final XboxGamesPage avatar;
    private final View appsShadow;
    private final View fadeTop, fadeBottom;
    private final Tile hero;
    private final ImageView heroImage;
    private final TextView heroTitle, homeTab, appsTab, info;
    private final IconView infoIcon;
    private final RoundButton wifi;
    private final NetView netIcon;
    private final TextView netText;
    private View beforeWifi;
    private List<HomeApps.Item> inputList = new ArrayList<>();
    private boolean night;
    private XboxGame game, shownGame;
    private final List<View> leftTiles = new ArrayList<>(), rightTiles = new ArrayList<>(),
            shelfTiles = new ArrayList<>(), appTiles = new ArrayList<>();
    private List<Recs.Pick> picks = new ArrayList<>();
    private Recs.Pick shown;
    private File shownFile;
    private int index, page, topRow, shelfFirst, lastLeft = 1, lastRight = 1;
    private final View[] focusOn = new View[3];
    private boolean away = true, selecting;
    private String inputKeys, shelfKeys = "";
    private volatile String appKeys = "";
    private String shownInfo = "";
    private final long infoStart = SystemClock.uptimeMillis();

    private final Runnable rotate = new Runnable() {
        @Override public void run() {
            index++;
            showPick();
            postDelayed(this, ROTATE_MS);
        }
    };

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            data.refreshIfStale();
            showInfo();
            showNetwork();
            applyTheme(false);
            refreshGame(false);
            postDelayed(this, 10_000);
        }
    };

    XboxHome(Activity a) {
        super(a);
        activity = a;
        k = a.getResources().getDisplayMetrics().widthPixels / 1920f;
        // Six recommendations to take turns (set once; Home Settings can change it).
        if (!Prefs.store().getBoolean("xboxSixPicks", false)) {
            Prefs.store().edit().putBoolean("xboxSixPicks", true).apply();
            Prefs.setCards(Recs.MAX_CARDS);
        }
        recs = Recs.get(a);
        data = HomeData.get(a);
        XboxSounds.load(a);
        setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xFF6F767D, 0xFFD4D9DE}));
        setClipChildren(false);

        homePage = page();
        gamesPage = page();
        appsPage = page();
        gamesPage.setVisibility(INVISIBLE);
        appsPage.setVisibility(INVISIBLE);

        // The games page, after the 2011 dashboard; the right edge stays free for the avatar.
        add(gamesPage, new FloorShadow(a), 180, 870, 1320, 90);
        gameTile = new Tile(a, DARK);
        gameArt = new ImageView(a);
        gameTile.addView(gameArt, new FrameLayout.LayoutParams(-1, -1));
        gameTitle = text("", 34, 0xFFFFFFFF);
        gameTitle.setBackgroundColor(0xCC101214);
        gameTitle.setPadding(px(24), px(12), px(24), px(12));
        gameTile.addView(gameTitle, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        gameTile.setOnClickListener(v -> playGame(v));
        add(gamesPage, gameTile, 240, 200, 820, 461);

        achievementTile = new Tile(a, XBOX);
        badge = new ImageView(a);
        badge.setScaleType(ImageView.ScaleType.CENTER_CROP);
        add(achievementTile, badge, 20, 20, 301, 176);
        achievementText = text("", 28, 0xFFFFFFFF);
        achievementText.setMaxLines(4);
        add(achievementTile, achievementText, 345, 24, 330, 176);
        achievementScore = text("", 34, 0xFFFFFFFF);
        achievementScore.setGravity(Gravity.CENTER);
        achievementScore.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        add(achievementTile, achievementScore, 660, 20, 150, 176);
        add(gamesPage, achievementTile, 240, 667, 820, 222);

        profileTile = new Tile(a, XBOX);
        picture = new ImageView(a);
        picture.setScaleType(ImageView.ScaleType.CENTER_CROP);
        picture.setBackgroundColor(0x33FFFFFF);
        add(profileTile, picture, 32, 32, 200, 200);
        gamertag = text("", 46, 0xFFFFFFFF);
        gamertag.setSingleLine(true);
        add(profileTile, gamertag, 32, 260, 340, 70);
        scoreRow = new LinearLayout(a);
        scoreRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView g = text("G", 28, XBOX);
        g.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        g.setGravity(Gravity.CENTER);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(0xFFFFFFFF);
        g.setBackground(circle);
        scoreRow.addView(g, new LinearLayout.LayoutParams(px(46), px(46)));
        gamerscore = text("", 48, 0xFFFFFFFF);
        gamerscore.setPadding(px(14), 0, 0, 0);
        scoreRow.addView(gamerscore);
        add(profileTile, scoreRow, 32, 345, 340, 70);
        counts = text("", 32, 0xFFFFFFFF);
        counts.setLineSpacing(px(10), 1);
        add(profileTile, counts, 32, 450, 340, 200);
        add(gamesPage, profileTile, 1066, 200, 394, 689);
        add(gamesPage, new FloorShadow(a), 1440, 850, 400, 80);
        avatar = new XboxGamesPage(a);
        add(gamesPage, avatar, 1472, 390, 362, 500);

        add(homePage, new FloorShadow(a), 180, 995, 1560, 85);
        left = column();
        add(homePage, left, 240, 200, 300, 600);
        right = column();
        add(homePage, right, 1380, 200, 300, 600);

        hero = new Tile(a, DARK);
        heroImage = new ImageView(a);
        heroImage.setScaleType(ImageView.ScaleType.CENTER_CROP);
        hero.addView(heroImage, new FrameLayout.LayoutParams(-1, -1));
        heroTitle = text("", 34, 0xFFFFFFFF);
        heroTitle.setBackgroundColor(0xCC101214);
        heroTitle.setPadding(px(24), px(14), px(24), px(14));
        hero.addView(heroTitle, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        hero.setOnClickListener(v -> openPick());
        add(homePage, hero, 543, 200, 834, 600);

        FrameLayout shelfArea = new FrameLayout(a);
        shelfArea.setClipChildren(false);
        shelf = new LinearLayout(a);
        shelf.setClipChildren(false);
        shelfArea.addView(shelf, new FrameLayout.LayoutParams(px(SHELF_STEP), px(159)));
        add(homePage, shelfArea, 240, 850, 1440, 159);

        appsShadow = new FloorShadow(a);
        add(appsPage, appsShadow, 180, 985, 1560, 90);
        FrameLayout viewport = new FrameLayout(a);
        viewport.setClipChildren(false);
        appsPage.addView(viewport, new FrameLayout.LayoutParams(-1, -1));
        grid = column();
        add(viewport, grid, (int) APP_X, (int) APP_Y, (int) (COLUMNS * (APP_W + APP_GAP)) + 1, (int) (APP_H + APP_GAP));
        fadeTop = new View(a);
        add(appsPage, fadeTop, 200, 0, 1520, 208);
        fadeBottom = new View(a);
        add(appsPage, fadeBottom, 200, 920, 1520, 160);

        // Added after the pages: nothing is ever drawn over the tabs.
        homeTab = text("home", 64, 0xFFFFFFFF);
        gamesTab = text("jogos", 64, 0x73FFFFFF);
        appsTab = text("apps", 64, 0x73FFFFFF);
        LinearLayout tabRow = new LinearLayout(a);
        for (TextView tab : new TextView[]{homeTab, gamesTab, appsTab}) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
            p.setMarginEnd(px(60));
            tabRow.addView(tab, p);
        }
        add(this, tabRow, 240, 80, 700, 90);

        LinearLayout corner = new LinearLayout(a);
        corner.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        corner.setClipChildren(false);
        wifi = new RoundButton(a);
        netIcon = new NetView(a, 44 * k);
        wifi.addView(netIcon, new FrameLayout.LayoutParams(-1, -1));
        wifi.setOnClickListener(v -> {
            XboxSounds.play(activity, "select");
            openWifi();   // at once: the TV's settings are slow enough to open
        });
        corner.addView(wifi, new LinearLayout.LayoutParams(px(82), px(82)));
        netText = text("(não conectado)", 20, 0xFFFFFFFF);
        netText.setPadding(px(6), 0, px(6), 0);
        netText.setShadowLayer(px(6), 0, px(2), 0x80000000);
        netText.setVisibility(GONE);
        corner.addView(netText);
        View gap = new View(a);
        corner.addView(gap, new LinearLayout.LayoutParams(px(24), 1));
        infoIcon = new IconView(a, "sunny", 44 * k);
        corner.addView(infoIcon, new LinearLayout.LayoutParams(px(60), px(60)));
        dateText = text("", 22, 0xE6FFFFFF);
        dateText.setPadding(px(14), 0, px(18), 0);
        dateText.setShadowLayer(px(6), 0, px(2), 0x80000000);
        corner.addView(dateText);
        info = text("", 30, 0xFFFFFFFF);
        info.setSingleLine(true);
        info.setShadowLayer(px(6), 0, px(2), 0x80000000);
        corner.addView(info);
        add(this, corner, 880, 80, 960, 90);

        loadInputs();
        loadShelf();
        loadApps();
        showInfo();
        game = XboxGame.cached(a);
        showGames();
        showNetwork();
        applyTheme(true);
        post(() -> hero.requestFocus());
    }

    /** Called again on every resume: inputs and apps may have changed. */
    void refresh() {
        if (away) {
            XboxSounds.play(activity, "welcome");
            XboxGame.returned();
            index = anyTurn();
            removeCallbacks(rotate);
            removeCallbacks(tick);
            postDelayed(rotate, ROTATE_MS);
            post(tick);
        }
        away = false;
        selecting = false;
        loadInputs();
        loadShelf();
        loadApps();
        recs.refreshIfStale();
        onRecs();
        data.refreshIfStale();
        showInfo();
        showNetwork();
        applyTheme(false);
        game = XboxGame.cached(activity);
        showGames();
        if (page == 1) avatar.start();   // stopped while another screen was up
        showPick();
        refreshGame(false);
    }

    /** Another screen covers this one (an app, the TV off). */
    void left() {
        away = true;
        avatar.stop();
        removeCallbacks(rotate);
        removeCallbacks(tick);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        recs.addListener(this);
        data.addListener(this);
        recs.refreshIfStale();
        onRecs();
        removeCallbacks(rotate);
        removeCallbacks(tick);
        postDelayed(rotate, ROTATE_MS);
        post(tick);
    }

    @Override protected void onDetachedFromWindow() {
        recs.removeListener(this);
        data.removeListener(this);
        removeCallbacks(rotate);
        removeCallbacks(tick);
        super.onDetachedFromWindow();
    }

    @Override public void onRecs() {
        post(() -> {
            picks = recs.now();
            showPick();
        });
    }

    @Override public void onData() {
        post(this::showInfo);
    }

    // The corner: date, weather and city; now and then the dollar and Bitcoin.

    private void showInfo() {
        boolean prices = (SystemClock.uptimeMillis() - infoStart) % (WEATHER_MS + PRICES_MS) >= WEATHER_MS;
        if (prices && !Double.isNaN(data.prices[0])) {
            SpannableStringBuilder text = new SpannableStringBuilder();
            String currency = Place.currency().equals("BRL") && HomeData.dollarRow() ? "BRL"
                    : HomeData.dollarRow() ? Place.currency() : "USD";
            if (HomeData.dollarRow() && !Double.isNaN(data.prices[3])) {
                quote(text, "Dólar", data.prices[3], data.changes[3], currency);
                text.append("     ");
            }
            quote(text, "Bitcoin", data.prices[0], data.changes[0], currency);
            infoIcon.setVisibility(GONE);
            dateText.setVisibility(GONE);
            if (!text.toString().equals(shownInfo)) info.setText(text);
            shownInfo = text.toString();
            return;
        }
        String date = new SimpleDateFormat("dd/MM", new Locale("pt", "BR")).format(new Date());
        dateText.setVisibility(VISIBLE);
        dateText.setText(date);
        HomeData.Weather w = data.weather;
        if (w == null || Double.isNaN(w.temp)) {
            infoIcon.setVisibility(GONE);
            info.setText(Prefs.city());
            return;
        }
        infoIcon.setVisibility(VISIBLE);
        infoIcon.set(Symbols.weather(w.code, w.isDay));
        info.setText(" " + HomeData.degrees(w.temp) + "   " + Prefs.city());
    }

    private void quote(SpannableStringBuilder out, String name, double price, double change, String currency) {
        NumberFormat f = NumberFormat.getCurrencyInstance(new Locale("pt", "BR"));
        f.setCurrency(java.util.Currency.getInstance(currency));
        f.setMaximumFractionDigits(price >= 1000 ? 0 : 2);
        f.setMinimumFractionDigits(price >= 1000 ? 0 : 2);
        out.append(name).append(' ').append(f.format(price));
        if (Double.isNaN(change)) return;
        int from = out.length();
        out.append(change >= 0 ? " ▲" : " ▼");
        out.setSpan(new ForegroundColorSpan(change >= 0 ? 0xFF7CFC6B : 0xFFFF6B60), from, out.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    // The big tile.

    private void showPick() {
        if (game != null && (index % 2 == 1 || picks == null || picks.isEmpty())) {
            showGame();
            return;
        }
        shownGame = null;
        heroImage.setScaleType(ImageView.ScaleType.CENTER_CROP);
        if (picks == null || picks.isEmpty()) {
            shown = null;
            shownFile = null;
            heroImage.setTag(null);
            heroImage.setImageDrawable(null);
            heroTitle.setText("Sem recomendações ainda. Confira a chave do TMDB nos ajustes.");
            return;
        }
        Recs.Pick p = picks.get((index / 2) % picks.size());   // every other turn is the game's
        shown = p;
        String title = p.title == null ? "" : p.title;
        if (p.pkg != null) title = title + "  ·  " + Recs.serviceName(p);
        heroTitle.setText(title);
        // The photo itself, cropped to the tile: the classic home's backdrops are cut for its own cards.
        File file = p.photo != null ? p.photo : recs.readyImage(p);
        if (file == null) {
            shownFile = null;
            heroImage.setTag(null);
            heroImage.setImageDrawable(null);
            recs.backdrop(p);   // downloads it; onRecs() comes again when it's there
            return;
        }
        shownFile = file;
        load(heroImage, file, 600, () -> file.equals(shownFile));
    }

    // Continue playing.

    private void showGame() {
        XboxGame g = game;
        shown = null;
        shownGame = g;
        heroTitle.setText("Continuar jogando  ·  " + g.name);
        if (!g.cover.exists()) {
            shownFile = null;
            heroImage.setTag(null);
            heroImage.setImageDrawable(null);
            return;
        }
        shownFile = g.cover;
        load(heroImage, g.cover, 600, () -> g.cover.equals(shownFile));
    }

    private interface Still {
        boolean wanted();
    }

    /** Decodes off the main thread; wide art fills its box, square art is shown whole. */
    private void load(ImageView view, File file, int height, Still still) {
        if (!file.exists()) {
            view.setTag(null);
            view.setImageDrawable(null);
            return;
        }
        String version = file.getPath() + ":" + file.lastModified();
        if (version.equals(view.getTag())) return;   // already on screen
        view.setTag(version);
        int pixels = px(height);
        new Thread(() -> {
            Bitmap bitmap = XboxGame.bitmap(file, pixels);
            post(() -> {
                if (bitmap == null || !version.equals(view.getTag()) || !still.wanted()) {
                    if (version.equals(view.getTag())) view.setTag(null);
                    return;
                }
                view.setScaleType(bitmap.getWidth() > bitmap.getHeight() * 1.3f
                        ? ImageView.ScaleType.CENTER_CROP : ImageView.ScaleType.FIT_CENTER);
                view.setImageBitmap(bitmap);
            });
        }, "xbox-image").start();
    }

    private void showGames() {
        XboxGame g = game;
        boolean full = g != null && !g.gamertag.isEmpty();
        gameTitle.setText(g == null ? (XboxGame.connected(activity) ? "Carregando seu último jogo..." : "Conecte sua conta Xbox (OK)") : g.name
                + (g.progress.isEmpty() ? "" : "\n" + g.progress));
        gamertag.setText(full ? g.gamertag : "Sem perfil");
        scoreRow.setVisibility(full ? VISIBLE : INVISIBLE);
        gamerscore.setText(full ? g.score : "");
        counts.setText(g == null ? "" : g.games + " jogos\n" + g.achievements + " conquistas");
        boolean unlocked = g != null && !g.achName.isEmpty();
        achievementText.setText(unlocked ? "Última conquista\n" + g.achName + "\n" + g.achGame
                : "Última conquista\nainda sem dados");
        achievementScore.setText(unlocked && g.achScore > 0 ? "+" + g.achScore + "G" : "");
        if (g == null) {
            for (ImageView view : new ImageView[]{gameArt, picture, badge}) {
                view.setTag(null);
                view.setImageDrawable(null);
            }
            return;
        }
        load(gameArt, g.cover, 461, () -> true);
        load(picture, g.picture, 200, () -> true);
        load(badge, g.badge, 176, () -> true);
    }

    private void playGame(View from) {
        if (game == null) {
            select(this::account);
            return;
        }
        HomeApps.Item input = consoleInput();
        if (input != null) openInput(input);
    }

    private void refreshGame(boolean now) {
        XboxGame.refresh(activity, now, problem -> {
            if (problem == null) {
                game = XboxGame.cached(activity);
                showGames();
                shownFile = null;   // same file name, maybe another cover
                if (now) index = 1;   // show it right away
                showPick();
            }
            if (!now) return;
            if (problem == null) Toast.makeText(activity, "Xbox conectado", Toast.LENGTH_LONG).show();
            else dialog("Xbox").setMessage(problem).setPositiveButton("OK", null).show();
        });
    }

    /** The TV input the console is on: one named Xbox, else HDMI 1, else the first. */
    private HomeApps.Item consoleInput() {
        HomeApps.Item first = null, hdmi1 = null;
        for (HomeApps.Item it : inputList) {
            if (it.kind != HomeApps.INPUT) continue;
            String label = it.label.toLowerCase(Locale.ROOT).replace(" ", "");
            if (label.contains("xbox")) return it;
            if (hdmi1 == null && label.contains("hdmi1")) hdmi1 = it;
            if (first == null) first = it;
        }
        return hdmi1 != null ? hdmi1 : first;
    }

    // The Xbox account.

    private AlertDialog.Builder dialog(String title) {
        return new AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle(title);
    }

    private void account() {
        String[] ways = {"Entrar com a Microsoft (código no celular)", "Usar chave do OpenXBL", "Desconectar"};
        dialog(XboxGame.connected(activity) ? "Conta Xbox (conectada)" : "Conta Xbox")
                .setItems(ways, (d, which) -> {
                    if (which == 0) signIn();
                    else if (which == 1) askKey();
                    else {
                        XboxGame.connect(activity, "", "");
                        forgetGame();
                    }
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void forgetGame() {
        game = null;
        shownFile = null;
        showPick();
        showGames();
    }

    /** Shows the code to type on the phone, and waits while the dialog is open. */
    private void signIn() {
        AlertDialog waiting = dialog("Entrar com a Microsoft")
                .setMessage("Pedindo um código...")
                .setNegativeButton("Cancelar", null)
                .create();
        XboxLogin login = new XboxLogin(activity, new XboxLogin.Listener() {
            @Override public void code(String code, String address) {
                waiting.setMessage("No celular, abra:\n" + address + "\n\nE digite o código:\n" + code);
            }

            @Override public void done(String problem) {
                if (problem != null) {
                    waiting.setMessage("Não deu certo:\n" + problem);
                    return;
                }
                waiting.dismiss();
                forgetGame();
                refreshGame(true);
            }
        });
        waiting.setOnDismissListener(d -> login.cancel());
        waiting.show();
        login.start();
    }

    private void askKey() {
        EditText field = new EditText(activity);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        field.setSingleLine(true);
        field.setHint("Chave do OpenXBL (xbl.io)");
        dialog("Chave do OpenXBL")
                .setView(field)
                .setPositiveButton("Salvar", (d, w) -> {
                    String key = field.getText().toString().trim();
                    if (key.isEmpty()) return;
                    XboxGame.setKey(activity, key);
                    game = null;
                    refreshGame(true);
                })
                .setNegativeButton("Cancelar", null)
                .show();
        field.requestFocus();
    }

    // The network.

    private void showNetwork() {
        ConnectivityManager cm = (ConnectivityManager) activity.getSystemService(Context.CONNECTIVITY_SERVICE);
        Network network = cm == null ? null : cm.getActiveNetwork();
        NetworkCapabilities caps = network == null ? null : cm.getNetworkCapabilities(network);
        boolean online = caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        boolean cable = caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET);
        netIcon.set(online, cable);
        netText.setVisibility(online ? GONE : VISIBLE);
    }

    private void openWifi() {
        // The TV settings' own network screen first: going through the general action can take longer.
        Intent tv = new Intent().setClassName("com.android.tv.settings",
                "com.android.tv.settings.connectivity.NetworkActivity");
        for (Intent intent : new Intent[]{tv, new Intent(Settings.ACTION_WIFI_SETTINGS),
                new Intent(Settings.ACTION_SETTINGS)}) {
            try {
                activity.startActivity(intent);
                return;
            } catch (RuntimeException e) {
                AppLog.w("xbox wifi: " + e.getMessage());
            }
        }
    }

    // Night: black behind, darker greens, faint greenish shadows.

    private void applyTheme(boolean force) {
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        boolean now = hour >= NIGHT_FROM || hour < NIGHT_TO;
        if (!force && now == night) return;
        night = now;
        setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                night ? new int[]{0xFF000000, 0xFF070A07} : new int[]{0xFF6F767D, 0xFFD4D9DE}));
        tint(this);
        // The apps' edges: the background's own colour at that height, more or less see-through.
        fadeTop.setBackground(edge(new float[]{0, 150, 208}, new int[]{255, 255, 90}, 0));
        fadeBottom.setBackground(edge(new float[]{920, 932, 1040, 1080}, new int[]{0, 170, 255, 255}, 920));
    }

    private android.graphics.drawable.Drawable edge(float[] y, int[] alpha, float from) {
        int top = night ? 0xFF000000 : 0xFF6F767D, bottom = night ? 0xFF070A07 : 0xFFD4D9DE;
        int[] colors = new int[y.length];
        float[] stops = new float[y.length];
        float height = y[y.length - 1] - from;
        for (int i = 0; i < y.length; i++) {
            int mix = 0;
            for (int shift = 0; shift <= 16; shift += 8) {
                int t = (top >> shift) & 255, b = (bottom >> shift) & 255;
                mix |= Math.round(t + (b - t) * y[i] / 1080f) << shift;
            }
            colors[i] = mix | (alpha[i] << 24);
            stops[i] = (y[i] - from) / height;
        }
        android.graphics.drawable.PaintDrawable paint = new android.graphics.drawable.PaintDrawable();
        paint.setShape(new android.graphics.drawable.shapes.RectShape());
        paint.setShaderFactory(new android.graphics.drawable.ShapeDrawable.ShaderFactory() {
            @Override public Shader resize(int w, int h) {
                return new LinearGradient(0, 0, 0, h, colors, stops, Shader.TileMode.CLAMP);
            }
        });
        return paint;
    }

    private void tint(View v) {
        if (v instanceof Tile) ((Tile) v).tint(night);
        if (v instanceof FloorShadow) ((FloorShadow) v).tint(night);
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) v;
            for (int i = 0; i < group.getChildCount(); i++) tint(group.getChildAt(i));
        }
    }

    /** Where the big tile starts: any recommendation or the game, each as likely as another. */
    private int anyTurn() {
        int films = picks == null || picks.isEmpty() ? Math.max(1, recs.now().size()) : picks.size();
        int any = new java.util.Random().nextInt(films + (game == null ? 0 : 1));
        return any == films ? 1 : any * 2;   // odd turns are the game's, turn 2n is film n
    }

    private void openPick() {
        if (shownGame != null) {
            HomeApps.Item input = consoleInput();
            if (input != null) openInput(input);
            return;
        }
        if (shown == null || shown.pkg == null) return;
        open(HomeApps.app(shown.pkg, Recs.serviceName(shown), shown.link), hero);
    }

    private void open(HomeApps.Item item, View from) {
        select(() -> HomeApps.open(activity, item, from, 0, 0, from.getWidth(), from.getHeight()));
    }

    /** Inputs switch at once: no pause for the sound, no grow animation. The TV takes its own time. */
    private void openInput(HomeApps.Item input) {
        XboxSounds.play(activity, "select");
        HomeApps.open(activity, input, null);
    }

    /** The select sound, then the action a moment later so the sound is heard. */
    private void select(Runnable then) {
        if (selecting) return;
        selecting = true;
        XboxSounds.play(activity, "select");
        postDelayed(() -> {
            selecting = false;
            then.run();
        }, 200);
    }

    // The two columns: Live TV, HDMI 1, HDMI 2 | HDMI 3, home settings, TV settings.

    private void loadInputs() {
        List<HomeApps.Item> list = HomeApps.orderedInputs(activity);
        inputList = list;
        StringBuilder keys = new StringBuilder("|");
        for (HomeApps.Item it : list) keys.append(it.key).append(it.label).append('|');
        if (keys.toString().equals(inputKeys)) return;
        inputKeys = keys.toString();
        left.removeAllViews();
        right.removeAllViews();
        leftTiles.clear();
        rightTiles.clear();
        for (int i = 0; i < Math.min(4, list.size()); i++) {
            HomeApps.Item it = list.get(i);
            String symbol = it.symbol == null ? "tv" : it.symbol;   // the classic home's own
            if (i < 3) addTile(left, leftTiles, it.label, symbol, v -> openInput(it));
            else addTile(right, rightTiles, it.label, symbol, v -> openInput(it));
        }
        addTile(right, rightTiles, "Ajustes do início", "settings", v -> open(HomeApps.settings(), v));
        addTile(right, rightTiles, "Ajustes da TV", "tv_settings", v -> open(HomeApps.tvSettings(), v));
        tint(left);
        tint(right);
    }

    private void addTile(LinearLayout column, List<View> tiles, String label, String symbol, OnClickListener action) {
        Tile t = new Tile(activity, GREEN);
        FrameLayout.LayoutParams icon = new FrameLayout.LayoutParams(px(96), px(96), Gravity.CENTER_HORIZONTAL);
        icon.topMargin = px(24);
        t.addView(new IconView(activity, symbol, 80 * k), icon);
        TextView name = text(label, 32, 0xFFFFFFFF);
        name.setGravity(Gravity.BOTTOM | Gravity.START);
        name.setPadding(px(20), px(12), px(12), px(12));
        t.addView(name, new FrameLayout.LayoutParams(-1, -1));
        t.setOnClickListener(action);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, px(198));
        p.bottomMargin = px(3);
        column.addView(t, p);
        tiles.add(t);
    }

    // The shelf: the same apps as the classic home.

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
        shelfTiles.clear();
        shelfFirst = 0;
        shelf.getLayoutParams().width = px(SHELF_STEP) * Math.max(1, list.size());
        PackageManager pm = activity.getPackageManager();
        for (HomeApps.Item it : list) {
            Tile t = new Tile(activity, DARK);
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
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(px(SHELF_W), px(159));
            p.setMarginEnd(px(SHELF_STEP) - px(SHELF_W));
            shelf.addView(t, p);
            shelfTiles.add(t);
        }
        shelf.setTranslationX(shelfOffset());
        showShelf(0);
        tint(shelf);
    }

    private int shelfOffset() {
        int n = shelfTiles.size();
        return n >= SHELF_VISIBLE ? 0 : (px(1440) - n * px(SHELF_STEP) + px(SHELF_STEP - SHELF_W)) / 2;
    }

    /** Slides the shelf so tile `i` is among the visible ones; the others are faint. */
    private void showShelf(int i) {
        if (i < shelfFirst) shelfFirst = i;
        if (i >= shelfFirst + SHELF_VISIBLE) shelfFirst = i - SHELF_VISIBLE + 1;
        shelf.animate().translationX(shelfOffset() - shelfFirst * px(SHELF_STEP)).setDuration(200);
        for (int n = 0; n < shelfTiles.size(); n++) {
            shelfTiles.get(n).setAlpha(n >= shelfFirst && n < shelfFirst + SHELF_VISIBLE ? 1f : 0.2f);
        }
    }

    // The apps page: every app, then the way back to the classic home.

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
            StringBuilder signature = new StringBuilder("apps[");
            for (ResolveInfo r : list) signature.append(r.activityInfo.packageName).append(", ");
            if (signature.toString().equals(appKeys)) return;   // nothing installed or removed
            String keys = signature.toString();
            List<String> packages = new ArrayList<>(), labels = new ArrayList<>();
            List<Drawable> banners = new ArrayList<>(), icons = new ArrayList<>();
            for (ResolveInfo r : list) {
                packages.add(r.activityInfo.packageName);
                labels.add(String.valueOf(r.loadLabel(pm)));
                Drawable banner = r.activityInfo.loadBanner(pm);
                banners.add(banner == null ? null : sized(banner, px(APP_W), px(198)));
                icons.add(banner == null ? sized(r.loadIcon(pm), px(126), px(126)) : null);
            }
            post(() -> setApps(keys, packages, labels, banners, icons));
        }, "xbox-apps").start();
    }

    /** The picture fitted into w×h as a GPU bitmap: the banners' originals are often far larger than the tile. */
    private Drawable sized(Drawable d, int w, int h) {
        int dw = d.getIntrinsicWidth(), dh = d.getIntrinsicHeight();
        if (dw <= 0 || dh <= 0) return d;
        float scale = Math.min(w / (float) dw, h / (float) dh);
        int tw = Math.max(1, Math.round(dw * scale)), th = Math.max(1, Math.round(dh * scale));
        Bitmap soft = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888);
        d = d.mutate();
        d.setBounds(0, 0, tw, th);
        d.draw(new Canvas(soft));
        Bitmap gpu = soft.copy(Bitmap.Config.HARDWARE, false);
        return new android.graphics.drawable.BitmapDrawable(activity.getResources(), gpu != null ? gpu : soft);
    }

    private void setApps(String keys, List<String> packages, List<String> labels, List<Drawable> banners, List<Drawable> icons) {
        if (keys.equals(appKeys)) return;
        appKeys = keys;
        grid.removeAllViews();
        appTiles.clear();
        focusOn[2] = null;
        topRow = 0;
        grid.setTranslationY(0);
        GradientDrawable shade = new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{0xF0101214, 0xA0101214, 0x00101214});
        int count = packages.size() + 2;   // then "Conta Xbox" and, last, "Layout clássico"
        LinearLayout row = null;
        for (int i = 0; i < count; i++) {
            if (i % COLUMNS == 0) {
                row = new LinearLayout(activity);
                row.setClipChildren(false);
                grid.addView(row, new LinearLayout.LayoutParams(-1, px(APP_H + APP_GAP)));
            }
            Tile t;
            String label;
            if (i < packages.size()) {
                Drawable banner = banners.get(i);
                t = new Tile(activity, banner != null ? DARK : GREEN);
                label = labels.get(i);
                ImageView image = new ImageView(activity);
                image.setImageDrawable(banner != null ? banner : icons.get(i));
                image.setScaleType(ImageView.ScaleType.FIT_CENTER);
                if (banner == null) image.setPadding(px(36), px(36), px(36), px(36));
                t.addView(image, new FrameLayout.LayoutParams(-1, px(198)));
                HomeApps.Item item = HomeApps.app(packages.get(i), label);
                t.setOnClickListener(v -> open(item, v));
            } else if (i == packages.size()) {
                t = new Tile(activity, GREEN);
                label = "Conta Xbox";
                t.addView(new IconView(activity, "gamepad", 110 * k),
                        new FrameLayout.LayoutParams(-1, px(198)));
                t.setOnClickListener(v -> select(this::account));
            } else {
                t = new Tile(activity, GREEN);
                label = "Layout clássico";
                t.addView(new IconView(activity, "tv", 110 * k),
                        new FrameLayout.LayoutParams(-1, px(198)));
                t.setOnClickListener(v -> select(() -> {
                    toggle(activity);
                    activity.recreate();
                }));
            }
            // The name sits on its own soft dark fade: one view, not two.
            TextView name = text(label, 25, 0xFFFFFFFF);
            name.setBackground(shade.getConstantState().newDrawable());
            name.setGravity(Gravity.BOTTOM);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            name.setPadding(px(16), 0, px(16), px(8));
            t.addView(name, new FrameLayout.LayoutParams(-1, px(68), Gravity.BOTTOM));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(px(APP_W), px(APP_H));
            p.setMarginEnd(px(APP_GAP));
            t.setElevation(0);   // a shadow only under the focused one: a dozen shadows were most of the frame
            row.addView(t, p);
            appTiles.add(t);
        }
        int rows = (count + COLUMNS - 1) / COLUMNS;
        grid.getLayoutParams().height = rows * px(APP_H + APP_GAP);
        grid.requestLayout();
        showRows(0);
        appsShadow.setVisibility(rows > VISIBLE_ROWS ? INVISIBLE : VISIBLE);
        tint(grid);
        if (page == 2) post(() -> focus(at(appTiles, 0)));
    }

    /** Three whole rows at most; the focused one is always among them, and the grid never goes past its ends. */
    private void showRow(int row) {
        int rows = (appTiles.size() + COLUMNS - 1) / COLUMNS;
        int top = Math.max(row - VISIBLE_ROWS + 1, Math.min(topRow, row));
        top = Math.max(0, Math.min(top, rows - VISIBLE_ROWS));
        if (top == topRow) return;
        topRow = top;
        showRows(1);   // the row leaving stays drawn while it slides
        grid.animate().translationY(-topRow * px(APP_H + APP_GAP)).setDuration(220)
                .withEndAction(() -> showRows(0));
    }

    /** Rows far from the window aren't drawn at all. */
    private void showRows(int extra) {
        for (int i = 0; i < grid.getChildCount(); i++) {
            boolean near = i >= topRow - 1 - extra && i <= topRow + VISIBLE_ROWS + extra;
            grid.getChildAt(i).setVisibility(near ? VISIBLE : INVISIBLE);
        }
    }

    // Pages and the remote.

    void showAllApps() {
        showPage(2);
    }

    void showPage(int to) {
        if (to == page) return;
        FrameLayout[] pages = {homePage, gamesPage, appsPage};
        focusOn[page] = findFocus() == wifi ? beforeWifi : findFocus();
        FrameLayout in = pages[to], out = pages[page];
        boolean forward = to > page;
        page = to;
        if (to == 1) avatar.start();
        else avatar.stop();
        float width = getWidth();
        XboxSounds.play(activity, forward ? "pageright" : "pageleft");
        TextView[] tabs = {homeTab, gamesTab, appsTab};
        for (int i = 0; i < 3; i++) {
            tabs[i].setTextColor(i == to ? 0xFFFFFFFF : 0x73FFFFFF);
            if (pages[i] != in && pages[i] != out) pages[i].setVisibility(INVISIBLE);
        }
        out.animate().cancel();
        in.animate().cancel();
        in.setVisibility(VISIBLE);
        in.setTranslationX(forward ? width : -width);
        in.animate().translationX(0).withLayer().setDuration(260);
        out.animate().translationX(forward ? -width : width).withLayer().setDuration(260).withEndAction(() -> {
            if (pages[page] != out) out.setVisibility(INVISIBLE);
        });
        View back = focusOn[to];
        if (back == null || !back.isAttachedToWindow()) {
            back = to == 0 ? hero : to == 1 ? gameTile : at(appTiles, 0);
        }
        focus(back);
    }

    /** The D-pad and Back. True when the key was for this screen. */
    boolean onKey(KeyEvent event) {
        int code = event.getKeyCode();
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        if (code == KeyEvent.KEYCODE_BACK) {   // a home screen has nowhere to go back to
            if (down) showPage(0);
            return true;
        }
        if (code != KeyEvent.KEYCODE_DPAD_LEFT && code != KeyEvent.KEYCODE_DPAD_RIGHT
                && code != KeyEvent.KEYCODE_DPAD_UP && code != KeyEvent.KEYCODE_DPAD_DOWN) return false;
        if (down) {
            if (page == 0) moveHome(code, event.getRepeatCount() == 0);
            else if (page == 1) moveGames(code, event.getRepeatCount() == 0);
            else moveApps(code, event.getRepeatCount() == 0);
        }
        return true;
    }

    private void moveHome(int code, boolean first) {
        View f = findFocus(), to = null;
        boolean up = code == KeyEvent.KEYCODE_DPAD_UP, down = code == KeyEvent.KEYCODE_DPAD_DOWN;
        boolean toLeft = code == KeyEvent.KEYCODE_DPAD_LEFT, toRight = code == KeyEvent.KEYCODE_DPAD_RIGHT;
        if (f == wifi) {
            if (down) move(beforeWifi != null && beforeWifi.isAttachedToWindow() ? beforeWifi : hero, code);
            return;
        }
        if (up && (f == hero || (!leftTiles.isEmpty() && f == leftTiles.get(0))
                || (!rightTiles.isEmpty() && f == rightTiles.get(0)))) {
            beforeWifi = f;
            move(wifi, code);
            return;
        }
        int i;
        if ((i = leftTiles.indexOf(f)) >= 0) {
            lastLeft = i;
            if (up) to = at(leftTiles, i - 1);
            else if (down) to = i + 1 < leftTiles.size() ? leftTiles.get(i + 1) : at(shelfTiles, shelfFirst);
            else if (toRight) to = hero;
        } else if ((i = rightTiles.indexOf(f)) >= 0) {
            lastRight = i;
            if (up) to = at(rightTiles, i - 1);
            else if (down) to = i + 1 < rightTiles.size() ? rightTiles.get(i + 1)
                    : at(shelfTiles, Math.min(shelfTiles.size(), shelfFirst + SHELF_VISIBLE) - 1);
            else if (toLeft) to = hero;
            else if (first) showPage(1);
        } else if ((i = shelfTiles.indexOf(f)) >= 0) {
            if (toLeft) to = at(shelfTiles, i - 1);
            else if (toRight) {
                if (i + 1 < shelfTiles.size()) to = shelfTiles.get(i + 1);
                else if (first) showPage(1);
            } else if (up) {
                float x = 240 + shelfOffset() / k + (i - shelfFirst) * SHELF_STEP + SHELF_W / 2;
                to = x < 540 ? at(leftTiles, leftTiles.size() - 1)
                        : x > 1380 ? at(rightTiles, rightTiles.size() - 1) : hero;
            }
        } else if (f == hero) {
            if (toLeft) to = at(leftTiles, Math.min(lastLeft, leftTiles.size() - 1));
            else if (toRight) to = at(rightTiles, Math.min(lastRight, rightTiles.size() - 1));
            else if (down) to = at(shelfTiles, shelfFirst + Math.min(1, shelfTiles.size() - 1));
        } else {
            to = hero;
        }
        move(to, code);
    }

    private void moveGames(int code, boolean first) {
        View f = findFocus(), to = null;
        boolean up = code == KeyEvent.KEYCODE_DPAD_UP, down = code == KeyEvent.KEYCODE_DPAD_DOWN;
        boolean toLeft = code == KeyEvent.KEYCODE_DPAD_LEFT, toRight = code == KeyEvent.KEYCODE_DPAD_RIGHT;
        if (f == wifi) {
            if (down) move(beforeWifi == profileTile ? profileTile : gameTile, code);
            return;
        }
        if (up && (f == gameTile || f == profileTile)) {
            beforeWifi = f;
            to = wifi;
        } else if (f == gameTile || f == achievementTile) {
            if (toRight) to = profileTile;
            else if (down) to = achievementTile;
            else if (up) to = gameTile;
            else if (toLeft && first) showPage(0);
        } else if (f == profileTile) {
            if (toLeft) to = gameTile;
            else if (toRight && first) showPage(2);
        } else {
            to = gameTile;
        }
        move(to, code);
    }

    private void moveApps(int code, boolean first) {
        View f = findFocus();
        if (f == wifi) {
            if (code == KeyEvent.KEYCODE_DPAD_DOWN) {
                move(beforeWifi != null && appTiles.contains(beforeWifi) ? beforeWifi : at(appTiles, 0), code);
            }
            return;
        }
        int i = appTiles.indexOf(f), n = appTiles.size();
        if (code == KeyEvent.KEYCODE_DPAD_UP && i >= 0 && i < COLUMNS) {
            beforeWifi = f;
            move(wifi, code);
            return;
        }
        if (i < 0) {
            if (code == KeyEvent.KEYCODE_DPAD_LEFT && first) showPage(1);
            else focus(at(appTiles, 0));
            return;
        }
        View to = null;
        if (code == KeyEvent.KEYCODE_DPAD_LEFT) {
            if (i % COLUMNS > 0) to = appTiles.get(i - 1);
            else if (first) showPage(1);
        } else if (code == KeyEvent.KEYCODE_DPAD_RIGHT) {
            if (i % COLUMNS < COLUMNS - 1) to = at(appTiles, i + 1);
        } else if (code == KeyEvent.KEYCODE_DPAD_UP) {
            to = at(appTiles, i - COLUMNS);
        } else if (i + COLUMNS < n) {
            to = appTiles.get(i + COLUMNS);
        } else if (i / COLUMNS < (n - 1) / COLUMNS) {
            to = appTiles.get(n - 1);
        }
        move(to, code);
    }

    /** Focus with Android's own navigation sound, the same everywhere. Nothing at an edge. */
    private void move(View to, int code) {
        if (to == null) return;
        focus(to);
        int effect = code == KeyEvent.KEYCODE_DPAD_UP ? AudioManager.FX_FOCUS_NAVIGATION_UP
                : code == KeyEvent.KEYCODE_DPAD_DOWN ? AudioManager.FX_FOCUS_NAVIGATION_DOWN
                : code == KeyEvent.KEYCODE_DPAD_LEFT ? AudioManager.FX_FOCUS_NAVIGATION_LEFT
                : AudioManager.FX_FOCUS_NAVIGATION_RIGHT;
        AudioManager audio = (AudioManager) activity.getSystemService(Context.AUDIO_SERVICE);
        if (audio != null) audio.playSoundEffect(effect);
    }

    private void focus(View to) {
        if (to == null) return;
        to.requestFocus();
        int i = appTiles.indexOf(to);
        if (i >= 0) showRow(i / COLUMNS);
        int s = shelfTiles.indexOf(to);
        if (s >= 0) showShelf(s);
    }

    private static View at(List<View> list, int i) {
        return i >= 0 && i < list.size() ? list.get(i) : null;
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

    private FrameLayout page() {
        FrameLayout f = new FrameLayout(activity);
        f.setClipChildren(false);
        addView(f, new FrameLayout.LayoutParams(-1, -1));
        return f;
    }

    /**
     * A focusable tile. Focused, it grows, light falls on it from the top left and it casts a soft shadow around, as
     * on the Xbox 360 dashboard. No outline. Everything is painted inside its own bounds.
     */
    private static final class Tile extends FrameLayout {
        private final Paint sheen = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        private final float k;
        private final boolean green;

        Tile(Context c, int color) {
            super(c);
            green = color == GREEN;
            k = c.getResources().getDisplayMetrics().widthPixels / 1920f;
            setBackgroundColor(color);
            setFocusable(true);
            setClickable(true);
            setSoundEffectsEnabled(false);   // the Xbox sound instead of Android's click
            setDefaultFocusHighlightEnabled(false);
            setElevation(8 * k);
        }

        @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
            super.onSizeChanged(w, h, oldW, oldH);
            if (w > 0 && h > 0) sheen.setShader(new RadialGradient(0, 0, Math.max(w, h) * 0.95f,
                    new int[]{0x55FFFFFF, 0x1CFFFFFF, 0x00FFFFFF}, new float[]{0, 0.5f, 1}, Shader.TileMode.CLAMP));
        }

        void tint(boolean night) {
            if (green) setBackgroundColor(night ? NIGHT_GREEN : GREEN);
            if (Build.VERSION.SDK_INT >= 28) {
                int shadow = night ? 0x50103A10 : 0xFF000000;
                setOutlineAmbientShadowColor(shadow);
                setOutlineSpotShadowColor(shadow);
            }
        }

        @Override protected void onFocusChanged(boolean has, int direction, Rect previous) {
            super.onFocusChanged(has, direction, previous);
            // About the same growth in pixels for small and large tiles.
            float scale = has ? 1 + Math.min(0.10f, 34 * k / Math.max(1, Math.max(getWidth(), getHeight()))) : 1;
            setTranslationZ(has ? 26 * k : 0);
            // Its column or row is drawn above the neighbours too.
            if (getParent() instanceof LinearLayout) ((View) getParent()).setTranslationZ(has ? 40 * k : 0);
            animate().scaleX(scale).scaleY(scale).setDuration(130);
            invalidate();
        }

        @Override protected void dispatchDraw(Canvas c) {
            super.dispatchDraw(c);
            // drawRect, not drawColor: with unclipped parents drawColor washed the whole screen.
            if (isFocused()) c.drawRect(0, 0, getWidth(), getHeight(), sheen);
        }
    }

    /** A round, soft, light gray highlight for the small button in the corner. */
    private static final class RoundButton extends FrameLayout {
        private final Paint circle = new Paint(Paint.ANTI_ALIAS_FLAG);

        RoundButton(Context c) {
            super(c);
            setWillNotDraw(false);
            setFocusable(true);
            setClickable(true);
            setSoundEffectsEnabled(false);
            setDefaultFocusHighlightEnabled(false);
        }

        @Override protected void onFocusChanged(boolean has, int direction, Rect previous) {
            super.onFocusChanged(has, direction, previous);
            animate().scaleX(has ? 1.1f : 1f).scaleY(has ? 1.1f : 1f).setDuration(120);
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            if (!isFocused()) return;
            float x = getWidth() / 2f, y = getHeight() / 2f;
            circle.setColor(0x22C8CDD2);   // barely there
            c.drawCircle(x, y, x, circle);
        }
    }

    /** Wi-Fi (or the cable); crossed out in red without internet. */
    private static final class NetView extends View {
        private final Paint slash = new Paint(Paint.ANTI_ALIAS_FLAG), wave = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float size;
        private boolean online = true, cable;

        NetView(Context c, float size) {
            super(c);
            this.size = size;
            slash.setColor(0xFFFF5A50);
            slash.setStrokeWidth(size / 9);
            slash.setStrokeCap(Paint.Cap.ROUND);
            wave.setStrokeWidth(size / 10);
            wave.setStrokeCap(Paint.Cap.ROUND);
        }

        void set(boolean isOnline, boolean isCable) {
            if (isOnline == online && isCable == cable) return;
            online = isOnline;
            cable = isCable;
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            float x = getWidth() / 2f, y = getHeight() / 2f, half = size * 0.45f;
            int white = online ? 0xFFFFFFFF : 0x99FFFFFF;
            if (online && cable) {
                Symbols.draw(getContext(), c, "ethernet", x, y, size, white);
                return;
            }
            // Drawn as arcs: sharp at any size.
            float base = y + size * 0.30f;
            wave.setColor(white);
            wave.setStyle(Paint.Style.STROKE);
            for (int i = 1; i <= 3; i++) {
                float r = size * 0.23f * i;
                c.drawArc(x - r, base - r, x + r, base + r, 225, 90, false, wave);
            }
            wave.setStyle(Paint.Style.FILL);
            c.drawCircle(x, base, size * 0.075f, wave);
            if (!online) c.drawLine(x - half, y - half, x + half, y + half, slash);
        }
    }

    /** One of the classic home's symbols, white, centered. */
    private static final class IconView extends View {
        private String name;
        private final float size;

        IconView(Context c, String name, float size) {
            super(c);
            this.name = name;
            this.size = size;
        }

        void set(String other) {
            if (other.equals(name)) return;
            name = other;
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            Symbols.draw(getContext(), c, name, getWidth() / 2f, getHeight() / 2f, size, 0xFFFFFFFF);
        }
    }

    /** The soft shadow on the "floor" under the whole dashboard. */
    private static final class FloorShadow extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);

        private boolean night;

        FloorShadow(Context c) {
            super(c);
        }

        void tint(boolean on) {
            night = on;
            shade(getWidth());
            invalidate();
        }

        private void shade(int w) {
            if (w <= 0) return;
            int[] colors = night ? new int[]{0x24103F10, 0x12103F10, 0x00103F10} : new int[]{0x66000000, 0x33000000, 0};
            paint.setShader(new RadialGradient(0, 0, w / 2f, colors, new float[]{0, 0.55f, 1}, Shader.TileMode.CLAMP));
        }

        @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
            shade(w);
        }

        @Override protected void onDraw(Canvas c) {
            float radius = getWidth() / 2f;
            if (radius <= 0) return;
            c.translate(radius, getHeight() / 2f);
            c.scale(1, getHeight() / (float) getWidth());
            c.drawCircle(0, 0, radius, paint);
        }
    }
}
