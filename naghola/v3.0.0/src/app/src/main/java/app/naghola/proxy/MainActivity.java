package app.naghola.proxy;

import android.Manifest;
import android.app.Activity;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.pm.PackageManager;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.ToggleButton;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.function.Consumer;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class MainActivity extends Activity {
    private static final int[] TYPE_TINTS = {
            0xff7cf3ab, 0xff70d6ff, 0xffd4a9ff, 0xffffcc70, 0xfff698ac, 0xffa2ebeb, 0xffb0baf9
    };

    private static final Theme GREEN = new Theme(0xff08110e, 0xff101d17, 0xff17291f,
            0xff294637, 0xff83f6ae, 0xffedf9f1, 0xffabbfb3, 0xff0b2116);
    private static final Theme RED = new Theme(0xff160c10, 0xff231218, 0xff301920,
            0xff63343e, 0xffff99a8, 0xfffff0f3, 0xffd7b1bb, 0xff2d0b13);

    private static final class Theme {
        final int base, panel, raised, border, accent, text, muted, ink;

        Theme(int base, int panel, int raised, int border, int accent, int text, int muted, int ink) {
            this.base = base;
            this.panel = panel;
            this.raised = raised;
            this.border = border;
            this.accent = accent;
            this.text = text;
            this.muted = muted;
            this.ink = ink;
        }
    }

    private final List<ProxySources.Feed> feeds = new ArrayList<>();
    private final Set<String> selectedSources = new HashSet<>();
    private final Set<String> selectedTypes = new HashSet<>();
    private final ResultsAdapter adapter = new ResultsAdapter();
    private Theme theme = GREEN;
    private SeasonStore store;
    private ScanEngine engine;
    private ScanEngine.State scan;
    private final Consumer<ScanEngine.State> scanObserver = this::onScan;
    private boolean initialSubscription;
    private boolean sortProvider;
    private int screen = 1;
    private boolean showMonitor;
    private NetworkRoute lastIpRoute;
    private IpStatus.Snapshot ipSnapshot;
    private boolean watchingNetwork;
    private final Runnable refreshRoute = () -> syncIp(false);
    private final ConnectivityManager.NetworkCallback networkWatcher = new ConnectivityManager.NetworkCallback() {
        @Override public void onAvailable(Network network) { networkChanged(); }
        @Override public void onLost(Network network) { networkChanged(); }
        @Override public void onCapabilitiesChanged(Network network, android.net.NetworkCapabilities caps) { networkChanged(); }
    };
    private SharedPreferences settings;
    private ConnectivityManager networkManager;
    private Relay savedRelay;
    private boolean relayOn;
    private boolean settingToggle;
    private Season season;
    private boolean old = true;
    private boolean loading = true;
    private boolean vpnSettingsOpened;
    private boolean visible;
    private boolean configTab;
    private String filter = "";
    private String message = "";
    private NetworkScope fileTransfer;

    private LinearLayout root, resultsScreen, sourceScreen, settingsScreen, updatePanel, monitorPanel, feedList, legend;
    private SwipePager content;
    private FrameLayout resultArea;
    private final TextView[] pages = new TextView[3];
    private TextView ipView, providerSort, filterReport, monitorInfo, normalMode, extraMode;
    private Spinner monitorRoutes;
    private MatrixGlyphs banner;
    private TextView brand, update, seasonState, seasonDate, status, metrics;
    private TextView proxyTab, configsTab, empty, saveAll, action, start, connectionSummary, selectionSummary;
    private ToggleButton relaySwitch;
    private ListView list;
    private ProgressBar progress;
    private AlertDialog vpnDialog;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        settings = getSharedPreferences("naghola", MODE_PRIVATE);
        engine = ScanEngine.get(this);
        store = engine.store;
        ipSnapshot = IpStatus.saved(this);
        sortProvider = settings.getBoolean("sortProvider", false);
        networkManager = getSystemService(ConnectivityManager.class);
        loadSettings();
        makeScreen();
        show();
        NetworkScope.threads("naghola-history").newThread(() -> {
            Season saved = null;
            try {
                saved = store.latest();
            } catch (Exception error) {
                android.util.Log.w("Naghola", "Could not read history", error);
            }
            Season loaded = saved;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (season == null) season = loaded;
                loading = false;
                show();
                refreshRows();
            });
        }).start();
    }

    private void loadSettings() {
        try {
            feeds.addAll(ProxySources.readCatalog(new InputStreamReader(
                    getAssets().open("sources.tsv"), StandardCharsets.UTF_8)));
        } catch (Exception failure) {
            message = "فهرست پیش‌فرض منابع باز نشد.";
        }
        try {
            JSONArray custom = new JSONArray(settings.getString("customFeeds", "[]"));
            for (int i = 0; i < custom.length(); i++) {
                JSONObject item = custom.getJSONObject(i);
                String url = item.getString("url");
                if (ProxySources.secureFeed(java.net.URI.create(url))) {
                    feeds.add(new ProxySources.Feed(true, item.getString("format"), item.getString("name"), url));
                }
            }
        } catch (Exception failure) {
            android.util.Log.w("Naghola", "Invalid custom source", failure);
        }
        Set<String> rememberedTypes = settings.getStringSet("selectedTypes", null);
        selectedTypes.addAll(rememberedTypes == null ? Arrays.asList(SeasonEntry.TYPES) : rememberedTypes);
        Set<String> remembered = settings.getStringSet("selectedSources", null);
        if (remembered != null) selectedSources.addAll(remembered);
        else for (ProxySources.Feed feed : feeds) if (!feed.fallback) selectedSources.add(sourceKey(feed));
        try {
            String host = settings.getString("relayHost", "");
            if (!host.isEmpty()) {
                savedRelay = new Relay(settings.getBoolean("relaySocks", true), host,
                        settings.getInt("relayPort", 1080), settings.getString("relayUser", ""),
                        settings.getString("relayPassword", ""));
            }
        } catch (IllegalArgumentException failure) {
            message = "نشانی پروکسی ذخیره‌شده معتبر نیست.";
        }
        relayOn = savedRelay != null && settings.getBoolean("relayEnabled", false);
        theme = relayOn ? RED : GREEN;
    }

    @Override protected void onStart() {
        super.onStart();
        visible = true;
        RecentExpiry.cancel(this);
        initialSubscription = true;
        engine.listen(scanObserver);
        initialSubscription = false;
        if (networkManager != null) {
            try {
                networkManager.registerDefaultNetworkCallback(networkWatcher);
                watchingNetwork = true;
            } catch (RuntimeException ignored) { watchingNetwork = false; }
        }
        syncIp(true);
    }

    @Override protected void onResume() {
        super.onResume();
        if (vpnSettingsOpened) {
            vpnSettingsOpened = false;
            root.postDelayed(() -> {
                if (!visible || isFinishing() || busy() || season == null || season.complete) return;
                if (!vpnOn()) engine.test(season, relayOn ? savedRelay : null);
            }, 650);
        }
    }

    @Override protected void onStop() {
        visible = false;
        engine.remove(scanObserver);
        if (watchingNetwork) {
            networkManager.unregisterNetworkCallback(networkWatcher);
            watchingNetwork = false;
        }
        root.removeCallbacks(refreshRoute);
        if (!isChangingConfigurations()) RecentExpiry.schedule(this, getTaskId());
        super.onStop();
    }

    @Override protected void onDestroy() {
        if (fileTransfer != null) {
            fileTransfer.close();
            fileTransfer = null;
        }
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if (screen != 1) { setScreen(1); return; }
        if (Build.VERSION.SDK_INT < 31) moveTaskToBack(true);
        else super.onBackPressed();
    }

    private void onScan(ScanEngine.State current) {
        scan = current;
        boolean changed = current.season != null && current.season != season;
        if (changed) {
            season = current.season;
            old = initialSubscription && !current.busy;
        }
        if (!current.message.isEmpty()) message = current.message;
        if (changed || !current.busy) refreshRows();
        else show();
        if (current.waitingForVpn && visible && screen == 1 && !vpnSettingsOpened) root.post(this::prepareTestsDialog);
    }

    private boolean busy() { return scan != null && scan.busy; }

    private boolean vpnOn() { return NetworkRoute.read(this, false).vpn; }

    private void networkChanged() {
        runOnUiThread(() -> {
            if (!visible || root == null) return;
            root.removeCallbacks(refreshRoute);
            root.postDelayed(refreshRoute, 800);
        });
    }

    private void syncIp(boolean manual) {
        if (!visible) return;
        NetworkRoute route = NetworkRoute.read(this, false);
        if (!manual && lastIpRoute != null && lastIpRoute.unchanged(route, false)) return;
        lastIpRoute = route;
        IpStatus.refresh(this, value -> {
            if (!visible || isDestroyed()) return;
            ipSnapshot = value;
            showIp();
            updateMonitorInfo();
        });
    }

    private void showIp() {
        if (ipView == null) return;
        ipView.setText(ipSnapshot.line());
        ipView.setTextColor(theme.muted);
    }

    private void makeScreen() {
        root = column();
        root.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        root.setPadding(dp(15), dp(9), dp(15), dp(8));
        setContentView(root);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((view, value) -> {
                Insets bars = value.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                view.setPadding(bars.left + dp(15), bars.top + dp(9), bars.right + dp(15), bars.bottom + dp(8));
                return value;
            });
            root.requestApplyInsets();
        }
        LinearLayout bar = row(Gravity.CENTER_VERTICAL);
        relaySwitch = new ToggleButton(this);
        relaySwitch.setTextOn("PX ON");
        relaySwitch.setTextOff("PX OFF");
        relaySwitch.setMinWidth(0);
        relaySwitch.setMinHeight(0);
        relaySwitch.setPadding(0, 0, 0, 0);
        relaySwitch.setTextSize(11);
        relaySwitch.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        relaySwitch.setContentDescription("پروکسی داخلی برنامه");
        relaySwitch.setChecked(relayOn);
        relaySwitch.setOnCheckedChangeListener((button, enabled) -> toggleRelay(enabled));
        relaySwitch.setOnLongClickListener(view -> { editRelay(); return true; });
        bar.addView(relaySwitch, new LinearLayout.LayoutParams(dp(57), dp(43)));
        brand = mono("Naghola proxy", 17);
        brand.setGravity(Gravity.CENTER);
        brand.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        brand.setMaxLines(1);
        brand.setAutoSizeTextTypeUniformWithConfiguration(10, 17, 1, TypedValue.COMPLEX_UNIT_SP);
        bar.addView(brand, new LinearLayout.LayoutParams(0, dp(43), 1));
        update = button("به‌روزرسانی", () -> { showMonitor = false; setScreen(2); });
        bar.addView(update, new LinearLayout.LayoutParams(dp(90), dp(43)));
        root.addView(bar, new LinearLayout.LayoutParams(-1, dp(46)));

        banner = new MatrixGlyphs();
        banner.setClipToOutline(true);
        LinearLayout info = column();
        info.setPadding(dp(13), dp(10), dp(13), dp(12));
        banner.addView(info, new FrameLayout.LayoutParams(-1, -2));
        LinearLayout strip = row(Gravity.CENTER_VERTICAL);
        seasonState = mono("", 13);
        seasonState.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        strip.addView(seasonState, new LinearLayout.LayoutParams(0, -2, 1));
        seasonDate = mono("", 11);
        strip.addView(seasonDate, new LinearLayout.LayoutParams(-2, -2));
        info.addView(strip);
        status = fa("", 15);
        status.setMaxLines(2);
        add(info, status, 5);
        metrics = mono("", 11);
        add(info, metrics, 4);
        ipView = mono(ipSnapshot.line(), 11);
        ipView.setMaxLines(2);
        ipView.setOnClickListener(view -> syncIp(true));
        ipView.setContentDescription("IP عمومی. برای تازه‌سازی لمس کنید.");
        add(info, ipView, 4);
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(1000);
        progress.setContentDescription("پیشرفت به‌روزرسانی");
        LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(-1, dp(4));
        progressParams.topMargin = dp(7);
        info.addView(progress, progressParams);
        add(root, banner, 8);

        LinearLayout navigation = row(Gravity.CENTER_VERTICAL);
        String[] labels = {"تنظیمات", "نتایج", "پایش"};
        for (int i = 0; i < labels.length; i++) {
            int page = i;
            pages[i] = button(labels[i], () -> setScreen(page));
            weighted(navigation, pages[i], 34, i == 0 ? 0 : 6);
        }
        add(root, navigation, 7);
        content = new SwipePager(this, step -> setScreen(Math.max(0, Math.min(2, screen + step))));
        LinearLayout.LayoutParams contentParams = new LinearLayout.LayoutParams(-1, 0, 1);
        contentParams.topMargin = dp(9);
        root.addView(content, contentParams);
        makeResults();
        makeSources();
        makeSettings();
    }

    private void makeResults() {
        resultsScreen = column();
        content.addView(resultsScreen, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout tabs = row(Gravity.CENTER_VERTICAL);
        proxyTab = button("پروکسی‌ها", () -> setTab(false));
        configsTab = button("کانفیگ‌ها", () -> setTab(true));
        weighted(tabs, proxyTab, 38, 0);
        weighted(tabs, configsTab, 38, 6);
        resultsScreen.addView(tabs, new LinearLayout.LayoutParams(-1, dp(38)));

        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        legend = row(Gravity.CENTER_VERTICAL);
        scroll.addView(legend, new HorizontalScrollView.LayoutParams(-2, -1));
        resultsScreen.addView(scroll, new LinearLayout.LayoutParams(-1, dp(39)));
        content.horizontalStrip(scroll);
        providerSort = button("", this::toggleSort);
        resultsScreen.addView(providerSort, new LinearLayout.LayoutParams(-1, dp(34)));

        resultArea = new FrameLayout(this);
        list = new ListView(this);
        list.setDivider(null);
        list.setSelector(android.R.color.transparent);
        list.setAdapter(adapter);
        list.setOnItemClickListener((container, row, position, id) -> itemAction(adapter.getItem(position)));
        list.setOnItemLongClickListener((container, row, position, id) -> {
            showDetails(adapter.getItem(position));
            return true;
        });
        resultArea.addView(list, new FrameLayout.LayoutParams(-1, -1));
        empty = fa("", 14);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(dp(10), dp(10), dp(10), dp(10));
        resultArea.addView(empty, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        resultsScreen.addView(resultArea, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout footer = row(Gravity.CENTER_VERTICAL);
        saveAll = button("ذخیرهٔ همه", this::bulkExport);
        action = button("", this::statusAction);
        weighted(footer, saveAll, 43, 0);
        weighted(footer, action, 43, 7);
        add(resultsScreen, footer, 7);
        refreshLegend();
    }

    private void makeSources() {
        sourceScreen = column();
        content.addView(sourceScreen, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout mode = row(Gravity.CENTER_VERTICAL);
        normalMode = button("به‌روزرسانی عادی", () -> { showMonitor = false; show(); });
        extraMode = button("پایش مضاعف", () -> { showMonitor = true; show(); });
        weighted(mode, normalMode, 40, 0);
        weighted(mode, extraMode, 40, 6);
        sourceScreen.addView(mode);
        updatePanel = column();
        sourceScreen.addView(updatePanel, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout tools = row(Gravity.CENTER_VERTICAL);
        weighted(tools, button("انتخاب نوع", this::chooseTypes), 38, 0);
        weighted(tools, button("انتخاب همهٔ منابع", () -> chooseAll(true)), 38, 6);
        weighted(tools, button("پاک کردن انتخاب", () -> chooseAll(false)), 38, 6);
        add(updatePanel, tools, 8);
        selectionSummary = fa("", 12);
        add(updatePanel, selectionSummary, 6);
        ScrollView choicesScroll = new ScrollView(this);
        feedList = column();
        choicesScroll.addView(feedList, new ScrollView.LayoutParams(-1, -2));
        updatePanel.addView(choicesScroll, new LinearLayout.LayoutParams(-1, 0, 1));
        start = button("شروع به‌روزرسانی", this::startCollection);
        updatePanel.addView(start, new LinearLayout.LayoutParams(-1, dp(46)));
        rebuildFeedChecks();
        makeMonitor();
    }

    private void makeMonitor() {
        monitorPanel = column();
        sourceScreen.addView(monitorPanel, new LinearLayout.LayoutParams(-1, 0, 1));
        ScrollView scroll = new ScrollView(this);
        LinearLayout fields = column();
        scroll.addView(fields);
        monitorPanel.addView(scroll, new LinearLayout.LayoutParams(-1, -1));
        TextView explanation = fa("یک بار همهٔ منابع را با VPN دریافت کنید. سپس هر مسیر را در تنظیمات گوشی برقرار کنید و آزمون همان مرحله را بزنید.", 13);
        add(fields, explanation, 9);
        add(fields, button("دریافت همهٔ منابع با VPN", this::collectForMonitor), 8);
        monitorInfo = fa("", 12);
        monitorInfo.setPadding(dp(7), dp(6), dp(7), dp(6));
        add(fields, monitorInfo, 8);
        String[] labels = new String[MonitorPlan.ROUTES.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = MonitorPlan.ROUTES.get(i).label();
        monitorRoutes = spinner(labels);
        add(fields, monitorRoutes, 4);
        monitorRoutes.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) { updateMonitorInfo(); }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });
        LinearLayout actions = row(Gravity.CENTER_VERTICAL);
        weighted(actions, button("شروع یا ادامهٔ مرحله", this::runMonitor), 44, 0);
        weighted(actions, button("نمایش نتیجهٔ مسیر", this::openMonitorReport), 44, 6);
        add(fields, actions, 8);
        LinearLayout controls = row(Gravity.CENTER_VERTICAL);
        weighted(controls, button("تنظیم VPN", () -> openSettings(Settings.ACTION_VPN_SETTINGS)), 40, 0);
        weighted(controls, button("تنظیم اینترنت و سیم‌کارت", () -> openSettings(Settings.ACTION_WIRELESS_SETTINGS)), 40, 6);
        add(fields, controls, 7);
        add(fields, button("این مرحله در دسترس نیست", this::skipMonitor), 7);
    }

    private void makeSettings() {
        settingsScreen = column();
        content.addView(settingsScreen, new FrameLayout.LayoutParams(-1, -1));
        ScrollView scroll = new ScrollView(this);
        settingsScreen.addView(scroll, new LinearLayout.LayoutParams(-1, -1));
        LinearLayout fields = column();
        scroll.addView(fields);
        connectionSummary = fa("", 12);
        add(fields, connectionSummary, 5);
        add(fields, button("تنظیم پروکسی داخلی", this::editRelay), 9);
        add(fields, button("افزودن منبع", this::customSource), 6);
        add(fields, button("گزارش نوع‌ها و منابع پیدا نشده", this::showDiscovery), 6);
        filterReport = button("فهرست سرورهای فیلترشده", this::showBlocked);
        add(fields, filterReport, 6);
        add(fields, button("افزودن ویجت IP", this::pinWidget), 6);
        TextView help = fa("کلید سمت چپ مسیر پروکسی داخلی را کنترل می‌کند. برای تازه‌سازی IP، روی نوار IP یا خود ویجت بزنید.", 12);
        add(fields, help, 10);
    }

    private Relay relay() { return relayOn ? savedRelay : null; }

    private MonitorPlan.Route selectedRoute() {
        return MonitorPlan.ROUTES.get(Math.max(0, monitorRoutes.getSelectedItemPosition()));
    }

    private void updateMonitorInfo() {
        if (monitorInfo == null || monitorRoutes == null || screen != 2 || !showMonitor) return;
        MonitorPlan.Route route = selectedRoute();
        NetworkRoute current = NetworkRoute.read(this, route.mobile());
        String id = engine.monitor.id();
        int count = 0;
        for (MonitorPlan.Route item : MonitorPlan.ROUTES) if ("done".equals(engine.monitor.status(item))) count++;
        String status = engine.monitor.status(route);
        String detail = "done".equals(status) ? "نتیجه ذخیره شد"
                : "skipped".equals(status) ? "در دسترس نیست"
                : status.isEmpty() ? "آمادهٔ اجرا" : "نیمه‌تمام یا در حال اجرا";
        monitorInfo.setText((id.isEmpty() ? "فهرست مبنا هنوز دریافت نشده." : "مبنا " + id.substring(0, 19))
                + "\n" + count + " از " + MonitorPlan.ROUTES.size() + " مسیر کامل  ·  " + detail
                + "\nمسیر فعلی  " + current.label());
        monitorInfo.setTextColor(theme.muted);
    }

    private void collectForMonitor() {
        if (busy()) return;
        if (!vpnOn()) { toast("برای دریافت همهٔ منابع، ابتدا VPN را روشن کنید."); return; }
        Runnable start = () -> {
            ensureNotifications();
            engine.collect(new ArrayList<>(feeds), new HashSet<>(Arrays.asList(SeasonEntry.TYPES)), relay(), true);
        };
        if (engine.monitor.id().isEmpty()) start.run();
        else new AlertDialog.Builder(this).setTitle("شروع یک پایش تازه")
                .setMessage("مبنای جدید جایگزین می‌شود. گزارش‌های پوشهٔ دانلود قابل دسترس می‌مانند.")
                .setPositiveButton("دریافت فهرست تازه", (d, w) -> start.run()).setNegativeButton("بازگشت", null).show();
    }

    private void runMonitor() {
        if (busy()) return;
        if (engine.monitor.id().isEmpty()) { toast("ابتدا فهرست مبنا را با VPN دریافت کنید."); return; }
        MonitorPlan.Route route = selectedRoute();
        if (route.mobile() && (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED)) {
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION,
                    Manifest.permission.READ_PHONE_STATE}, 90);
            toast("برای تشخیص نسل شبکه و تفاوت سلول‌ها، مجوزهای مرحلهٔ نت خط را بدهید.");
            return;
        }
        NetworkRoute actual = NetworkRoute.read(this, route.mobile());
        String mismatch = route.mismatch(actual);
        if (!mismatch.isEmpty()) {
            if (route.mobile() && actual.radio == route.radio && actual.cell.isEmpty()) {
                NetworkRoute.refreshCells(this, () -> {
                    if (visible) updateMonitorInfo();
                });
            }
            toast(mismatch);
            updateMonitorInfo();
            return;
        }
        ensureNotifications();
        engine.testMonitor(route, actual, relay());
    }

    private void skipMonitor() {
        if (busy() || engine.monitor.id().isEmpty()) return;
        MonitorPlan.Route route = selectedRoute();
        if ("done".equals(engine.monitor.status(route))) { toast("این مرحله گزارش کامل دارد."); return; }
        engine.monitor.mark(route, "skipped", "");
        updateMonitorInfo();
    }

    private void openMonitorReport() {
        String id = engine.monitor.id();
        if (id.isEmpty()) return;
        MonitorPlan.Route route = selectedRoute();
        NetworkScope.threads("naghola-monitor-view").newThread(() -> {
            Season result = null;
            try { result = store.readMonitor(id, route.checkpoint()); }
            catch (Exception ignored) { }
            Season loaded = result;
            runOnUiThread(() -> {
                if (!visible || isDestroyed()) return;
                if (loaded == null) { toast("برای این مسیر هنوز نتیجه‌ای ذخیره نشده است."); return; }
                showMessage(route.label(), monitorReport(loaded, route), "کپی گزارش", () ->
                        copy(monitorReport(loaded, route)));
            });
        }).start();
    }

    private String monitorReport(Season data, MonitorPlan.Route route) {
        StringBuilder result = new StringBuilder(route.label()).append("\n")
                .append(Season.PATH).append(data.id).append("/monitor-").append(route.key()).append(".tsv\n");
        int reachable = 0;
        for (SeasonEntry row : data.rows) if (row.reachable()) reachable++;
        result.append(reachable).append(" پاسخ از ").append(data.rows.size()).append(" ردیف");
        int examples = 0;
        for (SeasonEntry row : data.rows) {
            if (!row.reachable()) continue;
            if (examples++ == 20) break;
            result.append("\n").append(row.label).append("  ·  ").append(row.best()).append(" ms");
        }
        return result.toString();
    }

    private void showDiscovery() {
        String report = settings.getString("discovery", "بعد از به‌روزرسانی، نوع‌ها و منابع بی‌نتیجه اینجا فهرست می‌شوند.");
        showMessage("موارد پیدا نشده", report, "کپی فهرست", () -> copy(report));
    }

    private void showBlocked() {
        List<String> rows = engine.filter.list();
        if (rows.isEmpty()) { toast("فهرست فیلترشده‌ها خالی است."); return; }
        new AlertDialog.Builder(this).setTitle("فیلترشده‌ها  ·  لمس برای بازگردانی")
                .setItems(rows.toArray(new String[0]), (dialog, i) ->
                        new AlertDialog.Builder(this).setTitle("بازگردانی برای آزمون بعدی")
                                .setMessage(rows.get(i)).setPositiveButton("بازگردانی", (d, w) -> {
                                    engine.filter.restore(rows.get(i));
                                    refreshRows();
                                }).setNegativeButton("بازگشت", null).show())
                .setNegativeButton("بستن", null).show();
    }

    private void pinWidget() {
        AppWidgetManager manager = AppWidgetManager.getInstance(this);
        if (manager != null && manager.isRequestPinAppWidgetSupported()
                && manager.requestPinAppWidget(new ComponentName(this, IpWidget.class), null, null)) return;
        toast("از منوی ویجت‌های صفحهٔ اصلی، Naghola IP را اضافه کنید.");
    }

    private void showMessage(String title, String details, String action, Runnable onAction) {
        TextView text = fa(details, 13);
        text.setPadding(dp(16), dp(9), dp(16), dp(8));
        text.setTextIsSelectable(true);
        ScrollView body = new ScrollView(this);
        body.addView(text);
        new AlertDialog.Builder(this).setTitle(title).setView(body)
                .setPositiveButton(action, (dialog, which) -> onAction.run()).setNegativeButton("بستن", null).show();
    }

    private void rebuildFeedChecks() {
        feedList.removeAllViews();
        for (ProxySources.Feed feed : feeds) {
            CheckBox check = new CheckBox(this);
            check.setText(feed.name + "  ·  " + feedType(feed.format));
            check.setTextDirection(View.TEXT_DIRECTION_LTR);
            check.setTextColor(theme.text);
            check.setTextSize(13);
            check.setMinHeight(dp(43));
            check.setButtonTintList(ColorStateList.valueOf(theme.accent));
            check.setChecked(selectedSources.contains(sourceKey(feed)));
            check.setOnCheckedChangeListener((button, marked) -> {
                if (marked) selectedSources.add(sourceKey(feed));
                else selectedSources.remove(sourceKey(feed));
                saveSelection();
                showSelection();
            });
            feedList.addView(check, new LinearLayout.LayoutParams(-1, -2));
        }
    }

    private static String feedType(String type) {
        if (type.equals("CHANNEL") || type.equals("LINKS") || type.equals("MTJSON")) return "Telegram";
        if (type.equals("SUB") || type.equals("CONFIGS") || type.equals("CLASH")) return "Configs";
        if (type.equals("VPNGATE")) return "OpenVPN";
        if (type.equals("VPNDIRECTORY")) return "VPN directory";
        return type;
    }

    private void chooseAll(boolean value) {
        selectedSources.clear();
        if (value) for (ProxySources.Feed feed : feeds) selectedSources.add(sourceKey(feed));
        saveSelection();
        rebuildFeedChecks();
        showSelection();
    }

    private void chooseTypes() {
        boolean[] checked = new boolean[SeasonEntry.TYPES.length];
        for (int i = 0; i < checked.length; i++) checked[i] = selectedTypes.contains(SeasonEntry.TYPES[i]);
        new AlertDialog.Builder(this).setTitle("نوع‌های به‌روزرسانی")
                .setMultiChoiceItems(SeasonEntry.TYPES, checked, (dialog, index, value) -> checked[index] = value)
                .setPositiveButton("تأیید", (dialog, which) -> {
                    selectedTypes.clear();
                    for (int i = 0; i < checked.length; i++) {
                        if (checked[i]) selectedTypes.add(SeasonEntry.TYPES[i]);
                    }
                    settings.edit().putStringSet("selectedTypes", new HashSet<>(selectedTypes)).apply();
                    showSelection();
                })
                .setNegativeButton("انصراف", null).show();
    }

    private void showSelection() {
        selectionSummary.setText(selectedSources.size() + " منبع  ·  " + selectedTypes.size()
                + " نوع  ·  تا ۵۰۰ مورد از هر منبع");
    }

    private String sourceKey(ProxySources.Feed feed) { return feed.format + "\n" + feed.url; }

    private void saveSelection() {
        settings.edit().putStringSet("selectedSources", new HashSet<>(selectedSources)).apply();
    }

    private void setScreen(int page) {
        int previous = screen;
        screen = page;
        show();
        if (previous == page) return;
        View shown = page == 0 ? settingsScreen : page == 1 ? resultsScreen : sourceScreen;
        shown.animate().cancel();
        shown.setTranslationX(dp(previous < page ? 22 : -22));
        shown.animate().translationX(0).setDuration(155).start();
    }

    private void toggleSort() {
        sortProvider = !sortProvider;
        settings.edit().putBoolean("sortProvider", sortProvider).apply();
        refreshRows();
        list.setSelection(0);
    }

    private void setTab(boolean configs) {
        if (configTab == configs) return;
        configTab = configs;
        filter = "";
        refreshLegend();
        refreshRows();
        list.setSelection(0);
        show();
    }

    private void refreshLegend() {
        legend.removeAllViews();
        filterButton("");
        for (int i = 0; i < SeasonEntry.TYPES.length; i++) {
            if ((i >= 10) == configTab) filterButton(SeasonEntry.TYPES[i]);
        }
    }

    private void filterButton(String type) {
        TextView chip = mono(type.isEmpty() ? "همه" : type, 11);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(dp(11), 0, dp(11), 0);
        int tint = type.isEmpty() ? theme.accent : color(type);
        chip.setTextColor(type.equals(filter) ? theme.ink : tint);
        chip.setBackground(touch(type.equals(filter) ? tint : theme.panel, type.equals(filter) ? tint : theme.border, 14));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, dp(29));
        p.rightMargin = dp(6);
        legend.addView(chip, p);
        chip.setOnClickListener(view -> {
            filter = type.equals(filter) ? "" : type;
            refreshLegend();
            refreshRows();
            list.setSelection(0);
        });
    }

    private void show() {
        if (root == null) return;
        root.setBackgroundColor(theme.base);
        if (Build.VERSION.SDK_INT < 35) {
            getWindow().setStatusBarColor(theme.base);
            getWindow().setNavigationBarColor(theme.base);
        }
        brand.setTextColor(theme.text);
        relaySwitch.setTextColor(relayOn ? theme.ink : theme.accent);
        relaySwitch.setBackground(touch(relayOn ? theme.accent : theme.raised, theme.border, 9));
        showIp();
        for (int i = 0; i < pages.length; i++) style(pages[i], i == screen);
        providerSort.setText(sortProvider ? "ترتیب  ·  ارائه‌دهنده" : "ترتیب  ·  پینگ");
        style(providerSort, false);
        style(update, true);
        banner.setBackground(box(theme.panel, theme.border, 14));
        banner.invalidate();
        seasonState.setTextColor(theme.accent);
        seasonDate.setTextColor(theme.muted);
        seasonState.setText(season == null ? "NAGHOLA SCAN" : old ? "Old Season" : "Current Season");
        seasonDate.setText(season == null ? "" : season.displayDate());
        status.setTextColor(theme.text);
        status.setText(message.isEmpty() ? defaultStatus() : message);
        metrics.setTextColor(theme.muted);
        showMetrics();
        resultsScreen.setVisibility(screen == 1 ? View.VISIBLE : View.GONE);
        sourceScreen.setVisibility(screen == 2 ? View.VISIBLE : View.GONE);
        settingsScreen.setVisibility(screen == 0 ? View.VISIBLE : View.GONE);
        updatePanel.setVisibility(showMonitor ? View.GONE : View.VISIBLE);
        monitorPanel.setVisibility(showMonitor ? View.VISIBLE : View.GONE);
        style(normalMode, !showMonitor);
        style(extraMode, showMonitor);
        int blockedCount = engine.filter.blocked().size();
        filterReport.setText("فهرست سرورهای فیلترشده  ·  " + blockedCount);
        style(filterReport, false);
        updateMonitorInfo();
        style(proxyTab, !configTab);
        style(configsTab, configTab);
        empty.setTextColor(theme.muted);
        style(saveAll, false);
        style(action, true);
        style(start, true);
        boolean canExport = season != null && !season.rows.isEmpty() && !busy() && fileTransfer == null;
        saveAll.setEnabled(canExport);
        saveAll.setAlpha(canExport ? 1f : 0.38f);
        start.setEnabled(!busy() && !loading);
        start.setAlpha(start.isEnabled() ? 1f : 0.5f);
        if (busy()) action.setText("توقف");
        else if (season != null && !season.complete) action.setText("ادامهٔ آزمون");
        else action.setText("انتخاب منابع");
        connectionSummary.setTextColor(theme.muted);
        connectionSummary.setText(relayOn && savedRelay != null
                ? "پروکسی دریافت روشن  ·  " + (savedRelay.socks ? "SOCKS5" : "HTTP CONNECT")
                : "پروکسی دریافت خاموش است.");
        selectionSummary.setTextColor(theme.muted);
        showSelection();
        if (season == null || adapter.getCount() == 0) {
            empty.setVisibility(View.VISIBLE);
            empty.setText(loading ? "در حال خواندن آخرین نشست…"
                    : season == null ? "برای آغاز، بالای صفحه «به‌روزرسانی» را بزنید و منابع را انتخاب کنید."
                    : "در این دسته موردی پیدا نشد.");
        } else empty.setVisibility(View.GONE);
    }

    private String defaultStatus() {
        if (loading) return "در حال خواندن نشست پیشین";
        if (season == null) return "یک منبع را برای اولین نشست انتخاب کنید.";
        if (!season.complete) return "آزمون نشست ناتمام است.";
        return "نتایج ذخیره‌شده";
    }

    private void showMetrics() {
        int approved = 0;
        if (season != null) {
            for (SeasonEntry entry : season.rows) if (entry.protocolChecked() && entry.reachable()) approved++;
        }
        if (busy() && scan.stage != SeasonWork.Stage.EXPORT) {
            metrics.setText(String.format(Locale.ROOT, "%s %d/%d  ·  PASS %d",
                    scan.stage == SeasonWork.Stage.FETCH ? "FEEDS" : "TESTED", scan.done, scan.total, approved));
        } else if (season != null) {
            metrics.setText(String.format(Locale.ROOT, "%d ITEMS  ·  %d PASS", season.rows.size(), approved));
        } else metrics.setText("");
        progress.setVisibility(busy() ? View.VISIBLE : View.GONE);
        progress.setIndeterminate(busy() && scan.total == 0);
        progress.setProgressTintList(ColorStateList.valueOf(theme.accent));
        progress.setIndeterminateTintList(ColorStateList.valueOf(theme.accent));
        progress.setProgressBackgroundTintList(ColorStateList.valueOf(theme.border));
        progress.setProgress(scan == null ? 0 : scan.done * 1000 / Math.max(1, scan.total));
    }

    private void refreshRows() {
        ArrayList<SeasonEntry> rows = new ArrayList<>();
        if (season != null) {
            Set<String> blocked = engine.filter.blocked();
            for (SeasonEntry entry : season.rows) {
                if (blocked.contains(EndpointFilter.key(entry))) continue;
                if ((entry.proxy == null) != configTab || (!filter.isEmpty() && !filter.equals(entry.type))) continue;
                rows.add(entry);
            }
        }
        if (sortProvider) rows.sort(Comparator.comparingInt(SeasonEntry::rank)
                .thenComparing(entry -> entry.source, String.CASE_INSENSITIVE_ORDER).thenComparing(SeasonEntry.ORDER));
        adapter.rows = rows;
        adapter.notifyDataSetChanged();
        show();
    }

    private void statusAction() {
        if (busy()) engine.stop();
        else if (season != null && !season.complete) {
            if (vpnOn()) prepareTestsDialog();
            else {
                ensureNotifications();
                engine.test(season, relay());
            }
        } else { showMonitor = false; setScreen(2); }
    }

    private void startCollection() {
        if (busy() || loading) return;
        List<ProxySources.Feed> selected = new ArrayList<>();
        for (ProxySources.Feed feed : feeds) if (selectedSources.contains(sourceKey(feed))) selected.add(feed);
        if (selected.isEmpty() || selectedTypes.isEmpty()) {
            toast("حداقل یک منبع و یک نوع را انتخاب کنید.");
            return;
        }
        setScreen(1);
        ensureNotifications();
        engine.collect(selected, new HashSet<>(selectedTypes), relay(), false);
    }

    private void ensureNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED && !settings.getBoolean("askedNotifications", false)) {
            settings.edit().putBoolean("askedNotifications", true).apply();
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 91);
        }
    }

    private void prepareTestsDialog() {
        if (!visible || season == null || season.complete || busy()) return;
        if (vpnDialog != null && vpnDialog.isShowing()) return;
        vpnDialog = new AlertDialog.Builder(this).setTitle("فهرست آمادهٔ آزمون است")
                .setMessage("VPN را خاموش کنید تا آزمون عادی ادامه پیدا کند.")
                .setPositiveButton("تنظیمات VPN", (dialog, which) -> {
                    vpnSettingsOpened = true;
                    openSettings(Settings.ACTION_VPN_SETTINGS);
                })
                .setNeutralButton("ادامهٔ آزمون", (dialog, which) -> {
                    if (!vpnOn()) engine.test(season, relay());
                    else toast("VPN هنوز روشن است.");
                }).setNegativeButton("بعداً", null).show();
    }

    private void openSettings(String action) {
        try { startActivity(new Intent(action)); }
        catch (ActivityNotFoundException unavailable) {
            try { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
            catch (ActivityNotFoundException ignored) { toast("تنظیمات موردنظر را دستی باز کنید."); }
        }
    }

    private void bulkExport() {
        if (busy() || fileTransfer != null || season == null || season.rows.isEmpty()) return;
        ensureNotifications();
        engine.export(season, relay());
    }

    private void itemAction(SeasonEntry entry) {
        ArrayList<String> choices = new ArrayList<>();
        ArrayList<Runnable> actions = new ArrayList<>();
        if (entry.telegram()) {
            option(choices, actions, "افزودن به تلگرام", () -> {
                if (!launch(ImportTargets.telegram(entry.proxy))) manualImport(entry, null);
            });
            option(choices, actions, "کپی لینک تلگرام", () -> copy(entry.payload));
        } else if (ImportTargets.apn(entry)) {
            option(choices, actions, "استفادهٔ دستی در APN", () -> apnDialog(entry));
        }
        if (entry.proxy != null && entry.proxy.kind == ProxyEntry.Kind.WEB) {
            option(choices, actions, "باز کردن سرویس", () -> openLink(entry.payload));
        }
        if (entry.isFile()) {
            option(choices, actions, "دریافت و باز کردن در کلاینت", () -> exportOne(entry, true));
            option(choices, actions, "ذخیرهٔ فایل کانفیگ", () -> exportOne(entry, false));
        } else if (!entry.telegram()) {
            for (ImportTargets.Target target : ImportTargets.text(this, entry)) {
                option(choices, actions, target.label, () -> {
                    if (!launch(target.action)) manualImport(entry, null);
                });
            }
            option(choices, actions, "کپی کانفیگ", () -> copy(entry.payload));
        }
        option(choices, actions, "روش ورود دستی", () -> manualImport(entry, null));
        new AlertDialog.Builder(this).setTitle("استفاده از " + entry.type)
                .setItems(choices.toArray(new String[0]), (dialog, i) -> actions.get(i).run())
                .setNegativeButton("بستن", null).show();
    }

    private static void option(List<String> choices, List<Runnable> actions, String label, Runnable run) {
        choices.add(label);
        actions.add(run);
    }

    private void apnDialog(SeasonEntry entry) {
        String value = "Proxy  " + entry.host + "\nPort  " + entry.port;
        new AlertDialog.Builder(this).setTitle("APN  ·  " + entry.endpoint())
                .setItems(new String[]{"کپی آدرس Proxy", "کپی شمارهٔ Port", "کپی هر دو", "باز کردن تنظیمات APN"}, (d, i) -> {
                    switch (i) {
                        case 0: copy(entry.host); break;
                        case 1: copy(Integer.toString(entry.port)); break;
                        case 2: copy(value); toast("در APN فعلی، فیلدهای Proxy و Port را پر کنید."); break;
                        default: openSettings(Settings.ACTION_APN_SETTINGS); break;
                    }
                }).setNegativeButton("بستن", null).show();
    }

    private void manualImport(SeasonEntry entry, String path) {
        Intent client = ImportTargets.launchClient(this, entry);
        String details;
        if (entry.isFile()) {
            details = "در کلاینت سازگار، «Import from file» را بزنید و فایل کانفیگ را از پوشهٔ دانلود انتخاب کنید."
                    + (path == null ? "" : "\n\n" + path);
        } else if (entry.telegram()) {
            ProxyEntry proxy = entry.proxy;
            details = "در تلگرام، تنظیمات ← داده‌ها و حافظه ← تنظیمات پروکسی را باز کنید. نوع پروکسی را انتخاب کنید."
                    + "\n\nServer  " + proxy.host + "\nPort  " + proxy.port
                    + (proxy.secret.isEmpty() ? "" : "\nSecret  " + proxy.secret)
                    + (proxy.user.isEmpty() ? "" : "\nUsername  " + proxy.user)
                    + (proxy.password.isEmpty() ? "" : "\nPassword  " + proxy.password);
        } else {
            details = "کانفیگ را کپی کنید. در یک کلاینت سازگار با " + entry.type
                    + "، گزینهٔ ورود از کلیپ‌بورد یا افزودن دستی کانفیگ را بزنید.";
        }
        AlertDialog.Builder dialog = new AlertDialog.Builder(this).setTitle("ورود دستی").setMessage(details)
                .setNegativeButton("بستن", null);
        if (entry.isFile() && path == null) dialog.setPositiveButton("ذخیرهٔ فایل", (d, w) -> exportOne(entry, false));
        else dialog.setPositiveButton(entry.isFile() ? "کپی مسیر" : "کپی کانفیگ",
                (d, w) -> copy(entry.isFile() ? path : entry.payload));
        if (client != null) dialog.setNeutralButton("باز کردن کلاینت", (d, w) -> launch(client));
        dialog.show();
    }

    private void exportOne(SeasonEntry entry) { exportOne(entry, false); }

    private void exportOne(SeasonEntry entry, boolean importAfter) {
        if (season == null || fileTransfer != null || (scan != null && scan.stage == SeasonWork.Stage.EXPORT)) return;
        Season input = season;
        Relay relay = relay();
        NetworkScope transfer = new NetworkScope();
        fileTransfer = transfer;
        NetworkScope.threads("naghola-config").newThread(() -> {
            try (NetworkScope io = transfer) {
                Uri file = store.saveForImport(input, entry, io, relay);
                String path = Season.PATH + input.id + "/" + SeasonStore.fileName(entry);
                runOnUiThread(() -> {
                    if (fileTransfer != transfer) return;
                    if (importAfter && visible) importFile(entry, file, path);
                    else toast("فایل ذخیره شد  " + path);
                });
            } catch (Exception failed) {
                runOnUiThread(() -> {
                    if (fileTransfer == transfer) toast("دریافت یا ذخیرهٔ فایل ممکن نشد.");
                });
            } finally {
                runOnUiThread(() -> {
                    if (fileTransfer == transfer) { fileTransfer = null; show(); }
                });
            }
        }).start();
        show();
    }

    private void importFile(SeasonEntry entry, Uri file, String path) {
        List<ImportTargets.Target> actions = ImportTargets.file(this, entry, file);
        if (actions.isEmpty()) { manualImport(entry, path); return; }
        ArrayList<String> labels = new ArrayList<>();
        for (ImportTargets.Target target : actions) labels.add(target.label);
        labels.add("ورود دستی");
        new AlertDialog.Builder(this).setTitle("باز کردن فایل کانفیگ")
                .setItems(labels.toArray(new String[0]), (d, i) -> {
                    if (i >= actions.size() || !launch(actions.get(i).action)) manualImport(entry, path);
                }).setNegativeButton("بستن", null).show();
    }

    private boolean launch(Intent intent) {
        try { startActivity(intent); return true; }
        catch (ActivityNotFoundException | SecurityException unavailable) { return false; }
    }

    private void showDetails(SeasonEntry entry) {
        TextView body = mono(entry.details(season != null && season.withRelay), 12);
        body.setTextColor(theme.text);
        body.setTextIsSelectable(true);
        body.setPadding(dp(18), dp(9), dp(18), dp(9));
        ScrollView view = new ScrollView(this);
        view.addView(body);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(entry.type).setView(view)
                .setPositiveButton(entry.isFile() ? "ذخیرهٔ فایل" : "کپی کانفیگ", (d, which) -> {
                    if (entry.isFile()) exportOne(entry);
                    else copy(entry.payload);
                })
                .setNegativeButton("بستن", null).show();
        if (dialog.getWindow() != null) dialog.getWindow().setBackgroundDrawable(box(theme.panel, theme.border, 12));
    }

    private boolean openLink(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            return true;
        } catch (ActivityNotFoundException ignored) {
            return false;
        }
    }

    private void copy(String text) {
        ClipboardManager clipboard = getSystemService(ClipboardManager.class);
        if (clipboard == null) return;
        ClipData value = ClipData.newPlainText("Proxy", text);
        android.os.PersistableBundle extras = new android.os.PersistableBundle();
        extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
        value.getDescription().setExtras(extras);
        clipboard.setPrimaryClip(value);
        if (Build.VERSION.SDK_INT < 33) toast("کپی شد.");
    }

    private void toggleRelay(boolean enabled) {
        if (settingToggle) return;
        if (busy()) {
            syncRelaySwitch();
            toast("برای تغییر مسیر، ابتدا کار فعال را متوقف کنید.");
            return;
        }
        if (enabled && savedRelay == null) {
            syncRelaySwitch();
            editRelay();
            return;
        }
        relayOn = enabled;
        settings.edit().putBoolean("relayEnabled", relayOn).apply();
        applyTheme();
    }

    private void syncRelaySwitch() {
        settingToggle = true;
        relaySwitch.setChecked(relayOn);
        settingToggle = false;
    }

    private void applyTheme() {
        theme = relayOn ? RED : GREEN;
        syncRelaySwitch();
        rebuildFeedChecks();
        refreshLegend();
        refreshRows();
    }

    private void editRelay() {
        if (busy()) {
            toast("برای تغییر پروکسی، ابتدا کار فعال را متوقف کنید.");
            return;
        }
        LinearLayout fields = dialogFields();
        Spinner modes = spinner(new String[]{"SOCKS5", "HTTP CONNECT"});
        if (savedRelay != null) modes.setSelection(savedRelay.socks ? 0 : 1);
        EditText host = input("سرور یا IP", savedRelay == null ? "" : savedRelay.host, InputType.TYPE_CLASS_TEXT);
        EditText port = input("پورت", savedRelay == null ? "1080" : Integer.toString(savedRelay.port), InputType.TYPE_CLASS_NUMBER);
        EditText user = input("نام کاربری (اختیاری)", savedRelay == null ? "" : savedRelay.username, InputType.TYPE_CLASS_TEXT);
        EditText password = input("گذرواژه (اختیاری)", savedRelay == null ? "" : savedRelay.password,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        for (View field : new View[]{modes, host, port, user, password}) fields.addView(field);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("پروکسی داخلی برنامه")
                .setView(scrollForm(fields)).setPositiveButton("ذخیره و روشن کن", null)
                .setNegativeButton("بازگشت", null).create();
        dialog.setOnShowListener(event -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                savedRelay = new Relay(modes.getSelectedItemPosition() == 0, host.getText().toString(),
                        Integer.parseInt(port.getText().toString()), user.getText().toString(), password.getText().toString());
                relayOn = true;
                settings.edit().putBoolean("relayEnabled", true).putBoolean("relaySocks", savedRelay.socks)
                        .putString("relayHost", savedRelay.host).putInt("relayPort", savedRelay.port)
                        .putString("relayUser", savedRelay.username).putString("relayPassword", savedRelay.password).apply();
                applyTheme();
                dialog.dismiss();
            } catch (IllegalArgumentException error) {
                host.setError("نام سرور، پورت یا مشخصات ورود نامعتبر است.");
            }
        }));
        dialog.show();
    }

    private void customSource() {
        if (busy()) return;
        LinearLayout fields = dialogFields();
        String[] formats = {"SUB", "CLASH", "CONFIGS", "LINKS", "CHANNEL", "LIST", "SOCKS5", "SOCKS4", "SOCKS4A", "HTTP",
                "CONNECT", "HTTPS", "MTJSON", "WGFILE", "OVPNFILE"};
        Spinner mode = spinner(formats);
        EditText name = input("نام منبع", "", InputType.TYPE_CLASS_TEXT);
        EditText url = input("آدرس HTTPS", "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        TextView label = fa("قالب فهرست را انتخاب کنید.", 12);
        for (View field : new View[]{name, url, label, mode}) fields.addView(field);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("افزودن منبع زنده")
                .setView(scrollForm(fields)).setPositiveButton("افزودن", null).setNegativeButton("انصراف", null).create();
        dialog.setOnShowListener(event -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                String address = url.getText().toString().trim();
                if (!ProxySources.secureFeed(java.net.URI.create(address))) throw new IllegalArgumentException();
                String title = name.getText().toString().trim().replaceAll("[\\p{Cntrl}\\p{Cf}]", "");
                if (title.isEmpty()) title = java.net.URI.create(address).getHost();
                if (title.length() > 90) title = title.substring(0, 90);
                String format = formats[mode.getSelectedItemPosition()];
                ProxySources.Feed added = new ProxySources.Feed(false, format, title, address);
                for (ProxySources.Feed existing : feeds) {
                    if (sourceKey(existing).equals(sourceKey(added))) {
                        url.setError("این منبع در فهرست هست.");
                        return;
                    }
                }
                JSONArray existing = new JSONArray(settings.getString("customFeeds", "[]"));
                existing.put(new JSONObject().put("name", title).put("url", address).put("format", format));
                settings.edit().putString("customFeeds", existing.toString()).apply();
                feeds.add(added);
                selectedSources.add(sourceKey(added));
                saveSelection();
                rebuildFeedChecks();
                showSelection();
                dialog.dismiss();
            } catch (Exception error) {
                url.setError("آدرس HTTPS معتبر وارد کنید.");
            }
        }));
        dialog.show();
    }

    private LinearLayout dialogFields() {
        LinearLayout fields = column();
        fields.setPadding(dp(17), dp(7), dp(17), dp(7));
        return fields;
    }

    private ScrollView scrollForm(LinearLayout fields) {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(false);
        scroll.addView(fields);
        return scroll;
    }

    private Spinner spinner(String[] options) {
        Spinner selection = new Spinner(this);
        ArrayAdapter<String> items = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, options);
        items.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        selection.setAdapter(items);
        selection.setMinimumHeight(dp(43));
        return selection;
    }

    private EditText input(String hint, String value, int inputType) {
        EditText field = new EditText(this);
        field.setSingleLine(true);
        field.setHint(hint);
        field.setInputType(inputType);
        field.setText(value);
        return field;
    }

    private final class ResultsAdapter extends BaseAdapter {
        List<SeasonEntry> rows = Collections.emptyList();

        @Override public int getCount() { return rows.size(); }
        @Override public SeasonEntry getItem(int position) { return rows.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override public View getView(int position, View recycled, ViewGroup parent) {
            ResultRow cell = recycled instanceof ResultRow ? (ResultRow) recycled : new ResultRow();
            cell.bind(getItem(position));
            return cell;
        }
    }

    private final class ResultRow extends LinearLayout {
        private final LinearLayout body;
        private final TextView label, tag, direct, proxied, endpointLabel;
        private final View stripe;

        ResultRow() {
            super(MainActivity.this);
            setPadding(0, dp(3), 0, dp(3));
            body = row(Gravity.CENTER_VERTICAL);
            body.setPadding(dp(7), dp(7), dp(9), dp(7));
            addView(body, new LinearLayout.LayoutParams(-1, dp(63)));
            stripe = new View(MainActivity.this);
            body.addView(stripe, new LinearLayout.LayoutParams(dp(3), dp(31)));
            LinearLayout name = column();
            name.setPadding(dp(8), 0, dp(7), 0);
            label = mono("", 12);
            label.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            label.setSingleLine(true);
            label.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            name.addView(label);
            tag = mono("", 10);
            tag.setSingleLine(true);
            tag.setEllipsize(TextUtils.TruncateAt.END);
            add(name, tag, 4);
            body.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
            LinearLayout timing = column();
            direct = fa("", 11);
            proxied = fa("", 11);
            endpointLabel = fa("", 9);
            direct.setGravity(Gravity.RIGHT);
            proxied.setGravity(Gravity.RIGHT);
            endpointLabel.setGravity(Gravity.RIGHT);
            timing.addView(direct);
            timing.addView(proxied);
            timing.addView(endpointLabel);
            body.addView(timing, new LinearLayout.LayoutParams(-2, -2));
        }

        void bind(SeasonEntry entry) {
            int tint = color(entry.type);
            body.setBackground(touch(theme.panel, theme.border, 9));
            stripe.setBackground(box(tint, Color.TRANSPARENT, 2));
            label.setText(entry.label);
            label.setTextColor(theme.text);
            tag.setText(entry.type + "  ·  " + entry.source);
            tag.setTextColor(tint);
            boolean dual = season != null && season.withRelay;
            direct.setText((dual ? "مستقیم  " : "") + SeasonEntry.display(entry.direct));
            proxied.setText("پروکسی  " + SeasonEntry.display(entry.via));
            proxied.setVisibility(dual ? View.VISIBLE : View.GONE);
            endpointLabel.setText(entry.protocolChecked() ? "" : entry.endpointStatus());
            endpointLabel.setVisibility(entry.reachable() && !entry.protocolChecked() ? View.VISIBLE : View.GONE);
            endpointLabel.setTextColor(theme.muted);
            direct.setTextColor(entry.direct > 0 ? tint : theme.muted);
            proxied.setTextColor(entry.via > 0 ? tint : theme.muted);
            setContentDescription(entry.label + "، " + entry.type + "، " + direct.getText()
                    + (dual ? "، " + proxied.getText() : ""));
        }
    }

    private int color(String category) {
        int index = Arrays.asList(SeasonEntry.TYPES).indexOf(category);
        return index < 0 ? theme.muted : TYPE_TINTS[index % TYPE_TINTS.length];
    }

    private TextView button(String text, Runnable action) {
        TextView result = fa(text, 12);
        result.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        result.setGravity(Gravity.CENTER);
        result.setFocusable(true);
        result.setOnClickListener(view -> action.run());
        style(result, false);
        return result;
    }

    private void style(TextView button, boolean selected) {
        button.setBackground(touch(selected ? theme.accent : theme.panel, theme.border, 9));
        button.setTextColor(selected ? theme.ink : theme.accent);
    }

    private void weighted(LinearLayout row, View child, int height, int gap) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(height), 1);
        p.leftMargin = dp(gap);
        row.addView(child, p);
    }

    private void toast(String value) { Toast.makeText(this, value, Toast.LENGTH_SHORT).show(); }

    private TextView fa(String value, float size) {
        TextView text = new TextView(this);
        text.setTextDirection(View.TEXT_DIRECTION_RTL);
        text.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        text.setTextSize(size);
        text.setText(value);
        text.setTextColor(theme.text);
        return text;
    }

    private TextView mono(String value, float size) {
        TextView text = new TextView(this);
        text.setTextDirection(View.TEXT_DIRECTION_LTR);
        text.setTypeface(Typeface.MONOSPACE);
        text.setTextSize(size);
        text.setText(value);
        return text;
    }

    private LinearLayout column() {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    private LinearLayout row(int gravity) {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.HORIZONTAL);
        view.setGravity(gravity);
        view.setBaselineAligned(false);
        return view;
    }

    private void add(LinearLayout parent, View view, int space) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(space);
        parent.addView(view, p);
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private GradientDrawable box(int fill, int stroke, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(radius));
        if (stroke != Color.TRANSPARENT) drawable.setStroke(dp(1), stroke);
        return drawable;
    }

    private RippleDrawable touch(int fill, int stroke, int radius) {
        return new RippleDrawable(ColorStateList.valueOf((theme.accent & 0x00ffffff) | 0x30000000),
                box(fill, stroke, radius), box(Color.WHITE, Color.TRANSPARENT, radius));
    }
    private final class MatrixGlyphs extends FrameLayout {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final String[][] columns = {
                {"0", "1", "0", "░", "1"}, {"1", "0", "0", "1", "1", "0", "░"},
                {"0", "1", "1", "0", "0", "░"}, {"1", "0", "░", "0", "1", "1", "0", "1"},
                {"1", "0", "1", "0", "1", "░"}, {"0", "1", "1", "0", "░", "1", "1", "0"},
                {"0", "░", "1", "1", "0", "1", "0", "0", "1"}
        };

        MatrixGlyphs() {
            super(MainActivity.this);
            paint.setTypeface(Typeface.MONOSPACE);
            paint.setTextSize(dp(10));
            setWillNotDraw(false);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            for (int column = 0; column < columns.length; column++) {
                float x = getWidth() - dp(13 + 15 * column);
                for (int i = 0; i < columns[column].length; i++) {
                    int opacity = Math.max(10, 76 - column * 7 - i * 5);
                    paint.setColor((theme.accent & 0x00ffffff) | (opacity << 24));
                    canvas.drawText(columns[column][i], x, dp(13 + ((column * 7) % 21) + i * 13), paint);
                }
            }
        }
    }
}
