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

    private static final Theme LIGHT = new Theme(0xfff0f3f5,0xffffffff,0xffe4edf0,
            0xffb3c5cd,0xff096351,0xff162a32,0xff405d62,0xffffffff);

    private Theme chooseTheme(){
        int mode=settings.getInt("themeMode",0);
        int night=getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
        if(mode==2 || mode==0 && night!=android.content.res.Configuration.UI_MODE_NIGHT_YES)return LIGHT;
        return relayOn?RED:GREEN;
    }

    private final List<ProxySources.Feed> feeds = new ArrayList<>();
    private final Set<String> selectedSources = new HashSet<>();
    private final Set<String> selectedTypes = new HashSet<>();
    private final Set<String> disabledSources = new HashSet<>();
    private final Set<String> customKeys = new HashSet<>();
    private final List<TextView> buttons = new ArrayList<>();
    private final List<TextView> staticInfo = new ArrayList<>();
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
    private final Runnable refreshRoute = () -> { syncIp(false); refreshLog(); };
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
    private String pendingIdentity="";
    private TextView coreInfo;
    private TextView coreStop;
    private boolean coreReceiverRegistered;
    private final BroadcastReceiver coreReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { showCoreState();refreshRows();syncIp(true); }
    };

    private LinearLayout root, resultsScreen, sourceScreen, settingsScreen, typesScreen, typesList, updatePanel, monitorPanel, feedList, legend;
    private SwipePager content;
    private FrameLayout resultArea;
    private final TextView[] pages = new TextView[5];
    private LinearLayout logScreen;
    private TextView logText, resume, quick, regionButton;
    private String selectedRegion="";
    private float fontScale=1f;
    private UiText language;
    private boolean buildingScreen;
    private int routeRole;
    private CheckBox directPath, vpnPath, repeated, isolated;
    private Runnable pendingSurvey;
    private Spinner monitorDuration;
    private EditText personalCap, personalGoal;
    private TelegramSession telegram;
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
        language=new UiText(this,settings.getString("appLanguage","fa"));
        fontScale=settings.getInt("fontPercent",100)/100f;
        engine = ScanEngine.get(this);
        store = engine.store;
        ipSnapshot = IpStatus.saved(this);
        sortProvider = settings.getBoolean("sortProvider", false);
        networkManager = getSystemService(ConnectivityManager.class);
        loadSettings();
        makeScreen();
        show();
        networkIntent(getIntent());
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

    @Override protected void onNewIntent(Intent intent){
        super.onNewIntent(intent);
        networkIntent(intent);
    }

    private void networkIntent(Intent intent){
        if(intent==null||!NetworkWidget.DETAILS.equals(intent.getAction()))return;
        intent.setAction(Intent.ACTION_MAIN);
        root.post(()->{
            String details=NetworkWidget.details(this,ipSnapshot);
            showMessage("جزئیات شبکه",details,"کپی گزارش",()->copy(details));
        });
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
            String password=settings.getString("relayPassword","");
            if(!password.isEmpty()){
                SecureValues.set(this,"relayPassword",password);
                settings.edit().remove("relayPassword").apply();
            }
        }catch(Exception unavailable){}
        try {
            String host = settings.getString("relayHost", "");
            if (!host.isEmpty()) {
                savedRelay = new Relay(settings.getBoolean("relaySocks", true), host,
                        settings.getInt("relayPort", 1080), settings.getString("relayUser", ""),
                        SecureValues.get(this,"relayPassword",settings.getString("relayPassword", "")));
            }
        } catch (IllegalArgumentException failure) {
            message = "نشانی پروکسی ذخیره‌شده معتبر نیست.";
        }
        relayOn = savedRelay != null && settings.getBoolean("relayEnabled", false);
        theme = chooseTheme();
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
            refreshLog();
        }
        if(showMonitor) updateMonitorInfo();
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
        relaySwitch.setContentDescription(tr("پروکسی داخلی برنامه"));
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
        progress.setContentDescription(tr("پیشرفت به‌روزرسانی"));
        LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(-1, dp(4));
        progressParams.topMargin = dp(7);
        info.addView(progress, progressParams);
        add(root, banner, 8);
        LinearLayout sessions=row(Gravity.CENTER_VERTICAL);
        resume=button("نشست‌های قبلی",this::history);
        weighted(sessions,resume,37,0);
        quick=button("پینگ سریع",() -> {
            if(season!=null&&!busy()){ensureNotifications();engine.quick(season,relay());}
        });
        weighted(sessions,quick,37,6);
        add(root,sessions,5);

        LinearLayout navigation = row(Gravity.CENTER_VERTICAL);
        String[] labels = {"تنظیمات", "نتایج", "پایش", "نوع‌ها", "گزارش"};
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
        makeLog();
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
        LinearLayout tools=row(Gravity.CENTER_VERTICAL);
        providerSort=button("",this::toggleSort);
        regionButton=button("ریجن خروجی",() -> selectRegion(selectedRegion,code -> {selectedRegion=code;refreshRows();}));
        weighted(tools,providerSort,36,0);
        weighted(tools,regionButton,36,6);
        resultsScreen.addView(tools);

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
        monitorPanel=column();
        sourceScreen.addView(monitorPanel,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout f=column();
        monitorPanel.addView(scrollForm(f),new LinearLayout.LayoutParams(-1,-1));
        section(f,"پایش پس‌زمینه","مسیرهای موردنظر و مدت اجرا را انتخاب کنید. پیشرفت و زمان تقریبی در اعلان و برنامه دیده می‌شوند.");
        directPath=checkBox("مسیر بدون VPN",settings.getBoolean("surveyDirect",true));
        vpnPath=checkBox("مسیر با VPN",settings.getBoolean("surveyVpn",false));
        repeated=checkBox("آزمون مداوم در پس‌زمینه",settings.getBoolean("surveyRepeat",false));
        isolated=checkBox("ذخیرهٔ جداگانهٔ هر نشست",settings.getBoolean("surveySeparate",true));
        for(CheckBox option:new CheckBox[]{directPath,vpnPath,repeated,isolated})add(f,option,4);
        monitorDuration=spinner(new String[]{"5 min","15 min","30 min","1 h","2 h","4 h"});
        monitorDuration.setSelection(settings.getInt("surveyDuration",1));
        add(f,monitorDuration,5);
        add(f,button("کانفیگ VPN پایش خودکار",this::surveyProfile),5);
        CheckBox manageVpn=checkBox("روشن و خاموش کردن VPN خود برنامه",settings.getBoolean("surveyOwnVpn",false));
        add(f,manageVpn,5);
        monitorInfo=information("");
        add(f,monitorInfo,5);
        add(f,button("شروع پایش پس‌زمینه",() -> {
            if(busy()){toast("یک عملیات در حال اجراست.");return;}
            if(!directPath.isChecked()&&!vpnPath.isChecked()){toast("یک مسیر پایش انتخاب کنید.");return;}
            scanOptions(policy -> {
                settings.edit().putBoolean("surveyDirect",directPath.isChecked()).putBoolean("surveyVpn",vpnPath.isChecked())
                        .putBoolean("surveyRepeat",repeated.isChecked()).putBoolean("surveySeparate",isolated.isChecked())
                        .putInt("surveyDuration",monitorDuration.getSelectedItemPosition()).putBoolean("surveyOwnVpn",manageVpn.isChecked()).apply();
                ensureNotifications();
                int[] seconds={300,900,1800,3600,7200,14400};
                String node=manageVpn.isChecked()&&vpnPath.isChecked()?SecureValues.get(this,"survey-node",""):"";
                if(manageVpn.isChecked()&&vpnPath.isChecked()&&node.isEmpty()){toast("ابتدا کانفیگ VPN پایش را ذخیره کنید.");return;}
                Runnable survey=()->engine.background(season,selectedFeeds(),new HashSet<>(selectedTypes),fetchRelay(),relay(),
                        directPath.isChecked(),vpnPath.isChecked(),repeated.isChecked(),
                        seconds[Math.max(0,monitorDuration.getSelectedItemPosition())],isolated.isChecked(),policy,node);
                if(!node.isEmpty()) {
                    if(new CoreFiles(this).installed().isEmpty()){manageCore();return;}
                    Intent permission=VpnService.prepare(this);
                    if(permission!=null){pendingSurvey=survey;startActivityForResult(permission,107);return;}
                }
                survey.run();
            });
        }),7);
        add(f,button("توقف آزمون",() -> engine.stop()),5);
        add(f,button("نتایج مقایسهٔ شبکه",this::networkComparison),5);
    }

    private void makeSettings() {
        settingsScreen=column();
        content.addView(settingsScreen,new FrameLayout.LayoutParams(-1,-1));
        LinearLayout f=column();
        settingsScreen.addView(scrollForm(f),new LinearLayout.LayoutParams(-1,-1));
        section(f,"تنظیمات برنامه","هر بخش را برای دیدن گزینه‌های همان موضوع باز کنید.");
        group(f,"ظاهر و زبان",() -> appearance());
        group(f,"پراکسی و DNS",() -> networkPreferences());
        group(f,"هسته و اتصال VPN",() -> corePreferences());
        group(f,"منابع و فایل اکسل",() -> sourcePreferences());
        group(f,"عملکرد و گزارش",() -> performance());
        group(f,"تلگرام",() -> telegramSettings());
        group(f,"ویجت‌های صفحهٔ اصلی",() -> widgetPreferences());
        coreInfo=information("");
        add(f,coreInfo,6);
        coreStop=button("قطع اتصال یا توقف آزمون هسته",() -> {
            try{CoreTunnel.stop(this);}catch(RuntimeException error){toast("سرویس اتصال در دسترس نیست.");}
        });
        add(f,coreStop,5);
        connectionSummary=information("");
        catalogSummary=information("");
        filterReport=button("فهرست سرورهای فیلترشده",this::showBlocked);
        showCoreState();
    }

    private void group(LinearLayout parent,String name,Runnable action) {
        TextView row=button(name+"  ›",action);
        row.setGravity((language.rtl()?Gravity.RIGHT:Gravity.LEFT)|Gravity.CENTER_VERTICAL);
        row.setPadding(dp(15),0,dp(15),0);
        row.setMinimumHeight(dp(52));
        add(parent,row,7);
    }

    private void panel(String title,LinearLayout content) {
        new AlertDialog.Builder(this,theme == LIGHT ? android.R.style.Theme_Material_Light_Dialog_Alert : android.R.style.Theme_Material_Dialog_Alert).setTitle(tr(title)).setView(scrollForm(content))
                .setPositiveButton(tr("بستن"),null).show();
    }

    private void corePreferences(){
        LinearLayout f=dialogFields();
        add(f,button("نصب و به‌روزرسانی هسته",this::manageCore),4);
        add(f,button("آزمون لینک یا کانفیگ دلخواه",this::manualCore),6);
        panel("هسته و اتصال VPN",f);
    }

    private void sourcePreferences(){
        LinearLayout f=dialogFields();
        add(f,button("مدیریت منابع",this::manageSources),4);
        add(f,button("افزودن منبع",this::customSource),6);
        add(f,button("دریافت الگوی اکسل",() -> document(160,SourceSheet.TYPE,SourceSheet.NAME)),6);
        add(f,button("وارد کردن منابع از اکسل",() -> selectDocument(161,SourceSheet.TYPE)),6);
        add(f,button("آزمون ارتباط همهٔ منابع فعال",() -> diagnose(enabledFeeds())),6);
        add(f,button("گزارش نوع‌ها و منابع پیدا نشده",this::showDiscovery),6);
        panel("منابع و فایل اکسل",f);
    }

    private void surveyProfile(){
        LinearLayout form=dialogFields();
        EditText link=input("لینک کانفیگ VPN","",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);
        add(form,fa("کانفیگ برای روشن کردن خودکار VPN آزمایشی استفاده می‌شود.",13),3);add(form,link,4);
        AlertDialog dialog=new AlertDialog.Builder(this,dialogStyle()).setTitle(tr("کانفیگ VPN پایش خودکار")).setView(form)
                .setPositiveButton(tr("ذخیره"),null).setNegativeButton(tr("بازگشت"),null).create();
        dialog.setOnShowListener(d->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            try{
                String raw=link.getText().toString().trim();
                if(raw.length()>12000)throw new IllegalArgumentException();
                SeasonEntry row=SeasonSources.parseShare(raw,"Monitor");
                SecureValues.set(this,"survey-node",CoreProfiles.outbound(row,raw).toString());
                dialog.dismiss();
            }catch(Exception invalid){link.setError(tr("قالب کانفیگ قابل استفاده نیست."));}
        }));
        dialog.show();
        if(dialog.getWindow()!=null)dialog.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
    }

    private void updateMonitorInfo(){
        if(monitorInfo==null)return;
        String time=engine.eta();
        monitorInfo.setText(tr(busy()? scan.message : "آمادهٔ پایش")+
                (time.isEmpty()?"":"\n"+tr("زمان تقریبی")+"  "+left(time)));
    }

    private void networkComparison(){
        List<String> healthy=engine.filter.compared(true);
        List<String> blocked=engine.filter.compared(false);
        String report=tr("پاسخ مستقیم تأییدشده")+"   "+healthy.size()+"\n"+String.join("\n",healthy)
                +"\n\n"+tr("فقط از مسیر VPN پاسخ داد")+"   "+blocked.size()+"\n"+String.join("\n",blocked);
        showMessage("نتایج مقایسهٔ شبکه",report,"کپی گزارش",() -> copy(report));
    }

    private void makeTypes() {
        typesScreen = column();
        content.addView(typesScreen, new FrameLayout.LayoutParams(-1, -1));
        section(typesScreen, "نوع‌های پایش", "هدف هر نوع ۵ منبع است. شمارش بر پایهٔ نشانی‌های شناخته‌شده در فهرست محلی است.");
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

    private Relay fetchRelay() {
        return settings.getBoolean("fetchRelayConfigured",false)?readRelay("fetch"):relay();
    }

    private Relay readRelay(String key) {
        try {
            if(!settings.getBoolean(key+"Enabled",false))return null;
            return new Relay(settings.getBoolean(key+"Socks",true),settings.getString(key+"Host",""),
                    settings.getInt(key+"Port",1080),settings.getString(key+"User",""),
                    SecureValues.get(this,key+"Password",settings.getString(key+"Password","")));
        }catch(IllegalArgumentException invalid){return null;}
    }

    private void showDiscovery() {
        String report = settings.getString("discovery", "بعد از به‌روزرسانی، نوع‌ها و منابع بی‌نتیجه اینجا فهرست می‌شوند.");
        showMessage("موارد پیدا نشده", report, "کپی فهرست", () -> copy(report));
    }

    private void showBlocked() {
        List<String> rows = engine.filter.list();
        if (rows.isEmpty()) { toast("فهرست فیلترشده‌ها خالی است."); return; }
        new AlertDialog.Builder(this,theme == LIGHT ? android.R.style.Theme_Material_Light_Dialog_Alert : android.R.style.Theme_Material_Dialog_Alert).setTitle(tr("فیلترشده‌ها  ·  لمس برای بازگردانی"))
                .setItems(rows.toArray(new String[0]), (dialog, i) ->
                        new AlertDialog.Builder(this,theme == LIGHT ? android.R.style.Theme_Material_Light_Dialog_Alert : android.R.style.Theme_Material_Dialog_Alert).setTitle(tr("بازگردانی برای آزمون بعدی"))
                                .setMessage(rows.get(i)).setPositiveButton(tr("بازگردانی"), (d, w) -> {
                                    engine.filter.restore(rows.get(i));
                                    refreshRows();
                                }).setNegativeButton(tr("بازگشت"), null).show())
                .setNegativeButton(tr("بستن"), null).show();
    }

    private void pinWidget() {
        AppWidgetManager manager = AppWidgetManager.getInstance(this);
        if (manager != null && manager.isRequestPinAppWidgetSupported()
                && manager.requestPinAppWidget(new ComponentName(this, IpWidget.class), null, null)) return;
        toast("از منوی ویجت‌های صفحهٔ اصلی، Naghola IP را اضافه کنید.");
    }

    private void showPageHelp() {
        LinearLayout fields = dialogFields();
        if(screen==4) {
            section(fields,"گزارش","گزارش زمان‌دار کارها را در فایل متنی ذخیره کنید یا از همین صفحه کپی کنید.");
        } else if (screen == 0) {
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
            section(fields, "پایش پس‌زمینه", "برنامه مسیر در دسترس را دنبال می‌کند. روشن یا خاموش کردن VPN دیگر در تنظیمات گوشی انجام می‌شود.");
        } else {
            section(fields, "انتخاب نوع", "برای هر پروتکل یک ردیف مستقل وجود دارد. فقط نتیجه‌های نوع‌های انتخاب‌شده وارد نشست پایش یا به‌روزرسانی می‌شوند.");
            section(fields, "هدف ۵ منبع برای هر نوع", "عدد کنار هر نوع شمار نشانی‌های فعال شناخته‌شده است. اگر کمتر از ۵ باشد کمبود همان‌جا نمایش داده می‌شود. از تنظیمات می‌توانید منابع تازه اضافه کنید.");
            section(fields, "انتخاب ریز منابع", "پس از انتخاب نوع‌ها، دکمهٔ انتخاب منابع را بزنید و تنها نشانی‌هایی را علامت بزنید که می‌خواهید دریافت شوند.");
        }
        AlertDialog dialog = new AlertDialog.Builder(this,theme == LIGHT ? android.R.style.Theme_Material_Light_Dialog_Alert : android.R.style.Theme_Material_Dialog_Alert).setTitle(tr("راهنمای ") + pages[screen].getText())
                .setView(scrollForm(fields)).setPositiveButton(tr("متوجه شدم"), null).show();
        if (dialog.getWindow() != null) dialog.getWindow().setBackgroundDrawable(box(theme.panel, theme.border, 0));
    }

    private void showMessage(String title, String details, String action, Runnable onAction) {
        TextView text = fa(details, 13);
        text.setPadding(dp(16), dp(9), dp(16), dp(8));
        text.setTextIsSelectable(true);
        ScrollView body = new ScrollView(this);
        body.addView(text);
        new AlertDialog.Builder(this,theme == LIGHT ? android.R.style.Theme_Material_Light_Dialog_Alert : android.R.style.Theme_Material_Dialog_Alert).setTitle(title).setView(body)
                .setPositiveButton(action, (dialog, which) -> onAction.run()).setNegativeButton(tr("بستن"), null).show();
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
        AlertDialog dialog = new AlertDialog.Builder(this,theme == LIGHT ? android.R.style.Theme_Material_Light_Dialog_Alert : android.R.style.Theme_Material_Dialog_Alert).setTitle(tr("مدیریت منابع")).setView(form)
                .setPositiveButton(tr("بستن"), null).setNeutralButton(tr("افزودن…"), (d, w) -> customSource()).create();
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
        AlertDialog.Builder dialog = new AlertDialog.Builder(this,theme == LIGHT ? android.R.style.Theme_Material_Light_Dialog_Alert : android.R.style.Theme_Material_Dialog_Alert).setTitle(feed.name).setView(scrollForm(fields))
                .setPositiveButton(enabled ? "غیرفعال‌کردن" : "فعال‌کردن", (d, w) -> {
                    if (enabled) disabledSources.add(key);
                    else disabledSources.remove(key);
                    saveCatalogChange();
                    refresh.run();
                }).setNegativeButton(tr("بستن"), null);
        if (customKeys.contains(key)) dialog.setNeutralButton(tr("حذف منبع"), (d, w) -> removeCustom(feed, refresh));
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
        if(page==4)refreshLog();
        if (page == 2 && !showMonitor) rebuildFeedChecks();
        show();
        if (previous == page) return;
        View shown = page == 0 ? settingsScreen : page == 1 ? resultsScreen : page == 2 ? sourceScreen : page == 3 ? typesScreen : logScreen;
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
        if(Build.VERSION.SDK_INT>=30&&getWindow().getInsetsController()!=null){
            int mask=android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS|
                    android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            getWindow().getInsetsController().setSystemBarsAppearance(theme==LIGHT?mask:0,mask);
        }
        if (Build.VERSION.SDK_INT < 35) {
            getWindow().setStatusBarColor(theme.base);
            getWindow().setNavigationBarColor(theme.base);
        }
        brand.setTextColor(theme.text);
        relaySwitch.setTextColor(relayOn ? theme.ink : theme.accent);
        relaySwitch.setBackground(touch(relayOn ? theme.accent : theme.raised, theme.border, 30));
        showIp();
        for (int i = 0; i < pages.length; i++) style(pages[i], i == screen);
        helpButton.setContentDescription(tr("راهنمای ") + pages[screen].getText());
        providerSort.setText(tr(sortProvider ? "ترتیب  ·  ارائه‌دهنده" : "ترتیب  ·  پینگ"));
        style(providerSort, false);
        style(update, true);
        banner.setBackground(box(theme.panel, theme.border, 0));
        banner.invalidate();
        seasonState.setTextColor(theme.accent);
        seasonDate.setTextColor(theme.muted);
        seasonState.setText(season == null ? "NAGHOLA SCAN" : old ? "Old Season" : "Current Season");
        seasonDate.setText(season == null ? "" : season.displayDate());
        status.setTextColor(theme.text);
        status.setText(tr(message.isEmpty() ? defaultStatus() : message));
        metrics.setTextColor(theme.muted);
        showMetrics();
        if(busy()&&!engine.eta().isEmpty())metrics.append("  ·  "+tr("زمان تقریبی")+" "+engine.eta());
        resultsScreen.setVisibility(screen == 1 ? View.VISIBLE : View.GONE);
        sourceScreen.setVisibility(screen == 2 ? View.VISIBLE : View.GONE);
        settingsScreen.setVisibility(screen == 0 ? View.VISIBLE : View.GONE);
        typesScreen.setVisibility(screen == 3 ? View.VISIBLE : View.GONE);
        logScreen.setVisibility(screen == 4 ? View.VISIBLE : View.GONE);
        quick.setEnabled(!busy()&&season!=null&&!season.rows.isEmpty());
        quick.setAlpha(quick.isEnabled()?1f:.45f);
        resume.setEnabled(!busy());
        regionButton.setText(selectedRegion.isEmpty()?tr("ریجن خروجی"):ExitRegions.flag(selectedRegion)+" "+ExitRegions.name(selectedRegion,language.locale));
        style(regionButton,!selectedRegion.isEmpty());
        updatePanel.setVisibility(showMonitor ? View.GONE : View.VISIBLE);
        monitorPanel.setVisibility(showMonitor ? View.VISIBLE : View.GONE);
        style(normalMode, !showMonitor);
        style(extraMode, showMonitor);
        int blockedCount = engine.filter.blocked().size();
        filterReport.setText(tr("فهرست سرورهای فیلترشده  ·  ") + blockedCount);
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
        if (busy()) action.setText(tr("توقف"));
        else if (season != null && !season.complete) action.setText(tr("ادامهٔ آزمون"));
        else action.setText(tr("انتخاب منابع"));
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
                if (settings.getBoolean("skipBlocked",true) && blocked.contains(EndpointFilter.key(entry))) continue;
                if(!selectedRegion.isEmpty()&&!selectedRegion.equals(engine.regions.stored(entry)))continue;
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
        scanOptions(policy -> {
            setScreen(1);
            ensureNotifications();
            selectedRegion=policy.region;
            engine.collect(selected,new HashSet<>(selectedTypes),fetchRelay(),relay(),false,policy);
        });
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
        vpnDialog = new AlertDialog.Builder(this,theme == LIGHT ? android.R.style.Theme_Material_Light_Dialog_Alert : android.R.style.Theme_Material_Dialog_Alert).setTitle(tr("فهرست آمادهٔ آزمون است"))
                .setMessage(tr("VPN را خاموش کنید تا آزمون عادی ادامه پیدا کند."))
                .setPositiveButton(tr("تنظیمات VPN"), (dialog, which) -> {
                    vpnSettingsOpened = true;
                    openSettings(Settings.ACTION_VPN_SETTINGS);
                })
                .setNeutralButton(tr("ادامهٔ آزمون"), (dialog, which) -> {
                    if (!vpnOn()) engine.test(season, relay());
                    else toast("VPN هنوز روشن است.");
                }).setNegativeButton(tr("بعداً"), null).show();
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
        option(choices, actions, "DNS اختصاصی آزمون این مورد", () -> dnsDialog(null,"DNS آزمون",dns->{
            if(entry.proxy==null&&CoreProfiles.supports(entry)&&entry.fileUrl.isEmpty()){
                if(new CoreFiles(this).installed().isEmpty()){manageCore();return;}
                try{launchCore(CoreProfiles.outbound(entry,entry.payload),false,true,entry.key(),dns);}
                catch(Exception unsupported){toast("قالب کانفیگ قابل استفاده نیست.");}
            }else openSpeed(entry,dns);
        }));
        option(choices, actions, "روش ورود دستی", () -> manualImport(entry, null));
        new AlertDialog.Builder(this,theme == LIGHT ? android.R.style.Theme_Material_Light_Dialog_Alert : android.R.style.Theme_Material_Dialog_Alert).setTitle(tr("استفاده از ") + entry.type)
                .setItems(choices.toArray(new String[0]), (dialog, i) -> actions.get(i).run())
                .setNegativeButton(tr("بستن"), null).show();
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
        AlertDialog settingsDialog = new AlertDialog.Builder(this,theme == LIGHT ? android.R.style.Theme_Material_Light_Dialog_Alert : android.R.style.Theme_Material_Dialog_Alert).setTitle(tr("مدیریت هسته"))
                .setView(scrollForm(form)).setNegativeButton(tr("بستن"), null)
                .setPositiveButton(tr("بررسی به‌روزرسانی"), (dialog, button) -> checkCoreVersion()).create();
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
        AlertDialog progress = new AlertDialog.Builder(this,theme == LIGHT ? android.R.style.Theme_Material_Light_Dialog_Alert : android.R.style.Theme_Material_Dialog_Alert).setTitle(tr("بررسی هسته"))
                .setMessage(tr("در حال دریافت اطلاعات انتشار از GitHub…"))
                .setNegativeButton(tr("لغو"), (dialog, button) -> task.cancel()).create();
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
        new AlertDialog.Builder(this,theme == LIGHT ? android.R.style.Theme_Material_Light_Dialog_Alert : android.R.style.Theme_Material_Dialog_Alert).setTitle(tr("دریافت هستهٔ ") + left(release.version))
                .setMessage(tr("حجم بسته  ") + left(volume) + "\nپس از بررسی، نسخه فقط برای معماری دستگاه نصب می‌شود.")
                .setPositiveButton(tr("دریافت و نصب"), (dialog, button) -> downloadCore(release, null))
                .setNegativeButton(tr("انصراف"), null).show();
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
        AlertDialog dialog = new AlertDialog.Builder(this,theme == LIGHT ? android.R.style.Theme_Material_Light_Dialog_Alert : android.R.style.Theme_Material_Dialog_Alert).setTitle(tr("دریافت هسته")).setView(form)
                .setNegativeButton(tr("لغو"), (window, button) -> task.cancel()).create();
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
        AlertDialog dialog = new AlertDialog.Builder(this,theme == LIGHT ? android.R.style.Theme_Material_Light_Dialog_Alert : android.R.style.Theme_Material_Dialog_Alert).setTitle(tr("کانفیگ دلخواه"))
                .setView(scrollForm(fields)).setPositiveButton(tr("آزمون"), null)
                .setNeutralButton(tr("اتصال VPN"), null).setNegativeButton(tr("بستن"), null).create();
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
            AlertDialog progress = new AlertDialog.Builder(this,theme == LIGHT ? android.R.style.Theme_Material_Light_Dialog_Alert : android.R.style.Theme_Material_Dialog_Alert).setTitle(tr("دریافت کانفیگ"))
                    .setMessage(tr("در حال دریافت فایل برای هسته…")).setNegativeButton(tr("لغو"), null).create();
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
                    else confirmCoreRun(ready,entry.type,connect,entry.key());
                });
            }).start();
        } else {
            try { confirmCoreRun(CoreProfiles.outbound(entry,entry.payload),entry.type,connect,entry.key()); }
            catch (Exception failure) { toast("این قالب یا گزینه‌های پیکربندی در هسته پشتیبانی نمی‌شوند."); }
        }
    }

    private void confirmCoreRun(JSONObject node,String type,boolean connect){confirmCoreRun(node,type,connect,"");}

    private void confirmCoreRun(JSONObject node,String type,boolean connect,String identity) {
        if (new CoreFiles(this).installed().isEmpty()) { manageCore(); return; }
        if (busy() || CoreTunnel.state(this).active()) { toast("ابتدا اتصال یا آزمون فعال را متوقف کنید."); return; }
        if (!connect) {
            new AlertDialog.Builder(this,theme == LIGHT ? android.R.style.Theme_Material_Light_Dialog_Alert : android.R.style.Theme_Material_Dialog_Alert).setTitle(tr("آزمون از داخل ") + left(type))
                    .setMessage(tr("ابتدا یک درخواست HTTPS از داخل تونل فرستاده می‌شود. با گزینهٔ سرعت، نمونهٔ دانلود ۵۱۲ کیبی‌بایتی هم دریافت می‌شود."))
                    .setPositiveButton(tr("آزمون و سرعت"), (dialog, button) -> launchCore(node,false,true,identity,null))
                    .setNeutralButton(tr("فقط آزمون"), (dialog, button) -> launchCore(node,false,false,identity,null))
                    .setNegativeButton(tr("انصراف"), null).show();
            return;
        }
        new AlertDialog.Builder(this,theme == LIGHT ? android.R.style.Theme_Material_Light_Dialog_Alert : android.R.style.Theme_Material_Dialog_Alert).setTitle(tr("اتصال VPN با ") + left(type))
                .setMessage(tr("پس از اجازهٔ اندروید، ترافیک گوشی از کانفیگ انتخابی عبور می‌کند. برای قطع از اعلان یا تنظیمات برنامه استفاده کنید."))
                .setPositiveButton(tr("بررسی و اتصال"), (dialog, button) -> {
                    Intent permission = VpnService.prepare(this);
                    if (permission == null) launchCore(node,true,false,identity,null);
                    else { pendingCore=node;pendingIdentity=identity;startActivityForResult(permission,105); }
                }).setNegativeButton(tr("انصراف"), null).show();
    }

    private void launchCore(JSONObject profile,boolean connect,boolean speed,String identity,String dns) {
        if (busy() || CoreTunnel.state(this).active()) { toast("ابتدا اتصال یا آزمون فعال را متوقف کنید."); return; }
        try {
            CoreTunnel.run(this,profile,connect,speed,identity,dns);
            ensureNotifications();
            toast(connect ? "راه‌اندازی و آزمون VPN آغاز شد." : "آزمون واقعی آغاز شد. نتیجه در وضعیت دیده می‌شود.");
        } catch (RuntimeException denied) { toast("اندروید اجازهٔ اجرا نداد."); }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent response) {
        super.onActivityResult(requestCode, resultCode, response);
        if(resultCode==RESULT_OK&&response!=null&&response.getData()!=null){
            if(requestCode==160||requestCode==162){writeDocument(response.getData(),requestCode==160);return;}
            if(requestCode==161){importSheet(response.getData());return;}
        }
        if(requestCode==107) {
            Runnable run=pendingSurvey;
            pendingSurvey=null;
            if(resultCode==RESULT_OK&&run!=null)run.run();
            return;
        }
        if (requestCode == 105) {
            JSONObject profile = pendingCore;
            pendingCore = null;
            if(resultCode==RESULT_OK&&profile!=null)launchCore(profile,true,false,pendingIdentity,null);
            pendingIdentity="";
        } else if (requestCode == 106 && resultCode == RESULT_OK && response != null && response.getData() != null) {
            try {
                CoreFiles.Release release = CoreFiles.recommended();
                new AlertDialog.Builder(this,theme == LIGHT ? android.R.style.Theme_Material_Light_Dialog_Alert : android.R.style.Theme_Material_Dialog_Alert).setTitle(tr("بررسی فایل هسته"))
                        .setMessage(tr("فایل انتخاب‌شده باید بستهٔ اصلی نسخهٔ ") + left(release.version) + " باشد.")
                        .setPositiveButton(tr("بررسی و نصب"), (d, w) -> downloadCore(release, response.getData()))
                        .setNegativeButton(tr("انصراف"), null).show();
            } catch (Exception invalid) { toast("مشخصات انتشار معتبر نیست."); }
        }
    }

    private void openSpeed(SeasonEntry entry){openSpeed(entry,settings.getString("dnsProbe",""));}

    private void openSpeed(SeasonEntry entry,String dns) {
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
        AlertDialog dialog = new AlertDialog.Builder(this,theme == LIGHT ? android.R.style.Theme_Material_Light_Dialog_Alert : android.R.style.Theme_Material_Dialog_Alert).setTitle(tr("آزمون سرعت و تأخیر"))
                .setView(scrollForm(fields)).setPositiveButton(tr("اندازه‌گیری"), null).setNegativeButton(tr("بستن"), null).create();
        dialog.setOnDismissListener(window -> {
            if (speedTransfer != null) speedTransfer.close();
            speedTransfer = null;
        });
        dialog.setOnShowListener(window -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            NetworkRoute route = NetworkRoute.read(this, false);
            if (route.network == null) { result.setText(tr("ابتدا اینترنت را وصل کنید.")); return; }
            if (speedTransfer != null) return;
            NetworkScope io = new NetworkScope();
            speedTransfer = io;
            io.dns(dns);
            io.bind(route.network);
            Relay configured = relay();
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
            result.setText(tr("در حال اندازه‌گیری…"));
            NetworkScope.threads("naghola-speed").newThread(() -> {
                String direct = speedReport(io, candidate, null, canDownload);
                String via = configured == null ? "" : speedReport(io, candidate, configured, canDownload);
                io.close();
                runOnUiThread(() -> {
                    if (!dialog.isShowing() || speedTransfer != io) return;
                    speedTransfer = null;
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                    if (!route.unchanged(NetworkRoute.read(this, false), false)) {
                        result.setText(tr("شبکه در طول اندازه‌گیری تغییر کرد. آزمون را تکرار کنید."));
                        return;
                    }
                    result.setText(tr("مسیر فعال گوشی\n") + direct + (via.isEmpty() ? "" : "\n\nبا پراکسی داخلی\n" + via));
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

    private void option(List<String> choices, List<Runnable> actions, String label, Runnable run) {
        choices.add(tr(label));
        actions.add(run);
    }

    private void apnDialog(SeasonEntry entry) {
        String value = "Proxy  " + entry.host + "\nPort  " + entry.port;
        new AlertDialog.Builder(this,theme == LIGHT ? android.R.style.Theme_Material_Light_Dialog_Alert : android.R.style.Theme_Material_Dialog_Alert).setTitle("APN  ·  " + entry.endpoint())
                .setItems(new String[]{"کپی آدرس Proxy", "کپی شمارهٔ Port", "کپی هر دو", "باز کردن تنظیمات APN"}, (d, i) -> {
                    switch (i) {
                        case 0: copy(entry.host); break;
                        case 1: copy(Integer.toString(entry.port)); break;
                        case 2: copy(value); toast("در APN فعلی، فیلدهای Proxy و Port را پر کنید."); break;
                        default: openSettings(Settings.ACTION_APN_SETTINGS); break;
                    }
                }).setNegativeButton(tr("بستن"), null).show();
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
        AlertDialog.Builder dialog = new AlertDialog.Builder(this,theme == LIGHT ? android.R.style.Theme_Material_Light_Dialog_Alert : android.R.style.Theme_Material_Dialog_Alert).setTitle(tr("ورود دستی")).setMessage(details)
                .setNegativeButton(tr("بستن"), null);
        if (entry.isFile() && path == null) dialog.setPositiveButton(tr("ذخیرهٔ فایل"), (d, w) -> exportOne(entry, false));
        else dialog.setPositiveButton(entry.isFile() ? "کپی مسیر" : "کپی کانفیگ",
                (d, w) -> copy(entry.isFile() ? path : entry.payload));
        if (client != null) dialog.setNeutralButton(tr("باز کردن کلاینت"), (d, w) -> launch(client));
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
        new AlertDialog.Builder(this,theme == LIGHT ? android.R.style.Theme_Material_Light_Dialog_Alert : android.R.style.Theme_Material_Dialog_Alert).setTitle(tr("باز کردن فایل کانفیگ"))
                .setItems(labels.toArray(new String[0]), (d, i) -> {
                    if (i >= actions.size() || !launch(actions.get(i).action)) manualImport(entry, path);
                }).setNegativeButton(tr("بستن"), null).show();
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
        AlertDialog dialog = new AlertDialog.Builder(this,theme == LIGHT ? android.R.style.Theme_Material_Light_Dialog_Alert : android.R.style.Theme_Material_Dialog_Alert).setTitle(entry.type).setView(view)
                .setPositiveButton(entry.isFile() ? "ذخیرهٔ فایل" : "کپی کانفیگ", (d, which) -> {
                    if (entry.isFile()) exportOne(entry);
                    else copy(entry.payload);
                })
                .setNegativeButton(tr("بستن"), null).show();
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
        theme = chooseTheme();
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

    private void editRelay(){roleDialog("relay","پراکسی آزمون");}

    private String tr(String text){return language.get(text);}

    private void appearance(){
        LinearLayout form=dialogFields();
        Spinner langs=spinner(UiText.LANGUAGES);
        langs.setSelection(Math.max(0,Arrays.asList(UiText.TAGS).indexOf(language.tag)));
        Spinner modes=spinner(new String[]{"تم گوشی","تم تاریک","تم روشن"});
        modes.setSelection(settings.getInt("themeMode",0));
        Spinner fonts=spinner(new String[]{"85%","100%","115%","130%","145%"});
        int[] sizes={85,100,115,130,145};
        for(int i=0;i<sizes.length;i++)if(sizes[i]==settings.getInt("fontPercent",100))fonts.setSelection(i);
        add(form,fa("زبان برنامه",13),2);add(form,langs,3);
        add(form,fa("تم برنامه",13),8);add(form,modes,3);
        add(form,fa("اندازهٔ نوشته",13),8);add(form,fonts,3);
        new AlertDialog.Builder(this,dialogStyle()).setTitle(tr("ظاهر و زبان")).setView(scrollForm(form))
                .setPositiveButton(tr("ذخیره"),(d,w)->{
                    settings.edit().putString("appLanguage",UiText.TAGS[langs.getSelectedItemPosition()])
                            .putInt("themeMode",modes.getSelectedItemPosition())
                            .putInt("fontPercent",sizes[fonts.getSelectedItemPosition()]).apply();
                    recreate();
                }).setNegativeButton(tr("بازگشت"),null).show();
    }

    private int dialogStyle(){return theme==LIGHT?android.R.style.Theme_Material_Light_Dialog_Alert:android.R.style.Theme_Material_Dialog_Alert;}

    private void networkPreferences(){
        LinearLayout f=dialogFields();
        add(f,button("پراکسی آزمون",() -> roleDialog("relay","پراکسی آزمون")),4);
        add(f,button("پراکسی دریافت فهرست",() -> roleDialog("fetch","پراکسی دریافت فهرست")),6);
        add(f,button("پراکسی بالادستی اتصال",() -> roleDialog("exit","پراکسی بالادستی اتصال")),6);
        add(f,button("DNS آزمون",() -> dnsDialog("dnsProbe","DNS آزمون",null)),6);
        add(f,button("DNS اتصال",() -> dnsDialog("dnsConnection","DNS اتصال",null)),6);
        panel("پراکسی و DNS",f);
    }

    private void roleDialog(String role,String title){
        if(busy()){toast("یک عملیات در حال اجراست.");return;}
        LinearLayout f=dialogFields();
        CheckBox enabled=checkBox("فعال",settings.getBoolean(role+"Enabled",false));
        Spinner mode=spinner(new String[]{"SOCKS5","HTTP CONNECT"});
        mode.setSelection(settings.getBoolean(role+"Socks",true)?0:1);
        EditText host=input("سرور یا IP",settings.getString(role+"Host",""),InputType.TYPE_CLASS_TEXT);
        EditText port=input("پورت",Integer.toString(settings.getInt(role+"Port",1080)),InputType.TYPE_CLASS_NUMBER);
        EditText user=input("نام کاربری (اختیاری)",settings.getString(role+"User",""),InputType.TYPE_CLASS_TEXT);
        EditText pass=input("گذرواژه (اختیاری)",SecureValues.get(this,role+"Password",settings.getString(role+"Password","")),
                InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        for(View item:new View[]{enabled,mode,host,port,user,pass})add(f,item,4);
        AlertDialog dialog=new AlertDialog.Builder(this,dialogStyle()).setTitle(tr(title)).setView(scrollForm(f))
                .setPositiveButton(tr("ذخیره"),null).setNegativeButton(tr("بازگشت"),null).create();
        dialog.setOnShowListener(d->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            try {
                String address=host.getText().toString().trim();
                if(enabled.isChecked()&&address.isEmpty())throw new IllegalArgumentException();
                Relay value=address.isEmpty()?null:new Relay(mode.getSelectedItemPosition()==0,address,
                        Integer.parseInt(port.getText().toString()),user.getText().toString(),pass.getText().toString());
                SecureValues.set(this,role+"Password",value==null?"":value.password);
                var edited=settings.edit().putBoolean(role+"Enabled",enabled.isChecked())
                        .putBoolean(role+"Socks",mode.getSelectedItemPosition()==0).putString(role+"Host",address)
                        .putInt(role+"Port",value==null?1080:value.port).putString(role+"User",value==null?"":value.username)
                        .remove(role+"Password");
                if(role.equals("fetch"))edited.putBoolean("fetchRelayConfigured",true);
                edited.apply();
                if(role.equals("relay")){savedRelay=value;relayOn=enabled.isChecked();applyTheme();}
                dialog.dismiss();
            }catch(Exception error){host.setError(tr("نام سرور، پورت یا مشخصات ورود نامعتبر است."));}
        }));
        dialog.show();
    }

    private void dnsDialog(String key,String title,Consumer<String> completed){
        LinearLayout f=dialogFields();
        String selected=key==null?settings.getString("dnsProbe",""):settings.getString(key,"");
        String[] preset={"",DnsProfiles.CLOUDFLARE,DnsProfiles.GOOGLE,DnsProfiles.QUAD9};
        Spinner provider=spinner(new String[]{"DNS سیستم","Cloudflare DoH","Google DoH","Quad9 DoH","DoH سفارشی"});
        int position=Arrays.asList(preset).indexOf(selected);
        provider.setSelection(position<0?4:position);
        EditText custom=input("نشانی HTTPS",position<0?selected:"",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);
        custom.setTextDirection(View.TEXT_DIRECTION_LTR);
        add(f,provider,3);add(f,custom,5);
        AlertDialog dialog=new AlertDialog.Builder(this,dialogStyle()).setTitle(tr(title)).setView(scrollForm(f))
                .setPositiveButton(tr("ذخیره"),null).setNegativeButton(tr("بازگشت"),null).create();
        dialog.setOnShowListener(d->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            try{
                int index=provider.getSelectedItemPosition();
                String address=index==4?DnsProfiles.endpoint(custom.getText().toString()).toString():preset[index];
                if(key!=null)settings.edit().putString(key,address).apply();
                dialog.dismiss();
                if(completed!=null)completed.accept(address);
            }catch(Exception invalid){custom.setError(tr("آدرس HTTPS معتبر وارد کنید."));}
        }));
        dialog.show();
    }

    private void performance(){
        LinearLayout f=dialogFields();
        Spinner power=spinner(new String[]{"Normal · 50%","High Performance · 70%","Ultra Performance · 90%"});
        int old=settings.getInt("workPower",50);
        power.setSelection(old==90?2:old==70?1:0);
        add(f,fa("سهم پردازش هم‌زمان",13),3);add(f,power,5);
        preference(f,"آزمون کامل کانفیگ‌ها با هسته","nativeScan",false);
        preference(f,"تعیین ریجن هنگام پایش","probeRegion",false);
        preference(f,"حذف موارد بی‌پاسخ از آزمون بعدی","skipBlocked",true);
        preference(f,"به خاطر سپردن موارد بی‌پاسخ","rememberFailures",true);
        preference(f,"رد کردن موارد فقط قابل دسترس با VPN در مسیر مستقیم","skipCompared",true);
        preference(f,"بیدار نگه‌داشتن پردازنده هنگام پایش","keepSurveyAwake",true);
        preference(f,"ثبت گزارش فعالیت","activityLog",true);
        add(f,button("فهرست سرورهای فیلترشده",this::showBlocked),5);
        add(f,button("تنظیمات باتری اندروید",() -> openSettings(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)),5);
        new AlertDialog.Builder(this,dialogStyle()).setTitle(tr("عملکرد و گزارش")).setView(scrollForm(f))
                .setPositiveButton(tr("ذخیره"),(d,w)->settings.edit().putInt("workPower",50+power.getSelectedItemPosition()*20).apply())
                .setNegativeButton(tr("بستن"),null).show();
    }

    private void preference(LinearLayout fields,String label,String key,boolean fallback){
        CheckBox option=checkBox(label,settings.getBoolean(key,fallback));
        option.setOnCheckedChangeListener((v,checked)->settings.edit().putBoolean(key,checked).apply());
        add(fields,option,4);
    }

    private void history(){
        if(busy())return;
        NetworkScope.threads("naghola-season-picker").newThread(()->{
            List<String> ids=store.historyIds();
            List<String> labels=new ArrayList<>();
            for(String id:ids){String name=store.historyLabel(id);labels.add(id.substring(0,19)+(name.isEmpty()?"":"  ·  "+name));}
            runOnUiThread(()->{
                if(!visible||isFinishing())return;
                if(ids.isEmpty()){toast("نشستی ذخیره نشده است.");return;}
                new AlertDialog.Builder(this,dialogStyle()).setTitle(tr("نشست‌های قبلی"))
                        .setItems(labels.toArray(new String[0]),(d,n)->loadHistory(ids.get(n)))
                        .setNegativeButton(tr("بستن"),null).show();
            });
        }).start();
    }

    private void loadHistory(String id){
        NetworkScope.threads("naghola-history-load").newThread(()->{
            try{
                Season result=store.byId(id);
                runOnUiThread(()->{
                    if(result==null||busy()||isDestroyed())return;
                    season=result;old=true;selectedRegion="";message="";
                    setScreen(1);refreshRows();
                    engine.log.event("RESTORE","session="+id);
                });
            }catch(Exception error){runOnUiThread(()->toast("خواندن نشست ممکن نشد."));}
        }).start();
    }

    private void scanOptions(Consumer<ScanPolicy> run){
        LinearLayout f=dialogFields();
        EditText cap=input("سقف بررسی · صفر یعنی بدون سقف",Integer.toString(settings.getInt("scanCap",500)),InputType.TYPE_CLASS_NUMBER);
        EditText goal=input("توقف پس از این تعداد پاسخ تأییدشده",Integer.toString(settings.getInt("scanGoal",0)),InputType.TYPE_CLASS_NUMBER);
        String[] region={settings.getString("scanRegion","")};
        TextView pick=button("ریجن خروجی",()->{});
        pick.setOnClickListener(v->selectRegion(region[0],value->{
            region[0]=value;
            pick.setText(value.isEmpty()?tr("همهٔ ریجن‌ها"):ExitRegions.flag(value)+" "+ExitRegions.name(value,language.locale));
        }));
        pick.setText(region[0].isEmpty()?tr("همهٔ ریجن‌ها"):ExitRegions.name(region[0],language.locale));
        add(f,fa("با رسیدن به هرکدام از دو حد، آزمون متوقف می‌شود. صفر یعنی این حد اعمال نشود.",13),3);
        add(f,fa("سقف بررسی",13),5);add(f,cap,2);
        add(f,fa("تعداد پاسخ فعال",13),5);add(f,goal,2);
        add(f,pick,6);
        CheckBox full=checkBox("آزمون کامل کانفیگ‌ها با هسته",settings.getBoolean("nativeScan",false));
        add(f,full,4);
        AlertDialog dialog=new AlertDialog.Builder(this,dialogStyle()).setTitle(tr("محدودهٔ جست‌وجو")).setView(scrollForm(f))
                .setPositiveButton(tr("شروع"),null).setNegativeButton(tr("بازگشت"),null).create();
        dialog.setOnShowListener(d->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            try{
                int max=Integer.parseInt(cap.getText().toString().trim());
                int want=Integer.parseInt(goal.getText().toString().trim());
                if(max<0||max>75000||want<0||want>75000)throw new IllegalArgumentException();
                settings.edit().putInt("scanCap",max).putInt("scanGoal",want).putString("scanRegion",region[0])
                        .putBoolean("nativeScan",full.isChecked()).apply();
                dialog.dismiss();run.accept(new ScanPolicy(max,want,region[0],settings.getBoolean("probeRegion",false)));
            }catch(IllegalArgumentException ex){cap.setError(tr("عددی بین صفر و ۷۵۰۰۰ وارد کنید."));}
        }));
        dialog.show();
    }

    private void selectRegion(String current,Consumer<String> chosen){
        LinearLayout f=dialogFields();
        EditText search=input("جست‌وجوی کشور یا کد ISO","",InputType.TYPE_CLASS_TEXT);
        add(f,search,3);
        ListView list=new ListView(this);
        f.addView(list,new LinearLayout.LayoutParams(-1,dp(360)));
        List<String> countries=new ArrayList<>(Arrays.asList(Locale.getISOCountries()));
        countries.sort(Comparator.comparing(c->ExitRegions.name(c,language.locale),java.text.Collator.getInstance(language.locale)));
        List<String> displayed=new ArrayList<>();
        Runnable rebuild=()->{
            displayed.clear();
            String query=search.getText().toString().trim().toLowerCase(Locale.ROOT);
            if(query.isEmpty())displayed.add("");
            for(String code:countries)if((code+" "+ExitRegions.name(code,language.locale)+" "+
                    ExitRegions.name(code,Locale.ENGLISH)).toLowerCase(Locale.ROOT).contains(query))displayed.add(code);
            String[] labels=displayed.stream().map(c->c.isEmpty()?tr("همهٔ ریجن‌ها"):
                    ExitRegions.flag(c)+"  "+ExitRegions.name(c,language.locale)+"  ·  "+c+(c.equals(current)?"  ✓":"")).toArray(String[]::new);
            list.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_list_item_1,labels));
        };
        search.addTextChangedListener(new TextWatcher(){
            @Override public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            @Override public void onTextChanged(CharSequence s,int start,int before,int count){rebuild.run();}
            @Override public void afterTextChanged(Editable s){}
        });
        rebuild.run();
        AlertDialog dialog=new AlertDialog.Builder(this,dialogStyle()).setTitle(tr("ریجن خروجی")).setView(f)
                .setNegativeButton(tr("بستن"),null).create();
        list.setOnItemClickListener((parent,view,position,id)->{String code=displayed.get(position);dialog.dismiss();chosen.accept(code);});
        dialog.show();
        if(dialog.getWindow()!=null)dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
    }

    private void makeLog(){
        logScreen=column();
        content.addView(logScreen,new FrameLayout.LayoutParams(-1,-1));
        section(logScreen,"گزارش فعالیت","زمان اجرا، مسیر و مراحل بررسی در اینجا ثبت می‌شوند.");
        LinearLayout actions=row(Gravity.CENTER_VERTICAL);
        weighted(actions,button("کپی گزارش",()->copy(String.join("\n",engine.log.read()))),39,0);
        weighted(actions,button("ذخیرهٔ گزارش",()->document(162,"text/plain","Naghola-log.txt")),39,5);
        add(logScreen,actions,7);
        ScrollView scroll=new ScrollView(this);
        logText=mono("",11);
        logText.setTextColor(theme.text);
        logText.setTextIsSelectable(true);
        logText.setPadding(dp(6),dp(8),dp(6),0);
        scroll.addView(logText);logScreen.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
    }

    private void refreshLog(){
        if(logText==null||screen!=4)return;
        List<String> lines=engine.log.read();Collections.reverse(lines);
        logText.setText(lines.isEmpty()?tr("گزارشی ثبت نشده است."):String.join("\n",lines));
    }

    private void document(int request,String mime,String name){
        try{startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType(mime).addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_TITLE,name),request);}
        catch(ActivityNotFoundException missing){toast("انتخابگر فایل در دسترس نیست.");}
    }

    private void selectDocument(int request,String mime){
        try{startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType(mime).addCategory(Intent.CATEGORY_OPENABLE),request);}
        catch(ActivityNotFoundException missing){toast("انتخابگر فایل در دسترس نیست.");}
    }

    private void importSheet(Uri uri){
        NetworkScope.threads("naghola-sheet").newThread(()->{
            try(java.io.InputStream stream=getContentResolver().openInputStream(uri)){
                if(stream==null)throw new java.io.IOException();
                SourceSheet.Import parsed=SourceSheet.read(stream);
                runOnUiThread(()->{
                    if(isDestroyed())return;
                    try{
                        Set<String> known=new HashSet<>();
                        for(ProxySources.Feed feed:feeds)known.add(java.net.URI.create(feed.url).normalize().toString());
                        JSONArray all=new JSONArray(settings.getString("customFeeds","[]"));
                        ArrayList<ProxySources.Feed> added=new ArrayList<>();
                        for(ProxySources.Feed feed:parsed.feeds){
                            if(!known.add(feed.url))continue;
                            all.put(new JSONObject().put("name",feed.name).put("url",feed.url).put("format",feed.format));
                            added.add(feed);
                        }
                        settings.edit().putString("customFeeds",all.toString()).apply();
                        for(ProxySources.Feed feed:added){feeds.add(feed);customKeys.add(sourceKey(feed));selectedSources.add(sourceKey(feed));}
                        saveSelection();rebuildFeedChecks();rebuildTypes();showSelection();
                        engine.log.event("IMPORT_SHEET","added="+added.size());
                        toast(tr("منابع افزوده‌شده")+" "+added.size()+" · "+tr("رد یا تکراری")+" "+(parsed.rejected+parsed.feeds.size()-added.size()));
                    }catch(Exception failure){toast("وارد کردن اکسل کامل نشد.");}
                });
            }catch(Exception failed){runOnUiThread(()->toast("فایل Excel قابل خواندن نیست."));}
        }).start();
    }

    private void writeDocument(Uri uri,boolean template){
        NetworkScope.threads("naghola-export-document").newThread(()->{
            try(java.io.OutputStream out=getContentResolver().openOutputStream(uri,"wt")){
                if(out==null)throw new java.io.IOException();
                if(template)try(java.io.InputStream in=getAssets().open(SourceSheet.NAME)){
                    byte[] data=new byte[4096];int n;while((n=in.read(data))!=-1)out.write(data,0,n);
                }else out.write(String.join("\n",engine.log.read()).getBytes(StandardCharsets.UTF_8));
                runOnUiThread(()->toast("فایل ذخیره شد."));
            }catch(Exception error){runOnUiThread(()->toast("ذخیرهٔ فایل کامل نشد."));}
        }).start();
    }

    private void widgetPreferences(){
        LinearLayout f=dialogFields();
        add(f,button("افزودن ویجت IP",this::pinWidget),5);
        add(f,button("افزودن ویجت شبکه",()->NetworkWidget.pin(this)),6);
        panel("ویجت‌های صفحهٔ اصلی",f);
    }

    private void telegramSettings(){
        if(telegram==null)telegram=TelegramSession.get(this);
        LinearLayout form=dialogFields();
        TextView state=information("");
        add(form,state,4);
        AlertDialog dialog=new AlertDialog.Builder(this,dialogStyle()).setTitle(tr("تلگرام")).setView(scrollForm(form))
                .setPositiveButton(tr("بستن"),null).create();
        add(form,button("نصب هستهٔ تلگرام",()->{
            if(TdLibrary.installed(this)){toast("هستهٔ تلگرام نصب شده است.");return;}
            state.setText(tr("در حال دریافت هستهٔ تلگرام…"));
            NetworkScope.threads("naghola-tdlib-install").newThread(()->{
                try{TdLibrary.install(this);runOnUiThread(()->state.setText(tr("هستهٔ تلگرام نصب شده است.")));}
                catch(Exception|LinkageError error){runOnUiThread(()->state.setText(tr("نصب هستهٔ تلگرام کامل نشد.")));}
            }).start();
        }),5);
        add(form,button("تنظیم API تلگرام",this::telegramCredentials),5);
        add(form,button("ورود یا ادامهٔ ورود",this::telegramSignIn),5);
        add(form,button("جست‌وجوی متن کانال‌های من",this::telegramSearch),5);
        add(form,button("توقف خواندن کانال‌ها",()->telegram.stopReading()),5);
        add(form,button("تنظیم ربات و کانال مقصد",this::botPreferences),5);
        add(form,button("خروج از نشست تلگرام",()->{
            if(!telegram.active())return;
            new AlertDialog.Builder(this,dialogStyle()).setTitle(tr("خروج از نشست تلگرام"))
                    .setMessage(tr("با خروج، برای خواندن دوباره باید وارد حساب شوید."))
                    .setPositiveButton(tr("خروج"),(d,w)->telegram.logout()).setNegativeButton(tr("بازگشت"),null).show();
        }),5);
        dialog.setOnDismissListener(d->telegram.observe(null));
        dialog.show();
        telegram.observe(step->state.setText(tr(telegram.active()?"نشست تلگرام فعال است.":
                !telegram.notice().isEmpty()?telegram.notice():telegram.busy()?"در حال خواندن کانال‌ها…":"برای ادامه وضعیت ورود را بررسی کنید.")));
        if(TdLibrary.installed(this)&&!SecureValues.get(this,"tg-app-id","").isEmpty()){
            try{telegram.open();}catch(LinkageError|RuntimeException failure){state.setText(tr("بارگذاری هستهٔ تلگرام ممکن نشد."));}
        }
    }

    private void telegramCredentials(){
        if(!TdLibrary.installed(this)){toast("ابتدا هستهٔ تلگرام را نصب کنید.");return;}
        LinearLayout f=dialogFields();
        EditText api=input("API ID",SecureValues.get(this,"tg-app-id",""),InputType.TYPE_CLASS_NUMBER);
        EditText key=input("API Hash",SecureValues.get(this,"tg-app-hash",""),InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        add(f,api,4);add(f,key,4);
        AlertDialog d=new AlertDialog.Builder(this,dialogStyle()).setTitle(tr("تنظیم API تلگرام")).setView(scrollForm(f))
                .setPositiveButton(tr("ذخیره"),null).setNegativeButton(tr("بازگشت"),null).create();
        d.setOnShowListener(v->d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(button->{
            try{telegram.credentials(Integer.parseInt(api.getText().toString()),key.getText().toString().trim());d.dismiss();}
            catch(Exception|LinkageError error){key.setError(tr("مشخصات API یا هسته قابل استفاده نیست."));}
        }));
        d.show();
        if(d.getWindow()!=null)d.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
    }

    private void telegramSignIn(){
        if(!TdLibrary.installed(this)){toast("ابتدا هستهٔ تلگرام را نصب کنید.");return;}
        try{telegram.open();}catch(LinkageError|RuntimeException failure){toast("بارگذاری هستهٔ تلگرام ممکن نشد.");return;}
        String step=telegram.state();
        String label;
        boolean secret=false;
        switch(step){
            case "authorizationStateWaitPhoneNumber":label="شماره با کد کشور";break;
            case "authorizationStateWaitCode":label="کد ورود تلگرام";break;
            case "authorizationStateWaitPassword":label="رمز دومرحله‌ای";secret=true;break;
            case "authorizationStateWaitEmailAddress":label="آدرس ایمیل";break;
            case "authorizationStateWaitEmailCode":label="کد ایمیل";break;
            case "authorizationStateWaitTdlibParameters":telegramCredentials();return;
            case "authorizationStateReady":toast("نشست تلگرام فعال است.");return;
            default:toast("تلگرام هنوز مرحلهٔ ورود را آماده نکرده است.");return;
        }
        LinearLayout f=dialogFields();
        EditText value=input(label,"",InputType.TYPE_CLASS_TEXT|(secret?InputType.TYPE_TEXT_VARIATION_PASSWORD:InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS));
        add(f,value,4);
        AlertDialog d=new AlertDialog.Builder(this,dialogStyle()).setTitle(tr(label)).setView(f)
                .setPositiveButton(tr("ارسال"),(v,w)->telegram.answer(value.getText().toString().trim()))
                .setNegativeButton(tr("بازگشت"),null).show();
        if(d.getWindow()!=null)d.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
    }

    private void telegramSearch(){
        if(!telegram.active()){toast("ابتدا نشست تلگرام را فعال کنید.");return;}
        if(telegram.busy()||busy()){toast("یک عملیات در حال اجراست.");return;}
        LinearLayout f=dialogFields();
        EditText messages=input("پیام در هر کانال · صفر یعنی بدون سقف","1000",InputType.TYPE_CLASS_NUMBER);
        add(f,fa("پیام‌های متنی و لینک‌های دکمهٔ شیشه‌ای بررسی می‌شوند.",13),3);add(f,messages,4);
        CheckBox publish=checkBox("ارسال موارد تأییدشده با ربات",false);
        add(f,publish,5);
        new AlertDialog.Builder(this,dialogStyle()).setTitle(tr("جست‌وجوی متن کانال‌های من")).setView(scrollForm(f))
                .setPositiveButton(tr("ادامه"),(d,w)->{
                    int count;
                    try{count=Math.max(0,Math.min(100000,Integer.parseInt(messages.getText().toString())));}
                    catch(NumberFormatException error){toast("سقف پیام معتبر نیست.");return;}
                    scanOptions(policy->{
                        boolean send=publish.isChecked();
                        if(send&&(SecureValues.get(this,"tg-bot","").isEmpty()||SecureValues.get(this,"tg-target","").isEmpty())){
                            toast("تنظیم ربات و کانال مقصد کامل نشده است.");return;
                        }
                        setScreen(4);
                        engine.log.event("TELEGRAM_READ","per_channel="+count);
                        refreshLog();
                        telegram.collect(count,policy.maxChecks==0?75000:policy.maxChecks,rows->{
                            engine.log.event("TELEGRAM_FOUND","count="+rows.size());
                            refreshLog();
                            if(rows.isEmpty()||isDestroyed()){toast("کانفیگ متنی تازه‌ای پیدا نشد.");return;}
                            if(busy()){toast("یک عملیات در حال اجراست.");return;}
                            ensureNotifications();
                            engine.telegram(rows,relay(),policy,send);
                        });
                    });
                }).setNegativeButton(tr("بازگشت"),null).show();
    }

    private void botPreferences(){
        LinearLayout f=dialogFields();
        EditText token=input("Bot Token",SecureValues.get(this,"tg-bot",""),InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        EditText channel=input("شناسهٔ عددی کانال مقصد",SecureValues.get(this,"tg-target",""),InputType.TYPE_CLASS_TEXT);
        add(f,fa("ربات باید اجازهٔ انتشار در کانال مقصد داشته باشد. ارسال برای هر نوبت جداگانه تأیید می‌شود.",13),2);
        add(f,token,4);add(f,channel,4);
        AlertDialog d=new AlertDialog.Builder(this,dialogStyle()).setTitle(tr("تنظیم ربات و کانال مقصد")).setView(scrollForm(f))
                .setPositiveButton(tr("ذخیره"),null).setNegativeButton(tr("بازگشت"),null).create();
        d.setOnShowListener(v->d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(button->{
            String password=token.getText().toString().trim(), number=channel.getText().toString().trim();
            if(!password.isEmpty()&&!password.matches("[0-9]{5,20}:[A-Za-z0-9_-]{20,100}")){token.setError(tr("توکن نامعتبر است."));return;}
            if(!number.isEmpty()&&!number.matches("-[0-9]{5,22}")){channel.setError(tr("شناسهٔ عددی منفی لازم است."));return;}
            try{SecureValues.set(this,"tg-bot",password);SecureValues.set(this,"tg-target",number);d.dismiss();}
            catch(Exception error){toast("ذخیرهٔ امن انجام نشد.");}
        }));
        d.show();
        if(d.getWindow()!=null)d.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
    }

    private void customSource() {
        if (busy()) return;
        LinearLayout fields = dialogFields();
        String[] formats = SourceSheet.FORMATS;
        Spinner mode = spinner(formats);
        EditText name = input("نام منبع", "", InputType.TYPE_CLASS_TEXT);
        EditText url = input("آدرس HTTPS", "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        url.setTextDirection(View.TEXT_DIRECTION_LTR);
        TextView label = fa("قالب فهرست را انتخاب کنید.", 12);
        for (View field : new View[]{name, url, label, mode}) fields.addView(field);
        AlertDialog dialog = new AlertDialog.Builder(this,theme == LIGHT ? android.R.style.Theme_Material_Light_Dialog_Alert : android.R.style.Theme_Material_Dialog_Alert).setTitle(tr("افزودن منبع زنده"))
                .setView(scrollForm(fields)).setPositiveButton(tr("افزودن"), null).setNegativeButton(tr("انصراف"), null).create();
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
        selection.setAdapter(spinnerRows(Arrays.stream(options).map(this::tr).toArray(String[]::new)));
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
        field.setHint(tr(hint));
        field.setTextSize(14*fontScale);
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
            String region=engine.regions.stored(entry);
            tag.setText(entry.type+"  ·  "+(region.isEmpty()?"":ExitRegions.flag(region)+" "+region+"  ·  ")+bidiProvider(entry.source));
            tag.setTextColor(tint);
            boolean dual = season != null && season.withRelay;
            direct.setText((dual ? "مستقیم  " : "") + timing(entry.direct));
            proxied.setText(tr("پروکسی  ") + timing(entry.via));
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

    private String timing(long ms) {
        return ms > 0 ? left(SeasonEntry.display(ms)) : tr(SeasonEntry.display(ms));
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
        option.setLayoutDirection(language.rtl()?View.LAYOUT_DIRECTION_RTL:View.LAYOUT_DIRECTION_LTR);
        option.setTextDirection(language.rtl()?View.TEXT_DIRECTION_RTL:View.TEXT_DIRECTION_LTR);
        option.setGravity((language.rtl()?Gravity.RIGHT:Gravity.LEFT)|Gravity.CENTER_VERTICAL);
        option.setMinHeight(dp(41));
        option.setTextSize(13*fontScale);
        option.setTextColor(theme.text);
        option.setText(tr(title));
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
        if(index<0)return theme.muted;
        int tint=TYPE_TINTS[index%TYPE_TINTS.length];
        if(theme!=LIGHT)return tint;
        float[] hsv=new float[3];
        Color.colorToHSV(tint,hsv);
        hsv[1]=Math.max(.63f,hsv[1]);
        hsv[2]=.44f;
        return Color.HSVToColor(hsv);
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
        button.setBackground(touch(selected ? theme.accent : theme.raised, theme.border, 16));
        button.setTextColor(selected ? theme.ink : theme.text);
    }

    private void weighted(LinearLayout row, View child, int height, int gap) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(height), 1);
        p.leftMargin = dp(gap);
        row.addView(child, p);
    }

    private void toast(String value) { Toast.makeText(this, tr(value), Toast.LENGTH_SHORT).show(); }

    private TextView fa(String value, float size) {
        TextView text = new TextView(this);
        text.setTextDirection(language.rtl()?View.TEXT_DIRECTION_RTL:View.TEXT_DIRECTION_LTR);
        text.setGravity((language.rtl()?Gravity.RIGHT:Gravity.LEFT)|Gravity.CENTER_VERTICAL);
        text.setTextSize(size*fontScale);
        text.setText(tr(value));
        text.setTextColor(theme.text);
        return text;
    }

    private TextView mono(String value, float size) {
        TextView text = new TextView(this);
        text.setTextDirection(View.TEXT_DIRECTION_LTR);
        text.setTypeface(Typeface.MONOSPACE);
        text.setTextSize(size*fontScale);
        text.setText(tr(value));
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
