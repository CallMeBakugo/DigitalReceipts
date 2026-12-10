package app.scanpost;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import org.json.JSONObject;

/** Private delivery metadata. Each new entry is committed by moving its confirmed queue receipt. */
final class History {
    static final String CHANGED = "app.scanpost.HISTORY_CHANGED";

    static final class Entry {
        final File file;
        final String title, server;
        final long time;

        Entry(File file, JSONObject record) throws Exception {
            this.file = file;
            title = record.getString("title");
            server = record.optString("server");
            time = record.optLong("confirmedAt");
        }
    }

    private static File directory(Context c) throws IOException {
        File dir = new File(c.getFilesDir(), "history");
        if (!dir.isDirectory() && !dir.mkdir()) throw new IOException("Could not open delivery history");
        return dir;
    }

    static synchronized void finishDelivery(Context c, File queue, JSONObject state) throws Exception {
        File receipt = new File(queue, "state.json");
        JSONObject record = new JSONObject()
            .put("delivered", true)
            .put("title", state.getString("title"))
            .put("server", state.getString("server"))
            .put("confirmedAt", state.optLong("confirmedAt", System.currentTimeMillis()));
        // Persist success first so an interrupted cleanup can resume without uploading again.
        Scans.write(receipt, record);
        Files.deleteIfExists(new File(queue, "scan.pdf").toPath());
        Files.move(receipt.toPath(), new File(directory(c), queue.getName() + ".json").toPath(),
                   StandardCopyOption.ATOMIC_MOVE);
        c.sendBroadcast(new Intent(CHANGED).setPackage(c.getPackageName()));
        Scans.remove(queue);
    }

    static synchronized ArrayList<Entry> entries(Context c) throws Exception {
        File dir = directory(c);
        SharedPreferences legacy = c.getSharedPreferences("delivery", 0);
        String last = legacy.getString("last", "");
        if (!last.isEmpty()) {
            String prefix = "Delivered to Paperless · ";
            String title = last.startsWith(prefix) ? last.substring(prefix.length()) : last;
            Scans.write(new File(dir, "previous.json"), new JSONObject().put("title", title));
            if (!legacy.edit().remove("last").commit()) throw new IOException("Could not migrate history");
        }
        File[] files = dir.listFiles((parent, name) -> name.endsWith(".json"));
        if (files == null) throw new IOException("Could not read delivery history");
        ArrayList<Entry> result = new ArrayList<>(files.length);
        for (File file : files) result.add(new Entry(file, Scans.read(file)));
        result.sort((a,b) -> Long.compare(b.time,a.time));
        return result;
    }

    static synchronized void clear(ArrayList<Entry> selected) throws IOException {
        for (Entry entry : selected) Files.deleteIfExists(entry.file.toPath());
    }
}
