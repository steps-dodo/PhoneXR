package dev.phonexr.lab;

import android.Manifest;
import android.content.pm.PackageManager;
import android.content.Intent;
import android.net.Uri;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Size;
import android.util.Rational;
import android.graphics.Rect;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.FrameLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.CheckBox;
import android.app.AlertDialog;
import android.view.View;
import android.view.KeyEvent;
import androidx.activity.OnBackPressedCallback;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.activity.ComponentActivity;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.Preview;
import androidx.camera.core.UseCaseGroup;
import androidx.camera.core.ViewPort;
import androidx.camera.camera2.interop.Camera2Interop;
import androidx.camera.camera2.interop.ExperimentalCamera2Interop;
import androidx.camera.core.resolutionselector.AspectRatioStrategy;
import androidx.camera.core.resolutionselector.ResolutionSelector;
import androidx.camera.core.resolutionselector.ResolutionStrategy;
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
import java.util.concurrent.atomic.AtomicInteger;

public class MainActivity extends ComponentActivity {
    private static final Size[] VIDEO_SIZES = {
            new Size(640, 480), new Size(1280, 960), new Size(1280, 720), new Size(1920, 1080)
    };
    private boolean viewerScreen() { return this instanceof ViewerActivity; }
    private LinearLayout rootLayout;
    private ScrollView viewerControls;
    private boolean viewerFullscreen;
    private Button calibrationButton, fullscreenButton;
    private ViewerGeometry.Profile viewerProfile = ViewerGeometry.Profile.defaults();
    private OnBackPressedCallback viewerBack;
    private boolean viewerExitKey;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ExecutorService cameraWorker = Executors.newSingleThreadExecutor();
    private static final class CaptureRun {
        final int token;
        final AtomicBoolean previewPending = new AtomicBoolean(false);
        final AtomicInteger cameraFrames = new AtomicInteger();
        final AtomicInteger previewFrames = new AtomicInteger();
        LatestFrameQueue<TrackingInput> trackingQueue;
        volatile long startNs;
        long nextCameraReportNs, lastCpuMs = android.os.Process.getElapsedCpuTime();
        final boolean tracking;
        final int trackingMaxEdge;
        final boolean gpuVideo;
        final boolean diagnostic;
        TextView diagnosticLabel;
        Runnable diagnosticTimeout;
        final Size videoSize;
        GpuCameraView gpuView;
        final AtomicBoolean reportingPending = new AtomicBoolean();
        final CameraTelemetry cameraTelemetry = new CameraTelemetry();
        final Object preparationLock = new Object();
        int preparedFrames, inputCopies;
        double conversionMs, inputMs;
        volatile long imageTimestampNs;
        int trackingWidth, trackingHeight, trackingSourceWidth, trackingSourceHeight;
        final FrameMonitor uiFrames = new FrameMonitor();
        RenderProbeView renderProbe;
        SessionJournal journal;
        SheetPipeline sheet;
        CaptureRun(int token, boolean tracking, int trackingMaxEdge, boolean gpuVideo, Size videoSize, boolean diagnostic) {
            this.token = token; this.tracking = tracking; this.trackingMaxEdge = trackingMaxEdge;
            this.gpuVideo = gpuVideo; this.videoSize = videoSize;
            this.diagnostic = diagnostic;
        }
    }
    private static final class TrackingInput {
        final Bitmap bitmap;
        final long capturedNs, preparedNs;
        final int width, height, rotation;
        final TrackingFrameSize geometry;
        TrackingInput(Bitmap bitmap, long capturedNs, long preparedNs, int width, int height, int rotation,
                      TrackingFrameSize geometry) {
            this.bitmap = bitmap; this.capturedNs = capturedNs; this.preparedNs = preparedNs;
            this.width = width; this.height = height; this.rotation = rotation;
            this.geometry = geometry;
        }
        void dispose() { if (!bitmap.isRecycled()) bitmap.recycle(); }
    }
    private CaptureRun currentRun;
    private SessionJournal journal;
    private Uri journalDirectory;
    private TextView status;
    private Button folderButton;
    private boolean startAfterFolder;
    private final ActivityResultLauncher<Uri> folderPicker = registerForActivityResult(
            new ActivityResultContracts.OpenDocumentTree(), uri -> {
                if (uri == null) { startAfterFolder = false; status.setText("Выбери папку журнала перед запуском теста."); return; }
                try {
                    getContentResolver().takePersistableUriPermission(uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                    journalDirectory = uri;
                    getSharedPreferences("phonexr", MODE_PRIVATE).edit().putString("journal_directory", uri.toString()).apply();
                    status.setText("Папка журналов выбрана. Каждый запуск создаёт отдельный JSONL.");
                    if (startAfterFolder) { startAfterFolder = false; startCapture(); }
                } catch (Exception error) { startAfterFolder = false; status.setText("Не удалось сохранить доступ к папке: " + error.getMessage()); }
            });
    private final ArrayList<JSONObject> samples = new ArrayList<>();
    private final ArrayList<Double> inferenceWindow = new ArrayList<>();
    private volatile int generation;
    private ProcessCameraProvider provider;
    private ImageAnalysis analysis;
    private Preview preview;
    private HandLandmarker landmarker; // Created, called and closed only on worker (also required for GPU).
    private HandView handView;
    private FrameLayout previewContainer;
    private Button profileButton;
    private Spinner delegateChoice, resolutionChoice, trackingSizeChoice, handsChoice, modeChoice;
    private Spinner videoPathChoice;
    private Button startButton;
    private boolean running;
    private String pendingExport;
    private volatile String sessionSettings = "not_started";
    private long windowStartNs, sessionStartNs, lastTimestamp;
    private double preparationSum, processingSum, queueWaitSum;
    private int framesWithHands;
    private int framesWithTwoHands, detectedHandsSum;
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
        String savedDirectory = getSharedPreferences("phonexr", MODE_PRIVATE).getString("journal_directory",
                getSharedPreferences("MainActivity", MODE_PRIVATE).getString("journal_directory", null));
        if (savedDirectory != null) journalDirectory = Uri.parse(savedDirectory);
        LinearLayout root = new LinearLayout(this);
        rootLayout = root;
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(12, 12, 12, 12);
        TextView title = new TextView(this);
        title.setText("PhoneXR Lab 0.8.1 · стенд производительности");
        title.setTextSize(20);
        root.addView(title);
        LinearLayout options = new LinearLayout(this);
        delegateChoice = spinner(new String[]{"CPU", "GPU"});
        delegateChoice.setSelection(1);
        resolutionChoice = spinner(new String[]{"Видео 640 × 480", "Видео 1280 × 960", "Видео 1280 × 720", "Видео 1920 × 1080"});
        handsChoice = spinner(new String[]{"2 руки", "1 рука"});
        options.addView(delegateChoice, new LinearLayout.LayoutParams(0, -2, 1));
        options.addView(resolutionChoice, new LinearLayout.LayoutParams(0, -2, 1.4f));
        options.addView(handsChoice, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(options);
        trackingSizeChoice = spinner(new String[]{"Распознавание: до 640 px по длинной стороне",
                "Распознавание: исходный размер видео", "Распознавание: до 480 px по длинной стороне"});
        root.addView(trackingSizeChoice);
        modeChoice = spinner(new String[]{"Только камера", "Камера + руки", "Камера + XR (без рук)", "Руки + XR-нагрузка: лёгкая", "Руки + XR-нагрузка: высокая"});
        modeChoice.setSelection(1);
        root.addView(modeChoice);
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
        folderButton = new Button(this);
        folderButton.setText("Папка журналов");
        folderButton.setOnClickListener(v -> folderPicker.launch(journalDirectory));
        root.addView(folderButton);
        if (viewerScreen()) {
            videoPathChoice = spinner(new String[]{"Вывод видео: GPU (новый)", "Вывод видео: Bitmap (сравнение с 0.4)",
                    "Тест вывода GPU: 90 с, вне шлема"});
            root.addView(videoPathChoice);
            profileButton = new Button(this);
            profileButton.setText("Профиль Xiaomi 15T · куб / лист");
            profileButton.setOnClickListener(v -> {
                delegateChoice.setSelection(1);
                resolutionChoice.setSelection(1);
                trackingSizeChoice.setSelection(0);
                handsChoice.setSelection(0);
                videoPathChoice.setSelection(1);
                if (modeChoice.getSelectedItemPosition() < 5) modeChoice.setSelection(4);
                status.setText("GPU рук · 1280 × 960 · вход 640 · 2 руки · Bitmap. Оптика сохранена.");
            });
            root.addView(profileButton);
            modeChoice.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item,
                    new String[]{"VR BOX: камера", "VR BOX: камера + руки", "Сцена: кнопка и блок", "Стерео · куб и поворот", "Пространство · куб и глубина", "Лист A · контроль 0.8.0",
                            "Лист B · поиск каждый кадр", "Лист C · сопровождение краёв"}));
            modeChoice.setSelection(0);
            calibrationButton = new Button(this);
            calibrationButton.setText("Настройка VR BOX");
            calibrationButton.setOnClickListener(v -> showCalibration());
            root.addView(calibrationButton);
            fullscreenButton = new Button(this);
            fullscreenButton.setText("Сетка / полный экран");
            fullscreenButton.setOnClickListener(v -> setViewerFullscreen(true));
            root.addView(fullscreenButton);
        } else {
            Button viewer = new Button(this);
            viewer.setText("Открыть VR BOX");
            viewer.setOnClickListener(v -> {
                if (running) stopCapture();
                startActivity(new Intent(this, ViewerActivity.class));
            });
            root.addView(viewer);
        }
        status = new TextView(this);
        status.setText("Видео и трекинг работают отдельно. GPU · 640 × 480.\nЩипок: большой + указательный палец. Жёлтый = сработал.");
        status.setMinLines(5);
        status.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(status);
        if (viewerScreen()) {
            title.setText("PhoneXR 0.8.1 · VR BOX");
            status.setMinLines(2);
            status.setText("Сначала проверь сетку. Касание или громкость −: выход. Один кадр для двух глаз; без трекинга головы.");
            // Scroll controls in landscape without consuming the entire video area.
            LinearLayout panel = new LinearLayout(this);
            panel.setOrientation(LinearLayout.VERTICAL);
            while (root.getChildCount() > 0) {
                View child = root.getChildAt(0); root.removeViewAt(0); panel.addView(child);
            }
            viewerControls = new ScrollView(this);
            viewerControls.addView(panel);
            root.addView(viewerControls, new LinearLayout.LayoutParams(-1,
                    (int)(160 * getResources().getDisplayMetrics().density)));
        }
        handView = new HandView(this);
        if (viewerScreen()) {
            loadViewerProfile();
            handView.setViewerProfile(viewerProfile);
            handView.setOnClickListener(v -> {
                if (viewerFullscreen) {
                    if (running) stopCapture(); else setViewerFullscreen(false);
                }
            });
            viewerBack = new OnBackPressedCallback(false) {
                @Override public void handleOnBackPressed() {
                    if (running) stopCapture(); else setViewerFullscreen(false);
                }
            };
            getOnBackPressedDispatcher().addCallback(this, viewerBack);
        }
        previewContainer = new FrameLayout(this);
        previewContainer.addView(handView, new FrameLayout.LayoutParams(-1, -1));
        root.addView(previewContainer, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
    }

