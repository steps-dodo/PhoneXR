package dev.phonexr.lab;

import android.graphics.Bitmap;
import android.os.SystemClock;

/** A is the original hand-worker path. B and C run before the input changes owners. */
final class SheetPipeline {
    static final int BASELINE=10, EVERY_FRAME=11, TRACK=12;
    final int mode;
    final SheetMetrics metrics;
    private final SheetDetector detector = new SheetDetector();
    private final SheetTracker tracker = new SheetTracker();
    private int[] pixels;
    private long lastCheck;

    SheetPipeline(int mode) {
        this.mode=mode;
        metrics=new SheetMetrics(mode==BASELINE ? "A_90ms" : mode==EVERY_FRAME ? "B_full" : "C_edges");
    }

    boolean baselineDue(long ns) {
        return mode==BASELINE && ns-lastCheck>=90_000_000L;
    }

    SheetDetector.Quad process(Bitmap input, long capturedNs) {
        long start=SystemClock.elapsedRealtimeNanos();
        lastCheck=capturedNs;
        int w=input.getWidth(), h=input.getHeight();
        if (pixels==null || pixels.length<w*h) pixels=new int[w*h];
        input.getPixels(pixels,0,w,0,0,w,h);
        boolean follow=mode==TRACK;
        SheetDetector.Quad q=follow ? tracker.update(pixels,w,h,capturedNs) : detector.detect(pixels,w,h);
        metrics.processed(capturedNs,SystemClock.elapsedRealtimeNanos()-start, q!=null,
                !follow || tracker.searched, follow ? tracker.found : q!=null,
                follow && tracker.followed,follow && tracker.recovered);
        return q;
    }
}
