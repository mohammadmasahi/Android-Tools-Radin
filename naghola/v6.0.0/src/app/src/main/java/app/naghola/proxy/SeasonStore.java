package app.naghola.proxy;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;
import android.util.AtomicFile;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

final class SeasonStore {
    private static final Uri DOWNLOADS = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
    private final File history;
    private final ContentResolver storage;

    SeasonStore(Context context) {
        history = new File(context.getFilesDir(), "seasons");
        storage = context.getContentResolver();
    }

    Season latest() throws IOException {
        File[] folders = history.listFiles(File::isDirectory);
        if (folders != null) {
            Arrays.sort(folders, Comparator.comparingLong(File::lastModified).reversed());
            for (File folder : folders) {
                try {
                    Season read = read(folder);
                    if (read != null) return read;
                } catch (JSONException | IllegalArgumentException | IOException failure) {
                    android.util.Log.w("Naghola", "Unreadable saved season", failure);
                }
            }
        }
        return legacy();
    }

    List<String> historyIds() {
        File[] folders=history.listFiles(File::isDirectory);
        List<String> names=new ArrayList<>();
        if(folders!=null)for(File folder:folders) {
            if(folder.getName().matches("\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}-\\d{2}-\\d{3}") &&
                    new File(folder,"season.jsonl").isFile()) names.add(folder.getName());
        }
        names.sort(Comparator.reverseOrder());
        return names;
    }

    Season byId(String id) throws IOException {
        if(!id.matches("\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}-\\d{2}-\\d{3}"))throw new IOException("invalid season");
        try{return read(new File(history,id));}
        catch(JSONException error){throw new IOException("unreadable season",error);}
    }

    String historyLabel(String id) {
        AtomicFile file = new AtomicFile(new File(new File(history,id),"season.jsonl"));
        try(BufferedReader reader=new BufferedReader(new InputStreamReader(file.openRead(),StandardCharsets.UTF_8))) {
            return new JSONObject(reader.readLine()).optString("name","");
        }catch(Exception ignored){return "";}
    }

    private Season read(File folder) throws IOException, JSONException {
        return read(folder, "season.jsonl");
    }

    Season readMonitor(String id, String filename) throws IOException {
        if (!id.matches("\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}-\\d{2}-\\d{3}") ||
                !filename.matches("monitor-[a-z0-9-]+\\.jsonl")) throw new IOException("Invalid monitor path");
        try { return read(new File(history, id), filename); }
        catch (JSONException malformed) { throw new IOException("Invalid monitoring snapshot", malformed); }
    }

