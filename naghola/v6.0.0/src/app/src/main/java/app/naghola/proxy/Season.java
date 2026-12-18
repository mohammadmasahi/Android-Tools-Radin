package app.naghola.proxy;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

final class Season {
    static final String PATH = "Download/Proxies/";
    private static final DateTimeFormatter FILE_DATE =
            DateTimeFormatter.ofPattern("uuuu-MM-dd_HH-mm-ss-SSS", Locale.ROOT);

    final String id;
    final boolean withRelay;
    final boolean complete;
    final List<SeasonEntry> rows;
    final List<String> sources;
    final ScanPolicy policy;
    final String name;

    Season(String id, boolean withRelay, boolean complete, List<SeasonEntry> rows, List<String> sources) {
        this(id, withRelay, complete, rows, sources, ScanPolicy.UNLIMITED, "");
    }

    Season(String id, boolean withRelay, boolean complete, List<SeasonEntry> rows, List<String> sources,
           ScanPolicy policy, String name) {
        if (!id.matches("\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}-\\d{2}-\\d{3}")) {
            throw new IllegalArgumentException("Invalid season date");
        }
        this.id = id;
        this.policy = policy;
        this.name = name;
        this.withRelay = withRelay;
        this.complete = complete;
        this.rows = Collections.unmodifiableList(new ArrayList<>(rows));
        this.sources = Collections.unmodifiableList(new ArrayList<>(sources));
    }

    static String nextId() { return FILE_DATE.format(LocalDateTime.now()); }

    String displayDate() {
        return id.substring(0, 10) + "  " + id.substring(11, 19).replace('-', ':');
    }

    Season withResults(boolean relay, boolean finished, List<SeasonEntry> entries) {
        return new Season(id, relay, finished, entries, sources, policy, name);
    }
}
