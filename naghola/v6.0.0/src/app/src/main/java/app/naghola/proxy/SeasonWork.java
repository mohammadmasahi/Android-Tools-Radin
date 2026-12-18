package app.naghola.proxy;

import java.io.IOException;
import java.net.Socket;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

final class SeasonWork {
    private final int workers;
    private final ExitRegions regions;
    private final String dns;
    private static final java.util.concurrent.ConcurrentHashMap<String,Cached> RECENT=new java.util.concurrent.ConcurrentHashMap<>();
    private boolean allowCache=true;
    private volatile boolean reused;

    boolean reusedChecks(){return reused;}

    private static final class Cached {
        final long at=android.os.SystemClock.elapsedRealtime();
        final SeasonEntry entry;
        Cached(SeasonEntry entry){this.entry=entry;}
    }

    void freshChecks(){allowCache=false;}
    private final android.content.Context coreContext;
    private NetworkScope net = new NetworkScope();
    private final ExecutorService pool;
    private final Thread controller;
    private volatile boolean cancelled;
    private volatile Season checkpoint;

    enum Stage { FETCH, TEST, EXPORT }

    static final class Progress {
        final int done;
        final int total;
        final String label;
        final Season update;

        Progress(int done, int total, String label, Season update) {
            this.done = done;
            this.total = total;
            this.label = label;
            this.update = update;
        }
    }

    static final class Collected {
        final Season season;
        final List<String> missingFeeds;
        final List<String> partial;
        final List<String> missingTypes;

        Collected(Season season, List<String> missingFeeds, List<String> partial, List<String> missingTypes) {
            this.season = season;
            this.missingFeeds = missingFeeds;
            this.partial = partial;
            this.missingTypes = missingTypes;
        }
    }

    interface Task {
        void run(SeasonWork job) throws Exception;
    }

    SeasonWork(Stage stage, Task action, Consumer<Throwable> onError, int workers, ExitRegions regions, String dns, android.content.Context coreContext) {
        this.workers = workers;
        this.regions = regions;
        this.dns = dns;
        this.coreContext=coreContext;
        net.dns(dns);
        int parallel = stage == Stage.FETCH ? Math.min(6,workers) : workers;
        pool = Executors.newFixedThreadPool(parallel, NetworkScope.threads("naghola-network"));
        controller = NetworkScope.threads("naghola-season").newThread(() -> {
            try {
                action.run(this);
            } catch (Exception error) {
                if (!cancelled) onError.accept(error);
                if (error instanceof InterruptedException) Thread.currentThread().interrupt();
            } finally {
                pool.shutdownNow();
                net.close();
            }
        });
    }

    void start() { controller.start(); }

    void stop() {
        cancelled = true;
        net.close();
        controller.interrupt();
        pool.shutdownNow();
    }

    void awaitStop() {
        try { controller.join(); }
        catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
    }

    Season finalCheckpoint() { return checkpoint; }

    NetworkScope network() { return net; }

