package dev.phonexr.lab;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark;
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult;
import java.util.List;

/** Displays the exact analyzed image, avoiding preview/analysis crop and timing mismatch. */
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

    public HandView(Context context) { super(context); setBackgroundColor(Color.BLACK); }

    public void show(Bitmap next, HandLandmarkerResult nextResult) {
        Bitmap previous = bitmap;
        bitmap = next;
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
            double width = distance(points.get(5), points.get(17));
            double ratio = width < 1 ? Double.NaN : distance(points.get(4), points.get(8)) / width;
            // Ambiguous duplicate handedness cannot share a stateful gesture.
            active[i] = !seen[slot] && pinch[slot].update(ratio);
            labels[i] = side + (active[i] ? " : PINCH" : "");
            seen[slot] = true;
            lastSeen[slot] = now;
        }
        for (int i = 0; i < 2; i++) if (!seen[i]) pinch[i].reset();
        if (previous != null && previous != next) previous.recycle();
        invalidate();
    }

    private double distance(NormalizedLandmark a, NormalizedLandmark b) {
        return Math.hypot((a.x() - b.x()) * bitmap.getWidth(), (a.y() - b.y()) * bitmap.getHeight());
    }

    public void clear() {
        if (bitmap != null) bitmap.recycle();
        bitmap = null;
        result = null;
        for (Pinch p : pinch) p.reset();
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (bitmap == null) return;
        float scale = Math.min((float)getWidth() / bitmap.getWidth(), (float)getHeight() / bitmap.getHeight());
        float w = bitmap.getWidth() * scale, h = bitmap.getHeight() * scale;
        float left = (getWidth() - w) / 2, top = (getHeight() - h) / 2;
        paint.setColor(Color.WHITE);
        canvas.drawBitmap(bitmap, null, new RectF(left, top, left + w, top + h), paint);
        if (result == null) return;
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
}
