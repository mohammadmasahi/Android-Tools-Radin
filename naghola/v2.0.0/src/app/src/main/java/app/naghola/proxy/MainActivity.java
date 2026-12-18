package app.naghola.proxy;

import android.app.Activity;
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
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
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
    private volatile boolean vpn;
    private volatile long lastVpnRead;
    private boolean sourcesScreen;
    private boolean configTab;
    private String filter = "";
    private String message = "";
    private int progressDone, progressTotal;
    private int generation;
    private SeasonWork work;
    private NetworkScope fileTransfer;
    private SeasonWork.Stage stage;

    private LinearLayout root, resultsScreen, sourceScreen, feedList, legend;
    private FrameLayout content, resultArea;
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
        store = new SeasonStore(this);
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
                season = loaded;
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

    @Override protected void onResume() {
        super.onResume();
        visible = true;
        readVpn(true);
        if (vpnSettingsOpened) {
            vpnSettingsOpened = false;
            root.postDelayed(() -> {
                if (!visible || isFinishing() || work != null || season == null || season.complete) return;
                if (!readVpn(true)) startTesting();
                else {
                    message = "VPN هنوز روشن است. برای آزمون آن را خاموش کنید.";
                    show();
                }
            }, 600);
        }
    }

    @Override protected void onStop() {
        visible = false;
        super.onStop();
        stopWork();
        if (fileTransfer != null) {
            fileTransfer.close();
            fileTransfer = null;
        }
        if (!vpnSettingsOpened && !isFinishing() && !isChangingConfigurations()) finishAndRemoveTask();
    }

    @Override public void onBackPressed() {
        if (sourcesScreen) {
            setScreen(false);
            return;
        }
        stopWork();
        finishAndRemoveTask();
    }

    private boolean readVpn(boolean refresh) {
        long now = SystemClock.elapsedRealtime();
        if (!refresh && now - lastVpnRead < 400) return vpn;
        if (networkManager == null) return false;
        boolean detected = false;
        try {
            Network active = networkManager.getActiveNetwork();
            NetworkCapabilities caps = active == null ? null : networkManager.getNetworkCapabilities(active);
            detected = caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
            if (!detected) {
                for (Network network : networkManager.getAllNetworks()) {
                    NetworkCapabilities candidate = networkManager.getNetworkCapabilities(network);
                    if (candidate != null && candidate.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                        detected = true;
                        break;
                    }
                }
            }
        } catch (RuntimeException error) {
            android.util.Log.w("Naghola", "Could not inspect VPN state", error);
        }
        vpn = detected;
        lastVpnRead = now;
        return detected;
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
        update = button("به‌روزرسانی", () -> setScreen(!sourcesScreen));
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
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(1000);
        progress.setContentDescription("پیشرفت به‌روزرسانی");
        LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(-1, dp(4));
        progressParams.topMargin = dp(7);
        info.addView(progress, progressParams);
        add(root, banner, 8);

        content = new FrameLayout(this);
        LinearLayout.LayoutParams contentParams = new LinearLayout.LayoutParams(-1, 0, 1);
        contentParams.topMargin = dp(9);
        root.addView(content, contentParams);
        makeResults();
        makeSources();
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
        sourceScreen.setVisibility(View.GONE);
        content.addView(sourceScreen, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout tools = row(Gravity.CENTER_VERTICAL);
        TextView relayEdit = button("تنظیم پروکسی", this::editRelay);
        TextView custom = button("افزودن منبع", this::customSource);
        weighted(tools, relayEdit, 42, 0);
        weighted(tools, custom, 42, 6);
        weighted(tools, button("انتخاب نوع", this::chooseTypes), 42, 6);
        sourceScreen.addView(tools);
        connectionSummary = fa("", 12);
        add(sourceScreen, connectionSummary, 7);
        LinearLayout choices = row(Gravity.CENTER_VERTICAL);
        TextView selectAll = button("انتخاب همه", () -> chooseAll(true));
        TextView clear = button("پاک کردن انتخاب", () -> chooseAll(false));
        weighted(choices, selectAll, 38, 0);
        weighted(choices, clear, 38, 6);
        add(sourceScreen, choices, 8);
        selectionSummary = fa("", 12);
        add(sourceScreen, selectionSummary, 6);

        ScrollView choicesScroll = new ScrollView(this);
        feedList = column();
        choicesScroll.addView(feedList, new ScrollView.LayoutParams(-1, -2));
        sourceScreen.addView(choicesScroll, new LinearLayout.LayoutParams(-1, 0, 1));
        start = button("شروع به‌روزرسانی", this::startCollection);
        sourceScreen.addView(start, new LinearLayout.LayoutParams(-1, dp(46)));
        rebuildFeedChecks();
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

    private void setScreen(boolean showingSources) {
        sourcesScreen = showingSources;
        show();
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
        update.setText(sourcesScreen ? "نتایج" : "به‌روزرسانی");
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
        resultsScreen.setVisibility(sourcesScreen ? View.GONE : View.VISIBLE);
        sourceScreen.setVisibility(sourcesScreen ? View.VISIBLE : View.GONE);
        style(proxyTab, !configTab);
        style(configsTab, configTab);
        empty.setTextColor(theme.muted);
        style(saveAll, false);
        style(action, true);
        style(start, true);
        boolean canExport = season != null && !season.rows.isEmpty() && work == null && fileTransfer == null;
        saveAll.setEnabled(canExport);
        saveAll.setAlpha(canExport ? 1f : 0.38f);
        start.setEnabled(work == null && !loading);
        start.setAlpha(start.isEnabled() ? 1f : 0.5f);
        if (work != null) action.setText("توقف");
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
        if (work != null && stage != SeasonWork.Stage.EXPORT) {
            metrics.setText(String.format(Locale.ROOT, "%s %d/%d  ·  PASS %d",
                    stage == SeasonWork.Stage.FETCH ? "FEEDS" : "TESTED", progressDone, progressTotal, approved));
        } else if (season != null) {
            metrics.setText(String.format(Locale.ROOT, "%d ITEMS  ·  %d PASS", season.rows.size(), approved));
        } else metrics.setText("");
        progress.setVisibility(work == null ? View.GONE : View.VISIBLE);
        progress.setIndeterminate(stage == SeasonWork.Stage.EXPORT);
        progress.setProgressTintList(ColorStateList.valueOf(theme.accent));
        progress.setIndeterminateTintList(ColorStateList.valueOf(theme.accent));
        progress.setProgressBackgroundTintList(ColorStateList.valueOf(theme.border));
        progress.setProgress(progressDone * 1000 / Math.max(1, progressTotal));
    }

    private void refreshRows() {
        ArrayList<SeasonEntry> rows = new ArrayList<>();
        if (season != null) {
            for (SeasonEntry entry : season.rows) {
                if ((entry.proxy == null) != configTab || (!filter.isEmpty() && !filter.equals(entry.type))) continue;
                rows.add(entry);
            }
        }
        adapter.rows = rows;
        adapter.notifyDataSetChanged();
        show();
    }

    private void statusAction() {
        if (work != null) {
            stopWork();
            message = "کار متوقف شد.";
            show();
        } else if (season != null && !season.complete) prepareTests();
        else setScreen(true);
    }

    private void startCollection() {
        if (work != null || loading) return;
        List<ProxySources.Feed> selected = new ArrayList<>();
        for (ProxySources.Feed feed : feeds) if (selectedSources.contains(sourceKey(feed))) selected.add(feed);
        if (selected.isEmpty()) {
            toast("حداقل یک منبع را انتخاب کنید.");
            return;
        }
        if (selectedTypes.isEmpty()) {
            toast("حداقل یک نوع را انتخاب کنید.");
            return;
        }
        Set<String> types = new HashSet<>(selectedTypes);
        setScreen(false);
        Relay relay = relayOn ? savedRelay : null;
        boolean onVpn = readVpn(true);
        begin(SeasonWork.Stage.FETCH, selected.size(),
                onVpn ? "دریافت فهرست با VPN روشن" : "دریافت فهرست منابع انتخاب‌شده", job -> {
            SeasonWork.Collected result = job.collect(selected, types, relay, update -> report(job, update, SeasonWork.Stage.FETCH));
            if (!result.season.rows.isEmpty()) {
                job.network().requireActive();
                store.save(result.season);
                publishIndex(result.season);
            }
            runOnUiThread(() -> collected(tokenFor(job), result));
        });
    }

    private void collected(int token, SeasonWork.Collected result) {
        if (!finish(token)) return;
        if (result.season.rows.isEmpty()) {
            message = "برای نوع‌های انتخابی موردی دریافت نشد.";
            show();
            return;
        }
        season = result.season;
        old = false;
        message = result.failed == 0 && result.partial.isEmpty() ? "فهرست دریافت و ذخیره شد."
                : "دریافت شد  ·  منابع خالی یا ناموفق " + result.failed + "  ·  دریافت ناقص " + result.partial.size();
        refreshRows();
        if (result.failed > 0 || !result.partial.isEmpty()) toast(message);
        prepareTests();
    }

    private void prepareTests() {
        if (work != null || season == null || season.complete) return;
        if (!readVpn(true)) {
            startTesting();
            return;
        }
        message = "برای شروع آزمون، VPN را خاموش کنید.";
        show();
        if (vpnDialog != null && vpnDialog.isShowing()) return;
        vpnDialog = new AlertDialog.Builder(this)
                .setTitle("فهرست آمادهٔ آزمون است")
                .setMessage("VPN روشن است. آن را در تنظیمات خاموش کنید و به برنامه برگردید.")
                .setPositiveButton("تنظیمات VPN", (dialog, which) -> goToVpnSettings())
                .setNeutralButton("بررسی دوباره", (dialog, which) -> root.post(this::prepareTests))
                .setNegativeButton("بعداً", null)
                .show();
    }

    private void goToVpnSettings() {
        try {
            vpnSettingsOpened = true;
            startActivity(new Intent("android.settings.VPN_SETTINGS"));
        } catch (ActivityNotFoundException failure) {
            try {
                startActivity(new Intent(Settings.ACTION_SETTINGS));
            } catch (ActivityNotFoundException unavailable) {
                vpnSettingsOpened = false;
                toast("تنظیمات VPN را دستی باز کنید.");
            }
        }
    }

    private void startTesting() {
        if (work != null || season == null || season.complete) return;
        if (readVpn(true)) {
            prepareTests();
            return;
        }
        Season input = season;
        Relay relay = relayOn ? savedRelay : null;
        begin(SeasonWork.Stage.TEST, input.rows.size(), relay == null ? "آزمون مستقیم" : "آزمون مستقیم و با پروکسی", job -> {
            Season output = job.test(input, relay, () -> readVpn(false), update -> report(job, update, SeasonWork.Stage.TEST), store);
            publishIndex(output);
            runOnUiThread(() -> {
                if (!finish(tokenFor(job))) return;
                season = output;
                if (output.complete) message = "آزمون این نشست کامل شد.";
                else message = "آزمون متوقف شد. پس از خاموش کردن VPN ادامه دهید.";
                refreshRows();
                if (!output.complete && visible && readVpn(true)) prepareTests();
            });
        });
    }

    private void publishIndex(Season data) {
        try {
            store.publishIndex(data);
        } catch (Exception failure) {
            android.util.Log.w("Naghola", "Could not export season index", failure);
            runOnUiThread(() -> {
                if (visible) toast("نوشتن پوشهٔ دانلود ممکن نشد. نشست داخل برنامه ذخیره است.");
            });
        }
    }

    private void begin(SeasonWork.Stage phase, int total, String description, SeasonWork.Task task) {
        final int token = ++generation;
        stage = phase;
        progressDone = 0;
        progressTotal = total;
        message = description;
        work = new SeasonWork(phase, task, failure -> runOnUiThread(() -> {
            if (!finish(token)) return;
            android.util.Log.w("Naghola", "Season action failed", failure);
            message = "انجام کار کامل نشد.";
            toast(message);
            show();
        }));
        show();
        work.start();
    }

    private int tokenFor(SeasonWork job) {
        return work == job ? generation : -1;
    }

    private void report(SeasonWork job, SeasonWork.Progress update, SeasonWork.Stage expected) {
        runOnUiThread(() -> {
            if (work != job || stage != expected || isFinishing()) return;
            progressDone = update.done;
            progressTotal = update.total;
            if (update.update != null) {
                season = update.update;
                old = false;
                refreshRows();
            } else showMetrics();
        });
    }

    private boolean finish(int token) {
        if (token != generation || work == null || isFinishing()) return false;
        work = null;
        stage = null;
        return true;
    }

    private void stopWork() {
        if (work == null) return;
        generation++;
        SeasonWork previous = work;
        work = null;
        stage = null;
        previous.stop();
    }

    private void bulkExport() {
        if (work != null || fileTransfer != null || season == null || season.rows.isEmpty()) return;
        Season input = season;
        Relay relay = relayOn ? savedRelay : null;
        begin(SeasonWork.Stage.EXPORT, input.rows.size(), "ذخیرهٔ همهٔ فایل‌های نشست", job -> {
            int failed = store.saveAll(input, job.network(), relay);
            runOnUiThread(() -> {
                if (!finish(tokenFor(job))) return;
                message = failed == 0 ? "ZIP نشست ذخیره شد."
                        : "ZIP نشست ذخیره شد. " + failed + " فایل دریافت نشد.";
                show();
                toast(Season.PATH + input.id + "/naghola-proxy-all.zip");
            });
        });
    }

    private void itemAction(SeasonEntry entry) {
        if (entry.telegram()) {
            ProxyEntry proxy = entry.proxy;
            String nativeLink = "tg://" + proxy.telegramPath() + proxy.telegramQuery();
            if (!openLink(nativeLink) && !openLink(proxy.reusableLink())) copy(entry.payload);
        } else if (entry.proxy != null && entry.proxy.kind == ProxyEntry.Kind.WEB) {
            if (!openLink(entry.payload)) copy(entry.payload);
        } else if (entry.isFile()) {
            exportOne(entry);
        } else {
            copy(entry.payload);
        }
    }

    private void exportOne(SeasonEntry entry) {
        if (season == null || fileTransfer != null || stage == SeasonWork.Stage.EXPORT) return;
        Season input = season;
        Relay relay = relayOn ? savedRelay : null;
        NetworkScope transfer = new NetworkScope();
        fileTransfer = transfer;
        NetworkScope.threads("naghola-config").newThread(() -> {
            try (NetworkScope io = transfer) {
                String saved = store.saveFile(input, entry, io, relay);
                runOnUiThread(() -> {
                    if (fileTransfer == transfer) toast(Season.PATH + input.id + "/" + saved);
                });
            } catch (Exception failed) {
                runOnUiThread(() -> {
                    if (fileTransfer == transfer) toast("دریافت یا ذخیرهٔ فایل ممکن نشد.");
                });
            } finally {
                runOnUiThread(() -> {
                    if (fileTransfer == transfer) {
                        fileTransfer = null;
                        show();
                    }
                });
            }
        }).start();
        show();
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
        if (work != null) {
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
        if (work != null) {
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
        if (work != null) return;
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
