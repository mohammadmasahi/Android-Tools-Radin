package app.naghola.proxy;

import java.io.IOException;
import java.util.Locale;
import java.util.StringJoiner;

final class SpeedTest {
    static final int BYTES = 512 * 1024;
    private static final String URL = "https://speed.cloudflare.com/__down?bytes=" + BYTES;

    static String download(NetworkScope io, ProxyEntry candidate, Relay relay) throws IOException {
        long start = System.nanoTime();
        byte[] response = io.fetch(URL, BYTES, 4500, relay, candidate);
        long ms = ProxyProbe.elapsed(start);
        if (response.length != BYTES) throw new IOException("Incomplete sample");
        return String.format(Locale.ROOT, "%.2f Mbps\n%d KiB · %d ms", response.length * 8.0 / (ms * 1000),
                response.length / 1024, ms);
    }

    static String latency(NetworkScope io, ProxyEntry candidate, Relay relay) {
        StringJoiner samples = new StringJoiner(" / ");
        for (int i = 0; i < 3; i++) {
            try {
                long time;
                if (candidate == null) {
                    long start = System.nanoTime();
                    io.fetch("https://speed.cloudflare.com/__down?bytes=1", 1, 2000, relay);
                    time = ProxyProbe.elapsed(start);
                } else time = ProxyProbe.check(candidate, io, relay, 2600);
                samples.add(time + " ms");
            } catch (Exception failed) { samples.add("×"); }
        }
        return samples.toString();
    }
}