    private Season read(File folder, String filename) throws IOException, JSONException {
        AtomicFile file = new AtomicFile(new File(folder, filename));
        if (!file.getBaseFile().isFile()) return null;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(file.openRead(), StandardCharsets.UTF_8))) {
            JSONObject head = new JSONObject(reader.readLine());
            List<String> sources = new ArrayList<>();
            JSONArray names = head.optJSONArray("sources");
            if (names != null) {
                for (int i = 0; i < names.length(); i++) sources.add(names.getString(i));
            }
            ArrayList<SeasonEntry> entries = new ArrayList<>();
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.isEmpty()) entries.add(SeasonEntry.restore(new JSONObject(line)));
            }
            entries.sort(SeasonEntry.ORDER);
            return new Season(folder.getName(), head.optBoolean("relay"), head.optBoolean("complete"), entries, sources, ScanPolicy.restore(head.optJSONObject("policy")), head.optString("name"));
        }
    }

    private Season legacy() {
        try (Cursor cursor = storage.query(DOWNLOADS,
                new String[]{MediaStore.Downloads._ID, MediaStore.Downloads.DISPLAY_NAME},
                MediaStore.Downloads.RELATIVE_PATH + " = ?",
                new String[]{"Download/TG PROXYs/"}, MediaStore.Downloads.DATE_ADDED + " DESC")) {
            if (cursor == null || !cursor.moveToFirst()) return null;
            Uri uri = ContentUris.withAppendedId(DOWNLOADS, cursor.getLong(0));
            try (InputStream input = storage.openInputStream(uri)) {
                if (input == null) return null;
                java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
                byte[] buffer = new byte[4096];
                int got;
                while (bytes.size() < 500_000 && (got = input.read(buffer)) >= 0) bytes.write(buffer, 0, got);
                List<ProxyEntry> proxies = ProxySources.links(new String(bytes.toByteArray(), StandardCharsets.UTF_8),
                        "Naghola proxy 1.0", 0);
                List<SeasonEntry> rows = new ArrayList<>();
                for (ProxyEntry proxy : proxies) rows.add(SeasonEntry.proxy(proxy));
                if (rows.isEmpty()) return null;
                String name = cursor.getString(1).replaceFirst("\\.txt$", "");
                if (!name.matches("\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}-\\d{2}-\\d{3}")) name = Season.nextId();
                return new Season(name, false, true, rows, Collections.singletonList("Naghola proxy 1.0"));
            }
        } catch (IOException | RuntimeException ignored) {
            return null;
        }
    }

    void save(Season season) throws IOException { save(season, "season.jsonl"); }

    synchronized void save(Season season, String filename) throws IOException {
        File folder = new File(history, season.id);
        if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("Could not create season");
        AtomicFile file = new AtomicFile(new File(folder, filename));
        FileOutputStream connection = file.startWrite();
        try {
            BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(connection, StandardCharsets.UTF_8));
            JSONObject head = new JSONObject().put("relay", season.withRelay).put("complete", season.complete)
                    .put("sources", new JSONArray(season.sources)).put("policy",season.policy.json()).put("name",season.name);
            writer.write(head.toString());
            writer.newLine();
            for (SeasonEntry entry : season.rows) {
                writer.write(entry.json().toString());
                writer.newLine();
            }
            writer.flush();
            file.finishWrite(connection);
            if ("season.jsonl".equals(filename)) folder.setLastModified(System.currentTimeMillis());
        } catch (IOException | JSONException | RuntimeException failure) {
            file.failWrite(connection);
            throw new IOException("Could not save season", failure);
        }
    }

    void publishIndex(Season season) throws IOException {
        write(season, "results.tsv", "text/tab-separated-values", output ->
                output.write(index(season).getBytes(StandardCharsets.UTF_8)));
        write(season, "telegram-links.txt", "text/plain", output ->
                output.write(telegramLinks(season).getBytes(StandardCharsets.UTF_8)));
    }

    void publishMonitor(Season season, String key) throws IOException {
        write(season, "monitor-" + key + ".tsv", "text/tab-separated-values", output ->
                output.write(index(season).getBytes(StandardCharsets.UTF_8)));
    }

    String saveFile(Season season, SeasonEntry entry, NetworkScope net, Relay relay) throws IOException {
        saveForImport(season, entry, net, relay);
        return fileName(entry);
    }

    Uri saveForImport(Season season, SeasonEntry entry, NetworkScope net, Relay relay) throws IOException {
        if (!entry.isFile()) throw new IOException("Not a file config");
        byte[] bytes = profile(entry, net, relay);
        return write(season, fileName(entry), "application/octet-stream", stream -> stream.write(bytes));
    }

    int saveAll(Season season, NetworkScope net, Relay relay) throws IOException {
        ArrayList<String> failures = new ArrayList<>();
        write(season, "naghola-proxy-all.zip", "application/zip", output -> {
            try (ZipOutputStream zip = new ZipOutputStream(output)) {
                zipText(zip, "results.tsv", index(season));
                zipText(zip, "telegram-links.txt", telegramLinks(season));
                BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(zip, StandardCharsets.UTF_8));
                zip.putNextEntry(new ZipEntry("configs.txt"));
                for (SeasonEntry entry : season.rows) {
                    if (entry.isFile()) continue;
                    writer.write(entry.fileUrl.isEmpty() ? entry.payload : entry.fileUrl);
                    writer.newLine();
                }
                writer.flush();
                zip.closeEntry();
                for (SeasonEntry entry : season.rows) {
                    if (!entry.isFile()) continue;
                    net.requireActive();
                    byte[] bytes;
                    try {
                        bytes = profile(entry, net, relay);
                    } catch (IOException bad) {
                        net.requireActive();
                        failures.add(entry.label + "\t" + entry.fileUrl);
                        continue;
                    }
                    zip.putNextEntry(new ZipEntry("files/" + fileName(entry)));
                    zip.write(bytes);
                    zip.closeEntry();
                }
                if (!failures.isEmpty()) zipText(zip, "failed-downloads.tsv", String.join("\n", failures));
            }
        });
        return failures.size();
    }

    private static byte[] profile(SeasonEntry entry, NetworkScope net, Relay relay) throws IOException {
        if (entry.fileUrl.isEmpty()) return entry.payload.getBytes(StandardCharsets.UTF_8);
        byte[] bytes = net.fetch(entry.fileUrl, SeasonSources.MAX_CONFIG_BYTES + 1, 5500, relay);
        if (bytes.length == 0 || bytes.length > SeasonSources.MAX_CONFIG_BYTES) throw new IOException("Invalid config size");
        return bytes;
    }

    static String fileName(SeasonEntry entry) {
        String label = entry.label.replaceAll("[^\\p{L}\\p{N}._-]", "_");
        if (label.length() > 65) label = label.substring(0, 65);
        if (label.isEmpty() || label.startsWith(".")) label = "config";
        try {
            byte[] hash = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(entry.key().getBytes(StandardCharsets.UTF_8));
            String suffix = ProxyEntry.hex(Arrays.copyOf(hash, 9));
            return label + "_" + suffix + "." + entry.extension;
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static String index(Season season) {
        StringBuilder report = new StringBuilder("Type\tName\tEndpoint\tSource\tDirect_ms\tVia_proxy_ms\tTest\tValue\n");
        for (SeasonEntry entry : season.rows) {
            report.append(entry.type).append('\t').append(field(entry.label)).append('\t')
                    .append(entry.endpoint()).append('\t').append(field(entry.source)).append('\t')
                    .append(status(entry.direct)).append('\t')
                    .append(season.withRelay ? status(entry.via) : "disabled").append('\t')
                    .append(entry.protocolChecked() ? "protocol" : OpenVpnProbe.supports(entry) ? "openvpn control"
                            : entry.tcp ? "endpoint" : "unsupported").append('\t')
                    .append(field(entry.isFile() && entry.fileUrl.isEmpty() ? fileName(entry)
                            : entry.fileUrl.isEmpty() ? entry.payload : entry.fileUrl)).append('\n');
        }
        return report.toString();
    }

    private static String status(long ms) {
        if (ms > 0) return Long.toString(ms);
        if (ms == SeasonEntry.FAILED) return "no response";
        if (ms == SeasonEntry.UNSUPPORTED) return "not tested";
        return "pending";
    }

    private static String field(String text) {
        String value = text.replace('\n', ' ').replace('\r', ' ').replace('\t', ' ');
        return !value.isEmpty() && "=+-@".indexOf(value.charAt(0)) >= 0 ? "'" + value : value;
    }

    private static String telegramLinks(Season season) {
        StringBuilder links = new StringBuilder();
        for (SeasonEntry entry : season.rows) if (entry.telegram()) links.append(entry.payload).append('\n');
        return links.toString();
    }

    private static void zipText(ZipOutputStream zip, String name, String data) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(data.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private interface Content { void write(OutputStream output) throws IOException; }

    private Uri write(Season season, String name, String mime, Content content) throws IOException {
        String relative = Season.PATH + season.id + "/";
        Uri previous = existing(relative, name);
        ContentValues values = new ContentValues();
        values.put(MediaStore.Downloads.DISPLAY_NAME, name);
        values.put(MediaStore.Downloads.MIME_TYPE, mime);
        values.put(MediaStore.Downloads.RELATIVE_PATH, relative);
        values.put(MediaStore.Downloads.IS_PENDING, 1);
        Uri destination = storage.insert(DOWNLOADS, values);
        if (destination == null) throw new IOException("Could not create file");
        try {
            try (OutputStream output = storage.openOutputStream(destination, "w")) {
                if (output == null) throw new IOException("Could not open file");
                content.write(output);
            }
            // Keep the prior finished file until the replacement body is complete.
            if (previous != null) storage.delete(previous, null, null);
            ContentValues publish = new ContentValues();
            publish.put(MediaStore.Downloads.DISPLAY_NAME, name);
            publish.put(MediaStore.Downloads.IS_PENDING, 0);
            if (storage.update(destination, publish, null, null) != 1) throw new IOException("Could not publish file");
            return destination;
        } catch (IOException | RuntimeException failure) {
            storage.delete(destination, null, null);
            throw new IOException("Could not write " + name, failure);
        }
    }

    private Uri existing(String relative, String name) {
        try (Cursor cursor = storage.query(DOWNLOADS, new String[]{MediaStore.Downloads._ID},
                MediaStore.Downloads.RELATIVE_PATH + " = ? AND " + MediaStore.Downloads.DISPLAY_NAME + " = ?",
                new String[]{relative, name}, null)) {
            return cursor != null && cursor.moveToFirst() ? ContentUris.withAppendedId(DOWNLOADS, cursor.getLong(0)) : null;
        }
    }
}
