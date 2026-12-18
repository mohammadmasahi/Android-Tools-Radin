package app.naghola.proxy;

import android.Manifest;
import android.app.Activity;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IntentFilter;
import android.net.VpnService;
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
import android.text.Editable;
import android.text.TextWatcher;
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
    private final Set<String> disabledSources = new HashSet<>();
    private final Set<String> customKeys = new HashSet<>();
    private final List<TextView> buttons = new ArrayList<>();
    private final List<TextView> staticInfo = new ArrayList<>();
    private final java.util.Map<String, String> autoAttempts = new java.util.HashMap<>();
    private final NetworkRoute.Carrier[] carriers = {NetworkRoute.Carrier.ANY, NetworkRoute.Carrier.IRANCELL,
            NetworkRoute.Carrier.MCI, NetworkRoute.Carrier.RIGHTEL, NetworkRoute.Carrier.OTHER};
    private List<MonitorPlan.Route> plannedRoutes = MonitorPlan.ROUTES;
    private List<MonitorPlan.Route> manualRoutes = MonitorPlan.ROUTES;
    private boolean autoArmed;
    private int autoStopCount;
    private boolean buildingScreen;
    private String autoBaselineAttempt = "";
    private String attemptSeason = "";
    private long lastCellRefresh;
    private final Runnable autoPoll = this::pollAuto;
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
    private final Runnable refreshRoute = () -> { syncIp(false); scheduleAuto(400); };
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
    private NetworkScope speedTransfer;
    private CoreFiles coreTransfer;
    private JSONObject pendingCore;
    private TextView coreInfo;
    private TextView coreStop;
    private boolean coreReceiverRegistered;
    private final BroadcastReceiver coreReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { showCoreState(); syncIp(true); }
    };

    private LinearLayout root, resultsScreen, sourceScreen, settingsScreen, typesScreen, typesList, updatePanel, monitorPanel, feedList, legend;
    private SwipePager content;
    private FrameLayout resultArea;
    private final TextView[] pages = new TextView[4];
    private TextView ip4Title, ip4Value, ip6Title, ip6Value, providerSort, filterReport, monitorInfo, normalMode, extraMode;
    private TextView autoButton, autoStatus, helpButton, typeSummary, catalogSummary;
    private Spinner vpnMode, radioMode, carrierMode, sourceTypes;
    private List<String> visibleSourceTypes = Collections.emptyList();
    private String sourceFilter = "";
    private CheckBox wifiMode;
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
                    ProxySources.Feed feed = new ProxySources.Feed(true, item.getString("format"), item.getString("name"), url);
                    if (customKeys.add(sourceKey(feed))) feeds.add(feed);
                }
            }
        } catch (Exception failure) {
            android.util.Log.w("Naghola", "Invalid custom source", failure);
        }
        disabledSources.addAll(settings.getStringSet("disabledSources", java.util.Collections.emptySet()));
        Set<String> rememberedTypes = settings.getStringSet("selectedTypes", null);
        selectedTypes.addAll(rememberedTypes == null ? Arrays.asList(SeasonEntry.TYPES) : rememberedTypes);
        Set<String> remembered = settings.getStringSet("selectedSources", null);
        if (remembered != null) selectedSources.addAll(remembered);
        else for (ProxySources.Feed feed : feeds) selectedSources.add(sourceKey(feed));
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
        IntentFilter coreEvents = new IntentFilter(CoreTunnel.STATUS);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(coreReceiver, coreEvents, CoreTunnel.PERMISSION, null, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(coreReceiver, coreEvents, CoreTunnel.PERMISSION, null);
        coreReceiverRegistered = true;
        showCoreState();
        syncIp(true);
        scheduleAuto(900);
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
        if (coreReceiverRegistered) { unregisterReceiver(coreReceiver); coreReceiverRegistered = false; }
        if (watchingNetwork) {
            networkManager.unregisterNetworkCallback(networkWatcher);
            watchingNetwork = false;
        }
        root.removeCallbacks(refreshRoute);
        root.removeCallbacks(autoPoll);
        if (!isChangingConfigurations()) RecentExpiry.schedule(this, getTaskId());
        super.onStop();
    }

    @Override protected void onDestroy() {
        if (fileTransfer != null) {
            fileTransfer.close();
            fileTransfer = null;
        }
        if (speedTransfer != null) speedTransfer.close();
        if (coreTransfer != null) coreTransfer.cancel();
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if (screen != 1) { setScreen(1); return; }
        if (Build.VERSION.SDK_INT < 31) moveTaskToBack(true);
        else super.onBackPressed();
    }

    private void onScan(ScanEngine.State current) {
        scan = current;
        if (autoArmed && autoStopCount != engine.stopCount()) stopAuto();
        boolean changed = current.season != null && current.season != season;
        if (changed) {
            season = current.season;
            old = initialSubscription && !current.busy;
        }
        if (!current.message.isEmpty()) message = current.message;
        if (changed || !current.busy) refreshRows();
        else show();
        if (!current.busy) {
            if (screen == 3) rebuildTypes();
            if (screen == 2 && !showMonitor) rebuildFeedChecks();
            scheduleAuto(700);
        }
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
        if (ip4Title == null) return;
        ipLine(ip4Title, ip4Value, "IPv4", ipSnapshot.ipv4);
        ipLine(ip6Title, ip6Value, "IPv6", ipSnapshot.ipv6);
    }

    private void ipLine(TextView title, TextView value, String family, IpStatus.Address address) {
        title.setText(address.flag() + "  " + family);
        title.setTextColor(theme.accent);
        value.setTextColor(theme.muted);
        value.setText(address.ip.isEmpty()
                ? (ipSnapshot.checked ? "دریافت نشد" : "در انتظار بررسی") : address.ip + (address.current ? "" : " *"));
        value.setContentDescription(family + " " + value.getText()
                + (!address.ip.isEmpty() && !address.current ? " · آخرین مقدار ذخیره‌شده" : ""));
        value.setAlpha(address.ip.isEmpty() || address.current ? 1f : .65f);
    }

    private void attachIpRow(LinearLayout info, boolean v6) {
        LinearLayout row = row(Gravity.CENTER_VERTICAL);
        TextView title = mono("", 11);
        TextView value = mono("", 11);
        value.setMaxLines(1);
        value.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        row.addView(title, new LinearLayout.LayoutParams(dp(70), -2));
        row.addView(value, new LinearLayout.LayoutParams(0, -2, 1));
        row.setOnClickListener(v -> syncIp(true));
        row.setContentDescription((v6 ? "IPv6" : "IPv4") + "، لمس برای تازه‌سازی");
        add(info, row, v6 ? 2 : 5);
        if (v6) { ip6Title = title; ip6Value = value; }
        else { ip4Title = title; ip4Value = value; }
    }

    private void makeScreen() {
        buildingScreen = true;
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
        relaySwitch.setElevation(dp(2));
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
        attachIpRow(info, false);
        attachIpRow(info, true);
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(1000);
        progress.setContentDescription("پیشرفت به‌روزرسانی");
        LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(-1, dp(4));
        progressParams.topMargin = dp(7);
        info.addView(progress, progressParams);
        add(root, banner, 8);

        LinearLayout navigation = row(Gravity.CENTER_VERTICAL);
        String[] labels = {"تنظیمات", "نتایج", "پایش", "نوع‌ها"};
        for (int i = 0; i < labels.length; i++) {
            int page = i;
            pages[i] = button(labels[i], () -> setScreen(page));
            weighted(navigation, pages[i], 34, i == 0 ? 0 : 6);
        }
        helpButton = button("؟", this::showPageHelp);
        LinearLayout.LayoutParams helpSize = new LinearLayout.LayoutParams(dp(35), dp(34));
        helpSize.leftMargin = dp(6);
        navigation.addView(helpButton, helpSize);
        add(root, navigation, 7);
        content = new SwipePager(this, step -> setScreen(Math.max(0, Math.min(pages.length - 1, screen + step))));
        LinearLayout.LayoutParams contentParams = new LinearLayout.LayoutParams(-1, 0, 1);
        contentParams.topMargin = dp(9);
        root.addView(content, contentParams);
        makeResults();
        makeSources();
        makeSettings();
        makeTypes();
        buildingScreen = false;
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
        normalMode = button("به‌روزرسانی عادی", this::showSourceChoices);
        extraMode = button("پایش مضاعف", () -> { showMonitor = true; show(); });
        weighted(mode, normalMode, 40, 0);
        weighted(mode, extraMode, 40, 6);
        sourceScreen.addView(mode);
        updatePanel = column();
        sourceScreen.addView(updatePanel, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout tools = row(Gravity.CENTER_VERTICAL);
        weighted(tools, button("انتخاب نوع", () -> setScreen(3)), 38, 0);
        weighted(tools, button("انتخاب همهٔ منابع", () -> chooseAll(true)), 38, 6);
        weighted(tools, button("پاک کردن انتخاب", () -> chooseAll(false)), 38, 6);
        add(updatePanel, tools, 8);
        selectionSummary = fa("", 12);
        add(updatePanel, selectionSummary, 6);
        sourceTypes = spinner(new String[]{"همهٔ نوع‌های انتخابی"});
        sourceTypes.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                String type = position < visibleSourceTypes.size() ? visibleSourceTypes.get(position) : "";
                if (!sourceFilter.equals(type)) { sourceFilter = type; rebuildFeedChecks(); }
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });
        add(updatePanel, sourceTypes, 3);
        add(updatePanel, button("آزمون ارتباط منابع انتخابی", () -> diagnose(selectedFeeds())), 5);
        ScrollView choicesScroll = new ScrollView(this);
        feedList = column();
        choicesScroll.addView(feedList, new ScrollView.LayoutParams(-1, -2));
        updatePanel.addView(choicesScroll, new LinearLayout.LayoutParams(-1, 0, 1));
        start = button("شروع به‌روزرسانی", this::startCollection);
        updatePanel.addView(start, new LinearLayout.LayoutParams(-1, dp(46)));
        makeMonitor();
    }

    private void makeMonitor() {
        monitorPanel = column();
        sourceScreen.addView(monitorPanel, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout fields = column();
        monitorPanel.addView(scrollForm(fields), new LinearLayout.LayoutParams(-1, -1));
        section(fields, "پایش خودکار شبکه", "فهرست مبنا با VPN دریافت می‌شود. آزمون هر مسیر پس از تشخیص آن شروع می‌شود.");
        LinearLayout selections = row(Gravity.CENTER_VERTICAL);
        TextView sources = button("منابع پایش", this::showSourceChoices);
        weighted(selections, sources, 42, 0);
        weighted(selections, button("دریافت فهرست مبنا", this::collectForMonitor), 42, 6);
        add(fields, selections, 7);
        add(fields, fa("وضعیت VPN", 13), 12);
        vpnMode = spinner(new String[]{"با و بدون " + left("VPN"), "فقط با " + left("VPN"), "فقط بدون " + left("VPN")});
        add(fields, vpnMode, 3);
        add(fields, fa("نسل شبکه", 13), 9);
        radioMode = spinner(new String[]{left("3G") + " و " + left("4G"), "فقط " + left("4G"),
                "فقط " + left("3G"), "بدون پایش نت خط"});
        add(fields, radioMode, 3);
        add(fields, fa("اپراتور نت خط", 13), 9);
        String[] names = Arrays.stream(carriers).map(item -> item.label).toArray(String[]::new);
        carrierMode = spinner(names);
        add(fields, carrierMode, 3);
        wifiMode = checkBox("آزمون روی " + left("Wi‑Fi"), settings.getBoolean("autoWifi", true));
        add(fields, wifiMode, 4);
        vpnMode.setSelection(settings.getInt("autoVpn", 0));
        radioMode.setSelection(settings.getInt("autoRadio", 0));
        carrierMode.setSelection(settings.getInt("autoCarrier", 0));
        autoButton = button("فعال‌کردن پایش خودکار", this::toggleAuto);
        add(fields, autoButton, 6);
        autoStatus = information("پایش خودکار غیرفعال است.");
        add(fields, autoStatus, 6);
        monitorInfo = information("");
        add(fields, monitorInfo, 6);
        add(fields, button("تنظیم VPN گوشی", () -> openSettings(Settings.ACTION_VPN_SETTINGS)), 8);
        LinearLayout connectionTools = row(Gravity.CENTER_VERTICAL);
        weighted(connectionTools, button("تنظیم نسل و سیم‌کارت", () -> openSettings(Settings.ACTION_DATA_ROAMING_SETTINGS)), 42, 0);
        weighted(connectionTools, button("انتخاب اپراتور", () -> openSettings(Settings.ACTION_NETWORK_OPERATOR_SETTINGS)), 42, 6);
        add(fields, connectionTools, 5);
        section(fields, "اجرای دستی و گزارش مسیر", "مسیر را انتخاب کنید. نتیجهٔ ثبت‌شده پس از عوض کردن شبکه هم باز می‌شود.");
        monitorRoutes = spinner(new String[0]);
        add(fields, monitorRoutes, 4);
        monitorRoutes.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) { updateMonitorInfo(); }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });
        LinearLayout actions = row(Gravity.CENTER_VERTICAL);
        weighted(actions, button("شروع یا ادامهٔ مرحله", this::runMonitor), 44, 0);
        weighted(actions, button("نمایش نتیجهٔ مسیر", this::openMonitorReport), 44, 6);
        add(fields, actions, 8);
        add(fields, button("رد کردن این مرحله", this::skipMonitor), 7);
        AdapterView.OnItemSelectedListener listener = new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) { monitorOptionsChanged(); }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        };
        vpnMode.setOnItemSelectedListener(listener);
        radioMode.setOnItemSelectedListener(listener);
        carrierMode.setOnItemSelectedListener(listener);
        wifiMode.setOnCheckedChangeListener((view, marked) -> monitorOptionsChanged());
        monitorOptionsChanged();
    }

    private void makeSettings() {
        settingsScreen = column();
        content.addView(settingsScreen, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout fields = column();
        settingsScreen.addView(scrollForm(fields), new LinearLayout.LayoutParams(-1, -1));
        section(fields, "هسته و اتصال VPN", "کانفیگ سازگار را می‌توانید از منوی نتیجه داخل برنامه آزمایش کنید یا به آن وصل شوید.");
        coreInfo = information("");
        add(fields, coreInfo, 6);
        add(fields, button("نصب و به‌روزرسانی هسته", this::manageCore), 6);
        add(fields, button("آزمون لینک یا کانفیگ دلخواه", this::manualCore), 5);
        coreStop = button("قطع اتصال یا توقف آزمون هسته", () -> {
            try { CoreTunnel.stop(this); } catch (RuntimeException error) { toast("سرویس اتصال در دسترس نیست."); }
        });
        add(fields, coreStop, 5);
        section(fields, "مسیر دریافت", "آدرس و اعتبار ورود پراکسی را ویرایش کنید. کلید بالای برنامه مسیر پراکسی را فعال می‌کند.");
        connectionSummary = information("");
        add(fields, connectionSummary, 6);
        add(fields, button("تنظیم پراکسی داخلی", this::editRelay), 6);
        section(fields, "منابع و شبکه", "منابع را با نام یا نشانی پیدا کنید. وضعیت دسترسی هر منبع پس از آزمون ذخیره می‌شود.");
        catalogSummary = information("");
        add(fields, catalogSummary, 6);
        add(fields, button("مدیریت منابع", this::manageSources), 6);
        add(fields, button("افزودن منبع", this::customSource), 5);
        add(fields, button("آزمون ارتباط همهٔ منابع فعال", () -> diagnose(enabledFeeds())), 5);
        add(fields, button("گزارش نوع‌ها و منابع پیدا نشده", this::showDiscovery), 5);
        filterReport = button("فهرست سرورهای فیلترشده", this::showBlocked);
        add(fields, filterReport, 5);
        showCoreState();
        section(fields, "نمایش IP روی صفحهٔ اصلی", "هر خانواده پرچم و نشانی جدا دارد. اندازهٔ پیشنهادی ویجت ۵ ستون و ۱ ردیف است.");
        add(fields, button("افزودن ویجت IP", this::pinWidget), 6);
    }

    private void makeTypes() {
        typesScreen = column();
        content.addView(typesScreen, new FrameLayout.LayoutParams(-1, -1));
        section(typesScreen, "نوع‌های پایش", "هدف هر نوع ۴۰۰ منبع است. شمارش بر پایهٔ نشانی‌های شناخته‌شده در فهرست محلی است.");
        typeSummary = information("");
        add(typesScreen, typeSummary, 6);
        LinearLayout options = row(Gravity.CENTER_VERTICAL);
        weighted(options, button("انتخاب همه", () -> selectTypes(true)), 39, 0);
        weighted(options, button("پاک کردن انتخاب", () -> selectTypes(false)), 39, 6);
        weighted(options, button("انتخاب منابع", () -> { showMonitor = false; setScreen(2); }), 39, 6);
        add(typesScreen, options, 6);
        typesList = column();
        ScrollView scroll = new ScrollView(this);
        scroll.addView(typesList);
        typesScreen.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    }

    private void rebuildTypes() {
        if (typesList == null || screen != 3) return;
        typesList.removeAllViews();
        java.util.Map<String, Integer> counts = engine.sources.counts(enabledFeeds());
        for (String type : SeasonEntry.TYPES) {
            int number = counts.getOrDefault(type, 0);
            CheckBox option = checkBox(left(type) + "   ·   " + digits(number) + " منبع"
                    + (number < SourceBook.GOAL ? "   ·   کمتر از " + digits(SourceBook.GOAL) : ""), selectedTypes.contains(type));
            option.setTextColor(color(type));
            option.setOnCheckedChangeListener((view, marked) -> {
                if (marked) selectedTypes.add(type);
                else selectedTypes.remove(type);
                saveTypes();
            });
            add(typesList, option, 2);
        }
    }

    private void selectTypes(boolean all) {
        selectedTypes.clear();
        if (all) selectedTypes.addAll(Arrays.asList(SeasonEntry.TYPES));
        saveTypes();
        rebuildTypes();
    }

    private void saveTypes() {
        settings.edit().putStringSet("selectedTypes", new HashSet<>(selectedTypes)).apply();
        rebuildFeedChecks();
        showSelection();
    }

    private Relay relay() { return relayOn ? savedRelay : null; }

    private MonitorPlan.Route selectedRoute() {
        if (manualRoutes.isEmpty()) return null;
        return manualRoutes.get(Math.max(0, Math.min(manualRoutes.size() - 1, monitorRoutes.getSelectedItemPosition())));
    }

    private void monitorOptionsChanged() {
        if (monitorRoutes == null) return;
        int vpn = Math.max(0, vpnMode.getSelectedItemPosition());
        int radio = Math.max(0, radioMode.getSelectedItemPosition());
        int carrier = Math.max(0, carrierMode.getSelectedItemPosition());
        settings.edit().putInt("autoVpn", vpn).putInt("autoRadio", radio).putInt("autoCarrier", carrier)
                .putBoolean("autoWifi", wifiMode.isChecked()).apply();
        MonitorPlan.Route previous = selectedRoute();
        plannedRoutes = MonitorPlan.selected(vpn, radio, carriers[carrier], wifiMode.isChecked());
        manualRoutes = new ArrayList<>(plannedRoutes);
        for (MonitorPlan.Route legacy : MonitorPlan.ROUTES) {
            if (legacy.mobile() && !engine.monitor.status(legacy).isEmpty()) manualRoutes.add(legacy);
        }
        ArrayList<String> labels = new ArrayList<>();
        int nextPosition = 0;
        for (MonitorPlan.Route route : manualRoutes) {
            if (previous != null && previous.key().equals(route.key())) nextPosition = labels.size();
            labels.add(route.label() + (route.mobile() && route.carrier == NetworkRoute.Carrier.ANY ? " · گزارش قبلی" : ""));
        }
        if (labels.isEmpty()) labels.add("هیچ مسیری انتخاب نشده است");
        monitorRoutes.setAdapter(spinnerRows(labels.toArray(new String[0])));
        monitorRoutes.setSelection(nextPosition);
        updateMonitorInfo();
        scheduleAuto(500);
    }

    private void updateMonitorInfo() {
        if (monitorInfo == null || monitorRoutes == null || screen != 2 || !showMonitor) return;
        MonitorPlan.Route route = selectedRoute();
        NetworkRoute current = NetworkRoute.read(this, true);
        String id = engine.monitor.id();
        int count = 0;
        for (MonitorPlan.Route item : plannedRoutes) if ("done".equals(engine.monitor.status(item))) count++;
        String status = route == null ? "" : engine.monitor.status(route);
        String detail = "done".equals(status) ? "نتیجه ذخیره شد"
                : "skipped".equals(status) ? "رد شده"
                : status.isEmpty() ? "آمادهٔ اجرا" : "آزمون در جریان یا نیمه‌تمام";
        monitorInfo.setText((id.isEmpty() ? "فهرست مبنا هنوز دریافت نشده." : "مبنا  " + left(id.substring(0, 19)))
                + "\n" + digits(count) + " از " + digits(plannedRoutes.size()) + " مسیر کامل"
                + (route == null ? "" : "  ·  " + detail)
                + "\nمسیر فعلی  " + current.label());
        autoButton.setText(autoArmed ? "توقف پایش خودکار" : "فعال‌کردن پایش خودکار");
        style(autoButton, autoArmed);
    }

    private void collectForMonitor() {
        if (busy()) return;
        if (!vpnOn()) { toast("برای دریافت فهرست مبنا، ابتدا VPN را روشن کنید."); return; }
        List<ProxySources.Feed> selected = selectedFeeds();
        if (selected.isEmpty()) { toast("در صفحهٔ پایش منبع و نوع را انتخاب کنید."); return; }
        Runnable start = () -> {
            ensureNotifications();
            engine.collect(selected, new HashSet<>(selectedTypes), relay(), true);
        };
        if (engine.monitor.id().isEmpty()) start.run();
        else new AlertDialog.Builder(this).setTitle("شروع پایش تازه")
                .setMessage("مبنای جدید جایگزین می‌شود. گزارش‌های پوشهٔ دانلود قابل دسترس می‌مانند.")
                .setPositiveButton("دریافت فهرست تازه", (d, w) -> start.run()).setNegativeButton("بازگشت", null).show();
    }

    private boolean mobilePermissions() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                && checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestMobilePermissions() {
        requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.READ_PHONE_STATE}, 90);
    }

    private void toggleAuto() {
        if (autoArmed) { stopAuto(); return; }
        if (plannedRoutes.isEmpty()) { toast("ابتدا دست‌کم یک مسیر را انتخاب کنید."); return; }
        autoArmed = true;
        autoStopCount = engine.stopCount();
        autoAttempts.clear();
        autoBaselineAttempt = "";
        List<String> permissions = new ArrayList<>();
        if (plannedRoutes.stream().anyMatch(MonitorPlan.Route::mobile) && !mobilePermissions()) {
            permissions.add(Manifest.permission.ACCESS_FINE_LOCATION);
            permissions.add(Manifest.permission.ACCESS_COARSE_LOCATION);
            permissions.add(Manifest.permission.READ_PHONE_STATE);
        }
        if (needNotificationPermission()) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS);
            settings.edit().putBoolean("askedNotifications", true).apply();
        }
        autoStatus.setText("در حال تشخیص مسیر شبکه…");
        updateMonitorInfo();
        if (permissions.isEmpty()) scheduleAuto(500);
        else requestPermissions(permissions.toArray(new String[0]), 92);
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == 92 && autoArmed) scheduleAuto(500);
    }

    private void stopAuto() {
        autoArmed = false;
        autoStatus.setText("پایش خودکار غیرفعال است.");
        updateMonitorInfo();
        scheduleAuto(0);
    }

    private void scheduleAuto(long delay) {
        if (root == null) return;
        root.removeCallbacks(autoPoll);
        if (visible && autoArmed) root.postDelayed(autoPoll, delay);
    }

    private void pollAuto() {
        if (!visible || !autoArmed || isFinishing()) return;
        scheduleAuto(6000);
        updateMonitorInfo();
        if (busy()) { autoStatus.setText("عملیات فعال پس از خروج از صفحه ادامه دارد."); return; }
        String id = engine.monitor.id();
        NetworkRoute actual = NetworkRoute.read(this, mobilePermissions());
        List<ProxySources.Feed> selected = selectedFeeds();
        if (selected.isEmpty()) { autoStatus.setText("برای ساخت مبنا نوع و منبع را انتخاب کنید."); return; }
        String fingerprint = MonitorPlan.signature(selected, selectedTypes);
        if (id.isEmpty() || !fingerprint.equals(engine.monitor.selection())) {
            if (!actual.vpn) { autoStatus.setText("در انتظار VPN برای دریافت فهرست مبنا با انتخاب‌های فعلی."); return; }
            String signature = actual.network + ":" + fingerprint + ":" + relayOn;
            if (signature.equals(autoBaselineAttempt)) {
                autoStatus.setText("مبنا آماده نشد. دریافت فهرست مبنا را دوباره بزنید.");
                return;
            }
            autoBaselineAttempt = signature;
            engine.collect(selected, new HashSet<>(selectedTypes), relay(), true);
            return;
        }
        if (!attemptSeason.equals(id)) { autoAttempts.clear(); attemptSeason = id; }
        if (actual.transport == NetworkRoute.Transport.MOBILE && mobilePermissions()
                && android.os.SystemClock.elapsedRealtime() - lastCellRefresh >= 18_000) {
            lastCellRefresh = android.os.SystemClock.elapsedRealtime();
            NetworkRoute.refreshCells(this, () -> scheduleAuto(400));
        }
        boolean waiting = false;
        for (MonitorPlan.Route path : plannedRoutes) {
            String state = engine.monitor.status(path);
            if ("done".equals(state) || "skipped".equals(state)) continue;
            waiting = true;
            if (!path.mismatch(actual).isEmpty() || !engine.monitor.checkCell(path, actual.cell).isEmpty()) continue;
            String observed = actual.network + ":" + actual.radio + ":" + actual.cell + ":" + relayOn;
            if (observed.equals(autoAttempts.get(path.key()))) continue;
            autoAttempts.put(path.key(), observed);
            autoStatus.setText("در حال آزمون " + path.label());
            engine.testMonitor(path, actual, relay());
            return;
        }
        if (!waiting) {
            autoArmed = false;
            autoStatus.setText("همهٔ مسیرهای انتخاب‌شده بررسی یا رد شده‌اند.");
        } else if (actual.transport == NetworkRoute.Transport.MOBILE && !mobilePermissions()) {
            autoStatus.setText("برای تشخیص نت خط، مجوز تلفن و موقعیت دقیق را بدهید.");
        } else {
            autoStatus.setText("در انتظار یکی از مسیرهای باقی‌مانده. پس از تغییر تنظیمات گوشی به برنامه برگردید.");
        }
        updateMonitorInfo();
    }

    private void runMonitor() {
        if (busy()) return;
        if (engine.monitor.id().isEmpty()) { toast("ابتدا فهرست مبنا را با VPN دریافت کنید."); return; }
        MonitorPlan.Route route = selectedRoute();
        if (route == null) return;
        if (route.mobile() && !mobilePermissions()) {
            requestMobilePermissions();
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
        if (route == null) return;
        if ("done".equals(engine.monitor.status(route))) { toast("این مرحله گزارش کامل دارد."); return; }
        engine.monitor.mark(route, "skipped", "");
        updateMonitorInfo();
        scheduleAuto(600);
    }

    private void openMonitorReport() {
        String id = engine.monitor.id();
        if (id.isEmpty()) return;
        MonitorPlan.Route route = selectedRoute();
        if (route == null) return;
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

    private void showPageHelp() {
        LinearLayout fields = dialogFields();
        if (screen == 0) {
            section(fields, "هسته و اتصال", "هسته را از ناشر مشخص نصب یا به‌روز کنید. از منوی کانفیگ می‌توانید درخواست واقعی از داخل تونل بفرستید یا VPN گوشی را فعال کنید.");
            section(fields, "مدیریت منابع", "منابع را با نام یا نشانی پیدا کنید. منبع پیش‌فرض را می‌توانید غیرفعال و دوباره فعال کنید. منابع افزوده‌شده قابل حذف هستند.");
            section(fields, "بررسی دسترسی", "آزمون را با VPN خاموش و روشن تکرار کنید. خطای DNS، TLS یا پاسخ HTTP در جزئیات منبع دیده می‌شود. در دسترس بودن فقط از یک مسیر می‌تواند نشانهٔ محدودیت همان شبکه باشد.");
            section(fields, "مسیر داخلی و ویجت", "پروکسی SOCKS5 یا HTTP را وارد کنید و PX را بزنید. ویجت دو پرچم جدا دارد. خود ویجت یا سطر IP بالای برنامه را لمس کنید تا تازه شود.");
        } else if (screen == 1) {
            section(fields, "خواندن نتایج", "رنگ هر ردیف نوع آن را نشان می‌دهد. پاسخ‌های موفق بالاتر می‌آیند. ترتیب ارائه‌دهنده، نتیجه‌ها را در هر گروه بر پایهٔ تأخیر مرتب می‌کند.");
            section(fields, "بازکردن، کپی و ذخیره", "یک بار لمس، گزینه‌های تلگرام و کلاینت‌ها را باز می‌کند. نگه‌داشتن انگشت، جزئیات فنی را نشان می‌دهد. خروجی نشست در پوشهٔ دانلود ذخیره می‌شود.");
            section(fields, "دریافت و تأخیر", "از منوی یک نتیجه، آزمون مفصل را باز کنید. پروکسی‌های تونل‌پذیر با دانلود ۵۱۲ کیبی‌بایت آزمایش می‌شوند. برای کانفیگ‌ها، پس از اتصال در کلاینت، مسیر فعال گوشی را بسنجید.");
        } else if (screen == 2) {
            section(fields, "انتخاب منابع", "نوع‌ها را در سربرگ بعدی فعال کنید. در این صفحه فهرست منابع را بر اساس هر نوع فیلتر کنید و نشانی‌های دلخواه را علامت بزنید.");
            section(fields, "پایش مضاعف خودکار", "وضعیت VPN، شبکهٔ Wi‑Fi، نسل و اپراتور را انتخاب کنید. هنگام دسترسی به VPN فهرست مبنا دریافت می‌شود. هر مرحله پس از تشخیص مسیر آغاز می‌شود.");
            section(fields, "تغییر مسیر و گزارش‌ها", "برای تغییر VPN، سیم‌کارت یا نسل شبکه، از تنظیمات گوشی استفاده کنید و برگردید. آزمون شروع‌شده در پس‌زمینه ادامه می‌یابد. برای فعال شدن مرحلهٔ بعدی برنامه باید باز باشد.");
        } else {
            section(fields, "انتخاب نوع", "برای هر پروتکل یک ردیف مستقل وجود دارد. فقط نتیجه‌های نوع‌های انتخاب‌شده وارد نشست پایش یا به‌روزرسانی می‌شوند.");
            section(fields, "هدف ۴۰۰ منبع برای هر نوع", "عدد کنار هر نوع شمار نشانی‌های فعال شناخته‌شده است. اگر کمتر از ۴۰۰ باشد کمبود همان‌جا نمایش داده می‌شود. از تنظیمات می‌توانید منابع تازه اضافه کنید.");
            section(fields, "انتخاب ریز منابع", "پس از انتخاب نوع‌ها، دکمهٔ انتخاب منابع را بزنید و تنها نشانی‌هایی را علامت بزنید که می‌خواهید دریافت شوند.");
        }
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("راهنمای " + pages[screen].getText())
                .setView(scrollForm(fields)).setPositiveButton("متوجه شدم", null).show();
        if (dialog.getWindow() != null) dialog.getWindow().setBackgroundDrawable(box(theme.panel, theme.border, 0));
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

    private List<ProxySources.Feed> enabledFeeds() {
        List<ProxySources.Feed> enabled = new ArrayList<>();
        for (ProxySources.Feed feed : feeds) if (!disabledSources.contains(sourceKey(feed))) enabled.add(feed);
        return enabled;
    }

    private List<ProxySources.Feed> relevantFeeds() {
        List<ProxySources.Feed> eligible = new ArrayList<>();
        for (ProxySources.Feed feed : enabledFeeds()) if (engine.sources.relevant(feed, selectedTypes)) eligible.add(feed);
        return eligible;
    }

    private List<ProxySources.Feed> selectedFeeds() {
        List<ProxySources.Feed> chosen = new ArrayList<>();
        for (ProxySources.Feed feed : relevantFeeds()) if (selectedSources.contains(sourceKey(feed))) chosen.add(feed);
        return chosen;
    }

    private List<ProxySources.Feed> visibleFeeds() {
        List<ProxySources.Feed> choices = relevantFeeds();
        if (!sourceFilter.isEmpty()) {
            Set<String> group = Collections.singleton(sourceFilter);
            choices.removeIf(feed -> !engine.sources.relevant(feed, group));
        }
        return choices;
    }

    private void showSourceChoices() {
        showMonitor = false;
        rebuildFeedChecks();
        show();
    }

    private void rebuildFeedChecks() {
        if (feedList == null || screen != 2 || showMonitor) return;
        List<String> types = new ArrayList<>();
        types.add("");
        for (String type : SeasonEntry.TYPES) if (selectedTypes.contains(type)) types.add(type);
        if (!types.equals(visibleSourceTypes)) {
            visibleSourceTypes = types;
            if (!types.contains(sourceFilter)) sourceFilter = "";
            String[] labels = types.stream().map(type -> type.isEmpty() ? "همهٔ نوع‌های انتخابی" : left(type)).toArray(String[]::new);
            sourceTypes.setAdapter(spinnerRows(labels));
            sourceTypes.setSelection(types.indexOf(sourceFilter));
        }
        feedList.removeAllViews();
        for (ProxySources.Feed feed : visibleFeeds()) {
            CheckBox check = checkBox(feed.name + "  ·  " + feedType(feed.format), selectedSources.contains(sourceKey(feed)));
            check.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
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
        for (ProxySources.Feed feed : visibleFeeds()) {
            if (value) selectedSources.add(sourceKey(feed));
            else selectedSources.remove(sourceKey(feed));
        }
        saveSelection();
        rebuildFeedChecks();
        showSelection();
    }

    private void showSelection() {
        if (selectionSummary != null) {
            selectionSummary.setText(digits(selectedFeeds().size()) + " منبع انتخابی از " + digits(relevantFeeds().size())
                    + " منبع مرتبط · " + digits(selectedTypes.size()) + " نوع · تا ۵۰۰ رکورد از هر منبع");
        }
        if (typeSummary != null) typeSummary.setText(digits(selectedTypes.size()) + " نوع انتخابی · کمبود هر نوع کنار نام آن آمده است.");
        if (catalogSummary != null) catalogSummary.setText(digits(enabledFeeds().size()) + " منبع فعال از " + digits(feeds.size()) + " منبع");
    }

    private String sourceKey(ProxySources.Feed feed) { return SourceBook.key(feed); }

    private void saveSelection() {
        settings.edit().putStringSet("selectedSources", new HashSet<>(selectedSources)).apply();
    }

    private void manageSources() {
        LinearLayout form = dialogFields();
        EditText search = input("نام، نشانی یا نوع منبع", "", InputType.TYPE_CLASS_TEXT);
        search.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        TextView summary = fa("", 12);
        ListView sources = new ListView(this);
        sources.setDividerHeight(dp(1));
        List<ProxySources.Feed> displayed = new ArrayList<>();
        BaseAdapter sourceRows = new BaseAdapter() {
            @Override public int getCount() { return displayed.size(); }
            @Override public Object getItem(int i) { return displayed.get(i); }
            @Override public long getItemId(int i) { return i; }

            @Override public View getView(int i, View convert, ViewGroup parent) {
                ProxySources.Feed feed = displayed.get(i);
                TextView text = convert == null ? fa("", 13) : (TextView) convert;
                text.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
                text.setPadding(dp(9), dp(8), dp(9), dp(8));
                text.setLineSpacing(dp(2), 1f);
                boolean enabled = !disabledSources.contains(sourceKey(feed));
                text.setText(bidiProvider(feed.name) + "  ·  " + (enabled ? "فعال" : "غیرفعال")
                        + "\n" + left(feed.url) + "\n" + sourceBadge(feed));
                text.setTextColor(enabled ? theme.text : theme.muted);
                return text;
            }
        };
        sources.setAdapter(sourceRows);
        Runnable rebuild = () -> {
            String query = search.getText().toString().trim().toLowerCase(Locale.ROOT);
            displayed.clear();
            for (ProxySources.Feed feed : feeds) {
                String terms = feed.name + " " + feed.url + " " + engine.sources.types(feed) + " " + sourceBadge(feed);
                if (terms.toLowerCase(Locale.ROOT).contains(query)) displayed.add(feed);
            }
            displayed.sort(Comparator.comparing((ProxySources.Feed feed) -> feed.name, String.CASE_INSENSITIVE_ORDER));
            summary.setText(digits(displayed.size()) + " منبع در فهرست. برای جزئیات و تغییر وضعیت روی منبع بزنید.");
            sourceRows.notifyDataSetChanged();
        };
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) { rebuild.run(); }
            @Override public void afterTextChanged(Editable value) { }
        });
        sources.setOnItemClickListener((parent, view, position, id) -> sourceInfo(displayed.get(position), rebuild));
        add(form, search, 3);
        add(form, summary, 5);
        int height = Math.min(420, Math.max(175, getResources().getConfiguration().screenHeightDp - 260));
        form.addView(sources, new LinearLayout.LayoutParams(-1, dp(height)));
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("مدیریت منابع").setView(form)
                .setPositiveButton("بستن", null).setNeutralButton("افزودن…", (d, w) -> customSource()).create();
        dialog.show();
        if (dialog.getWindow() != null) dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        rebuild.run();
    }

    private String sourceBadge(ProxySources.Feed feed) {
        String key = sourceKey(feed);
        String direct = engine.checks.getString("direct:" + key, "");
        String vpn = engine.checks.getString("vpn:" + key, "");
        if (direct.startsWith("مسیر فعلی") && vpn.startsWith("در دسترس")) return "با VPN در دسترس";
        String report = engine.checks.getString(key, "");
        int end = report.indexOf('\n');
        return report.isEmpty() ? "ارتباط بررسی نشده" : end < 0 ? report : report.substring(0, end);
    }

    private void sourceInfo(ProxySources.Feed feed, Runnable refresh) {
        String key = sourceKey(feed);
        List<String> types = new ArrayList<>(engine.sources.types(feed));
        Collections.sort(types);
        String coverage = types.isEmpty() ? "نوع پس از دریافت فهرست مشخص می‌شود."
                : String.join("، ", types.stream().map(MainActivity::left).toArray(String[]::new));
        String direct = engine.checks.getString("direct:" + key, "هنوز بررسی نشده");
        String vpn = engine.checks.getString("vpn:" + key, "هنوز بررسی نشده");
        boolean enabled = !disabledSources.contains(key);
        LinearLayout fields = dialogFields();
        add(fields, information(left(feed.url)), 2);
        add(fields, information(coverage), 6);
        section(fields, "بدون VPN", direct);
        section(fields, "با VPN", vpn);
        add(fields, button("آزمون ارتباط این منبع", () -> diagnose(Collections.singletonList(feed))), 7);
        add(fields, button("کپی نشانی", () -> copy(feed.url)), 5);
        AlertDialog.Builder dialog = new AlertDialog.Builder(this).setTitle(feed.name).setView(scrollForm(fields))
                .setPositiveButton(enabled ? "غیرفعال‌کردن" : "فعال‌کردن", (d, w) -> {
                    if (enabled) disabledSources.add(key);
                    else disabledSources.remove(key);
                    saveCatalogChange();
                    refresh.run();
                }).setNegativeButton("بستن", null);
        if (customKeys.contains(key)) dialog.setNeutralButton("حذف منبع", (d, w) -> removeCustom(feed, refresh));
        dialog.show();
    }

    private void removeCustom(ProxySources.Feed feed, Runnable refresh) {
        try {
            JSONArray originals = new JSONArray(settings.getString("customFeeds", "[]"));
            JSONArray edited = new JSONArray();
            for (int i = 0; i < originals.length(); i++) {
                JSONObject row = originals.getJSONObject(i);
                if (feed.url.equals(row.optString("url")) && feed.format.equals(row.optString("format"))) continue;
                edited.put(row);
            }
            settings.edit().putString("customFeeds", edited.toString()).apply();
            String key = sourceKey(feed);
            customKeys.remove(key);
            disabledSources.remove(key);
            selectedSources.remove(key);
            feeds.remove(feed);
            saveSelection();
            saveCatalogChange();
            refresh.run();
        } catch (Exception failure) {
            toast("فهرست منابع ذخیره نشد.");
        }
    }

    private void saveCatalogChange() {
        settings.edit().putStringSet("disabledSources", new HashSet<>(disabledSources)).apply();
        rebuildFeedChecks();
        rebuildTypes();
        showSelection();
    }

    private void diagnose(List<ProxySources.Feed> targets) {
        if (busy()) { toast("یک عملیات در حال اجراست."); return; }
        if (targets.isEmpty()) { toast("برای آزمون دست‌کم یک منبع فعال انتخاب کنید."); return; }
        ensureNotifications();
        engine.diagnose(targets, relay());
    }

    private void setScreen(int page) {
        int previous = screen;
        screen = page;
        if (page == 3) rebuildTypes();
        if (page == 2 && !showMonitor) rebuildFeedChecks();
        show();
        if (previous == page) return;
        View shown = page == 0 ? settingsScreen : page == 1 ? resultsScreen : page == 2 ? sourceScreen : typesScreen;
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
        relaySwitch.setBackground(touch(relayOn ? theme.accent : theme.raised, theme.border, 30));
        showIp();
        for (int i = 0; i < pages.length; i++) style(pages[i], i == screen);
        helpButton.setContentDescription("راهنمای " + pages[screen].getText());
        providerSort.setText(sortProvider ? "ترتیب  ·  ارائه‌دهنده" : "ترتیب  ·  پینگ");
        style(providerSort, false);
        style(update, true);
        banner.setBackground(box(theme.panel, theme.border, 0));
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
        typesScreen.setVisibility(screen == 3 ? View.VISIBLE : View.GONE);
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
        List<ProxySources.Feed> selected = selectedFeeds();
        if (selected.isEmpty() || selectedTypes.isEmpty()) {
            toast("حداقل یک منبع و یک نوع را انتخاب کنید.");
            return;
        }
        setScreen(1);
        ensureNotifications();
        engine.collect(selected, new HashSet<>(selectedTypes), relay(), false);
    }

    private boolean needNotificationPermission() {
        return Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED && !settings.getBoolean("askedNotifications", false);
    }

    private void ensureNotifications() {
        if (needNotificationPermission()) {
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
        if (CoreProfiles.supports(entry)) {
            option(choices, actions, "آزمون واقعی با هستهٔ داخلی", () -> runCore(entry, false));
            option(choices, actions, "اتصال VPN در همین برنامه", () -> runCore(entry, true));
        }
        if (entry.proxy != null && entry.proxy.kind != ProxyEntry.Kind.WEB) {
            option(choices, actions, "آزمون مفصل سرعت و تأخیر", () -> openSpeed(entry));
        } else {
            option(choices, actions, "آزمون سرعت مسیر فعال گوشی", () -> openSpeed(null));
        }
        option(choices, actions, "روش ورود دستی", () -> manualImport(entry, null));
        new AlertDialog.Builder(this).setTitle("استفاده از " + entry.type)
                .setItems(choices.toArray(new String[0]), (dialog, i) -> actions.get(i).run())
                .setNegativeButton("بستن", null).show();
    }

    private void showCoreState() {
        if (coreInfo == null || coreStop == null) return;
        String version = new CoreFiles(this).installed();
        CoreTunnel.State core = CoreTunnel.state(this);
        coreInfo.setText(version.isEmpty() ? "هستهٔ داخلی هنوز نصب نشده است."
                : left("sing-box-lx " + version) + "\n" + core.message);
        coreStop.setVisibility(core.active() ? View.VISIBLE : View.GONE);
        if (core.active() || core.phase.equals("done") || core.phase.equals("error")) {
            message = core.message;
            if (status != null) status.setText(core.message.replace('\n', ' '));
        }
    }

    private void manageCore() {
        if (coreTransfer != null) { toast("یک عملیات هسته در جریان است."); return; }
        CoreFiles files = new CoreFiles(this);
        String version = files.installed();
        LinearLayout form = dialogFields();
        section(form, "هستهٔ اتصال و آزمون", version.isEmpty() ? "فعلاً هسته نصب نشده است."
                : "نسخهٔ نصب‌شده  " + left(version));
        List<String> types = new ArrayList<>(CoreProfiles.types());
        Collections.sort(types);
        add(form, information(String.join("، ", types.stream().map(MainActivity::left).toArray(String[]::new))), 6);
        add(form, information("بستهٔ رسمی از GitHub دریافت می‌شود. نصب پس از بررسی SHA‑256 و سازگاری انجام می‌شود. نسخهٔ نصب‌شده تا پایان بررسی در دسترس است."), 6);
        AlertDialog settingsDialog = new AlertDialog.Builder(this).setTitle("مدیریت هسته")
                .setView(scrollForm(form)).setNegativeButton("بستن", null)
                .setPositiveButton("بررسی به‌روزرسانی", (dialog, button) -> checkCoreVersion()).create();
        if (version.isEmpty()) {
            add(form, button("دانلود نسخهٔ پیشنهادی", () -> {
                settingsDialog.dismiss();
                try { confirmCore(CoreFiles.recommended()); }
                catch (Exception invalid) { toast("مشخصات نسخهٔ پیشنهادی معتبر نیست."); }
            }), 6);
            add(form, button("نصب نسخهٔ پیشنهادی از فایل", () -> {
                settingsDialog.dismiss();
                Intent open = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE);
                try { startActivityForResult(open, 106); }
                catch (ActivityNotFoundException missing) { toast("انتخابگر فایل در دسترس نیست."); }
            }), 5);
        }
        settingsDialog.show();
    }

    private void checkCoreVersion() {
        if (coreTransfer != null) return;
        CoreFiles task = new CoreFiles(this);
        coreTransfer = task;
        AlertDialog progress = new AlertDialog.Builder(this).setTitle("بررسی هسته")
                .setMessage("در حال دریافت اطلاعات انتشار از GitHub…")
                .setNegativeButton("لغو", (dialog, button) -> task.cancel()).create();
        progress.setOnCancelListener(dialog -> task.cancel());
        progress.show();
        NetworkScope.threads("naghola-core-releases").newThread(() -> {
            CoreFiles.Release value = null;
            try { value = task.latest(); } catch (Exception ignored) { }
            CoreFiles.Release result = value;
            runOnUiThread(() -> {
                if (coreTransfer != task) return;
                coreTransfer = null;
                boolean display = progress.isShowing() && !isFinishing() && !isDestroyed();
                progress.dismiss();
                if (!display) return;
                String current = task.installed();
                if (result == null) toast("دریافت اطلاعات انتشار انجام نشد.");
                else if (!current.isEmpty() && CoreFiles.compare(result.version, current) <= 0) toast("هستهٔ نصب‌شده به‌روز است.");
                else confirmCore(result);
            });
        }).start();
    }

    private void confirmCore(CoreFiles.Release release) {
        String volume = String.format(Locale.ROOT, "%.1f MiB", release.size / 1048576.0);
        new AlertDialog.Builder(this).setTitle("دریافت هستهٔ " + left(release.version))
                .setMessage("حجم بسته  " + left(volume) + "\nپس از بررسی، نسخه فقط برای معماری دستگاه نصب می‌شود.")
                .setPositiveButton("دریافت و نصب", (dialog, button) -> downloadCore(release, null))
                .setNegativeButton("انصراف", null).show();
    }

    private void downloadCore(CoreFiles.Release release, Uri local) {
        if (coreTransfer != null) return;
        CoreFiles task = new CoreFiles(this);
        coreTransfer = task;
        LinearLayout form = dialogFields();
        TextView text = information("در حال اتصال به ناشر…");
        add(form, text, 4);
        ProgressBar download = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        download.setMax(100);
        add(form, download, 6);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("دریافت هسته").setView(form)
                .setNegativeButton("لغو", (window, button) -> task.cancel()).create();
        dialog.setOnCancelListener(window -> task.cancel());
        dialog.show();
        NetworkScope.threads("naghola-core-download").newThread(() -> {
            String error = null;
            try {
                task.install(release, size -> runOnUiThread(() -> {
                    if (!dialog.isShowing()) return;
                    int percent = (int) (size * 100 / release.size);
                    download.setProgress(percent);
                    text.setText(percent >= 99 ? "در حال بررسی و آماده‌سازی کتابخانه…" : digits(percent) + "٪ دریافت شد");
                }), local);
            } catch (Exception failed) { error = failed.getMessage(); if (error == null) error = "download"; }
            String failure = error;
            runOnUiThread(() -> {
                if (coreTransfer != task) return;
                coreTransfer = null;
                boolean display = dialog.isShowing() && !isFinishing() && !isDestroyed();
                dialog.dismiss();
                if (!display) return;
                showCoreState();
                if (failure == null) {
                    toast("هسته نصب شد و در اجرای بعدی هسته استفاده می‌شود.");
                } else if (failure.equals("bindings")) toast("این انتشار با رابط این نسخه سازگار نیست. هستهٔ قبلی نگه داشته شد.");
                else if (failure.equals("low-storage")) toast("فضای کافی برای دریافت و بررسی هسته وجود ندارد.");
                else if (failure.equals("checksum")) toast("صحت بسته تأیید نشد.");
                else toast("دریافت یا نصب هسته کامل نشد.");
            });
        }).start();
    }

    private void manualCore() {
        LinearLayout fields = dialogFields();
        EditText payload = new EditText(this);
        payload.setMinLines(4);
        payload.setMaxLines(8);
        payload.setGravity(Gravity.TOP | Gravity.LEFT);
        payload.setHint("لینک کانفیگ یا متن فایل");
        payload.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        payload.setTextDirection(View.TEXT_DIRECTION_LTR);
        add(fields, payload, 4);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("کانفیگ دلخواه")
                .setView(scrollForm(fields)).setPositiveButton("آزمون", null)
                .setNeutralButton("اتصال VPN", null).setNegativeButton("بستن", null).create();
        dialog.setOnShowListener(d -> {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> manualNode(dialog, payload, false));
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> manualNode(dialog, payload, true));
        });
        dialog.show();
    }

    private void manualNode(AlertDialog dialog, EditText field, boolean connect) {
        String raw = field.getText().toString().trim();
        try {
            if (raw.length() > SeasonSources.MAX_CONFIG_BYTES) throw new IllegalArgumentException();
            SeasonEntry entry;
            if (raw.startsWith("[Interface]")) entry = SeasonEntry.config("WireGuard","WireGuard","",0,"",raw,"conf","",false);
            else if (raw.matches("(?smi).*^\\s*remote\\s+\\S+.*")) {
                entry = SeasonEntry.config("OpenVPN","OpenVPN","",0,"",raw,"ovpn","",false);
            } else entry = SeasonSources.parseShare(raw, "کانفیگ دستی");
            JSONObject node = CoreProfiles.outbound(entry, raw);
            dialog.dismiss();
            confirmCoreRun(node, entry.type, connect);
        } catch (Exception failure) { field.setError("قالب، پروتکل یا فیلدهای کانفیگ قابل استفاده نیست."); }
    }

    private void runCore(SeasonEntry entry, boolean connect) {
        if (!entry.fileUrl.isEmpty()) {
            AlertDialog progress = new AlertDialog.Builder(this).setTitle("دریافت کانفیگ")
                    .setMessage("در حال دریافت فایل برای هسته…").setNegativeButton("لغو", null).create();
            progress.show();
            NetworkScope io = new NetworkScope();
            Relay path = relay();
            progress.setOnDismissListener(dialog -> io.close());
            NetworkScope.threads("naghola-core-profile").newThread(() -> {
                JSONObject node = null;
                try (NetworkScope request = io) {
                    String file = request.text(entry.fileUrl, SeasonSources.MAX_CONFIG_BYTES + 1, 6500, path);
                    if (file.length() <= SeasonSources.MAX_CONFIG_BYTES) node = CoreProfiles.outbound(entry, file);
                } catch (Exception ignored) { }
                JSONObject ready = node;
                runOnUiThread(() -> {
                    if (!progress.isShowing() || isDestroyed() || isFinishing()) return;
                    progress.dismiss();
                    if (ready == null) toast("فایل قابل استفاده در هسته دریافت نشد.");
                    else confirmCoreRun(ready, entry.type, connect);
                });
            }).start();
        } else {
            try { confirmCoreRun(CoreProfiles.outbound(entry, entry.payload), entry.type, connect); }
            catch (Exception failure) { toast("این قالب یا گزینه‌های پیکربندی در هسته پشتیبانی نمی‌شوند."); }
        }
    }

    private void confirmCoreRun(JSONObject node, String type, boolean connect) {
        if (new CoreFiles(this).installed().isEmpty()) { manageCore(); return; }
        if (busy() || CoreTunnel.state(this).active()) { toast("ابتدا اتصال یا آزمون فعال را متوقف کنید."); return; }
        if (!connect) {
            new AlertDialog.Builder(this).setTitle("آزمون از داخل " + left(type))
                    .setMessage("ابتدا یک درخواست HTTPS از داخل تونل فرستاده می‌شود. با گزینهٔ سرعت، نمونهٔ دانلود ۵۱۲ کیبی‌بایتی هم دریافت می‌شود.")
                    .setPositiveButton("آزمون و سرعت", (dialog, button) -> launchCore(node, false, true))
                    .setNeutralButton("فقط آزمون", (dialog, button) -> launchCore(node, false, false))
                    .setNegativeButton("انصراف", null).show();
            return;
        }
        new AlertDialog.Builder(this).setTitle("اتصال VPN با " + left(type))
                .setMessage("پس از اجازهٔ اندروید، ترافیک گوشی از کانفیگ انتخابی عبور می‌کند. برای قطع از اعلان یا تنظیمات برنامه استفاده کنید.")
                .setPositiveButton("بررسی و اتصال", (dialog, button) -> {
                    Intent permission = VpnService.prepare(this);
                    if (permission == null) launchCore(node, true, false);
                    else { pendingCore = node; startActivityForResult(permission, 105); }
                }).setNegativeButton("انصراف", null).show();
    }

    private void launchCore(JSONObject profile, boolean connect, boolean speed) {
        if (busy() || CoreTunnel.state(this).active()) { toast("ابتدا اتصال یا آزمون فعال را متوقف کنید."); return; }
        try {
            CoreTunnel.run(this, profile, connect, speed);
            ensureNotifications();
            toast(connect ? "راه‌اندازی و آزمون VPN آغاز شد." : "آزمون واقعی آغاز شد. نتیجه در وضعیت دیده می‌شود.");
        } catch (RuntimeException denied) { toast("اندروید اجازهٔ اجرا نداد."); }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent response) {
        super.onActivityResult(requestCode, resultCode, response);
        if (requestCode == 105) {
            JSONObject profile = pendingCore;
            pendingCore = null;
            if (resultCode == RESULT_OK && profile != null) launchCore(profile, true, false);
        } else if (requestCode == 106 && resultCode == RESULT_OK && response != null && response.getData() != null) {
            try {
                CoreFiles.Release release = CoreFiles.recommended();
                new AlertDialog.Builder(this).setTitle("بررسی فایل هسته")
                        .setMessage("فایل انتخاب‌شده باید بستهٔ اصلی نسخهٔ " + left(release.version) + " باشد.")
                        .setPositiveButton("بررسی و نصب", (d, w) -> downloadCore(release, response.getData()))
                        .setNegativeButton("انصراف", null).show();
            } catch (Exception invalid) { toast("مشخصات انتشار معتبر نیست."); }
        }
    }

    private void openSpeed(SeasonEntry entry) {
        ProxyEntry candidate = entry == null ? null : entry.proxy;
        boolean canDownload = candidate == null || ProxyProbe.supportsSpeed(candidate);
        LinearLayout fields = dialogFields();
        String explanation = candidate == null
                ? "مسیر فعال گوشی سنجیده می‌شود. برای سنجش VPN، ابتدا در کلاینت مربوط وصل شوید."
                : canDownload ? "سه نمونهٔ تأخیر و دانلود ۵۱۲ کیبی‌بایت از طریق همین پراکسی اندازه‌گیری می‌شود."
                : "سه نمونهٔ تأخیر پیام تلگرام سنجیده می‌شود. MTProto دانلود عمومی را پشتیبانی نمی‌کند.";
        section(fields, candidate == null ? "مسیر فعال گوشی" : left(entry.type), explanation);
        TextView result = information("برای شروع، اندازه‌گیری را بزنید.");
        add(fields, result, 8);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("آزمون سرعت و تأخیر")
                .setView(scrollForm(fields)).setPositiveButton("اندازه‌گیری", null).setNegativeButton("بستن", null).create();
        dialog.setOnDismissListener(window -> {
            if (speedTransfer != null) speedTransfer.close();
            speedTransfer = null;
        });
        dialog.setOnShowListener(window -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            NetworkRoute route = NetworkRoute.read(this, false);
            if (route.network == null) { result.setText("ابتدا اینترنت را وصل کنید."); return; }
            if (speedTransfer != null) return;
            NetworkScope io = new NetworkScope();
            speedTransfer = io;
            io.bind(route.network);
            Relay configured = relay();
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
            result.setText("در حال اندازه‌گیری…");
            NetworkScope.threads("naghola-speed").newThread(() -> {
                String direct = speedReport(io, candidate, null, canDownload);
                String via = configured == null ? "" : speedReport(io, candidate, configured, canDownload);
                io.close();
                runOnUiThread(() -> {
                    if (!dialog.isShowing() || speedTransfer != io) return;
                    speedTransfer = null;
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                    if (!route.unchanged(NetworkRoute.read(this, false), false)) {
                        result.setText("شبکه در طول اندازه‌گیری تغییر کرد. آزمون را تکرار کنید.");
                        return;
                    }
                    result.setText("مسیر فعال گوشی\n" + direct + (via.isEmpty() ? "" : "\n\nبا پراکسی داخلی\n" + via));
                });
            }).start();
        }));
        dialog.show();
    }

    private static String speedReport(NetworkScope io, ProxyEntry candidate, Relay path, boolean canDownload) {
        String report = "سه نمونهٔ تأخیر  " + left(SpeedTest.latency(io, candidate, path)) + "\n";
        if (!canDownload) return report.trim();
        try { return report + "سرعت دریافت  " + left(SpeedTest.download(io, candidate, path).replace("\n", "   ·   ")); }
        catch (Exception failed) { return report + "دانلود نمونه کامل نشد."; }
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
        for (TextView info : staticInfo) {
            info.setBackground(box(theme.panel, theme.border, 0));
            info.setTextColor(theme.muted);
        }
        wifiMode.setBackground(box(theme.panel, theme.border, 0));
        wifiMode.setButtonTintList(ColorStateList.valueOf(theme.accent));
        for (TextView button : buttons) style(button, false);
        rebuildFeedChecks();
        rebuildTypes();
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
                "CONNECT", "HTTPS", "MTJSON", "WGFILE", "OVPNFILE", "VPNGATE", "VPNDIRECTORY", "WEB"};
        Spinner mode = spinner(formats);
        EditText name = input("نام منبع", "", InputType.TYPE_CLASS_TEXT);
        EditText url = input("آدرس HTTPS", "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        url.setTextDirection(View.TEXT_DIRECTION_LTR);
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
                    if (existing.url.equals(added.url)) {
                        url.setError("این منبع در فهرست هست.");
                        return;
                    }
                }
                JSONArray existing = new JSONArray(settings.getString("customFeeds", "[]"));
                existing.put(new JSONObject().put("name", title).put("url", address).put("format", format));
                settings.edit().putString("customFeeds", existing.toString()).apply();
                feeds.add(added);
                customKeys.add(sourceKey(added));
                selectedSources.add(sourceKey(added));
                saveSelection();
                rebuildFeedChecks();
                rebuildTypes();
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
        selection.setAdapter(spinnerRows(options));
        selection.setMinimumHeight(dp(43));
        return selection;
    }

    private ArrayAdapter<String> spinnerRows(String[] options) {
        ArrayAdapter<String> items = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, options) {
            @Override public View getView(int position, View convert, ViewGroup container) {
                return aligned(super.getView(position, convert, container));
            }

            @Override public View getDropDownView(int position, View convert, ViewGroup container) {
                return aligned(super.getDropDownView(position, convert, container));
            }

            private View aligned(View view) {
                view.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
                if (view instanceof TextView) ((TextView) view).setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
                return view;
            }
        };
        items.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        return items;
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
            body.setBackground(touch(theme.panel, theme.border, 0));
            stripe.setBackground(box(tint, Color.TRANSPARENT, 2));
            label.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
            label.setText(entry.label);
            label.setTextColor(theme.text);
            tag.setText(entry.type + "  ·  " + bidiProvider(entry.source));
            tag.setTextColor(tint);
            boolean dual = season != null && season.withRelay;
            direct.setText((dual ? "مستقیم  " : "") + timing(entry.direct));
            proxied.setText("پروکسی  " + timing(entry.via));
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

    private static String timing(long ms) {
        return ms > 0 ? left(SeasonEntry.display(ms)) : SeasonEntry.display(ms);
    }

    private static String left(String value) { return "\u2066" + value + "\u2069"; }

    private static String bidiProvider(String value) {
        return android.text.BidiFormatter.getInstance(false).unicodeWrap(value);
    }

    private static String digits(int count) {
        String number = Integer.toString(count);
        StringBuilder translated = new StringBuilder(number.length());
        for (int i = 0; i < number.length(); i++) translated.append((char) ('۰' + number.charAt(i) - '0'));
        return translated.toString();
    }

    private CheckBox checkBox(String title, boolean checked) {
        CheckBox option = new CheckBox(this);
        option.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        option.setTextDirection(View.TEXT_DIRECTION_RTL);
        option.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        option.setMinHeight(dp(41));
        option.setTextSize(13);
        option.setTextColor(theme.text);
        option.setText(title);
        option.setButtonTintList(ColorStateList.valueOf(theme.accent));
        option.setPadding(dp(5), 0, dp(7), 0);
        option.setBackground(box(theme.panel, theme.border, 0));
        option.setChecked(checked);
        return option;
    }

    private TextView information(String text) {
        TextView view = fa(text, 13);
        view.setTextColor(theme.muted);
        view.setLineSpacing(dp(3), 1f);
        view.setPadding(dp(10), dp(8), dp(10), dp(8));
        view.setBackground(box(theme.panel, theme.border, 0));
        if (buildingScreen) staticInfo.add(view);
        return view;
    }

    private void section(LinearLayout parent, String title, String detail) {
        TextView heading = fa(title, 15);
        heading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        add(parent, heading, 12);
        add(parent, information(detail), 4);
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
        result.setMinimumHeight(dp(38));
        result.setPadding(dp(6), dp(6), dp(6), dp(6));
        result.setElevation(dp(2));
        if (buildingScreen) buttons.add(result);
        result.setOnClickListener(view -> action.run());
        style(result, false);
        return result;
    }

    private void style(TextView button, boolean selected) {
        button.setBackground(touch(selected ? theme.accent : theme.panel, theme.border, 32));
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