    private Spinner spinner(String[] values) {
        Spinner spinner = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, values);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        return spinner;
    }

    static boolean trackingMode(int mode) { return mode == 1 || mode == 3 || mode == 4 || mode == 6 || mode == 7 || mode == 8 || mode == 9 || sheetMode(mode); }

    static boolean sheetMode(int mode) { return mode >= SheetPipeline.BASELINE && mode <= SheetPipeline.TRACK; }

    private void loadViewerProfile() {
        android.content.SharedPreferences prefs = getSharedPreferences("viewer_profile", MODE_PRIVATE);
        viewerProfile = new ViewerGeometry.Profile(prefs.getFloat("zoom", 1), prefs.getFloat("separation", .5f),
                prefs.getFloat("vertical", 0), prefs.getFloat("radial", 0), prefs.getBoolean("grid", false));
    }

    private void saveViewerProfile(ViewerGeometry.Profile profile) {
        viewerProfile = profile;
        getSharedPreferences("viewer_profile", MODE_PRIVATE).edit().putFloat("zoom", profile.zoom)
                .putFloat("separation", profile.separation).putFloat("vertical", profile.vertical)
                .putFloat("radial", profile.radial).putBoolean("grid", profile.grid).apply();
        handView.setViewerProfile(profile);
    }

    private void showCalibration() {
        if (running) return;
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL); form.setPadding(24, 8, 24, 8);
        TextView note = new TextView(this);
        note.setText("Экспериментальная настройка, не профиль Cardboard. Расстояние между центрами — доля ширины экрана, не IPD в мм. Касание / громкость − / Назад возвращает из полного экрана. При двоении или дискомфорте останови проверку.");
        form.addView(note);
        float[] values = {viewerProfile.zoom, viewerProfile.separation, viewerProfile.vertical, viewerProfile.radial};
        addSlider(form, "Масштаб", values, 0, .5f, 1.5f);
        addSlider(form, "Расстояние между центрами", values, 1, .32f, .68f);
        addSlider(form, "Смещение вверх / вниз", values, 2, -.15f, .15f);
        addSlider(form, "Радиальная коррекция (0 = выкл.)", values, 3, -.10f, .35f);
        CheckBox grid = new CheckBox(this);
        grid.setText("Сетка поверх камеры"); grid.setChecked(viewerProfile.grid); form.addView(grid);
        ScrollView scroll = new ScrollView(this); scroll.addView(form);
        new AlertDialog.Builder(this).setTitle("Настройка VR BOX").setView(scroll)
                .setPositiveButton("Сохранить", (d, w) -> saveViewerProfile(
                        new ViewerGeometry.Profile(values[0], values[1], values[2], values[3], grid.isChecked())))
                .setNeutralButton("Сброс", (d, w) -> saveViewerProfile(ViewerGeometry.Profile.defaults()))
                .setNegativeButton("Отмена", null).show();
    }

    private void addSlider(LinearLayout parent, String name, float[] values, int index, float min, float max) {
        TextView label = new TextView(this);
        label.setText(String.format(Locale.US, "%s: %.3f", name, values[index])); parent.addView(label);
        SeekBar slider = new SeekBar(this); slider.setMax(200);
        slider.setProgress(Math.round((values[index] - min) / (max - min) * 200));
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                if (!fromUser) return;
                values[index] = min + (max - min) * progress / 200f;
                label.setText(String.format(Locale.US, "%s: %.3f", name, values[index]));
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        parent.addView(slider);
    }

    private void setViewerFullscreen(boolean fullscreen) {
        if (!viewerScreen()) return;
        viewerFullscreen = fullscreen;
        viewerBack.setEnabled(fullscreen);
        viewerControls.setVisibility(fullscreen ? View.GONE : View.VISIBLE);
        rootLayout.setPadding(fullscreen ? 0 : 12, fullscreen ? 0 : 12, fullscreen ? 0 : 12, fullscreen ? 0 : 12);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), !fullscreen);
        WindowInsetsControllerCompat bars = WindowCompat.getInsetsController(getWindow(), rootLayout);
        bars.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        if (fullscreen) {
            bars.hide(WindowInsetsCompat.Type.systemBars());
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            bars.show(WindowInsetsCompat.Type.systemBars());
            if (!running) getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams attrs = getWindow().getAttributes();
            attrs.layoutInDisplayCutoutMode = fullscreen
                    ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT;
            getWindow().setAttributes(attrs);
        }
    }

    @Override public boolean onKeyDown(int code, KeyEvent event) {
        if (code == KeyEvent.KEYCODE_VOLUME_DOWN && viewerFullscreen) {
            viewerExitKey = true;
            if (running) stopCapture(); else setViewerFullscreen(false);
            return true;
        }
        if (code == KeyEvent.KEYCODE_VOLUME_DOWN && viewerExitKey) return true;
        return super.onKeyDown(code, event);
    }

    @Override public boolean onKeyUp(int code, KeyEvent event) {
        if (code == KeyEvent.KEYCODE_VOLUME_DOWN && viewerExitKey) { viewerExitKey = false; return true; }
        return super.onKeyUp(code, event);
    }

    private void startCapture() {
        if (running) return;
        if (journalDirectory == null) {
            startAfterFolder = true;
            folderPicker.launch(null);
            return;
        }
        final int token = ++generation;
        final boolean gpu = delegateChoice.getSelectedItemPosition() == 1;
        final Size size = VIDEO_SIZES[resolutionChoice.getSelectedItemPosition()];
        final int trackingMaxEdge = new int[]{640, 0, 480}[trackingSizeChoice.getSelectedItemPosition()];
        final boolean gpuVideo = viewerScreen() && videoPathChoice.getSelectedItemPosition() != 1;
        final boolean diagnostic = viewerScreen() && videoPathChoice.getSelectedItemPosition() == 2;
        final int hands = handsChoice.getSelectedItemPosition() == 0 ? 2 : 1;
        final int mode = viewerScreen() ? modeChoice.getSelectedItemPosition() + 5 : modeChoice.getSelectedItemPosition();
        if (diagnostic && mode != 6) {
            status.setText("Для теста 90 с выбери «VR BOX: камера + руки». Телефон оставь на подставке вне шлема.");
            return;
        }
        if (mode > SheetPipeline.BASELINE && gpuVideo) {
            status.setText("Для синхронизации листа с видео выбери Bitmap или нажми «Профиль Xiaomi 15T».");
            return;
        }
        sessionSettings = (gpu ? "GPU" : "CPU") + "; requested=" + size + "; max_hands=" + hands
                + "; tracking_max_edge=" + trackingMaxEdge + "; video_pipeline="
                + (gpuVideo ? "preview_oes_separate_analysis" : "shared_capture_full_frame_resize")
                + "; mode=" + new String[]{"camera_only", "tracking", "camera_xr_light", "tracking_xr_light", "tracking_xr_heavy", "viewer_camera", "viewer_tracking", "viewer_pinch_scene", "viewer_stereo_cube", "viewer_spatial_cube", "viewer_paper_plane", "viewer_paper_full", "viewer_paper_edges"}[mode];
        sessionSettings += "; render_diagnostic=" + (diagnostic ? "on_pause_on_30s" : "off");
        if (viewerScreen()) sessionSettings += String.format(Locale.US,
                "; viewer_zoom=%.3f; center_separation_fraction=%.3f; vertical_fraction=%.3f; radial=%.3f; grid=%s; optics=experimental_not_cardboard_profile",
                viewerProfile.zoom, viewerProfile.separation, viewerProfile.vertical, viewerProfile.radial, viewerProfile.grid);
        journal = new SessionJournal(getApplicationContext(), journalDirectory, sessionSettings, () -> {
            try { return DeviceReport.collect(this); }
            catch (Exception error) {
                JSONObject fallback = new JSONObject();
                try { fallback.put("error", error.toString()); } catch (Exception ignored) { }
                return fallback;
            }
        }, message -> runOnUiThread(() -> {
            if (token != generation) return;
            stopCapture();
            status.setText("Тест остановлен: журнал недоступен. Выбери папку заново.\n" + message);
        }));
        synchronized (samples) { samples.clear(); }
        running = true;
        handView.setSceneJournal(mode >= 7 && mode <= 9 ? journal : null, mode == 8 || mode == 9, mode == 9);
        handView.setSheetMode(sheetMode(mode));
        if (viewerScreen()) setViewerFullscreen(true);
        setControls(false);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        status.setText("Подготовка модели и камеры…");
        worker.execute(() -> {
            if (token != generation) return;
            try {
                closeModel();
                if (trackingMode(mode)) {
                BaseOptions base = BaseOptions.builder().setModelAssetPath("hand_landmarker.task")
                        .setDelegate(gpu ? Delegate.GPU : Delegate.CPU).build();
                landmarker = HandLandmarker.createFromOptions(this, HandLandmarker.HandLandmarkerOptions.builder()
                        .setBaseOptions(base).setRunningMode(RunningMode.VIDEO).setNumHands(hands)
                        .setMinHandDetectionConfidence(0.5f).setMinHandPresenceConfidence(0.5f)
                        .setMinTrackingConfidence(0.5f).build());
                }
                inferenceWindow.clear();
                framesWithHands = 0;
                framesWithTwoHands = detectedHandsSum = 0;
                preparationSum = processingSum = queueWaitSum = 0;
                lastTimestamp = 0;
                sessionStartNs = windowStartNs = 0;
                runOnUiThread(() -> { if (token == generation) bindCamera(token, size, mode, trackingMaxEdge, gpuVideo, diagnostic); });
            } catch (Exception e) { fail(token, e); }
        });
    }

    @SuppressWarnings("deprecation")
    @androidx.annotation.OptIn(markerClass = ExperimentalCamera2Interop.class)
    private void bindCamera(int token, Size size, int mode, int trackingMaxEdge, boolean gpuVideo, boolean diagnostic) {
        final CaptureRun run = new CaptureRun(token, trackingMode(mode), trackingMaxEdge, gpuVideo, size, diagnostic);
        if (sheetMode(mode)) run.sheet = new SheetPipeline(mode);
        run.trackingQueue = new LatestFrameQueue<>(worker,
                frame -> track(run, frame.bitmap, frame.capturedNs, frame.preparedNs,
                        frame.width, frame.height, frame.rotation, frame.geometry), TrackingInput::dispose);
        currentRun = run;
        run.journal = journal;
        run.uiFrames.start();
        if (mode >= 2 && mode <= 4) {
            run.renderProbe = new RenderProbeView(this, mode == 4);
            previewContainer.addView(run.renderProbe, new FrameLayout.LayoutParams(-1, -1));
        }
        com.google.common.util.concurrent.ListenableFuture<ProcessCameraProvider> future = ProcessCameraProvider.getInstance(this);
        future.addListener(() -> {
            if (token != generation) return;
            try {
                provider = future.get();
                provider.unbindAll();
                analysis = null; preview = null;
                if (gpuVideo) { bindGpuCamera(run); return; }
                // Benchmark the selected sensor-buffer size, independent of display rotation.
                // Refuse an unavailable size instead of silently measuring a different workload.
                ResolutionSelector resolution = new ResolutionSelector.Builder()
                        .setAspectRatioStrategy(size.getWidth() * 3 == size.getHeight() * 4
                                ? AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
                                : AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                        .setResolutionStrategy(new ResolutionStrategy(size, ResolutionStrategy.FALLBACK_RULE_NONE))
                        .build();
                ImageAnalysis.Builder builder = new ImageAnalysis.Builder().setResolutionSelector(resolution)
                        .setTargetRotation(getWindowManager().getDefaultDisplay().getRotation())
                        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST);
                new Camera2Interop.Extender<>(builder).setSessionCaptureCallback(run.cameraTelemetry);
                analysis = builder.build();
                analysis.setAnalyzer(cameraWorker, image -> capture(run, image));
                provider.unbindAll();
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, analysis);
                status.setText("Камера запущена. Покажи руки перед задней камерой.");
            } catch (Exception e) { fail(token, e); }
        }, ContextCompat.getMainExecutor(this));
    }

    @SuppressWarnings("deprecation")
    @androidx.annotation.OptIn(markerClass = ExperimentalCamera2Interop.class)
    private void bindGpuCamera(CaptureRun run) {
        int targetRotation = getWindowManager().getDefaultDisplay().getRotation();
        androidx.camera.core.CameraInfo info = CameraSelector.DEFAULT_BACK_CAMERA
                .filter(provider.getAvailableCameraInfos()).get(0);
        handView.setGpuPreview(true);
        run.gpuView = new GpuCameraView(this, viewerProfile, info.getSensorRotationDegrees(), () -> {
            if (run.token != generation) return;
            long now = SystemClock.elapsedRealtimeNanos();
            if (!run.tracking && run.startNs == 0) {
                run.startNs = now; run.nextCameraReportNs = now + 1_000_000_000L;
            }
            run.previewFrames.incrementAndGet();
            // Preview-only runs still emit journals, with no ImageAnalysis stream or Bitmap conversion.
            if (!run.tracking && now >= run.nextCameraReportNs
                    && run.reportingPending.compareAndSet(false, true)) {
                run.nextCameraReportNs = now + 1_000_000_000L;
                worker.execute(() -> {
                try {
                    if (run.token != generation) return;
                    if (sessionStartNs == 0) sessionStartNs = windowStartNs = run.startNs;
                    if (now - windowStartNs >= 1_000_000_000L) recordWindow(run, 0, 0, 0, now);
                } catch (Exception failure) { fail(run.token, failure); }
                finally { run.reportingPending.set(false); }
                });
            }
        }, geometry -> {
            if (run.token == generation) handView.setGpuGeometry(geometry.getWidth(), geometry.getHeight());
        }, failure -> fail(run.token, failure), run.diagnostic,
                (phase, atNs) -> diagnosticPhase(run, phase, atNs));
        previewContainer.addView(run.gpuView, 0, new FrameLayout.LayoutParams(-1, -1));
        if (run.diagnostic) {
            run.diagnosticLabel = new TextView(this);
            run.diagnosticLabel.setTextColor(android.graphics.Color.WHITE);
            run.diagnosticLabel.setBackgroundColor(0xCC202020);
            run.diagnosticLabel.setPadding(12, 6, 12, 6);
            run.diagnosticLabel.setText("Тест 90 с · вне шлема · ожидаем видео. Держи две руки перед камерой.");
            previewContainer.addView(run.diagnosticLabel, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
            // Also stop if Preview fails to start or stalls and stops issuing phase callbacks.
            run.diagnosticTimeout = () -> {
                if (run.token == generation) {
                    stopCapture("diagnostic_timeout");
                    status.setText("Тест остановлен по тайм-ауту. Сохрани журнал: запуск или поток видео прервался.");
                }
            };
            previewContainer.postDelayed(run.diagnosticTimeout, 110_000);
        }
        Preview.Builder builder = new Preview.Builder().setTargetRotation(targetRotation)
                .setResolutionSelector(resolution(run.videoSize, ResolutionStrategy.FALLBACK_RULE_NONE));
        new Camera2Interop.Extender<>(builder).setSessionCaptureCallback(run.cameraTelemetry);
        preview = builder.build();
        preview.setSurfaceProvider(ContextCompat.getMainExecutor(this), run.gpuView);
        // ViewPort applies the same sensor region to both streams. Honor each stream's crop and rotation.
        int relativeRotation = info.getSensorRotationDegrees(targetRotation);
        int vw = relativeRotation % 180 == 0 ? run.videoSize.getWidth() : run.videoSize.getHeight();
        int vh = relativeRotation % 180 == 0 ? run.videoSize.getHeight() : run.videoSize.getWidth();
        UseCaseGroup.Builder group = new UseCaseGroup.Builder().addUseCase(preview)
                .setViewPort(new ViewPort.Builder(new Rational(vw, vh), targetRotation)
                        .setScaleType(ViewPort.FILL_CENTER).build());
        if (run.tracking) {
            TrackingFrameSize requested = new TrackingFrameSize(run.videoSize.getWidth(), run.videoSize.getHeight(), run.trackingMaxEdge);
            analysis = new ImageAnalysis.Builder().setTargetRotation(targetRotation)
                    .setResolutionSelector(resolution(new Size(requested.width, requested.height),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build();
            analysis.setAnalyzer(cameraWorker, image -> capture(run, image)); group.addUseCase(analysis);
        }
        provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, group.build());
        status.setText("GPU-видео запущено. Проверь ориентацию и совпадение точек с руками.");
    }

    private void diagnosticPhase(CaptureRun run, int phase, long atNs) {
        if (run.token != generation) return;
        try {
            run.journal.append(new JSONObject().put("type", "render_diagnostic_phase")
                    .put("phase", RenderDiagnostic.name(phase)).put("phase_index", phase)
                    .put("at_elapsed_realtime_ns", atNs).put("video_draw_enabled", RenderDiagnostic.draws(phase)));
        } catch (Exception error) { fail(run.token, error); return; }
        runOnUiThread(() -> {
            if (run.token != generation) return;
            if (phase == 0 && run.diagnosticTimeout != null) {
                previewContainer.removeCallbacks(run.diagnosticTimeout);
                previewContainer.postDelayed(run.diagnosticTimeout, 95_000);
            }
            if (phase == 3) {
                stopCapture("diagnostic_complete");
                status.setText("Тест 90 с завершён. Все три этапа записаны в один JSONL. Дождись сохранения файла.");
                return;
            }
            if (run.diagnosticLabel != null) run.diagnosticLabel.setText(phase == 1
                    ? "2/3 · 30 с: видео заморожено, распознавание продолжается. Держи руки на месте."
                    : (phase == 0 ? "1/3" : "3/3") + " · 30 с: видео работает. Держи две руки перед камерой.");
        });
    }

    private static ResolutionSelector resolution(Size size, int fallback) {
        return new ResolutionSelector.Builder()
                .setAspectRatioStrategy(size.getWidth() * 3 == size.getHeight() * 4
                        ? AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
                        : AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(new ResolutionStrategy(size, fallback)).build();
    }

    private void capture(CaptureRun run, ImageProxy image) {
        Bitmap raw = null, upright = null;
        try {
            if (run.token != generation) return;
            long start = SystemClock.elapsedRealtimeNanos();
            if (run.startNs == 0) { run.startNs = start; run.nextCameraReportNs = start + 1_000_000_000L; }
            run.cameraFrames.incrementAndGet();
            if (run.sheet != null) run.sheet.metrics.camera(start);
            SheetDetector.Quad currentSheet = null;
            int rawWidth = image.getWidth(), rawHeight = image.getHeight();
            int rotation = image.getImageInfo().getRotationDegrees();
            run.imageTimestampNs = image.getImageInfo().getTimestamp();
            raw = image.toBitmap();
            Matrix matrix = new Matrix();
            matrix.postRotate(rotation);
            Rect crop = run.gpuVideo ? image.getCropRect() : new Rect(0, 0, rawWidth, rawHeight);
            upright = Bitmap.createBitmap(raw, crop.left, crop.top, crop.width(), crop.height(), matrix, false);
            long convertedNs = SystemClock.elapsedRealtimeNanos();
            double inputPreparationMs = 0;
            boolean inputPrepared = false;

            // Independent ownership; only the newest waiting frame is retained for inference.
            // Keeping one pending frame avoids idle time when inference exceeds a camera period.
            if (run.token == generation && run.tracking) {
                TrackingFrameSize geometry = new TrackingFrameSize(upright.getWidth(), upright.getHeight(), run.trackingMaxEdge);
                // Bitmap video and tracker require separate ownership. GPU video owns no Bitmap,
                // so its analysis image can transfer directly to the tracker when no resize is needed.
                Bitmap input = geometry.needsResize()
                        ? Bitmap.createScaledBitmap(upright, geometry.width, geometry.height, true)
                        : run.gpuVideo ? upright : upright.copy(Bitmap.Config.ARGB_8888, false);
                if (input == null) throw new IllegalStateException("Не удалось подготовить кадр трекинга");
                if (input == upright && run.gpuVideo) {
                    if (raw == upright) raw = null;
                    upright = null; // Only the tracker owns this bitmap; video uses its own GPU stream.
                }
                long resizedNs = SystemClock.elapsedRealtimeNanos();
                inputPreparationMs = (resizedNs - convertedNs) / 1e6;
                // B/C use this exact frame, before the tracker may recycle its input.
                if (run.sheet != null && run.sheet.mode != SheetPipeline.BASELINE) {
                    try {
                        currentSheet = run.sheet.process(input, start);
                    } catch (RuntimeException e) {
                        input.recycle();
                        throw e;
                    }
                }
                long preparedNs = SystemClock.elapsedRealtimeNanos();
                inputPrepared = true;
                run.trackingQueue.offer(new TrackingInput(input, start,
                        preparedNs, rawWidth, rawHeight, rotation, geometry));
            }
            synchronized (run.preparationLock) {
                run.preparedFrames++;
                run.conversionMs += (convertedNs - start) / 1e6;
                if (inputPrepared) { run.inputCopies++; run.inputMs += inputPreparationMs; }
            }
            if (!run.gpuVideo && run.token == generation && run.previewPending.compareAndSet(false, true)) {
                final Bitmap display = upright;
                final SheetDetector.Quad pairedSheet = currentSheet;
                if (raw == upright) raw = null;
                upright = null; // UI now owns this bitmap.
                runOnUiThread(() -> {
                    try {
                        if (run.token != generation) {
                            display.recycle();
                        } else if (run.sheet != null) {
                            handView.showPaperFrame(display, run.previewFrames::incrementAndGet,
                                    run.sheet, pairedSheet, start);
                        } else {
                            handView.showFrame(display, run.previewFrames::incrementAndGet);
                        }
                    } finally { run.previewPending.set(false); }
                });
            }
            if (!run.tracking && start >= run.nextCameraReportNs) {
                run.nextCameraReportNs = start + 1_000_000_000L;
                worker.execute(() -> {
                    if (run.token != generation) return;
                    try {
                        if (sessionStartNs == 0) sessionStartNs = windowStartNs = run.startNs;
                        recordWindow(run, rawWidth, rawHeight, rotation, start);
                    } catch (Exception error) { fail(run.token, error); }
                });
            }
        } catch (Exception e) { fail(run.token, e); }
        finally {
            if (upright != null && !upright.isRecycled()) upright.recycle();
            if (raw != null && !raw.isRecycled()) raw.recycle();
            image.close();
        }
    }

    private void track(CaptureRun run, Bitmap input, long capturedNs, long preparedNs,
                       int rawWidth, int rawHeight, int rotation, TrackingFrameSize geometry) {
        MPImage mp = null;
        try {
            if (run.token != generation || landmarker == null) return;
            if (sessionStartNs == 0) sessionStartNs = windowStartNs = run.startNs;
            run.trackingWidth = input.getWidth(); run.trackingHeight = input.getHeight();
            run.trackingSourceWidth = geometry.sourceWidth; run.trackingSourceHeight = geometry.sourceHeight;
            long ready = SystemClock.elapsedRealtimeNanos();
            if (run.sheet != null && run.sheet.baselineDue(capturedNs)) {
                SheetDetector.Quad quad = run.sheet.process(input, capturedNs);
                runOnUiThread(() -> {
                    if (run.token == generation)
                        handView.showSheet(quad, capturedNs, geometry.sourceWidth, geometry.sourceHeight);
                });
            }
            mp = new BitmapImageBuilder(input).build();
            long before = SystemClock.elapsedRealtimeNanos();
            long timestamp = Math.max(lastTimestamp + 1, SystemClock.uptimeMillis());
            lastTimestamp = timestamp;
            HandLandmarkerResult result = landmarker.detectForVideo(mp, timestamp);
            long after = SystemClock.elapsedRealtimeNanos();
            if (run.token != generation) return;
            if (run.sheet != null) run.sheet.metrics.hands(after);
            runOnUiThread(() -> {
                if (run.token == generation)
                    // Normalized landmarks refer to the entire source, even when inference is downscaled.
                    handView.showTracking(result, capturedNs, geometry.sourceWidth, geometry.sourceHeight);
            });
            inferenceWindow.add((after - before) / 1e6);
            preparationSum += (preparedNs - capturedNs) / 1e6;
            queueWaitSum += ((run.sheet == null ? before : ready) - preparedNs) / 1e6;
            processingSum += (after - capturedNs) / 1e6;
            int detectedHands = result.landmarks().size();
            detectedHandsSum += detectedHands;
            if (detectedHands > 0) framesWithHands++;
            if (detectedHands > 1) framesWithTwoHands++;
            if (after - windowStartNs >= 1_000_000_000L)
                recordWindow(run, rawWidth, rawHeight, rotation, after);
        } catch (Exception e) { fail(run.token, e); }
        finally {
            if (mp != null) mp.close();
            if (!input.isRecycled()) input.recycle();
        }
    }

    private void recordWindow(CaptureRun run, int width, int height, int rotationDegrees, long end) throws Exception {
        int token = run.token;
        int count = inferenceWindow.size();
        double seconds = (end - windowStartNs) / 1e9;
        double fps = count / seconds;
        int cameraFrames = run.cameraFrames.getAndSet(0);
        int previewFrames = run.previewFrames.getAndSet(0);
        int skippedFrames = run.trackingQueue.takeDroppedCount();
        ArrayList<Double> sorted = new ArrayList<>(inferenceWindow);
        Collections.sort(sorted);
        double sum = 0;
        for (double value : sorted) sum += value;
        double p95 = count == 0 ? 0 : sorted.get(Math.max(0, (int)Math.ceil(count * 0.95) - 1));
        double denominator = Math.max(1, count);
        long cpuNow = android.os.Process.getElapsedCpuTime();
        double cpuMs = cpuNow - run.lastCpuMs;
        run.lastCpuMs = cpuNow;
        JSONObject runtime = DeviceReport.runtime(this);
        runtime.put("process_cpu_ms", cpuMs).put("process_cpu_percent_one_core", cpuMs/(seconds*10))
                .put("logical_processors", Runtime.getRuntime().availableProcessors())
                .put("display_refresh_hz", getWindowManager().getDefaultDisplay().getRefreshRate())
                .put("process_pss_kib", android.os.Debug.getPss());
        JSONObject render = run.renderProbe == null ? new JSONObject().put("enabled", false) : run.renderProbe.snapshot(seconds);
        JSONObject videoGpu = run.gpuView == null ? new JSONObject().put("enabled", false) : run.gpuView.snapshot(seconds);
        JSONObject diagnostic = new JSONObject().put("enabled", run.diagnostic);
        if (run.diagnostic) {
            long origin = videoGpu.optLong("diagnostic_origin_elapsed_realtime_ns");
            int stable = origin == 0 ? -1 : RenderDiagnostic.stablePhase(windowStartNs - origin, end - origin);
            boolean eligible = stable >= 0 && videoGpu.optInt("diagnostic_phase_mask") == (1 << stable)
                    && windowStartNs >= videoGpu.optLong("diagnostic_phase_changed_elapsed_realtime_ns") + 2_000_000_000L;
            diagnostic.put("phase", videoGpu.optString("diagnostic_phase", "waiting"))
                    .put("comparison_eligible", eligible)
                    .put("stable_phase", eligible ? RenderDiagnostic.name(stable) : JSONObject.NULL)
                    .put("window_start_s", origin == 0 ? JSONObject.NULL : (windowStartNs-origin)/1e9)
                    .put("window_end_s", origin == 0 ? JSONObject.NULL : (end-origin)/1e9);
        }
        JSONObject preparation;
        synchronized (run.preparationLock) {
            preparation = new JSONObject().put("video_frames", run.preparedFrames).put("tracking_inputs", run.inputCopies)
                    .put("scope", run.gpuVideo ? "analysis_stream_only" : "full_video_stream")
                    .put("prepared_frames", run.preparedFrames)
                    .put("conversion_rotation_mean_ms", run.preparedFrames == 0 ? JSONObject.NULL : run.conversionMs / run.preparedFrames)
                    .put("tracking_resize_copy_mean_ms", run.inputCopies == 0 ? JSONObject.NULL : run.inputMs / run.inputCopies);
            run.preparedFrames = run.inputCopies = 0;
            run.conversionMs = run.inputMs = 0;
        }
        JSONObject row = new JSONObject().put("elapsed_s", (end - sessionStartNs)/1e9)
                .put("window_s", (end-windowStartNs)/1e9).put("analyzed_frames", count)
                .put("analysis_fps", fps).put("inference_mean_ms", count == 0 ? JSONObject.NULL : sum/count)
                .put("inference_p95_ms", count == 0 ? JSONObject.NULL : p95)
                .put("preparation_mean_ms", count == 0 ? JSONObject.NULL : preparationSum/count)
                .put("processing_mean_ms", count == 0 ? JSONObject.NULL : processingSum/count)
                .put("frames_with_hands", framesWithHands).put("analysis_width", width).put("analysis_height", height)
                .put("camera_width", width).put("camera_height", height)
                .put("video_requested_width", run.videoSize.getWidth()).put("video_requested_height", run.videoSize.getHeight())
                .put("analysis_stream_bound", !run.gpuVideo || run.tracking)
                .put("camera_counter_source", "image_analysis_callbacks")
                .put("preview_counter_source", run.gpuVideo ? "unique_texture_egl_submissions" : "unique_bitmap_on_draw")
                .put("video_gpu", videoGpu)
                .put("render_diagnostic", diagnostic)
                .put("tracking_input_width", run.tracking ? run.trackingWidth : JSONObject.NULL)
                .put("tracking_input_height", run.tracking ? run.trackingHeight : JSONObject.NULL)
                .put("analysis_upright_crop_width", run.tracking ? run.trackingSourceWidth : JSONObject.NULL)
                .put("analysis_upright_crop_height", run.tracking ? run.trackingSourceHeight : JSONObject.NULL)
                .put("tracking_max_edge", run.trackingMaxEdge)
                .put("camera_image_timestamp_ns", run.imageTimestampNs)
                .put("camera_metadata", run.cameraTelemetry.snapshot()).put("capture_preparation", preparation)
                .put("frames_with_two_hands", framesWithTwoHands).put("detected_hands_mean", count == 0 ? JSONObject.NULL : (double) detectedHandsSum/count)
                .put("image_rotation_degrees", rotationDegrees)
                .put("camera_delivered_frames", cameraFrames).put("camera_delivered_fps", cameraFrames / seconds)
                .put("preview_drawn_frames", previewFrames).put("preview_drawn_fps", previewFrames / seconds)
                .put("frames_skipped_for_tracking", skippedFrames)
                .put("queue_wait_mean_ms", count == 0 ? JSONObject.NULL : queueWaitSum/count)
                .put("ui", run.uiFrames.snapshot()).put("render_probe", render)
                .put("viewer", handView.viewerSnapshot())
                .put("runtime", runtime);
        if (run.sheet != null) run.sheet.metrics.appendTo(row);
        synchronized (samples) {
            if (token != generation) return;
            if (samples.size() == 120) samples.remove(0);
            samples.add(row);
        }
        run.journal.append(new JSONObject().put("type", "sample").put("data", row));
        String renderStatus = run.renderProbe == null ? "выкл." : render.isNull("error")
                ? String.format(Locale.US, "%.1f кадр/с", render.optDouble("render_callback_fps")) : "ОШИБКА: " + render.optString("error");
        String text = String.format(Locale.US, "Видео: %.1f · трекинг: %.1f кадров/с\nВидео %s · анализ %d × %d · вход рук %s\nМодель %.1f мс · XR: %s\nCPU процесса: %.0f%% ядра · PSS: %.0f МиБ\nБатарея: %s °C · thermal: %s\n%s",
                previewFrames/seconds, fps, run.gpuVideo ? videoGpu.optInt("buffer_width") + " × " + videoGpu.optInt("buffer_height") : width + " × " + height, width, height,
                run.tracking ? run.trackingWidth + " × " + run.trackingHeight : "выкл.", sum/denominator, renderStatus,
                cpuMs/(seconds*10), runtime.optDouble("process_pss_kib")/1024,
                runtime.opt("battery_temperature_c"), runtime.opt("thermal_status"), run.journal.status());
        runOnUiThread(() -> { if (token == generation) status.setText(text); });
        inferenceWindow.clear();
        preparationSum = processingSum = queueWaitSum = 0;
        framesWithHands = 0;
        framesWithTwoHands = detectedHandsSum = 0;
        windowStartNs = end;
    }

    private void setControls(boolean editable) {
        delegateChoice.setEnabled(editable);
        resolutionChoice.setEnabled(editable);
        trackingSizeChoice.setEnabled(editable);
        if (videoPathChoice != null) videoPathChoice.setEnabled(editable);
        handsChoice.setEnabled(editable);
        modeChoice.setEnabled(editable);
        folderButton.setEnabled(editable);
        if (calibrationButton != null) calibrationButton.setEnabled(editable);
        if (profileButton != null) profileButton.setEnabled(editable);
        startButton.setText(editable ? "Старт" : "Стоп");
    }
    private void stopCapture() { stopCapture("stop_or_background"); }

    private void stopCapture(String reason) {
        generation++;
        running = false;
        if (viewerScreen()) setViewerFullscreen(false);
        if (journal != null) journal.close(reason);
        if (analysis != null) analysis.clearAnalyzer();
        if (provider != null) provider.unbindAll();
        if (currentRun != null) {
            if (currentRun.diagnosticTimeout != null) previewContainer.removeCallbacks(currentRun.diagnosticTimeout);
            if (currentRun.diagnosticLabel != null) previewContainer.removeView(currentRun.diagnosticLabel);
            if (currentRun.gpuView != null) {
                currentRun.gpuView.close(); previewContainer.removeView(currentRun.gpuView);
            }
            currentRun.trackingQueue.close();
            currentRun.uiFrames.stop();
            if (currentRun.renderProbe != null) {
                currentRun.renderProbe.onPause();
                previewContainer.removeView(currentRun.renderProbe);
            }
        }
        worker.execute(this::closeModel);
        setControls(true);
        handView.setSheetMode(false);
        handView.setSceneJournal(null, false, false);
        handView.clear();
        if (viewerScreen()) handView.setGpuPreview(false);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
    private void closeModel() {
        if (landmarker != null) { landmarker.close(); landmarker = null; }
    }
    private void fail(int token, Exception error) {
        android.util.Log.e("PhoneXR", "Capture failure", error);
        runOnUiThread(() -> {
            if (token != generation) return;
            try { if (journal != null) journal.append(new JSONObject().put("type", "error").put("message", error.toString())); }
            catch (Exception ignored) { }
            stopCapture();
            status.setText("Ошибка: " + error.getMessage() + "\nДля сравнения выбери вывод Bitmap; при ошибке модели попробуй CPU.");
        });
    }
    private void exportReport() {
        try {
            JSONObject report = new JSONObject().put("schema", "phonexr-lab-0.5.1")
                    .put("created_utc", java.time.Instant.now().toString()).put("settings", sessionSettings)
                    .put("device", DeviceReport.collect(this));
            synchronized (samples) { report.put("samples", new JSONArray(samples)); }
            report.put("render_diagnostic_notes", "Optional 90 s on/pause/on test: Preview and ImageAnalysis stay bound; textures are still acquired and tracking/hand overlay continue during pause, but video GL draw and swap are skipped. Frames received and submitted are counted separately. render_diagnostic.comparison_eligible excludes initial 10 s, first 2 s after phase switches and mixed windows. Check phase events/session end in the automatic JSONL for actual completion. CPU stage timers include waits, not GPU execution time. From 0.5.1 cpu_draw_and_swap_mean_ms also includes makeCurrent; cpu_acquire_mean_ms and cpu_make_current_mean_ms cover received unique textures, submit/swap means cover submitted frames only.");
            report.put("benchmark_notes", "Render probe is a synthetic two-viewport translucent GLES fragment workload (4/32 iterations per pixel), not a full XR runtime or representative game. The synthetic probe has no lens warp, head pose, SLAM, physics, textures or game assets. Separate viewer modes duplicate a monocular camera frame and use an experimental radial mesh (Canvas or GLES); they do not implement calibrated stereo passthrough or head tracking. Viewer profile is recorded in settings and actual viewport size in each sample. render_callback_fps counts callbacks before EGL swap, not physical presentation. cpu_render_submit_mean_ms is CPU API submission time, not GPU execution time. UI intervals are Choreographer callback intervals, not video FPS. CPU percent uses one logical core as 100%; it can exceed 100% and is not remaining GPU capacity. PSS does not guarantee inclusion of all GPU allocations. Compare only same display refresh, orientation, viewport dimensions, lighting, charging and mirroring state. Resource polling adds some measurement overhead.");
            report.put("measurement_notes", "GPU viewer uses CameraX Preview -> external OES texture -> calibrated EGL meshes, plus a separate small ImageAnalysis stream when tracking is enabled. Both share a ViewPort; crops and rotations are honored. Bitmap comparison uses one full-resolution ImageAnalysis stream and a separate tracking copy. camera_width/height and legacy analysis_width/height describe the ImageAnalysis buffer, not the GPU video buffer; they are zero in GPU camera-only mode, where analysis_stream_bound is false. GPU video size, crop and rotation are in video_gpu; analysis_upright_crop_width/height describe the cropped upright source of tracking, and tracking_input_width/height the actual MediaPipe input, not its internal tensor. capture_preparation.scope distinguishes small analysis conversion from full-video conversion; prepared_frames and legacy video_frames count these conversions, including later discarded inputs. preparation_mean_ms covers analyzed frames only. Camera metadata is the latest CaptureResult, not matched to inference. Camera and texture timestamps are source timestamps, not latency measurements. camera_delivered_fps counts ImageAnalysis callbacks; preview_drawn_fps counts unique EGL submissions in GPU mode or unique Canvas video draws in Bitmap mode. Neither measures physical presentation. video_gpu.cpu_draw_and_swap_mean_ms includes CPU time and waits in updateTexImage/draw/swap, not GPU execution time. Counters have approximate cross-thread windows. One inference runs with at most one newest pending input. processing_mean_ms runs from analyzer entry to result readiness including scheduling; it excludes sensor acquisition and screen scanout, and is not motion-to-photon latency. Landmarks expire 250 ms after source callback entry. Battery temperature is not SoC temperature. Manual export includes up to 120 completed windows; automatic JSONL receives all windows. No images or hand coordinates are stored.");
            pendingExport = report.toString(2);
            export.launch("PhoneXR-report-" + System.currentTimeMillis() + ".json");
        } catch (Exception e) { status.setText("Не удалось подготовить отчёт: " + e.getMessage()); }
    }
    @Override protected void onResume() {
        super.onResume();
        String directory = getSharedPreferences("phonexr", MODE_PRIVATE).getString("journal_directory", null);
        if (!running && directory != null) journalDirectory = Uri.parse(directory);
    }
    @Override protected void onStop() {
        if (viewerFullscreen && !running) setViewerFullscreen(false);
        if (running) { stopCapture(); status.setText("Камера остановлена при сворачивании. Нажми Старт для нового замера."); }
        super.onStop();
    }
    @Override protected void onDestroy() {
        cameraWorker.shutdown();
        worker.shutdown();
        super.onDestroy();
    }
}
