package dev.phonexr.lab;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;
import com.google.mediapipe.tasks.components.containers.Landmark;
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
    private final HandSlots slots = new HandSlots();
    private final long[] lastSeen = new long[2];
    private boolean[] active = new boolean[0];
    private String[] labels = new String[0];
    private long resultCapturedNs;
    private int resultWidth, resultHeight;
    private Runnable countDraw;
    private boolean newFrame;
    private boolean gpuPreview;
    private PinchScene scene;
    private StereoCube cube;
    private CubeSpace space;
    private FingerContact[] touch;
    private boolean sheetMode;
    private SheetDetector.Quad sheet;
    private long sheetNs;
    private final Runnable expireSheet = () -> { sheet = null; invalidate(); };

    void setSheetMode(boolean enabled) {
        sheetMode = enabled;
        removeCallbacks(expireSheet);
        sheet = null;
        sheetNs = 0;
        invalidate();
    }

    void showPaperFrame(Bitmap next, Runnable onVideoDraw, SheetPipeline pipeline,
                        SheetDetector.Quad quad, long capturedNs) {
        // Both setters execute in one UI task. A newer preview replaces the pair as a unit.
        showFrame(next, () -> {
            onVideoDraw.run();
            pipeline.metrics.drawn(capturedNs, sheetNs, sheet != null,
                    android.os.SystemClock.elapsedRealtimeNanos());
        });
        if (pipeline.mode != SheetPipeline.BASELINE)
            showSheet(quad, capturedNs, next.getWidth(), next.getHeight());
    }

    void showSheet(SheetDetector.Quad quad, long capturedNs, int w, int h) {
        if (!sheetMode || capturedNs <= sheetNs) return;
        sheetNs = capturedNs;
        removeCallbacks(expireSheet);
        long age = android.os.SystemClock.elapsedRealtimeNanos() - capturedNs;
        boolean aligned = hasVideo() && (gpuPreview ? CameraUv.sameAspect(w,h,gpuWidth,gpuHeight)
                : w == videoWidth() && h == videoHeight());
        sheet = aligned && age >= 0 && age < TrackingValidity.MAX_AGE_NS ? quad : null;
        if (sheet != null) postDelayed(expireSheet, (TrackingValidity.MAX_AGE_NS-age)/1_000_000L+1);
        invalidate();
    }

    private final RectF shadow = new RectF();
    private static final int[] PALM_BASES = {5, 9, 13, 17};
    private static final float[] FACE_LIGHT = {.96f, .84f, .72f, .78f, 1.15f, .60f};
    private SessionJournal sceneJournal;
    private final long[] lastPoseLogNs = new long[2];
    private final boolean[] lastLoggedPinch = new boolean[2];
    private final Path targetPath = new Path();

    public void setSceneJournal(SessionJournal journal, boolean stereo, boolean spatial) {
        space = spatial ? new CubeSpace() : null;
        touch = spatial ? new FingerContact[]{new FingerContact(), new FingerContact()} : null;
        cube = stereo ? new StereoCube() : null;
        sceneJournal = journal;
        scene = journal != null ? new PinchScene() : null;
        if (space != null) scene.blockY = space.y;
        java.util.Arrays.fill(lastPoseLogNs, 0);
        invalidate();
    }
    private int gpuWidth, gpuHeight;
    private ViewerGeometry.Profile viewerProfile;
    private ViewerGeometry[] eyes;
    private float[][] meshes;
    private Path[] videoBounds;
    private final RectF[] videoRects = {new RectF(), new RectF()};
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
        if (width != gpuWidth || height != gpuHeight) { clearTracking(); sheet = null; }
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
        NormalizedLandmark firstPalm = result.landmarks().get(0).get(9);
        NormalizedLandmark otherPalm = active.length > 1 ? result.landmarks().get(1).get(9) : null;
        int suggested = "Left".equals(result.handedness().get(0).get(0).categoryName()) ? 0 : 1;
        int firstSlot = slots.first(suggested, firstPalm.x(), firstPalm.y(),
                otherPalm == null ? Float.NaN : otherPalm.x(),
                otherPalm == null ? Float.NaN : otherPalm.y(), capturedNs);
        for (int i = 0; i < active.length; i++) {
            List<NormalizedLandmark> points = result.landmarks().get(i);
            String side = result.handedness().get(i).get(0).categoryName();
            NormalizedLandmark palm = points.get(9);
            int slot = i == 0 ? firstSlot : 1 - firstSlot;
            if (now - lastSeen[slot] > 200) {
                pinch[slot].reset();
                loseSceneHand(slot);
            }
            double palmWidth = distance(points.get(5), points.get(17));
            double gap = distance(points.get(4), points.get(8));
            double ratio = palmWidth < 1 ? Double.NaN : gap / palmWidth;
            double palmRatio = Pinch.palmRatio(gap, palmWidth, distance(points.get(0), points.get(9)));
            double worldRatio = worldPinchRatio(i);
            slots.remember(slot, palm.x(), palm.y(), capturedNs);
            active[i] = pinch[slot].update(ratio, palmRatio, worldRatio, capturedNs);
            if (scene != null) {
                NormalizedLandmark tip = points.get(8);
                int previousOwner = scene.owner;
                int previousPresses = scene.presses;
                if (space == null) scene.update(slot, tip.x(), tip.y(), active[i]);
                else updateSpatial(slot, points, active[i], capturedNs);
                int previousTurns = cube == null ? 0 : cube.turns;
                if (cube != null) {
                    double middle = Pinch.palmRatio(distance(points.get(4), points.get(12)),
                            palmWidth, distance(points.get(0), points.get(9)));
                    cube.gesture(slot, middle, palmRatio, active[i] || scene.owner >= 0, capturedNs);
                }
                boolean changed = false;
                if (space != null) {
                    int oldFace = touch[slot].face;
                    int hit = active[i] || scene.owner >= 0 ? -1 : space.faceAt(tip.x(), tip.y(),
                            videoWidth() / (float) videoHeight(), cube.turns);
                    touch[slot].update(hit, capturedNs);
                    changed = oldFace != touch[slot].face;
                }
                if (changed || (cube != null && previousTurns != cube.turns)
                        || lastPoseLogNs[slot] == 0 || lastLoggedPinch[slot] != active[i]
                        || scene.owner != previousOwner || scene.presses != previousPresses
                        || capturedNs - lastPoseLogNs[slot] >= 200_000_000L) {
                    logPose(i, slot, side, ratio, palmRatio, worldRatio, capturedNs);
                }
            }
            labels[i] = side + (active[i] ? " : PINCH" : "");
            seen[slot] = true;
            lastSeen[slot] = now;
        }
        for (int i = 0; i < 2; i++) if (!seen[i]) {
            pinch[i].reset();
            slots.forget(i);
            loseSceneHand(i);
        }
        long remainingNs = TrackingValidity.MAX_AGE_NS - (android.os.SystemClock.elapsedRealtimeNanos() - resultCapturedNs);
        postDelayed(expireTracking, Math.max(1, remainingNs / 1_000_000 + 1));
        invalidate();
    }

    // Normalized landmark z uses image-width units. Combine four wrist-to-knuckle
    // distances to reduce the change of apparent size when the wrist turns.
    private float palmScale(List<NormalizedLandmark> points) {
        NormalizedLandmark wrist = points.get(0);
        if (outside(wrist)) return Float.NaN;
        double sum = 0;
        for (int base : PALM_BASES) {
            NormalizedLandmark point = points.get(base);
            if (outside(point)) return Float.NaN;
            double dx = point.x() - wrist.x();
            double dy = (point.y() - wrist.y()) * videoHeight() / videoWidth();
            double dz = point.z() - wrist.z();
            sum += dx*dx + dy*dy + dz*dz;
        }
        return (float) Math.sqrt(sum / PALM_BASES.length);
    }

    private static boolean outside(NormalizedLandmark p) {
        return p.x() < 0 || p.x() > 1 || p.y() < 0 || p.y() > 1;
    }

    private void updateSpatial(int slot, List<NormalizedLandmark> points, boolean pinched, long capturedNs) {
        long nowNs = android.os.SystemClock.elapsedRealtimeNanos();
        space.advance(nowNs);
        int previous = scene.owner;
        if (previous < 0) {
            scene.blockX = space.x;
            scene.blockY = space.y;
        }
        NormalizedLandmark tip = points.get(8);
        scene.update(slot, tip.x(), tip.y(), pinched, space.radiusX(), space.radiusY());
        if (scene.owner == slot) {
            float scale = palmScale(points);
            if (previous < 0) space.begin(scale, capturedNs, nowNs);
            else space.drag(scene.blockX, scene.blockY, scale, capturedNs, nowNs);
        } else if (previous == slot) {
            space.release(nowNs);
        }
    }

    private double worldPinchRatio(int index) {
        if (index >= result.worldLandmarks().size()) return Double.NaN;
        List<Landmark> world = result.worldLandmarks().get(index);
        if (world.size() <= 17) return Double.NaN;
        double palmWidth = distance3d(world.get(5), world.get(17));
        return palmWidth > 0 ? distance3d(world.get(4), world.get(8)) / palmWidth : Double.NaN;
    }

    private void logPose(int index, int slot, String side, double imageRatio, double palmRatio, double worldRatio, long capturedNs) {
        try {
            sceneJournal.append(new org.json.JSONObject().put("type", "pinch_pose")
                    .put("capture_elapsed_realtime_ns", capturedNs)
                    .put("utc_ms", System.currentTimeMillis()).put("hand", slot == 0 ? "Left" : "Right")
                    .put("model_hand", side).put("slot", slot)
                    .put("image_ratio", Double.isFinite(imageRatio) ? imageRatio : org.json.JSONObject.NULL)
                    .put("palm_ratio", Double.isFinite(palmRatio) ? palmRatio : org.json.JSONObject.NULL)
                    .put("world_ratio", Double.isFinite(worldRatio) ? worldRatio : org.json.JSONObject.NULL)
                    .put("pinched", active[index]).put("holding_block", scene.owner == slot)
                    .put("cube_turns", cube == null ? null : cube.turns)
                    .put("overlap_face_2d", touch == null ? null : touch[slot].face)
                    .put("overlap_count_2d", touch == null ? null : touch[slot].count)
                    .put("cube_depth_relative", space == null ? null : space.z)
                    .put("cube_height_above_floor", space == null ? null : space.restY(space.z) - space.y)
                    .put("button_presses", scene.presses));
            lastPoseLogNs[slot] = capturedNs;
            lastLoggedPinch[slot] = active[index];
        } catch (org.json.JSONException e) { throw new IllegalStateException(e); }
    }

    private static double distance3d(Landmark a, Landmark b) {
        double x = a.x() - b.x(), y = a.y() - b.y(), z = a.z() - b.z();
        return Math.sqrt(x*x + y*y + z*z);
    }

    private void loseSceneHand(int slot) {
        if (scene == null) return;
        if (lastPoseLogNs[slot] != 0) {
            try {
                sceneJournal.append(new org.json.JSONObject().put("type", "pinch_tracking_lost")
                        .put("last_logged_capture_elapsed_realtime_ns", lastPoseLogNs[slot])
                        .put("utc_ms", System.currentTimeMillis()).put("hand", slot == 0 ? "Left" : "Right")
                        .put("was_holding_block", scene.owner == slot));
            } catch (org.json.JSONException e) { throw new IllegalStateException(e); }
            lastPoseLogNs[slot] = 0;
        }
        if (space != null && scene.owner == slot) space.release(android.os.SystemClock.elapsedRealtimeNanos());
        if (touch != null) touch[slot].clear();
        if (cube != null) cube.lost(slot);
        scene.lost(slot);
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
        loseSceneHand(0);
        loseSceneHand(1);
        for (Pinch p : pinch) p.reset();
        slots.forget(0);
        slots.forget(1);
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
                ViewerGeometry g = eyes[eye];
                if (viewerProfile.radial == 0) {
                    videoRects[eye].set(g.x(0,0), g.y(0,0), g.x(1,1), g.y(1,1));
                } else {
                    meshes[eye] = g.mesh();
                    videoBounds[eye] = meshBoundary(meshes[eye]);
                }
            }
        }
        if (result != null && !trackingUsable()) clearTracking();
        // Advance only once per display frame so both eyes see the same pose.
        if (space != null && space.advance(android.os.SystemClock.elapsedRealtimeNanos()))
            postInvalidateOnAnimation();
        for (int eye = 0; eye < 2; eye++) {
            int save = canvas.save();
            canvas.clipRect(eye * meshWidth / 2f, 0, (eye + 1) * meshWidth / 2f, meshHeight);
            ViewerGeometry g = eyes[eye];
            paint.setColor(Color.WHITE);
            if (bitmap != null) {
                if (viewerProfile.radial == 0) canvas.drawBitmap(bitmap, null, videoRects[eye], paint);
                else canvas.drawBitmapMesh(bitmap, ViewerGeometry.COLS, ViewerGeometry.ROWS,
                        meshes[eye], 0, null, 0, paint);
            }
            if (!hasVideo() || (viewerProfile.grid && space == null && !sheetMode)) drawGrid(canvas, g);
            if (hasVideo() && (scene != null || result != null || sheet != null)) {
                if (viewerProfile.radial == 0) canvas.clipRect(videoRects[eye]);
                else canvas.clipPath(videoBounds[eye]);
            }
            if (hasVideo() && sheet != null) drawSheet(canvas, g, sheet);
            if (hasVideo() && scene != null) {
                if (space != null) drawFloor(canvas, g, eye);
                drawScene(canvas, g, eye);
            }
            if (result != null && hasVideo()) {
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
            if (space != null && hasVideo()) drawSolidCube(canvas, g, eye);
            canvas.restoreToCount(save);
        }
        paint.setColor(Color.DKGRAY); paint.setStrokeWidth(1);
        canvas.drawLine(meshWidth / 2f, 0, meshWidth / 2f, meshHeight, paint);
    }

    private void drawScene(Canvas canvas, ViewerGeometry g, int eye) {
        target(canvas, g, PinchScene.BUTTON_X, PinchScene.BUTTON_Y, PinchScene.BUTTON_W,
                PinchScene.BUTTON_H, Color.rgb(28, 73, 110));
        paint.setColor(Color.WHITE);
        paint.setTextSize(g.imageHeight * .043f);
        paint.setTextAlign(Paint.Align.CENTER);
        canvas.drawText("Щипок " + scene.presses, g.x(PinchScene.BUTTON_X, PinchScene.BUTTON_Y),
                g.y(PinchScene.BUTTON_X, PinchScene.BUTTON_Y) - (paint.ascent()+paint.descent())/2, paint);
        paint.setTextAlign(Paint.Align.LEFT);
        if (space != null) return;
        int color = scene.owner >= 0 ? Color.YELLOW
                : ((scene.presses & 1) == 0 ? Color.rgb(63, 198, 155) : Color.rgb(220, 122, 74));
        if (cube == null) {
            target(canvas, g, scene.blockX, scene.blockY, PinchScene.BLOCK_RADIUS, PinchScene.BLOCK_RADIUS, color);
            return;
        }
        cube.project(scene.blockX, scene.blockY, g.imageWidth / g.imageHeight, eye);
        paint.setStrokeWidth(3 * getResources().getDisplayMetrics().density);
        for (int[] edge : StereoCube.EDGES) {
            int a = edge[0], b = edge[1];
            paint.setColor(color);
            paint.setAlpha(a >= 4 && b >= 4 ? 150 : 255);
            curvedLine(canvas, g, cube.u[a], cube.v[a], cube.u[b], cube.v[b]);
        }
        paint.setColor(Color.WHITE);
        canvas.drawCircle(g.x(scene.blockX, scene.blockY), g.y(scene.blockX, scene.blockY),
                3 * getResources().getDisplayMetrics().density, paint);
    }

    private void drawSheet(Canvas canvas, ViewerGeometry g, SheetDetector.Quad q) {
        float density = getResources().getDisplayMetrics().density;
        for (int i = 0; i <= 4; i++) {
            float t = i / 4f;
            boolean edge = i == 0 || i == 4;
            paint.setColor(edge ? Color.rgb(0, 159, 102) : Color.argb(175, 0, 76, 115));
            paint.setStrokeWidth(density * (edge ? 2 : 1));
            curvedLine(canvas, g, q.x(t,0), q.y(t,0), q.x(t,1), q.y(t,1));
            curvedLine(canvas, g, q.x(0,t), q.y(0,t), q.x(1,t), q.y(1,t));
        }
        float x = q.x(.5f,.5f), y = q.y(.5f,.5f);
        paint.setColor(Color.rgb(245, 92, 30));
        canvas.drawCircle(g.x(x,y), g.y(x,y), 4*density, paint);
    }

    private void drawFloor(Canvas canvas, ViewerGeometry g, int eye) {
        space.project(g.imageWidth / g.imageHeight, eye, cube.turns);
        float near = .71f, far = 1.55f;
        paint.setStrokeWidth(getResources().getDisplayMetrics().density);
        paint.setColor(Color.argb(120, 209, 238, 251));
        for (int i = -4; i <= 4; i++) {
            float x = i * .10f;
            curvedLine(canvas, g, CubeSpace.screenX(x, near, eye), space.floorV(near),
                    CubeSpace.screenX(x, far, eye), space.floorV(far));
        }
        for (int i = 0; i <= 7; i++) {
            float z = near + i * .12f, y = space.floorV(z);
            curvedLine(canvas, g, CubeSpace.screenX(-.4f, z, eye), y, CubeSpace.screenX(.4f, z, eye), y);
        }
        float cx = space.centreX(eye), cy = space.floorV(space.z);
        float radius = space.halfSize() / space.z * 1.28f;
        float height = Math.max(0, space.restY(space.z) - space.y);
        float rx = radius * (1 + height * .35f), ry = rx * .30f * g.imageWidth / g.imageHeight;
        shadow.set(g.x(cx-rx,cy), g.y(cx,cy-ry), g.x(cx+rx,cy), g.y(cx,cy+ry));
        paint.setColor(Color.argb((int) (145 / (1 + 4 * height)), 6, 15, 24));
        canvas.drawOval(shadow, paint);
    }

    private void drawSolidCube(Canvas canvas, ViewerGeometry g, int eye) {
        int base = scene.owner >= 0 ? Color.rgb(246, 173, 47)
                : ((scene.presses & 1) == 0 ? Color.rgb(38, 193, 169) : Color.rgb(224, 107, 67));
        for (int i = 0; i < CubeSpace.FACES.length; i++) {
            int[] face = CubeSpace.FACES[i];
            if (!space.visible(face)) continue;
            targetPath.rewind();
            int first = face[0];
            targetPath.moveTo(g.x(space.u[first], space.v[first]), g.y(space.u[first], space.v[first]));
            for (int k = 0; k < 4; k++) {
                int a = face[k], b = face[(k + 1) % 4];
                int steps = viewerProfile.radial == 0 ? 1 : 8;
                for (int step = 1; step <= steps; step++) {
                    float t = (float) step / steps;
                    float u = space.u[a] + (space.u[b] - space.u[a]) * t;
                    float v = space.v[a] + (space.v[b] - space.v[a]) * t;
                    targetPath.lineTo(g.x(u,v), g.y(u,v));
                }
            }
            targetPath.close();
            float light = FACE_LIGHT[i];
            paint.setColor(Color.rgb(Math.min(255, Math.round(Color.red(base) * light)),
                    Math.min(255, Math.round(Color.green(base) * light)),
                    Math.min(255, Math.round(Color.blue(base) * light))));
            if (scene.owner < 0 && (touch[0].face == i || touch[1].face == i))
                paint.setColor(Color.rgb(147, 226, 255));
            canvas.drawPath(targetPath, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(getResources().getDisplayMetrics().density);
            paint.setColor(Color.rgb(28, 54, 65));
            if (scene.owner < 0 && (touch[0].face == i || touch[1].face == i))
                paint.setColor(Color.rgb(147, 226, 255));
            canvas.drawPath(targetPath, paint);
            paint.setStyle(Paint.Style.FILL);
        }
        float cx = space.centreX(eye);
        paint.setColor(Color.WHITE);
        canvas.drawCircle(g.x(cx, space.y), g.y(cx, space.y), 3 * getResources().getDisplayMetrics().density, paint);
    }

    private void target(Canvas canvas, ViewerGeometry g, float cx, float cy, float rx, float ry, int color) {
        paint.setColor(color);
        if (viewerProfile.radial == 0) {
            canvas.drawRect(g.x(cx-rx, cy-ry), g.y(cx-rx, cy-ry),
                    g.x(cx+rx, cy+ry), g.y(cx+rx, cy+ry), paint);
            return;
        }
        targetPath.rewind();
        // Sample each edge through the same lens mapping used by the video and the fingertips.
        for (int edge = 0; edge < 4; edge++) {
            for (int i = 0; i < 8; i++) {
                float t = i / 4f - 1f;
                float u = cx + rx * (edge == 0 ? t : edge == 1 ? 1f : edge == 2 ? -t : -1f);
                float v = cy + ry * (edge == 0 ? -1f : edge == 1 ? t : edge == 2 ? 1f : -t);
                if (edge == 0 && i == 0) targetPath.moveTo(g.x(u,v), g.y(u,v));
                else targetPath.lineTo(g.x(u,v), g.y(u,v));
            }
        }
        targetPath.close();
        canvas.drawPath(targetPath, paint);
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
        if (viewerProfile.radial == 0) {
            canvas.drawLine(x, y, g.x(u1, v1), g.y(u1, v1), paint);
            return;
        }
        for (int n = 1; n <= 16; n++) {
            float t = n / 16f, u = u0 + (u1 - u0) * t, v = v0 + (v1 - v0) * t;
            float nx = g.x(u, v), ny = g.y(u, v);
            canvas.drawLine(x, y, nx, ny, paint); x = nx; y = ny;
        }
    }
}
