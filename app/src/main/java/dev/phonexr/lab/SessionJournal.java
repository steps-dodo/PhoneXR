package dev.phonexr.lab;

import android.content.Context;
import android.net.Uri;
import android.provider.DocumentsContract;
import org.json.JSONObject;
import java.io.BufferedWriter;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** One JSON object per line. Bounded queue; storage never blocks camera or inference. */
public final class SessionJournal {
    private final ArrayBlockingQueue<String> queue = new ArrayBlockingQueue<>(128);
    private final AtomicInteger dropped = new AtomicInteger();
    private volatile boolean closing, finished;
    private volatile String error, footer;
    private final String filename;

    public SessionJournal(Context context, Uri directory, String settings, Supplier<JSONObject> device,
                          Consumer<String> onError) {
        filename = "PhoneXR-" + System.currentTimeMillis() + "-" + java.util.UUID.randomUUID().toString().substring(0,8) + ".jsonl";
        Thread thread = new Thread(() -> write(context, directory, settings, device, onError), "PhoneXR-journal");
        thread.start();
    }
    public synchronized void append(JSONObject record) {
        if (closing || error != null) return;
        if (!queue.offer(record.toString())) dropped.incrementAndGet();
    }
    public synchronized void close(String reason) {
        if (closing) return;
        try { footer = new JSONObject().put("type", "session_end").put("reason", reason)
                .put("utc", java.time.Instant.now().toString()).toString(); }
        catch (Exception ignored) { footer = "{\"type\":\"session_end\"}"; }
        closing = true;
    }
    public String status() {
        if (error != null) return "ОШИБКА ЖУРНАЛА: " + error;
        if (dropped.get() > 0) return "Журнал: пропущено записей " + dropped.get();
        return finished ? "Журнал сохранён" : "Журнал: запись";
    }
    public String filename() { return filename; }
    private void write(Context context, Uri directory, String settings, Supplier<JSONObject> device,
                       Consumer<String> onError) {
        try {
            Uri parent = DocumentsContract.buildDocumentUriUsingTree(directory, DocumentsContract.getTreeDocumentId(directory));
            Uri file = DocumentsContract.createDocument(context.getContentResolver(), parent, "application/x-ndjson", filename);
            if (file == null) throw new IllegalStateException("Не удалось создать файл");
            OutputStream output = context.getContentResolver().openOutputStream(file, "w");
            if (output == null) throw new IllegalStateException("Папка недоступна для записи");
            try (BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(output, StandardCharsets.UTF_8), 16384)) {
                writer.write(new JSONObject().put("type", "session_start").put("schema", "phonexr-journal-0.2.0")
                        .put("utc", java.time.Instant.now().toString()).put("settings", settings).put("device", device.get())
                        .put("notes", "Samples are about 1 Hz. Buffered flush about every 5 s; abrupt process loss may lose buffered tail. Render probe is synthetic, not full XR. CPU submission and UI callback timings are not GPU execution or physical presentation times. Full image and landmarks are not recorded.").toString());
                writer.newLine(); writer.flush();
                long flushed = System.nanoTime();
                while (!closing || !queue.isEmpty()) {
                    String record = queue.poll(1, TimeUnit.SECONDS);
                    if (record != null) { writer.write(record); writer.newLine(); }
                    if (System.nanoTime() - flushed >= 5_000_000_000L) { writer.flush(); flushed = System.nanoTime(); }
                }
                if (dropped.get() > 0) {
                    writer.write(new JSONObject().put("type", "journal_overflow").put("dropped_records", dropped.get()).toString());
                    writer.newLine();
                }
                if (footer != null) { writer.write(footer); writer.newLine(); }
            }
            finished = true;
        } catch (Exception failure) {
            error = failure.getClass().getSimpleName() + ": " + failure.getMessage();
            queue.clear();
            onError.accept(error);
        }
    }
}
