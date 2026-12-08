package dev.phonexr.lab;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark;
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult;
import java.util.List;

/** Fresh video plus the most recent non-expired tracking result, on the same upright geometry. */
public final class HandView extends View {
    private static final int[][] EDGES = {
        {0,1},{1,2},{2,3},{3,4},{0,5},{5,6},{6,7},{7,8},
        {5,9},{9,10},{10,11},{11,12},{9,13},{13,14},{14,15},{15,16},
        {13,17},{0,17},{17,18},{18,19},{19,20}
    };
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private Bitmap bitmap;
    private HandLandmarkerResult result;
    private final Pinch[] pinch = {new Pinch(), new Pinch()};
    private final long[] lastSeen = new long[2];
    private boolean[] active = new boolean[0];
    private String[] labels = new String[0];
    private long resultCapturedNs;
    private int resultWidth, resultHeight;
    private Runnable countDraw;
    private boolean newFrame;
    private boolean gpuPreview;
    private int gpuWidth, gpuHeight;
    private ViewerGeometry.Profile viewerProfile;
    private ViewerGeometry[] eyes;
    private float[][] meshes;
    private Path[] videoBounds;
    private int meshWidth, meshHeight, sourceWidth, sourceHeight;
    private volatile int drawnWidth, drawnHeight;
    private volatile boolean showingCamera;
    private final Runnable expireTracking = () -> { clearTracking(); invalidate(); };

    public HandView(Context context) { super(context); setBackgroundColor(Color.BLACK); }

    public void setGpuPreview(boolean enabled) {
        clear(); gpuPreview = enabled; gpuWidth = gpuHeight = 0;
        setBackgroundColor(enabled ? Color.TRANSPARENT : Color.BLACK);
        eyes = null; invalidate();
    }

    public void setGpuGeometry(int width, int height) {
        if (!gpuPreview) return;
        if (width != gpuWidth || height != gpuHeight) clearTracking();
        gpuWidth = width; gpuHeight = height; eyes = null; invalidate();
    }

    private boolean hasVideo() { return gpuPreview ? gpuWidth > 0 && gpuHeight > 0 : bitmap != null; }
    private int videoWidth() { return gpuPreview ? gpuWidth : bitmap.getWidth(); }
    private int videoHeight() { return gpuPreview ? gpuHeight : bitmap.getHeight(); }

    public void setViewerProfile(ViewerGeometry.Profile profile) {
        viewerProfile = profile;
        eyes = null;
        invalidate();
    }

    public org.json.JSONObject viewerSnapshot() throws Exception {
        if (viewerProfile == null) return new org.json.JSONObject().put("enabled", false);
        return new org.json.JSONObject().put("enabled", viewerProfile != null)
                .put("viewport_width", drawnWidth).put("viewport_height", drawnHeight)
                .put("camera_visible", showingCamera)
                .put("source", "same_monocular_frame_for_both_eyes")
                .put("warp", "experimental_screen_space_radial_mesh")
                .put("video_renderer", gpuPreview ? "external_oes" : "bitmap_canvas");
    }

    public void showFrame(Bitmap next, Runnable onVideoDraw) {
        Bitmap previous = bitmap;
        bitmap = next;
        countDraw = onVideoDraw;
        newFrame = true;
        if (previous != null && previous != next) previous.recycle();
        if (result != null && !trackingUsable()) clearTracking();
        invalidate();
    }

    public void showTracking(HandLandmarkerResult nextResult, long capturedNs, int width, int height) {
        removeCallbacks(expireTracking);
        resultCapturedNs = capturedNs;
        resultWidth = width;
        resultHeight = height;
        if (!hasVideo() || !trackingUsable() || nextResult.landmarks().isEmpty()) {
            clearTracking();
            invalidate();
            return;
        }
        result = nextResult;
        active = new boolean[result.landmarks().size()];
        labels = new String[active.length];
        boolean[] seen = new boolean[2];
        long now = android.os.SystemClock.uptimeMillis();
        for (int i = 0; i < active.length; i++) {
            List<NormalizedLandmark> points = result.landmarks().get(i);
            String side = result.handedness().get(i).get(0).categoryName();
            int slot = "Left".equals(side) ? 0 : 1;
            if (now - lastSeen[slot] > 200) pinch[slot].reset();
            double palmWidth = distance(points.get(5), points.get(17));
            double ratio = palmWidth < 1 ? Double.NaN : distance(points.get(4), points.get(8)) / palmWidth;
            // Ambiguous duplicate handedness cannot share a stateful gesture.
            active[i] = !seen[slot] && pinch[slot].update(ratio);
            labels[i] = side + (active[i] ? " : PINCH" : "");
            seen[slot] = true;
            lastSeen[slot] = now;
        }
        for (int i = 0; i < 2; i++) if (!seen[i]) pinch[i].reset();
        long remainingNs = TrackingValidity.MAX_AGE_NS - (android.os.SystemClock.elapsedRealtimeNanos() - resultCapturedNs);
        postDelayed(expireTracking, Math.max(1, remainingNs / 1_000_000 + 1));
        invalidate();
    }