    Collected collect(List<ProxySources.Feed> feeds, Set<String> types, Relay relay, SourceBook book, ScanPolicy policy, Consumer<Progress> listener)
            throws Exception {
        String id = Season.nextId();
        CompletionService<Loaded> answers = new ExecutorCompletionService<>(pool);
        ArrayList<String> sources = new ArrayList<>();
        for (int i = 0; i < feeds.size(); i++) {
            ProxySources.Feed feed = feeds.get(i);
            int index = i;
            sources.add(feed.name);
            answers.submit(() -> {
                try {
                    return new Loaded(index, SeasonSources.load(feed, net, relay));
                } catch (Exception badFeed) {
                    return new Loaded(index, null);
                }
            });
        }
        SeasonSources.Batch[] found = new SeasonSources.Batch[feeds.size()];
        ArrayList<String> partial = new ArrayList<>();
        ArrayList<String> missing = new ArrayList<>();
        for (int i = 0; i < feeds.size(); i++) {
            Loaded finished = answers.take().get();
            found[finished.index] = finished.batch;
            String name = feeds.get(finished.index).name;
            if (finished.batch == null) missing.add(name + "  ·  خطای دریافت");
            else if (finished.batch.rows.isEmpty()) missing.add(name + "  ·  بدون رکورد قابل خواندن");
            if (finished.batch != null) {
                if (finished.batch.incomplete) partial.add(name);
                book.observe(feeds.get(finished.index), finished.batch.rows);
            }
            listener.accept(new Progress(i + 1, feeds.size(), name, null));
        }
        LinkedHashMap<String, SeasonEntry> distinct = new LinkedHashMap<>();
        int desired=policy.maxChecks==0?Integer.MAX_VALUE:policy.maxChecks;
        for(int position=0;position<SeasonSources.LIMIT && distinct.size()<desired;position++) {
            for(SeasonSources.Batch batch:found) {
                if(batch==null||position>=batch.rows.size())continue;
                SeasonEntry row=batch.rows.get(position);
                if(types.contains(row.type))distinct.putIfAbsent(EntryIdentity.key(row),row);
                if(distinct.size()>=desired)break;
            }
        }
        Set<String> absent = new java.util.HashSet<>(types);
        for (SeasonEntry row : distinct.values()) absent.remove(row.type);
        List<String> missingTypes = new ArrayList<>(absent);
        java.util.Collections.sort(missingTypes);
        return new Collected(new Season(id, relay != null, false,
                new ArrayList<>(distinct.values()), sources, policy, ""), missing, partial, missingTypes);
    }

    void diagnose(List<ProxySources.Feed> feeds, Relay relay, Consumer<Progress> listener,
                  java.util.function.BiConsumer<ProxySources.Feed, String> save) throws Exception {
        CompletionService<java.util.Map.Entry<ProxySources.Feed, String>> replies = new ExecutorCompletionService<>(pool);
        for (ProxySources.Feed feed : feeds) replies.submit(() -> {
            String direct = connection(feed, null);
            String via = relay == null ? "" : connection(feed, relay);
            String summary = direct.equals("OK") ? "در دسترس"
                    : via.equals("OK") ? "فقط با پروکسی داخلی در دسترس"
                    : "مسیر فعلی " + direct;
            if (relay != null && !via.equals("OK")) summary += " · پروکسی داخلی " + via;
            return new java.util.AbstractMap.SimpleImmutableEntry<>(feed, summary);
        });
        for (int i = 0; i < feeds.size(); i++) {
            java.util.Map.Entry<ProxySources.Feed, String> reply = replies.take().get();
            net.requireActive();
            save.accept(reply.getKey(), reply.getValue());
            listener.accept(new Progress(i + 1, feeds.size(), reply.getKey().name, null));
        }
    }

