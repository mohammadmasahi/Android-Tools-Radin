package app.naghola.proxy;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

final class ScanEngine {
    static final class State {
        final boolean busy;
        final SeasonWork.Stage stage;
        final Season season;
        final String message;
        final int done, total;
        final boolean waitingForVpn;

        State(boolean busy, SeasonWork.Stage stage, Season season, String message, int done, int total,
              boolean waitingForVpn) {
            this.busy = busy;
            this.stage = stage;
            this.season = season;
            this.message = message;
            this.done = done;
            this.total = total;
            this.waitingForVpn = waitingForVpn;
        }
    }

    private static ScanEngine instance;
    private final Context app;
    final SeasonStore store;
    final EndpointFilter filter;
    final MonitorPlan monitor;
    final SourceBook sources;
    final android.content.SharedPreferences checks;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Consumer<State>> observers = new ArrayList<>();
    private State state = new State(false, null, null, "", 0, 0, false);
    private SeasonWork active;
    private SeasonWork.Task pending;
    private ScanService service;
    private boolean location;
    private boolean stopping;
    private boolean presentCheckpoint;
    private int generation;
    private int stopCount;

    static synchronized ScanEngine get(Context context) {
        if (instance == null) instance = new ScanEngine(context.getApplicationContext());
        return instance;
    }

    private ScanEngine(Context context) {
        app = context;
        store = new SeasonStore(app);
        filter = new EndpointFilter(app);
        monitor = new MonitorPlan(app);
        sources = new SourceBook(app);
        checks = app.getSharedPreferences("sourceChecks", Context.MODE_PRIVATE);
    }

    void listen(Consumer<State> observer) {
        observers.add(observer);
        observer.accept(state);
    }

    void remove(Consumer<State> observer) { observers.remove(observer); }

    boolean running() { return state.busy; }
    int stopCount() { return stopCount; }

    private boolean submit(SeasonWork.Stage stage, String label, int total, boolean needsLocation, SeasonWork.Task task) {
        if (running()) return false;
        location = needsLocation;
        presentCheckpoint = false;
        pending = task;
        generation++;
        publish(new State(true, stage, state.season, label, 0, total, false));
        try {
            app.startForegroundService(new Intent(app, ScanService.class));
            return true;
        } catch (RuntimeException denied) {
            pending = null;
            finish(state.season, "اندروید اجازهٔ شروع اجرای پس‌زمینه را نداد.", false);
            return false;
        }
    }

    boolean attach(ScanService source) {
        if (pending == null) return service == source && active != null;
        service = source;
        try {
            service.enterForeground(state, location);
        } catch (RuntimeException denied) {
            pending = null;
            finish(state.season, "شروع سرویس ممکن نشد. مجوزها و محدودیت‌های اندروید را بررسی کنید.", false);
            return false;
        }
        SeasonWork.Task task = pending;
        pending = null;
        startWorker(state.stage, task);
        return true;
    }

    private void startWorker(SeasonWork.Stage stage, SeasonWork.Task task) {
        int ticket = generation;
        active = new SeasonWork(stage, task, error -> main.post(() -> {
            if (generation != ticket || !running() || stopping) return;
            android.util.Log.w("Naghola", "Background operation failed", error);
            finish(state.season, "عملیات کامل نشد. بخش ذخیره‌شده در برنامه باقی است.", false);
        }));
        active.start();
    }