    private boolean trackingUsable() {
        if (gpuPreview) return hasVideo() && CameraUv.sameAspect(resultWidth, resultHeight, gpuWidth, gpuHeight)
                && TrackingValidity.usable(resultCapturedNs, android.os.SystemClock.elapsedRealtimeNanos(),
                resultWidth, resultHeight, resultWidth, resultHeight);
        return bitmap != null && TrackingValidity.usable(resultCapturedNs,
                android.os.SystemClock.elapsedRealtimeNanos(), resultWidth, resultHeight,
                bitmap.getWidth(), bitmap.getHeight());
    }

    private void clearTracking() {
        removeCallbacks(expireTracking);
        result = null;
        for (Pinch p : pinch) p.reset();
        java.util.Arrays.fill(lastSeen, 0);
    }

    private double distance(NormalizedLandmark a, NormalizedLandmark b) {
        return Math.hypot((a.x() - b.x()) * videoWidth(), (a.y() - b.y()) * videoHeight());
    }

    public void clear() {
        if (bitmap != null) bitmap.recycle();
        bitmap = null;
        clearTracking();
        newFrame = false;
        countDraw = null;
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        drawnWidth = getWidth(); drawnHeight = getHeight();
        showingCamera = hasVideo();
        if (viewerProfile != null) {
            drawViewer(canvas);
            if (bitmap != null && newFrame) {
                newFrame = false;
                if (countDraw != null) countDraw.run(); // One source frame, not two eye passes.
            }
            return;
        }
        if (bitmap == null) return;
        float scale = Math.min((float)getWidth() / bitmap.getWidth(), (float)getHeight() / bitmap.getHeight());
        float w = bitmap.getWidth() * scale, h = bitmap.getHeight() * scale;
        float left = (getWidth() - w) / 2, top = (getHeight() - h) / 2;
        paint.setColor(Color.WHITE);
        canvas.drawBitmap(bitmap, null, new RectF(left, top, left + w, top + h), paint);
        if (newFrame) {
            newFrame = false;
            if (countDraw != null) countDraw.run();
        }
        if (result == null) return;
        if (!trackingUsable()) { clearTracking(); return; }
        paint.setStrokeWidth(3 * getResources().getDisplayMetrics().density);
        paint.setTextSize(15 * getResources().getDisplayMetrics().scaledDensity);
        for (int i = 0; i < result.landmarks().size(); i++) {
            List<NormalizedLandmark> points = result.landmarks().get(i);
            paint.setColor(active[i] ? Color.YELLOW : Color.CYAN);
            for (int[] edge : EDGES) {
                NormalizedLandmark a = points.get(edge[0]), b = points.get(edge[1]);
                canvas.drawLine(left + a.x()*w, top + a.y()*h, left + b.x()*w, top + b.y()*h, paint);
            }
            for (NormalizedLandmark point : points) canvas.drawCircle(left + point.x()*w, top + point.y()*h, 5, paint);
            NormalizedLandmark wrist = points.get(0);
            canvas.drawText(labels[i], left + wrist.x()*w, top + wrist.y()*h, paint);
        }
    }

