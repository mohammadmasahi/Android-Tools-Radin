package app.naghola.proxy;

import android.content.Context;
import android.os.Build;
import android.util.AtomicFile;
import dalvik.system.InMemoryDexClassLoader;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Set;
import java.util.function.LongConsumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

final class CoreFiles {
    static final String PUBLISHER = "Leadaxe/sing-box-lx";
    static final String DEFAULT = "v1.14.6-lx.41";
    private static final String DEFAULT_DIGEST = "b7fb62c65bd3e6138288bbf98c4c82f898f4924c33bce689e56b17fc0cab5dca";
    private static final String BINDINGS = "dfbab3e8beec0985b6a176417724505231691f59ae3bdf9553b5551639d97f70";
    private static final long DEFAULT_SIZE = 124_303_085;
    private static final long MAX_ARCHIVE = 180L * 1024 * 1024;
    private static final long MAX_LIBRARY = 120L * 1024 * 1024;
    private static final Set<String> ABIS = Set.of("arm64-v8a", "armeabi-v7a", "x86_64", "x86");
    private static final Set<String> HOSTS = Set.of("github.com", "api.github.com",
            "release-assets.githubusercontent.com", "objects.githubusercontent.com");

    static final class Release {
        final String version, url, sha;
        final long size;

        Release(String version, String url, String sha, long size) throws IOException {
            if (!version.matches("v[0-9]{1,3}\\.[0-9]{1,3}\\.[0-9]{1,3}-lx\\.[0-9]{1,5}")
                    || !url.equals(address(version)) || !sha.matches("[0-9a-f]{64}")
                    || size <= 0 || size > MAX_ARCHIVE) throw new IOException("invalid-release");
            this.version = version;
            this.url = url;
            this.sha = sha;
            this.size = size;
        }
    }

    private final Context app;
    private final File root;
    private volatile HttpURLConnection request;
    private volatile boolean cancelled;

    CoreFiles(Context context) {
        app = context.getApplicationContext();
        root = new File(app.getNoBackupFilesDir(), "engines/lx");
    }

    static Release recommended() throws IOException {
        return new Release(DEFAULT, address(DEFAULT), DEFAULT_DIGEST, DEFAULT_SIZE);
    }

    static int compare(String first, String second) {
        String[] parts = first.substring(1).replace("-lx", "").split("\\.");
        String[] previous = second.substring(1).replace("-lx", "").split("\\.");
        for (int i = 0; i < parts.length; i++) {
            int difference = Integer.compare(Integer.parseInt(parts[i]), Integer.parseInt(previous[i]));
            if (difference != 0) return difference;
        }
        return 0;
    }

    private static String address(String tag) {
        return "https://github.com/" + PUBLISHER + "/releases/download/" + tag
                + "/libbox-" + tag.substring(1) + ".aar";
    }

    String installed() {
        try {
            String tag = new String(new AtomicFile(new File(root, "active")).readFully(), StandardCharsets.US_ASCII);
            if (tag.matches("v[0-9]{1,3}\\.[0-9]{1,3}\\.[0-9]{1,3}-lx\\.[0-9]{1,5}") && library(tag).isFile()) return tag;
        } catch (Exception ignored) { }
        return "";
    }

    private File library(String tag) { return new File(root, tag + "/libbox.so"); }

    Release latest() throws Exception {
        try (InputStream input = open("https://api.github.com/repos/" + PUBLISHER + "/releases/latest");
             java.io.ByteArrayOutputStream body = new java.io.ByteArrayOutputStream()) {
            copy(input, body, 1_000_000, null);
            JSONObject release = new JSONObject(new String(body.toByteArray(), StandardCharsets.UTF_8));
            String version = release.getString("tag_name");
            if (!version.startsWith("v") || release.optBoolean("draft") || release.optBoolean("prerelease")) {
                throw new IOException("invalid-release");
            }
            JSONArray assets = release.getJSONArray("assets");
            for (int i = 0; i < assets.length(); i++) {
                JSONObject asset = assets.getJSONObject(i);
                if (!asset.optString("browser_download_url").equals(address(version))) continue;
                String digest = asset.getString("digest");
                if (!digest.startsWith("sha256:")) throw new IOException("missing-sha");
                return new Release(version, address(version), digest.substring(7), asset.getLong("size"));
            }
            throw new IOException("release-not-found");
        } finally { disconnect(); }
    }