    void collect(List<ProxySources.Feed> feeds, Set<String> types, Relay relay, boolean monitoring) {
        NetworkRoute initial = NetworkRoute.read(app, false);
        String selection = monitoring ? MonitorPlan.signature(feeds, types) : "";
        if (monitoring && !initial.vpn) {
            announce("برای دریافت همهٔ منابع، ابتدا VPN را روشن کنید.");
            return;
        }
        submit(SeasonWork.Stage.FETCH, monitoring ? "دریافت منابع انتخابی با VPN"
                : "دریافت منابع انتخاب‌شده", feeds.size(), false, job -> {
            if (monitoring) job.network().bind(initial.network);
            SeasonWork.Collected result = job.collect(feeds, types, relay, sources, progress -> report(job, progress, !monitoring));
            job.network().requireActive();
            if (monitoring && !initial.unchanged(NetworkRoute.read(app, false), false)) {
                main.post(() -> complete(job, null, "مسیر VPN تغییر کرد. دریافت این مرحله باید تکرار شود.", false));
                return;
            }
            writeDiscovery(result);
            if (result.season.rows.isEmpty()) {
                main.post(() -> complete(job, null, "رکوردی پیدا نشد. گزارش موارد پیدا نشده را ببینید.", false));
                return;
            }
            if (monitoring) {
                store.save(result.season, MonitorPlan.BASELINE);
                monitor.start(result.season.id, selection);
                store.publishMonitor(result.season, "input");
                main.post(() -> complete(job, null, "فهرست مبنا دریافت شد. مسیرهای پایش را اجرا کنید.", false));
            } else {
                store.save(result.season);
                boolean exported = publishIndex(result.season);
                main.post(() -> {
                    if (!owns(job)) return;
                    if (NetworkRoute.read(app, false).vpn) {
                        finish(result.season, exported ? "فهرست آماده است. برای آزمون VPN را خاموش کنید."
                                : "فهرست در برنامه ذخیره شد. برای آزمون VPN را خاموش کنید.", true);
                    } else {
                        publish(new State(true, SeasonWork.Stage.TEST, result.season, "آزمون مسیرها",
                                0, result.season.rows.size(), false));
                        presentCheckpoint = true;
                        startWorker(SeasonWork.Stage.TEST, worker -> ordinary(worker, result.season, relay));
                    }
                });
            }
        });
    }

    void test(Season season, Relay relay) {
        if (NetworkRoute.read(app, false).vpn) {
            publish(new State(false, null, season, "برای ادامهٔ آزمون، VPN را خاموش کنید.", 0, 0, true));
            return;
        }
        if (submit(SeasonWork.Stage.TEST, "آزمون مسیرها", season.rows.size(), false,
                job -> ordinary(job, season, relay))) presentCheckpoint = true;
    }

    private void ordinary(SeasonWork job, Season input, Relay relay) throws Exception {
        NetworkRoute initial = NetworkRoute.read(app, false);
        if (initial.vpn || initial.network == null) {
            main.post(() -> complete(job, input, initial.vpn ? "برای آزمون VPN را خاموش کنید."
                    : "اینترنت را وصل کنید و دوباره ادامه دهید.", initial.vpn));
            return;
        }
        job.network().bind(initial.network);
        RouteGuard guard = new RouteGuard(app, initial, false);
        Set<String> skipped = filter.blocked();
        Season output = job.test(input, relay, guard, update -> report(job, update, true), store::save, skipped);
        if (output.complete && !guard.getAsBoolean()) filter.apply(output);
        boolean exported = publishIndex(output);
        String result = output.complete
                ? "آزمون کامل شد." + (filter.blocked().isEmpty() ? "" : " فهرست فیلترشده‌ها به‌روز شد.")
                : "مسیر شبکه تغییر کرد. آزمون قابل ادامه است.";
        if (!exported) result += " گزارش فقط در برنامه ذخیره است.";
        boolean waiting = !output.complete && NetworkRoute.read(app, false).vpn;
        String label = waiting ? "برای ادامهٔ آزمون VPN را خاموش کنید." : result;
        main.post(() -> complete(job, output, label, waiting));
    }