    private String connection(ProxySources.Feed feed, Relay relay) throws IOException {
        net.requireActive();
        try {
            net.fetch(feed.url, 1, 2000, relay);
            return "OK";
        } catch (IOException failure) {
            net.requireActive();
            String message = failure.getMessage();
            if (message != null && message.matches("HTTP [0-9]{3}")) return message;
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                if (cause instanceof java.net.UnknownHostException) return "خطای DNS";
                if (cause instanceof java.net.SocketTimeoutException) return "پایان مهلت";
                if (cause instanceof javax.net.ssl.SSLException) return "خطای TLS";
            }
            return "ارتباط برقرار نشد";
        }
    }

    interface Checkpoint { void save(Season season) throws IOException; }

    Season test(Season original, Relay relay, BooleanSupplier routeLost, Consumer<Progress> listener,
                Checkpoint store, Set<String> blocked) throws Exception {
        if (routeLost.getAsBoolean()) return original;
        boolean withRelay = relay != null;
        List<SeasonEntry> entries = new ArrayList<>();
        for (SeasonEntry entry : original.rows) {
            if (blocked.contains(EndpointFilter.key(entry))) continue;
            entries.add(original.withRelay == withRelay ? entry
                    : entry.tested(SeasonEntry.NOT_RUN, SeasonEntry.NOT_RUN));
        }
        ArrayList<Integer> pending = new ArrayList<>();
        int previouslyChecked = 0;
        int useful = 0;
        ScanPolicy policy = original.policy;
        for (int i = 0; i < entries.size(); i++) {
            SeasonEntry entry = entries.get(i);
            // A changed relay setting starts a new set of measurements for consistent route labels.
            if (!entry.checked() || (withRelay && entry.via == SeasonEntry.NOT_RUN)) pending.add(i);
            else { previouslyChecked++; if (useful(entry,policy)) useful++; }
        }
        if (policy.maxChecks > 0) {
            int remaining = Math.max(0,policy.maxChecks-previouslyChecked);
            if(pending.size()>remaining) pending.subList(remaining,pending.size()).clear();
        }
        CompletionService<Measured> answers = new ExecutorCompletionService<>(pool);
        int started = 0;
        int completed = 0;
        long lastReport = System.nanoTime();
        long lastSave = lastReport;
        List<Future<Measured>> running = new ArrayList<>();
        boolean reached = policy.target > 0 && useful >= policy.target;
        try {
            while (!reached && started < Math.min(workers,pending.size())) {
                running.add(submit(answers, entries, pending.get(started++), relay, routeLost, policy));
            }
            while (!reached && completed < pending.size()) {
                if (routeLost.getAsBoolean()) break;
                Future<Measured> next = answers.poll(250, TimeUnit.MILLISECONDS);
                if (next == null) continue;
                running.remove(next);
                Measured measured = next.get();
                if (!measured.entry.checked() || (withRelay && measured.entry.via == SeasonEntry.NOT_RUN)) break;
                entries.set(measured.index, measured.entry);
                completed++;
                if (useful(measured.entry,policy)) useful++;
                reached=policy.target>0 && useful>=policy.target;
                if (!reached && started<pending.size()) running.add(submit(answers,entries,pending.get(started++),relay,routeLost,policy));
                long now = System.nanoTime();
                if (now - lastReport >= TimeUnit.MILLISECONDS.toNanos(850) || completed == pending.size()) {
                    listener.accept(new Progress(completed, pending.size(), "",
                            snapshot(original, withRelay, false, entries)));
                    lastReport = now;
                }
                if (now - lastSave >= TimeUnit.SECONDS.toNanos(8)) {
                    store.save(snapshot(original, withRelay, false, entries));
                    lastSave = now;
                }
            }
        } finally {
            for(Future<Measured> future:running) future.cancel(true);
            Season result = snapshot(original, withRelay, (reached || completed == pending.size()) && !cancelled, entries);
            // Persist partial results when Android backgrounds the app or testing is interrupted.
            store.save(result);
            checkpoint = result;
        }
        return snapshot(original, withRelay, (reached || completed == pending.size()) && !cancelled, entries);
    }

    private static boolean useful(SeasonEntry entry,ScanPolicy policy) {
        return entry.reachable() && entry.protocolChecked() &&
                (policy.region.isEmpty() || policy.region.equals(entry.region));
    }

    void resetNetwork() {
        net.close();
        net = new NetworkScope();
        net.dns(dns);
    }

    private Future<Measured> submit(CompletionService<Measured> service, List<SeasonEntry> entries, int index,
                        Relay relay, BooleanSupplier routeLost, ScanPolicy policy) {
        SeasonEntry entry = entries.get(index);
        NetworkScope io=net;
        return service.submit(() -> {
            SeasonEntry pending = entry.tested(SeasonEntry.NOT_RUN, SeasonEntry.NOT_RUN);
            if(routeLost.getAsBoolean())return new Measured(index,pending);
            String relayId=relay==null?"direct":relay.host+"|"+relay.port+"|"+relay.username+"|"+relay.password;
            String key=io.networkIdentity()+"|"+dns+"|"+relayId+"|"+policy.inspectRegion+"|"+(coreContext!=null)+"|"+EntryIdentity.hash(entry);
            Cached cached=allowCache?RECENT.get(key):null;
            if(cached!=null&&android.os.SystemClock.elapsedRealtime()-cached.at<300000L) {
                reused=true;
                SeasonEntry old=cached.entry;
                return new Measured(index,entry.tested(old.direct,old.via).located(old.region).verified(old.tunnelVerified));
            }
            if(coreContext!=null && entry.proxy==null && CoreProfiles.supports(entry) && entry.fileUrl.isEmpty()) {
                CoreProbe.Result direct=CoreProbe.check(coreContext,entry,io,null,policy.inspectRegion,dns);
                CoreProbe.Result via=relay!=null && !routeLost.getAsBoolean() ?
                        CoreProbe.check(coreContext,entry,io,relay,policy.inspectRegion,dns):new CoreProbe.Result(SeasonEntry.NOT_RUN,"");
                if(routeLost.getAsBoolean())return new Measured(index,pending);
                if(direct.time!=SeasonEntry.UNSUPPORTED || via.time>0) {
                    SeasonEntry output=entry.tested(direct.time,via.time).verified(direct.time>0||via.time>0);
                    String country=!direct.country.isEmpty()?direct.country:via.country;
                    if(policy.inspectRegion)output=output.located(country);
                    if(!country.isEmpty())regions.save(entry.key(),country);
                    remember(key,output);
                    return new Measured(index,output);
                }
            }
            long direct = measure(entry, null,io);
            long proxied = relay == null || routeLost.getAsBoolean() ? SeasonEntry.NOT_RUN : measure(entry, relay,io);
            if (routeLost.getAsBoolean()) return new Measured(index, pending);
            SeasonEntry measured=entry.tested(direct,proxied);
            if(policy.inspectRegion && measured.reachable() && entry.proxy!=null && !routeLost.getAsBoolean()) {
                String country=ExitRegions.observe(io, entry.proxy, direct>0?null:relay);
                measured=measured.located(country);
                if(!country.isEmpty())regions.save(entry.key(),country);
            }
            remember(key,measured);
            return new Measured(index,measured);
        });
    }

    private void remember(String key,SeasonEntry entry) {
        if(!allowCache||cancelled||!entry.checked())return;
        if(RECENT.size()>3000)RECENT.clear();
        RECENT.put(key,new Cached(entry));
    }

    private long measure(SeasonEntry entry, Relay relay, NetworkScope net) {
        try {
            net.requireActive();
            if (entry.proxy != null) return ProxyProbe.check(entry.proxy, net, relay, 2400);
            if (OpenVpnProbe.supports(entry)) {
                if (!entry.tcp && relay != null) return SeasonEntry.UNSUPPORTED;
                return OpenVpnProbe.check(entry, net, relay, 2400);
            }
            if (!entry.tcp || entry.host.isEmpty()) return SeasonEntry.UNSUPPORTED;
            long started = System.nanoTime();
            Socket socket = net.open(entry.host, entry.port, 2400, relay);
            net.release(socket);
            return ProxyProbe.elapsed(started);
        } catch (Exception failure) {
            return cancelled ? SeasonEntry.NOT_RUN : SeasonEntry.FAILED;
        }
    }

    private static Season snapshot(Season original, boolean relay, boolean finished, List<SeasonEntry> current) {
        ArrayList<SeasonEntry> sorted = new ArrayList<>(current);
        sorted.sort(SeasonEntry.ORDER);
        return original.withResults(relay, finished, sorted);
    }

    private static final class Loaded {
        final int index;
        final SeasonSources.Batch batch;

        Loaded(int index, SeasonSources.Batch batch) {
            this.index = index;
            this.batch = batch;
        }
    }

    private static final class Measured {
        final int index;
        final SeasonEntry entry;

        Measured(int index, SeasonEntry entry) {
            this.index = index;
            this.entry = entry;
        }
    }
}
