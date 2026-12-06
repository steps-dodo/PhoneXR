package dev.phonexr.lab;

import android.Manifest;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Size;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import androidx.activity.ComponentActivity;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.core.content.ContextCompat;
import com.google.mediapipe.framework.image.BitmapImageBuilder;
import com.google.mediapipe.framework.image.MPImage;
import com.google.mediapipe.tasks.core.BaseOptions;
import com.google.mediapipe.tasks.core.Delegate;
import com.google.mediapipe.tasks.vision.core.RunningMode;
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker;
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public final class MainActivity extends ComponentActivity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final AtomicBoolean displayPending = new AtomicBoolean(false);
    private final ArrayList<JSONObject> samples = new ArrayList<>();
    private final ArrayList<Double> inferenceWindow = new ArrayList<>();
    private volatile int generation;
    private ProcessCameraProvider provider;
    private ImageAnalysis analysis;
    private HandLandmarker landmarker; // Created, called and closed only on worker (also required for GPU).
    private HandView handView;
    private TextView status;
    private Spinner delegateChoice, resolutionChoice, handsChoice;
    private Button startButton;
    private boolean running;
    private String pendingExport;
    private volatile String sessionSettings = "not_started";
    private long windowStartNs, sessionStartNs, lastTimestamp;
    private double preparationSum, processingSum;
    private int framesWithHands;
    private final ActivityResultLauncher<String> permission = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(), allowed -> {
                if (allowed) startCapture(); else status.setText("Для отслеживания рук нужен доступ к камере.");
            });
    private final ActivityResultLauncher<String> export = registerForActivityResult(
            new ActivityResultContracts.CreateDocument("application/json"), uri -> {
                String contents = pendingExport;
                pendingExport = null;
                if (uri == null || contents == null) return;
                try (OutputStream stream = getContentResolver().openOutputStream(uri)) {
                    if (stream == null) throw new IllegalStateException("Не удалось открыть файл");
                    stream.write(contents.getBytes(StandardCharsets.UTF_8));
                    status.setText("Отчёт сохранён. Можно передать его для анализа.");
                } catch (Exception e) { status.setText("Ошибка сохранения: " + e.getMessage()); }
            });

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(12, 12, 12, 12);
        TextView title = new TextView(this);
        title.setText("PhoneXR Lab · руки и диагностика");
        title.setTextSize(20);
        root.addView(title);
        LinearLayout options = new LinearLayout(this);
        delegateChoice = spinner(new String[]{"CPU", "GPU"});
        resolutionChoice = spinner(new String[]{"640 × 480", "1280 × 720"});
        handsChoice = spinner(new String[]{"2 руки", "1 рука"});
        options.addView(delegateChoice, new LinearLayout.LayoutParams(0, -2, 1));
        options.addView(resolutionChoice, new LinearLayout.LayoutParams(0, -2, 1.4f));
        options.addView(handsChoice, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(options);
        LinearLayout buttons = new LinearLayout(this);
        startButton = new Button(this);
        startButton.setText("Старт");
        startButton.setOnClickListener(v -> {
            if (running) { stopCapture(); status.setText("Остановлено. Отчёт текущего запуска доступен."); }
            else if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCapture();
            else permission.launch(Manifest.permission.CAMERA);
        });
        Button reportButton = new Button(this);
        reportButton.setText("Отчёт JSON");
        reportButton.setOnClickListener(v -> exportReport());
        buttons.addView(startButton, new LinearLayout.LayoutParams(0, -2, 1));
        buttons.addView(reportButton, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(buttons);
        status = new TextView(this);
        status.setText("Задняя камера · без зеркала. Начни с CPU и 640 × 480.\nЩипок: большой + указательный палец. Жёлтый = сработал.");
        status.setMinLines(3);
        status.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(status);
        handView = new HandView(this);
        root.addView(handView, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
    }

    private Spinner spinner(String[] values) {
        Spinner spinner = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, values);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        return spinner;
    }

    private void startCapture() {
        if (running) return;
        final int token = ++generation;
        final boolean gpu = delegateChoice.getSelectedItemPosition() == 1;
        final Size size = resolutionChoice.getSelectedItemPosition() == 0 ? new Size(640, 480) : new Size(1280, 720);
        final int hands = handsChoice.getSelectedItemPosition() == 0 ? 2 : 1;
        sessionSettings = (gpu ? "GPU" : "CPU") + "; requested=" + size + "; max_hands=" + hands;
        synchronized (samples) { samples.clear(); }
        running = true;
        setControls(false);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        status.setText("Подготовка модели и камеры…");
        worker.execute(() -> {
            if (token != generation) return;
            try {
                closeModel();
                BaseOptions base = BaseOptions.builder().setModelAssetPath("hand_landmarker.task")
                        .setDelegate(gpu ? Delegate.GPU : Delegate.CPU).build();
                landmarker = HandLandmarker.createFromOptions(this, HandLandmarker.HandLandmarkerOptions.builder()
                        .setBaseOptions(base).setRunningMode(RunningMode.VIDEO).setNumHands(hands)
                        .setMinHandDetectionConfidence(0.5f).setMinHandPresenceConfidence(0.5f)
                        .setMinTrackingConfidence(0.5f).build());
                inferenceWindow.clear();
                framesWithHands = 0;
                preparationSum = processingSum = 0;
                lastTimestamp = 0;
                sessionStartNs = windowStartNs = 0;
                runOnUiThread(() -> { if (token == generation) bindCamera(token, size); });
            } catch (Exception e) { fail(token, e); }
        });
    }

    @SuppressWarnings("deprecation")
    private void bindCamera(int token, Size size) {
        com.google.common.util.concurrent.ListenableFuture<ProcessCameraProvider> future = ProcessCameraProvider.getInstance(this);
        future.addListener(() -> {
            if (token != generation) return;
            try {
                provider = future.get();
                analysis = new ImageAnalysis.Builder().setTargetResolution(size)
                        .setTargetRotation(getWindowManager().getDefaultDisplay().getRotation())
                        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build();
                analysis.setAnalyzer(worker, image -> analyze(token, image));
                provider.unbindAll();
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, analysis);
                status.setText("Камера запущена. Покажи руки перед задней камерой.");
            } catch (Exception e) { fail(token, e); }
        }, ContextCompat.getMainExecutor(this));
    }

    private void analyze(int token, ImageProxy image) {
        Bitmap raw = null, upright = null;
        MPImage mp = null;
        try {
            if (token != generation || landmarker == null) return;
            long start = SystemClock.elapsedRealtimeNanos();
            if (sessionStartNs == 0) sessionStartNs = windowStartNs = start;
            int rawWidth = image.getWidth(), rawHeight = image.getHeight();
            raw = image.toBitmap();
            Matrix matrix = new Matrix();
            matrix.postRotate(image.getImageInfo().getRotationDegrees());
            upright = Bitmap.createBitmap(raw, 0, 0, raw.getWidth(), raw.getHeight(), matrix, false);
            mp = new BitmapImageBuilder(upright).build();
            long before = SystemClock.elapsedRealtimeNanos();
            long timestamp = Math.max(lastTimestamp + 1, SystemClock.uptimeMillis());
            lastTimestamp = timestamp;
            HandLandmarkerResult result = landmarker.detectForVideo(mp, timestamp);
            long after = SystemClock.elapsedRealtimeNanos();
            // Own a separate display bitmap; MPImage owns its input lifetime.
            if (token == generation && displayPending.compareAndSet(false, true)) {
                Bitmap display = upright.copy(Bitmap.Config.ARGB_8888, false);
                if (display == null) { displayPending.set(false); throw new IllegalStateException("Не удалось скопировать кадр"); }
                runOnUiThread(() -> {
                    try {
                        if (token == generation) handView.show(display, result); else display.recycle();
                    } finally { displayPending.set(false); }
                });
            }
            long end = SystemClock.elapsedRealtimeNanos();
            if (token != generation) return;
            inferenceWindow.add((after - before) / 1e6);
            preparationSum += (before - start) / 1e6;
            processingSum += (end - start) / 1e6;
            if (!result.landmarks().isEmpty()) framesWithHands++;
            if (end - windowStartNs >= 1_000_000_000L) recordWindow(token, rawWidth, rawHeight, end);
        } catch (Exception e) { fail(token, e); }
        finally {
            if (mp != null) mp.close();
            if (upright != null && !upright.isRecycled()) upright.recycle();
            if (raw != null && !raw.isRecycled()) raw.recycle();
            image.close();
        }
    }

    private void recordWindow(int token, int width, int height, long end) throws Exception {
        int count = inferenceWindow.size();
        double fps = count * 1e9 / (end - windowStartNs);
        ArrayList<Double> sorted = new ArrayList<>(inferenceWindow);
        Collections.sort(sorted);
        double sum = 0;
        for (double value : sorted) sum += value;
        double p95 = sorted.get(Math.max(0, (int)Math.ceil(count * 0.95) - 1));
        JSONObject runtime = DeviceReport.runtime(this);
        JSONObject row = new JSONObject().put("elapsed_s", (end - sessionStartNs)/1e9)
                .put("window_s", (end-windowStartNs)/1e9).put("analyzed_frames", count)
                .put("analysis_fps", fps).put("inference_mean_ms", sum/count).put("inference_p95_ms", p95)
                .put("preparation_mean_ms", preparationSum/count).put("processing_mean_ms", processingSum/count)
                .put("frames_with_hands", framesWithHands).put("analysis_width", width).put("analysis_height", height)
                .put("runtime", runtime);
        synchronized (samples) {
            if (token != generation) return;
            if (samples.size() == 3600) samples.remove(0);
            samples.add(row);
        }
        String text = String.format(Locale.US, "Обработка: %.1f кадров/с · %d × %d\nМодель: %.1f мс; p95 %.1f мс\nБатарея: %s °C · thermal: %s",
                fps, width, height, sum/count, p95, runtime.opt("battery_temperature_c"), runtime.opt("thermal_status"));
        runOnUiThread(() -> { if (token == generation) status.setText(text); });
        inferenceWindow.clear();
        preparationSum = processingSum = 0;
        framesWithHands = 0;
        windowStartNs = end;
    }

    private void setControls(boolean editable) {
        delegateChoice.setEnabled(editable);
        resolutionChoice.setEnabled(editable);
        handsChoice.setEnabled(editable);
        startButton.setText(editable ? "Старт" : "Стоп");
    }
    private void stopCapture() {
        generation++;
        running = false;
        if (analysis != null) analysis.clearAnalyzer();
        if (provider != null) provider.unbindAll();
        worker.execute(this::closeModel);
        setControls(true);
        handView.clear();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
    private void closeModel() {
        if (landmarker != null) { landmarker.close(); landmarker = null; }
    }
    private void fail(int token, Exception error) {
        android.util.Log.e("PhoneXR", "Capture failure", error);
        runOnUiThread(() -> {
            if (token != generation) return;
            stopCapture();
            status.setText("Ошибка: " + error.getMessage() + "\nПри ошибке GPU проверь запуск на CPU.");
        });
    }
    private void exportReport() {
        try {
            JSONObject report = new JSONObject().put("schema", "phonexr-lab-0.1")
                    .put("created_utc", java.time.Instant.now().toString()).put("settings", sessionSettings)
                    .put("device", DeviceReport.collect(this));
            synchronized (samples) { report.put("samples", new JSONArray(samples)); }
            report.put("measurement_notes", "Analysis FPS is not sensor FPS or display FPS. Timings use local monotonic clocks, exclude camera acquisition and screen scanout, and are not motion-to-photon latency. Battery temperature is not SoC temperature. Only completed ~1s windows are exported; at most 3600 windows of the latest run. CPU bitmap conversion/copy and Canvas rendering are a diagnostic baseline, not a production VR renderer. No camera images or hand coordinates are stored.");
            pendingExport = report.toString(2);
            export.launch("PhoneXR-report-" + System.currentTimeMillis() + ".json");
        } catch (Exception e) { status.setText("Не удалось подготовить отчёт: " + e.getMessage()); }
    }
    @Override protected void onStop() {
        if (running) { stopCapture(); status.setText("Камера остановлена при сворачивании. Нажми Старт для нового замера."); }
        super.onStop();
    }
    @Override protected void onDestroy() {
        worker.shutdown();
        super.onDestroy();
    }
}