    void testMonitor(MonitorPlan.Route route, NetworkRoute captured, Relay relay) {
        String id = monitor.id();
        String mismatch = route.mismatch(captured);
        if (id.isEmpty() || !mismatch.isEmpty()) {
            announce(id.isEmpty() ? "ابتدا فهرست مبنا را با VPN دریافت کنید." : mismatch);
            return;
        }
        String oldStatus = monitor.status(route);
        if ("done".equals(oldStatus)) {
            announce("این مرحله کامل شده است. برای دیدن نتیجه، گزینهٔ گزارش مسیر را بزنید.");
            return;
        }
        String cellCheck = monitor.checkCell(route, captured.cell);
        if (!cellCheck.isEmpty()) {
            announce(cellCheck);
            return;
        }
        submit(SeasonWork.Stage.TEST, route.label(), 0, route.mobile(), job -> {
            Season input = "skipped".equals(oldStatus) ? null : store.readMonitor(id, route.checkpoint());
            if (input == null) input = store.readMonitor(id, MonitorPlan.BASELINE);
            if (input == null) throw new IOException("Monitor baseline not available");
            job.network().bind(captured.network);
            RouteGuard guard = new RouteGuard(app, captured, route.mobile());
            if (guard.getAsBoolean()) {
                main.post(() -> complete(job, null, "مسیر شبکه تغییر کرده است. مرحله را دوباره انتخاب کنید.", false));
                return;
            }
            String file = route.checkpoint();
            monitor.mark(route, "running", captured.cell);
            Season output = job.test(input, relay, guard, progress -> report(job, progress, false),
                    checkpoint -> store.save(checkpoint, file), filter.blocked());
            boolean finished = output.complete && !guard.getAsBoolean();
            monitor.mark(route, finished ? "done" : "paused", captured.cell);
            store.publishMonitor(output, route.key());
            main.post(() -> complete(job, null, finished ? "گزارش مسیر ذخیره شد."
                    : "مسیر یا سلول تغییر کرد. آزمون متوقف و گزارش نیمه‌تمام ذخیره شد.", false));
        });
    }

    void diagnose(List<ProxySources.Feed> feeds, Relay relay) {
        NetworkRoute path = NetworkRoute.read(app, false);
        if (path.network == null) { announce("برای آزمون منابع، اینترنت را وصل کنید."); return; }
        submit(SeasonWork.Stage.FETCH, "آزمون ارتباط با منابع", feeds.size(), false, job -> {
            job.network().bind(path.network);
            RouteGuard guard = new RouteGuard(app, path, false);
            String stamp = java.time.ZonedDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
            job.diagnose(feeds, relay, update -> report(job, update, false), (feed, result) -> {
                if (!guard.getAsBoolean()) {
                    String key = SourceBook.key(feed);
                    String text = result + "\n" + stamp + "  ·  " + path.label();
                    checks.edit().putString(key, text).putString((path.vpn ? "vpn:" : "direct:") + key, text).apply();
                }
            });
            main.post(() -> complete(job, null, guard.getAsBoolean()
                    ? "مسیر شبکه تغییر کرد. فقط نتیجه‌های پیش از تغییر ذخیره شدند."
                    : "آزمون منابع تمام شد. نتیجه‌ها در مدیریت منابع دیده می‌شوند.", false));
        });
    }

    void export(Season input, Relay relay) {
        submit(SeasonWork.Stage.EXPORT, "ذخیرهٔ ZIP نشست", 0, false, job -> {
            int failed = store.saveAll(input, job.network(), relay);
            String message = failed == 0 ? "ZIP نشست در پوشهٔ دانلود ذخیره شد."
                    : "ZIP نشست ذخیره شد. " + failed + " فایل دریافت نشد.";
            main.post(() -> complete(job, null, message, false));
        });
    }

    void stop() {
        if (!running() || stopping) return;
        stopCount++;
        if (active == null) {
            pending = null;
            finish(state.season, "عملیات متوقف شد.", false);
            return;
        }
        stopActive("عملیات متوقف شد. نتایج ثبت‌شده قابل ادامه‌اند.");
    }

