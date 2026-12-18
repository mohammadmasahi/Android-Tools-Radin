package app.naghola.proxy;

import android.content.Context;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.function.Consumer;

final class ScanSession implements Runnable {
    private static final int RECENT_LIMIT = 100;
    private static final int FALLBACK_LIMIT = 144;
    private static final int PRIMARY_PAGES = 3;
    private static final int SOURCE_TIMEOUT = 5000;
    private static final int PROBE_TIMEOUT = 3000;
    private static final int TRY_HARDER_TIMEOUT = 4700;

    enum Phase { FETCH, TEST, FALLBACK_FETCH, FALLBACK_TEST, DONE, ERROR, STOPPED }

    static final class State {
        final Phase phase;
        final int checked;
        final int total;
        final int feedsRead;
        final int feedsTotal;
        final List<ProxyProbe.Result> results;
        final String file;
        final boolean saveFailed;

        State(Phase phase, int checked, int total, int feedsRead, int feedsTotal,
              List<ProxyProbe.Result> results, String file, boolean saveFailed) {
            this.phase = phase;
            this.checked = checked;
            this.total = total;
            this.feedsRead = feedsRead;
            this.feedsTotal = feedsTotal;
            this.results = results;
            this.file = file;
            this.saveFailed = saveFailed;
        }

        boolean expanded() {
            return phase == Phase.FALLBACK_FETCH || phase == Phase.FALLBACK_TEST;
        }

        State stopped() {
            return new State(Phase.STOPPED, checked, total, feedsRead, feedsTotal, results, file, saveFailed);
        }
    }

    private final Context context;
    private final Consumer<State> listener;
    private final NetworkScope network = new NetworkScope();
    private final ExecutorService fetchers = Executors.newFixedThreadPool(5, NetworkScope.threads("tg-feed"));
    private final ExecutorService probes = Executors.newFixedThreadPool(8, NetworkScope.threads("tg-probe"));
    private final ScheduledThreadPoolExecutor deadlines = new ScheduledThreadPoolExecutor(1, NetworkScope.threads("tg-deadline"));
    private final Thread worker = NetworkScope.threads("tg-scan").newThread(this);
    private final ScanExport export;
    private final Set<String> tested = new HashSet<>();
    private final List<ProxyProbe.Result> results = new ArrayList<>();
    private volatile boolean fallback;
    private volatile boolean cancelled;
    private int checked;
    private int total;
    private int feedsRead;
    private int feedsTotal;
    private boolean saveFailed;

    ScanSession(Context context, boolean fallback, Consumer<State> listener) {
        this.context = context.getApplicationContext();
        this.fallback = fallback;
        this.listener = listener;
        this.export = new ScanExport(context.getContentResolver());
        deadlines.setRemoveOnCancelPolicy(true);
    }

    void start() {
        worker.start();
    }

    void setFallback(boolean enabled) {
        fallback = enabled;
    }

    void cancel() {
        cancelled = true;
        network.cancel();
        worker.interrupt();
        closeWorkers();
    }

