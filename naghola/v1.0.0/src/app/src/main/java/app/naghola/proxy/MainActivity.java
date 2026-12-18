package app.naghola.proxy;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.ToggleButton;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public final class MainActivity extends Activity {
    private static final int NO_COLOR = Color.TRANSPARENT;
    private static final int TOP_LIMIT = 10;

    private static final Theme GREEN = new Theme(0xff08110e, 0xff0e1b16, 0xff14251c,
            0xff254131, 0xff79f6ad, 0xffe7f9ee, 0xffa7beb1, 0xff092417);
    private static final Theme RED = new Theme(0xff150b0d, 0xff211014, 0xff2b1419,
            0xff572932, 0xffff8491, 0xffffeff1, 0xffd4acb1, 0xff340f16);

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

    private Theme theme = GREEN;
    private LinearLayout root, terminal, resultRows, footer;
    private MatrixGlyphs terminalFrame;
    private TextView logo, brand, modeCaption, terminalLabel, phase, metrics, saveStatus;
    private TextView resultsTitle, telegramTab, otherTab, scanButton;
    private ToggleButton fallbackButton;
    private ProgressBar progress;
    private ScrollView resultScroll;
    private boolean fallback;
    private boolean telegramTabSelected = true;
    private ScanSession scan;
    private int scanId;
    private ScanSession.State state;
    private boolean expandedAttempted;
    private Theme resultTheme;
    private boolean resultTab;
    private String emptyText;
    private List<ProxyProbe.Result> visibleResults = Collections.emptyList();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        makeScreen();
        render();
        startScan();
    }

    @Override
    protected void onStop() {
        super.onStop();
        stopScan();
        if (!isFinishing() && !isChangingConfigurations()) finishAndRemoveTask();
    }

    @Override
    public void onBackPressed() {
        stopScan();
        finishAndRemoveTask();
    }

    private void makeScreen() {
        root = column();
        root.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        root.setPadding(dp(20), dp(12), dp(20), dp(8));
        setContentView(root);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((v, window) -> {
                Insets bars = window.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                v.setPadding(bars.left + dp(20), bars.top + dp(12), bars.right + dp(20), bars.bottom + dp(8));
                return window;
            });
            root.requestApplyInsets();
        }

        LinearLayout bar = row(Gravity.CENTER_VERTICAL);
        logo = mono(">_", 18);
        logo.setGravity(Gravity.CENTER);
        bar.addView(logo, new LinearLayout.LayoutParams(dp(40), dp(40)));
        brand = mono("Naghola proxy", 18);
        brand.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        brand.setMaxLines(1);
        brand.setAutoSizeTextTypeUniformWithConfiguration(12, 18, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        LinearLayout.LayoutParams brandParams = new LinearLayout.LayoutParams(0, -2, 1);
        brandParams.leftMargin = dp(10);
        bar.addView(brand, brandParams);

        modeCaption = persian("حالت اختلال", 12);
        modeCaption.setGravity(Gravity.CENTER);
        modeCaption.setPadding(dp(5), 0, dp(8), 0);
        bar.addView(modeCaption, new LinearLayout.LayoutParams(-2, -1));
        fallbackButton = new ToggleButton(this);
        fallbackButton.setTextOn("ON");
        fallbackButton.setTextOff("OFF");
        fallbackButton.setChecked(false);
        fallbackButton.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        fallbackButton.setTextSize(12);
        fallbackButton.setMinimumWidth(0);
        fallbackButton.setMinWidth(0);
        fallbackButton.setMinimumHeight(0);
        fallbackButton.setPadding(0, 0, 0, 0);
        fallbackButton.setContentDescription("حالت اختلال");
        bar.addView(fallbackButton, new LinearLayout.LayoutParams(dp(56), dp(44)));
        modeCaption.setOnClickListener(view -> fallbackButton.performClick());
        fallbackButton.setOnCheckedChangeListener((button, enabled) -> setFallback(enabled));
        root.addView(bar, new LinearLayout.LayoutParams(-1, dp(46)));

        terminalFrame = new MatrixGlyphs();
        terminal = column();
        terminal.setPadding(dp(16), dp(13), dp(16), dp(14));
        terminalFrame.addView(terminal, new FrameLayout.LayoutParams(-1, -2));
        add(root, terminalFrame, 14);

        terminalLabel = mono(">_ SCAN", 11);
        terminalLabel.setLetterSpacing(0.13f);
        terminal.addView(terminalLabel);
        phase = persian("", 18);
        phase.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        phase.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
        add(terminal, phase, 5);

        metrics = mono("", 12);
        add(terminal, metrics, 8);

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(1000);
        LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(-1, dp(5));
        progressParams.topMargin = dp(10);
        terminal.addView(progress, progressParams);
        progress.setContentDescription("پیشرفت پویش");

        resultsTitle = persian("سریع‌ترین پروکسی‌ها", 17);
        resultsTitle.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        add(root, resultsTitle, 17);

        LinearLayout tabs = row(Gravity.CENTER_VERTICAL);
        telegramTab = tab(tabs, "تلگرام", true);
        otherTab = tab(tabs, "سایر پروکسی‌ها", false);
        add(root, tabs, 8);

        resultScroll = new ScrollView(this);
        resultScroll.setFillViewport(false);
        resultScroll.setClipToPadding(false);
        resultScroll.setVerticalScrollBarEnabled(false);
        resultRows = column();
        resultScroll.addView(resultRows, new ScrollView.LayoutParams(-1, -2));
        LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(-1, 0, 1);
        scrollParams.topMargin = dp(9);
        root.addView(resultScroll, scrollParams);

        footer = column();
        footer.setPadding(0, dp(8), 0, dp(2));
        root.addView(footer, new LinearLayout.LayoutParams(-1, -2));
        scanButton = persian("", 14);
        scanButton.setGravity(Gravity.CENTER);
        scanButton.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        scanButton.setOnClickListener(view -> {
            if (scan != null) stopScan();
            else startScan();
        });
        footer.addView(scanButton, new LinearLayout.LayoutParams(-1, dp(44)));

        saveStatus = persian("", 11);
        saveStatus.setGravity(Gravity.CENTER);
        saveStatus.setLineSpacing(dp(2), 1);
        saveStatus.setMinHeight(dp(18));
        add(footer, saveStatus, 6);
    }

    private TextView tab(LinearLayout tabs, String label, boolean telegram) {
        TextView view = persian(label, 13);
        view.setGravity(Gravity.CENTER);
        view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(42), 1);
        if (!telegram) params.leftMargin = dp(7);
        tabs.addView(view, params);
        view.setOnClickListener(clicked -> {
            if (telegramTabSelected == telegram) return;
            telegramTabSelected = telegram;
            resultScroll.scrollTo(0, 0);
            drawResults();
        });
        return view;
    }

    private void setFallback(boolean enabled) {
        fallback = enabled;
        theme = enabled ? RED : GREEN;
        if (scan != null) scan.setFallback(enabled);
        if (!enabled && state != null && state.expanded()) stopScan();
        if (enabled && scan == null && (state == null || state.results.isEmpty())) {
            startScan();
        } else {
            render();
        }
    }

    private void startScan() {
        if (scan != null) stopScan();
        telegramTabSelected = true;
        expandedAttempted = false;
        resultScroll.scrollTo(0, 0);
        state = new ScanSession.State(ScanSession.Phase.FETCH, 0, 0, 0, 0,
                Collections.emptyList(), "", false);
        int id = ++scanId;
        scan = new ScanSession(this, fallback, update -> runOnUiThread(() -> {
            if (scanId != id || scan == null) return;
            state = update;
            expandedAttempted |= update.expanded();
            if (update.phase == ScanSession.Phase.DONE || update.phase == ScanSession.Phase.ERROR) {
                scan = null;
            }
            renderState();
            drawResults();
        }));
        render();
        scan.start();
    }

    private void stopScan() {
        if (scan == null) return;
        scanId++;
        scan.cancel();
        scan = null;
        state = state.stopped();
        renderState();
        drawResults();
    }

    private void render() {
        root.setBackgroundColor(theme.base);
        if (Build.VERSION.SDK_INT < 35) {
            getWindow().setStatusBarColor(theme.base);
            getWindow().setNavigationBarColor(theme.base);
        }
        logo.setBackground(box(theme.raised, theme.border, 11));
        logo.setTextColor(theme.accent);
        brand.setTextColor(theme.text);
        modeCaption.setTextColor(theme.muted);
        fallbackButton.setTextColor(fallback ? theme.ink : theme.accent);
        fallbackButton.setBackground(touchBox(fallback ? theme.accent : theme.raised, theme.border, 11));
        terminalFrame.setBackground(box(theme.panel, theme.border, 15));
        terminalFrame.setClipToOutline(true);
        terminalFrame.invalidate();
        terminalLabel.setTextColor(theme.accent);
        phase.setTextColor(theme.text);
        metrics.setTextColor(theme.muted);
        progress.setProgressTintList(ColorStateList.valueOf(theme.accent));
        progress.setProgressBackgroundTintList(ColorStateList.valueOf(theme.border));
        resultsTitle.setTextColor(theme.text);
        footer.setBackgroundColor(theme.base);
        saveStatus.setTextColor(theme.muted);
        renderState();
        drawResults();
    }

    private void renderState() {
        if (state == null) return;
        String display;
        switch (state.phase) {
            case FETCH: display = "دریافت تازه‌ترین لینک‌ها"; break;
            case TEST: display = "در حال آزمون پروکسی‌ها"; break;
            case FALLBACK_FETCH: display = "دریافت از منابع بیشتر"; break;
            case FALLBACK_TEST: display = "آزمون منابع جایگزین"; break;
            case ERROR: display = "خطا در پویش"; break;
            case STOPPED: display = "پویش متوقف شد"; break;
            default: display = "پویش کامل شد";
        }
        phase.setText(display);
        if (state.phase == ScanSession.Phase.FETCH || state.phase == ScanSession.Phase.FALLBACK_FETCH) {
            metrics.setText(String.format(Locale.ROOT, "FEEDS  %02d/%02d", state.feedsRead, state.feedsTotal));
        } else {
            metrics.setText(String.format(Locale.ROOT, "TESTED  %03d/%03d    PASS  %02d",
                    state.checked, state.total, state.results.size()));
        }
        int max = state.phase == ScanSession.Phase.FETCH || state.phase == ScanSession.Phase.FALLBACK_FETCH
                ? state.feedsTotal : state.total;
        int value = state.phase == ScanSession.Phase.FETCH || state.phase == ScanSession.Phase.FALLBACK_FETCH
                ? state.feedsRead : state.checked;
        progress.setProgress(state.phase == ScanSession.Phase.DONE ? 1000 : value * 1000 / Math.max(1, max));
        boolean running = scan != null;
        scanButton.setText(running ? "■  توقف پویش" : "▶  پویش دوباره");
        scanButton.setTextColor(running ? theme.accent : theme.ink);
        scanButton.setBackground(touchBox(running ? theme.raised : theme.accent, theme.border, 10));
        if (state.saveFailed) saveStatus.setText("ذخیرهٔ همهٔ لینک‌ها در پوشهٔ دانلود ناموفق بود.");
        else if (!state.file.isEmpty()) saveStatus.setText("فایل لینک‌ها ذخیره شد\nDownload/TG PROXYs/" + state.file);
        else saveStatus.setText("محل ذخیرهٔ لینک‌ها  Download/TG PROXYs");
    }

    private void drawResults() {
        select(telegramTab, telegramTabSelected);
        select(otherTab, !telegramTabSelected);
        if (state == null) return;
        List<ProxyProbe.Result> visible = new ArrayList<>(TOP_LIMIT);
        for (ProxyProbe.Result result : state.results) {
            if (result.entry.telegram() != telegramTabSelected) continue;
            visible.add(result);
            if (visible.size() == TOP_LIMIT) break;
        }
        String empty = visible.isEmpty() ? emptyMessage() : "";
        if (resultTheme == theme && resultTab == telegramTabSelected
                && visibleResults.equals(visible) && empty.equals(emptyText)) return;

        resultTheme = theme;
        resultTab = telegramTabSelected;
        visibleResults = visible;
        emptyText = empty;
        resultRows.removeAllViews();
        for (int i = 0; i < visible.size(); i++) {
            add(resultRows, resultRow(visible.get(i), i + 1), i == 0 ? 0 : 6);
        }
        if (visible.isEmpty()) showEmpty(empty);
    }

    private void select(TextView view, boolean selected) {
        view.setSelected(selected);
        view.setTextColor(selected ? theme.accent : theme.muted);
        view.setBackground(touchBox(selected ? theme.raised : theme.base, theme.border, 9));
    }

    private View resultRow(ProxyProbe.Result result, int rank) {
        ProxyEntry entry = result.entry;
        LinearLayout card = row(Gravity.CENTER_VERTICAL);
        card.setMinimumHeight(dp(62));
        card.setPadding(dp(12), dp(6), dp(12), dp(6));
        card.setBackground(touchBox(theme.panel, theme.border, 10));

        TextView position = mono(String.format(Locale.ROOT, "%02d", rank), 12);
        position.setTextColor(theme.muted);
        card.addView(position, new LinearLayout.LayoutParams(dp(30), -2));

        LinearLayout description = column();
        TextView host = mono(entry.kind == ProxyEntry.Kind.WEB ? entry.host : entry.address(), 13);
        host.setTextColor(theme.text);
        host.setSingleLine(true);
        host.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        description.addView(host, new LinearLayout.LayoutParams(-1, -2));
        TextView type = mono(entry.kind.label + "  ·  " + entry.source, 11);
        type.setTextColor(theme.muted);
        type.setSingleLine(true);
        type.setEllipsize(TextUtils.TruncateAt.END);
        add(description, type, 4);
        card.addView(description, new LinearLayout.LayoutParams(0, -2, 1));

        TextView latency = mono(result.milliseconds + " ms", 13);
        latency.setTextColor(theme.accent);
        latency.setGravity(Gravity.RIGHT);
        latency.setPadding(dp(8), 0, 0, 0);
        latency.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        card.addView(latency, new LinearLayout.LayoutParams(-2, -2));
        card.setFocusable(true);
        card.setContentDescription(host.getText() + ", " + type.getText() + ", " + latency.getText());
        card.setOnClickListener(view -> {
            if (entry.telegram()) openTelegram(entry);
            else if (entry.kind == ProxyEntry.Kind.WEB) openLink(entry.webUrl);
            else showDetails(result);
        });
        card.setOnLongClickListener(view -> {
            showDetails(result);
            return true;
        });
        return card;
    }

    private String emptyMessage() {
        if (scan != null) return "پروکسی‌های پاسخ‌گو اینجا نمایش داده می‌شوند.";
        if (state.phase == ScanSession.Phase.STOPPED) return "برای شروع، «پویش دوباره» را بزنید.";
        if (state.phase == ScanSession.Phase.ERROR) return "پویش با خطا روبه‌رو شد.";
        if (!telegramTabSelected && !expandedAttempted) {
            return "SOCKS4، HTTP و وب‌پروکسی در پویش گسترده بررسی می‌شوند.";
        }
        if (telegramTabSelected && !fallback && state.results.isEmpty()) {
            String reason = state.total == 0 ? "لینکی از منابع اصلی دریافت نشد." : "پروکسی تلگرام پاسخ نداد.";
            return reason + "\nبرای جست‌وجوی بیشتر، حالت اختلال را روشن کنید.";
        }
        return "پروکسی پاسخ‌گو در این دسته پیدا نشد.";
    }

    private void showEmpty(String label) {
        TextView empty = persian(label, 13);
        empty.setTextColor(theme.muted);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(dp(14), dp(16), dp(14), dp(16));
        empty.setLineSpacing(dp(3), 1);
        empty.setBackground(box(theme.panel, theme.border, 10));
        resultRows.addView(empty, new LinearLayout.LayoutParams(-1, -2));
    }

    private void openTelegram(ProxyEntry entry) {
        String nativeLink = "tg://" + entry.telegramPath() + entry.telegramQuery();
        if (!openLink(nativeLink) && !openLink(entry.reusableLink())) {
            copy(entry.reusableLink());
        }
    }

    private boolean openLink(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            return true;
        } catch (ActivityNotFoundException ignored) {
            return false;
        }
    }

    private void showDetails(ProxyProbe.Result result) {
        ProxyEntry entry = result.entry;
        String details = entry.details(result.milliseconds, result.method);
        TextView value = mono(details, 13);
        value.setTextColor(theme.text);
        value.setTextIsSelectable(true);
        value.setPadding(dp(20), dp(10), dp(20), dp(10));
        value.setLineSpacing(dp(4), 1);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(value, new ViewGroup.LayoutParams(-1, -2));
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("جزئیات " + entry.kind.label)
                .setView(scroll)
                .setPositiveButton("کپی لینک", (d, which) -> copy(entry.reusableLink()))
                .setNeutralButton("کپی همه", (d, which) -> copy(details))
                .setNegativeButton("بستن", null)
                .create();
        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(box(theme.panel, theme.border, 15));
        }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(theme.accent);
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setTextColor(theme.accent);
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(theme.muted);
    }

    private void copy(String text) {
        ClipboardManager clipboard = getSystemService(ClipboardManager.class);
        if (clipboard == null) return;
        clipboard.setPrimaryClip(ClipData.newPlainText("Proxy", text));
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(this, "کپی شد", Toast.LENGTH_SHORT).show();
    }

    private LinearLayout column() {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    private LinearLayout row(int gravity) {
        LinearLayout view = new LinearLayout(this);
        view.setBaselineAligned(false);
        view.setGravity(gravity);
        view.setOrientation(LinearLayout.HORIZONTAL);
        return view;
    }

    private TextView mono(String text, float size) {
        TextView view = new TextView(this);
        view.setTypeface(Typeface.MONOSPACE);
        view.setTextSize(size);
        view.setTextDirection(View.TEXT_DIRECTION_LTR);
        view.setText(text);
        return view;
    }

    private TextView persian(String text, float size) {
        TextView view = new TextView(this);
        view.setTextDirection(View.TEXT_DIRECTION_RTL);
        view.setTextSize(size);
        view.setText(text);
        return view;
    }

    private void add(LinearLayout parent, View child, int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(top);
        parent.addView(child, params);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable box(int fill, int stroke, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(radius));
        if (stroke != NO_COLOR) shape.setStroke(dp(1), stroke);
        return shape;
    }

    private RippleDrawable touchBox(int fill, int stroke, int radius) {
        return new RippleDrawable(ColorStateList.valueOf((theme.accent & 0x00ffffff) | 0x26000000),
                box(fill, stroke, radius), box(Color.WHITE, NO_COLOR, radius));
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