    void install(Release release, LongConsumer progress, android.net.Uri local) throws Exception {
        String abi = Arrays.stream(Build.SUPPORTED_ABIS).filter(ABIS::contains).findFirst()
                .orElseThrow(() -> new IOException("unsupported-abi"));
        create(root);
        File packageFile = File.createTempFile("staging-", ".aar", root);
        File stage = new File(root, release.version + ".staging");
        File destination = new File(root, release.version);
        try {
            if (root.getUsableSpace() < release.size + MAX_LIBRARY + 12 * 1024 * 1024) throw new IOException("low-storage");
            MessageDigest archiveDigest = sha();
            long count;
            InputStream selected = local == null ? open(release.url) : app.getContentResolver().openInputStream(local);
            if (selected == null) throw new IOException("core-file");
            try (InputStream input = new DigestInputStream(selected, archiveDigest);
                 FileOutputStream output = new FileOutputStream(packageFile)) {
                count = copy(input, output, release.size, progress);
            } finally { disconnect(); }
            if (count != release.size || !ProxyEntry.hex(archiveDigest.digest()).equals(release.sha)) {
                throw new IOException("checksum");
            }
            create(stage);
            try (ZipFile archive = new ZipFile(packageFile)) {
                ZipEntry classes = archive.getEntry("classes.jar");
                if (classes == null || classes.getSize() <= 0 || classes.getSize() > 2_000_000) throw new IOException("bindings");
                try (InputStream bindings = archive.getInputStream(classes)) {
                    if (!bindingFingerprint(bindings).equals(BINDINGS)) throw new IOException("bindings");
                }
                ZipEntry nativeCode = archive.getEntry("jni/" + abi + "/libbox.so");
                if (nativeCode == null || nativeCode.getSize() <= 0 || nativeCode.getSize() > MAX_LIBRARY) {
                    throw new IOException("unsupported-abi");
                }
                File library = new File(stage, "libbox.so");
                if (library.exists() && !library.delete()) throw new IOException("core-storage");
                try (InputStream input = archive.getInputStream(nativeCode);
                     FileOutputStream output = new FileOutputStream(library)) {
                    if (!library.setReadOnly()) throw new IOException("core-storage");
                    if (copy(input, output, MAX_LIBRARY, null) != nativeCode.getSize()) throw new IOException("checksum");
                    output.getFD().sync();
                }
            }
            if (cancelled) throw new IOException("cancelled");
            // An already saved release remains available until the new archive is fully verified.
            File current = new File(root, "active");
            if (!destination.exists()) {
                if (!stage.renameTo(destination)) throw new IOException("core-storage");
            } else if (!library(release.version).isFile()) throw new IOException("core-storage");
            AtomicFile active = new AtomicFile(current);
            FileOutputStream writer = active.startWrite();
            try {
                writer.write(release.version.getBytes(StandardCharsets.US_ASCII));
                active.finishWrite(writer);
            } catch (IOException failure) {
                active.failWrite(writer);
                throw failure;
            }
        } finally {
            packageFile.delete();
            new File(stage, "libbox.so").delete();
            stage.delete();
        }
    }

    CoreBridge openBridge() throws Exception {
        String version = installed();
        if (version.isEmpty()) throw new IOException("core-missing");
        java.nio.ByteBuffer dex;
        try (InputStream input = app.getAssets().open("core-bindings.dex");
             java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream()) {
            copy(input, bytes, 2_000_000, null);
            dex = java.nio.ByteBuffer.wrap(bytes.toByteArray());
        }
        ClassLoader loader = new InMemoryDexClassLoader(new java.nio.ByteBuffer[]{dex},
                library(version).getParentFile().getAbsolutePath(), app.getClassLoader());
        CoreBridge core = (CoreBridge) loader.loadClass("app.naghola.proxy.nativecore.LibboxBridge")
                .getDeclaredConstructor().newInstance();
        core.setup(app);
        return core;
    }

    private InputStream open(String url) throws Exception {
        URI destination = URI.create(url);
        for (int hops = 0; hops < 6; hops++) {
            if (cancelled) throw new IOException("cancelled");
            if (!"https".equals(destination.getScheme()) || !HOSTS.contains(destination.getHost())
                    || destination.getUserInfo() != null || destination.getPort() != -1) throw new IOException("untrusted-host");
            HttpURLConnection connection = (HttpURLConnection) new URL(destination.toString()).openConnection();
            request = connection;
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(12_000);
            connection.setReadTimeout(22_000);
            connection.setRequestProperty("User-Agent", "Naghola-proxy-core/5.0");
            connection.setRequestProperty("Accept-Encoding", "identity");
            int status = connection.getResponseCode();
            if (status == 200) return new BufferedInputStream(connection.getInputStream());
            String next = connection.getHeaderField("Location");
            disconnect();
            if (status < 300 || status >= 400 || next == null) throw new IOException("http-" + status);
            destination = destination.resolve(next);
        }
        throw new IOException("redirect-limit");
    }

    private long copy(InputStream input, java.io.OutputStream output, long limit, LongConsumer progress) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        long count = 0, reported = 0;
        for (int n; (n = input.read(buffer)) != -1;) {
            if (cancelled) throw new IOException("cancelled");
            count += n;
            if (count > limit) throw new IOException("size-limit");
            output.write(buffer, 0, n);
            if (progress != null && count - reported >= 1024 * 1024) {
                progress.accept(count);
                reported = count;
            }
        }
        return count;
    }

    private static String bindingFingerprint(InputStream jar) throws Exception {
        java.util.SortedMap<String, byte[]> classes = new java.util.TreeMap<>();
        long size = 0;
        try (java.util.zip.ZipInputStream entries = new java.util.zip.ZipInputStream(jar)) {
            byte[] buffer = new byte[8192];
            for (ZipEntry file; (file = entries.getNextEntry()) != null;) {
                MessageDigest digest = sha();
                for (int n; (n = entries.read(buffer)) != -1;) {
                    size += n;
                    if (size > 8_000_000) throw new IOException("bindings");
                    digest.update(buffer, 0, n);
                }
                if (file.getName().endsWith(".class") && classes.put(file.getName(), digest.digest()) != null) {
                    throw new IOException("bindings");
                }
            }
        }
        MessageDigest combined = sha();
        for (java.util.Map.Entry<String, byte[]> entry : classes.entrySet()) {
            combined.update(entry.getKey().getBytes(StandardCharsets.UTF_8));
            combined.update((byte) 0);
            combined.update(entry.getValue());
        }
        return ProxyEntry.hex(combined.digest());
    }

    private static void create(File directory) throws IOException {
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("core-storage");
    }

    private static MessageDigest sha() throws Exception { return MessageDigest.getInstance("SHA-256"); }

    private void disconnect() {
        HttpURLConnection previous = request;
        request = null;
        if (previous != null) previous.disconnect();
    }

    void cancel() {
        cancelled = true;
        disconnect();
    }
}