    @Override
    public void run() {
        try {
            List<ProxySources.Feed> catalog = ProxySources.readCatalog(new InputStreamReader(
                    context.getAssets().open("sources.tsv"), StandardCharsets.UTF_8));
            List<ProxySources.Feed> primary = new ArrayList<>();
            List<ProxySources.Feed> extra = new ArrayList<>();
            for (ProxySources.Feed feed : catalog) (feed.fallback ? extra : primary).add(feed);

            List<ProxyEntry> candidates = collectRecent(primary);
            verify(candidates, false);
            if (fallback && results.isEmpty()) verify(collectFallback(extra), true);
            publish(Phase.DONE);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (IOException | RuntimeException failure) {
            if (!cancelled) {
                android.util.Log.e("TGProxy", "Scan failed", failure);
                publish(Phase.ERROR);
            }
        } finally {
            closeWorkers();
        }
    }

    private void closeWorkers() {
        fetchers.shutdownNow();
        probes.shutdownNow();
        deadlines.shutdownNow();
    }

    private List<ProxyEntry> collectRecent(List<ProxySources.Feed> primary) throws InterruptedException {
        List<Callable<ProxySources.Page>> requests = new ArrayList<>();
        List<ProxyEntry> collected = new ArrayList<>();
        long[] older = new long[primary.size()];
        feedsTotal = primary.size();
        publish(Phase.FETCH);

        for (int page = 0; page < PRIMARY_PAGES; page++) {
            requests.clear();
            List<Integer> indexes = new ArrayList<>();
            for (int i = 0; i < primary.size(); i++) {
                ProxySources.Feed feed = primary.get(i);
                long before = older[i];
                if (page > 0 && (!feed.format.equals("CHANNEL") || before < 2)) continue;
                indexes.add(i);
                requests.add(() -> load(feed, before, SOURCE_TIMEOUT));
            }
            if (requests.isEmpty()) break;
            int round = page;
            runFeeds(requests, (request, response) -> {
                int index = indexes.get(request);
                if (response != null) {
                    collected.addAll(response.entries);
                    if (older[index] == 0 || response.before < older[index]) older[index] = response.before;
                    else older[index] = 0;
                } else {
                    older[index] = 0;
                }
                if (round == 0) {
                    feedsRead++;
                    publish(Phase.FETCH);
                }
            });
            List<ProxyEntry> newest = ProxySources.newest(collected, RECENT_LIMIT);
            if (newest.size() >= RECENT_LIMIT) return newest;
        }
        return ProxySources.newest(collected, RECENT_LIMIT);
    }

    private List<ProxyEntry> collectFallback(List<ProxySources.Feed> feeds) throws InterruptedException {
        feedsRead = 0;
        feedsTotal = feeds.size();
        publish(Phase.FALLBACK_FETCH);
        List<Callable<ProxySources.Page>> requests = new ArrayList<>();
        for (ProxySources.Feed feed : feeds) requests.add(() -> load(feed, 0, 6500));
        List<ProxySources.Page> pages = new ArrayList<>(Collections.nCopies(feeds.size(), null));
        runFeeds(requests, (index, response) -> {
            pages.set(index, response);
            feedsRead++;
            publish(Phase.FALLBACK_FETCH);
        });
        List<ProxyEntry> selected = new ArrayList<>();
        Set<String> selectedKeys = new HashSet<>(tested);
        List<List<ProxyEntry>> queues = new ArrayList<>();
        for (ProxySources.Page page : pages) {
            if (page == null || page.entries.isEmpty()) continue;
            if (page.before > 0) queues.add(ProxySources.newest(page.entries, 80));
            else queues.add(page.entries);
        }
        int[] offsets = new int[queues.size()];
        boolean more = true;
        while (selected.size() < FALLBACK_LIMIT && more) {
            more = false;
            for (int i = 0; i < queues.size() && selected.size() < FALLBACK_LIMIT; i++) {
                List<ProxyEntry> queue = queues.get(i);
                while (offsets[i] < queue.size()) {
                    ProxyEntry entry = queue.get(offsets[i]++);
                    if (!selectedKeys.add(entry.key())) continue;
                    selected.add(entry);
                    more = true;
                    break;
                }
            }
        }
        return selected;
    }

    private interface FeedResult {
        void accept(int request, ProxySources.Page page);
    }

    private void runFeeds(List<Callable<ProxySources.Page>> requests, FeedResult receiver) throws InterruptedException {
        CompletionService<Integer> service = new ExecutorCompletionService<>(fetchers);
        List<ProxySources.Page> pages = new ArrayList<>(Collections.nCopies(requests.size(), null));
        for (int i = 0; i < requests.size(); i++) {
            int index = i;
            service.submit(() -> {
                pages.set(index, requests.get(index).call());
                return index;
            });
        }
        for (int i = 0; i < requests.size(); i++) {
            try {
                int index = service.take().get();
                receiver.accept(index, pages.get(index));
            } catch (ExecutionException failure) {
                throw new IllegalStateException("Source worker failed", failure.getCause());
            }
        }
    }

    private ProxySources.Page load(ProxySources.Feed feed, long before, int timeout) {
        try {
            network.requireActive();
            String uri = feed.url;
            if (feed.format.equals("WEB")) return new ProxySources.Page(Collections.singletonList(
                    ProxyEntry.web(uri, feed.name)), 0);
            if (before > 0) uri += (uri.contains("?") ? "&" : "?") + "before=" + before;
            String body = network.text(uri, before == 0 && !feed.format.equals("CHANNEL") ? 180_000 : 450_000, timeout);
            switch (feed.format) {
                case "CHANNEL": return ProxySources.channel(body, feed.name);
                case "LINKS": return new ProxySources.Page(ProxySources.links(body, feed.name, 0), 0);
                case "MTJSON": return new ProxySources.Page(ProxySources.mtJson(body, feed.name), 0);
                default: return new ProxySources.Page(ProxySources.addresses(body, feed.format, feed.name), 0);
            }
        } catch (IOException | org.json.JSONException | IllegalArgumentException failure) {
            return null;
        }
    }

    private void verify(List<ProxyEntry> entries, boolean expanded) throws InterruptedException {
        if (entries.isEmpty() || cancelled || (expanded && !fallback)) return;
        total += entries.size();
        Phase phase = expanded ? Phase.FALLBACK_TEST : Phase.TEST;
        publish(phase);
        // Store the complete Telegram candidate list before probing it, so failed and pending links survive.
        try {
            export.addLinks(entries);
        } catch (IOException | RuntimeException failure) {
            saveFailed = true;
            android.util.Log.w("TGProxy", "Could not save links", failure);
        }
        if (cancelled) return;
        publish(phase);

        CompletionService<ProxyProbe.Result> service = new ExecutorCompletionService<>(probes);
        for (ProxyEntry entry : entries) {
            tested.add(entry.key());
            service.submit(() -> {
                try {
                    return ProxyProbe.check(entry, network, deadlines, expanded ? TRY_HARDER_TIMEOUT : PROBE_TIMEOUT);
                } catch (IOException | GeneralSecurityException | RuntimeException failure) {
                    return null;
                }
            });
        }
        for (int i = 0; i < entries.size(); i++) {
            try {
                ProxyProbe.Result result = service.take().get();
                checked++;
                if (result != null) results.add(result);
                if (result != null || checked == total || checked % 4 == 0) publish(phase);
            } catch (ExecutionException failure) {
                throw new IllegalStateException("Probe worker failed", failure.getCause());
            }
        }
    }

    private void publish(Phase phase) {
        if (cancelled) return;
        List<ProxyProbe.Result> sorted = new ArrayList<>(results);
        sorted.sort(Comparator.comparingLong((ProxyProbe.Result result) -> result.milliseconds)
                .thenComparing(result -> result.entry.address()));
        listener.accept(new State(phase, checked, total, feedsRead, feedsTotal,
                sorted, export.name(), saveFailed));
    }
}
