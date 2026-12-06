package dev.phonexr.lab;

import android.view.Choreographer;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Collections;

/** UI callback scheduling only; not a measurement of physical screen presentation. */
public final class FrameMonitor implements Choreographer.FrameCallback {
    private final ArrayList<Double> intervals = new ArrayList<>();
    private boolean running;
    private long previous;
    public void start() { running = true; previous = 0; Choreographer.getInstance().postFrameCallback(this); }
    public void stop() { running = false; Choreographer.getInstance().removeFrameCallback(this); }
    @Override public void doFrame(long time) {
        if (!running) return;
        if (previous != 0) synchronized (intervals) {
            if (intervals.size() < 2000) intervals.add((time - previous) / 1e6);
        }
        previous = time;
        Choreographer.getInstance().postFrameCallback(this);
    }
    public JSONObject snapshot() throws Exception {
        ArrayList<Double> values;
        synchronized (intervals) { values = new ArrayList<>(intervals); intervals.clear(); }
        Collections.sort(values);
        int slow = 0;
        for (double value : values) if (value > 33.4) slow++;
        return new JSONObject().put("ui_callback_intervals", values.size()).put("ui_intervals_over_33_4ms", slow)
                .put("ui_interval_p95_ms", values.isEmpty() ? JSONObject.NULL : values.get((int)Math.ceil(values.size() * .95)-1))
                .put("ui_interval_max_ms", values.isEmpty() ? JSONObject.NULL : values.get(values.size()-1));
    }
}
