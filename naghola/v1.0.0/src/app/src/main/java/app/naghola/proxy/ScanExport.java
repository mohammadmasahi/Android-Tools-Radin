package app.naghola.proxy;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

final class ScanExport {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd_HH-mm-ss-SSS", Locale.ROOT);
    private final ContentResolver storage;
    private Uri file;
    private String filename = "";

    ScanExport(ContentResolver storage) {
        this.storage = storage;
    }

    String name() {
        return filename;
    }

    void addLinks(List<ProxyEntry> entries) throws IOException {
        StringBuilder links = new StringBuilder();
        for (ProxyEntry entry : entries) {
            if (entry.telegram()) links.append(entry.reusableLink()).append('\n');
        }
        if (links.length() == 0) return;

        boolean create = file == null;
        Uri destination = file;
        String name = filename;
        if (create) {
            name = TIME.format(LocalDateTime.now()) + ".txt";
            ContentValues values = new ContentValues();
            values.put(MediaStore.Downloads.DISPLAY_NAME, name);
            values.put(MediaStore.Downloads.MIME_TYPE, "text/plain");
            values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/TG PROXYs");
            values.put(MediaStore.Downloads.IS_PENDING, 1);
            destination = storage.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (destination == null) throw new IOException("Could not create downloads file");
        }

        try {
            try (OutputStream stream = storage.openOutputStream(destination, create ? "w" : "wa")) {
                if (stream == null) throw new IOException("Could not open downloads file");
                stream.write(links.toString().getBytes(StandardCharsets.UTF_8));
            }
            if (create) {
                ContentValues published = new ContentValues();
                published.put(MediaStore.Downloads.IS_PENDING, 0);
                if (storage.update(destination, published, null, null) != 1) {
                    throw new IOException("Could not publish downloads file");
                }
            }
            filename = name;
            file = destination;
        } catch (IOException | RuntimeException failure) {
            if (create) storage.delete(destination, null, null);
            throw failure;
        }
    }
}