    private void drawViewer(Canvas canvas) {
        if (getWidth() < 2 || getHeight() < 1) return;
        // Offline calibration uses a fixed 4:3 source. Video adopts the actual upright aspect.
        int sw = hasVideo() ? videoWidth() : 640, sh = hasVideo() ? videoHeight() : 480;
        if (eyes == null || meshWidth != getWidth() || meshHeight != getHeight() || sourceWidth != sw || sourceHeight != sh) {
            meshWidth = getWidth(); meshHeight = getHeight(); sourceWidth = sw; sourceHeight = sh;
            eyes = new ViewerGeometry[2]; meshes = new float[2][]; videoBounds = new Path[2];
            for (int eye = 0; eye < 2; eye++) {
                eyes[eye] = new ViewerGeometry(meshWidth, meshHeight, sw, sh, eye, viewerProfile);
                meshes[eye] = eyes[eye].mesh();
                videoBounds[eye] = meshBoundary(meshes[eye]);
            }
        }
        if (result != null && !trackingUsable()) clearTracking();
        for (int eye = 0; eye < 2; eye++) {
            int save = canvas.save();
            canvas.clipRect(eye * meshWidth / 2f, 0, (eye + 1) * meshWidth / 2f, meshHeight);
            ViewerGeometry g = eyes[eye];
            paint.setColor(Color.WHITE);
            if (bitmap != null) canvas.drawBitmapMesh(bitmap, ViewerGeometry.COLS, ViewerGeometry.ROWS,
                    meshes[eye], 0, null, 0, paint);
            if (!hasVideo() || viewerProfile.grid) drawGrid(canvas, g);
            if (result != null && hasVideo()) {
                // Landmarks may extend beyond the source image. Clip to the actual warped
                // video boundary as well as the eye viewport; do not draw in black margins.
                canvas.clipPath(videoBounds[eye]);
                paint.setStrokeWidth(2 * getResources().getDisplayMetrics().density);
                for (int i = 0; i < result.landmarks().size(); i++) {
                    List<NormalizedLandmark> points = result.landmarks().get(i);
                    paint.setColor(active[i] ? Color.YELLOW : Color.CYAN);
                    for (int[] edge : EDGES) {
                        NormalizedLandmark a = points.get(edge[0]), b = points.get(edge[1]);
                        curvedLine(canvas, g, a.x(), a.y(), b.x(), b.y());
                    }
                    for (NormalizedLandmark p : points) canvas.drawCircle(g.x(p.x(), p.y()), g.y(p.x(), p.y()), 4, paint);
                }
            }
            canvas.restoreToCount(save);
        }
        paint.setColor(Color.DKGRAY); paint.setStrokeWidth(1);
        canvas.drawLine(meshWidth / 2f, 0, meshWidth / 2f, meshHeight, paint);
    }

    private static Path meshBoundary(float[] vertices) {
        Path path = new Path();
        int cols = ViewerGeometry.COLS, rows = ViewerGeometry.ROWS;
        path.moveTo(vertices[0], vertices[1]);
        for (int col = 1; col <= cols; col++) boundaryPoint(path, vertices, col, 0);
        for (int row = 1; row <= rows; row++) boundaryPoint(path, vertices, cols, row);
        for (int col = cols - 1; col >= 0; col--) boundaryPoint(path, vertices, col, rows);
        for (int row = rows - 1; row > 0; row--) boundaryPoint(path, vertices, 0, row);
        path.close();
        return path;
    }

    private static void boundaryPoint(Path path, float[] vertices, int col, int row) {
        int index = (row * (ViewerGeometry.COLS + 1) + col) * 2;
        path.lineTo(vertices[index], vertices[index + 1]);
    }

    private void drawGrid(Canvas canvas, ViewerGeometry g) {
        paint.setColor(Color.GRAY); paint.setStrokeWidth(1);
        for (int i = 0; i <= 8; i++) {
            float t = i / 8f;
            curvedLine(canvas, g, t, 0, t, 1);
            curvedLine(canvas, g, 0, t, 1, t);
        }
        paint.setColor(Color.GREEN); paint.setStrokeWidth(2);
        curvedLine(canvas, g, .45f, .5f, .55f, .5f);
        curvedLine(canvas, g, .5f, .45f, .5f, .55f);
        paint.setStyle(Paint.Style.STROKE);
        canvas.drawCircle(g.centerX, g.centerY, 8, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private void curvedLine(Canvas canvas, ViewerGeometry g, float u0, float v0, float u1, float v1) {
        float x = g.x(u0, v0), y = g.y(u0, v0);
        for (int n = 1; n <= 16; n++) {
            float t = n / 16f, u = u0 + (u1 - u0) * t, v = v0 + (v1 - v0) * t;
            float nx = g.x(u, v), ny = g.y(u, v);
            canvas.drawLine(x, y, nx, ny, paint); x = nx; y = ny;
        }
    }
}