    private void stopActive(String reason) {
        if (stopping) return;
        stopping = true;
        SeasonWork previous = active;
        previous.stop();
        publish(new State(true, state.stage, state.season, "در حال توقف و ذخیرهٔ نتیجه‌ها", state.done, state.total, false));
        NetworkScope.threads("naghola-stop").newThread(() -> {
            previous.awaitStop();
            main.post(() -> {
                if (active != previous) return;
                Season last = presentCheckpoint ? previous.finalCheckpoint() : null;
                finish(last == null ? state.season : last, reason, false);
            });
        }).start();
    }

    void interrupted(ScanService source, String reason) {
        if (service != source) return;
        service = null;
        pending = null;
        generation++;
        if (active != null) stopActive(reason);
        else finish(state.season, reason, false);
    }

    private void report(SeasonWork job, SeasonWork.Progress progress, boolean showSeason) {
        main.post(() -> {
            if (!owns(job)) return;
            publish(new State(true, state.stage, showSeason && progress.update != null ? progress.update : state.season,
                    state.message, progress.done, progress.total, false));
        });
    }

    private boolean owns(SeasonWork job) { return active == job && running() && !stopping; }

    private void complete(SeasonWork job, Season result, String label, boolean waiting) {
        if (owns(job)) finish(result == null ? state.season : result, label, waiting);
    }

    private void finish(Season result, String label, boolean waiting) {
        active = null;
        pending = null;
        stopping = false;
        ScanService finished = service;
        service = null;
        if (finished != null) finished.end(label);
        publish(new State(false, null, result, label, 0, 0, waiting));
    }

    private void announce(String message) {
        if (!running()) publish(new State(false, null, state.season, message, 0, 0, false));
    }

    private void publish(State next) {
        state = next;
        if (service != null && next.busy) service.progress(next);
        for (Consumer<State> observer : new ArrayList<>(observers)) observer.accept(next);
    }

    private boolean publishIndex(Season season) {
        try {
            store.publishIndex(season);
            return true;
        } catch (IOException failed) {
            android.util.Log.w("Naghola", "Could not publish season index", failed);
            return false;
        }
    }

    private void writeDiscovery(SeasonWork.Collected result) {
        StringBuilder text = new StringBuilder("نشست  ").append(result.season.displayDate());
        append(text, "نوع‌های پیدا نشده", result.missingTypes);
        append(text, "منابع بی‌نتیجه", result.missingFeeds);
        append(text, "دریافت ناقص", result.partial);
        if (result.missingTypes.isEmpty() && result.missingFeeds.isEmpty() && result.partial.isEmpty()) {
            text.append("\n\nهمهٔ نوع‌ها و منابع انتخابی رکورد داشتند.");
        }
        app.getSharedPreferences("naghola", Context.MODE_PRIVATE).edit()
                .putString("discovery", text.toString()).apply();
    }

    private static void append(StringBuilder text, String heading, List<String> items) {
        if (items.isEmpty()) return;
        text.append("\n\n").append(heading);
        for (String item : items) text.append("\n• ").append(item);
    }

    private static final class RouteGuard implements BooleanSupplier {
        private final Context app;
        private final NetworkRoute expected;
        private final boolean cell;
        private long last;
        private long lastCellRequest;
        private boolean lost;

        RouteGuard(Context app, NetworkRoute expected, boolean cell) {
            this.app = app;
            this.expected = expected;
            this.cell = cell;
        }

        @Override public synchronized boolean getAsBoolean() {
            if (lost) return true;
            long now = SystemClock.elapsedRealtime();
            if (last != 0 && now - last < 600L) return false;
            last = now;
            if (cell && (lastCellRequest == 0 || now - lastCellRequest >= 20_000)) {
                lastCellRequest = now;
                NetworkRoute.refreshCells(app, null);
            }
            lost = !expected.unchanged(NetworkRoute.read(app, cell), cell);
            return lost;
        }
    }
}
