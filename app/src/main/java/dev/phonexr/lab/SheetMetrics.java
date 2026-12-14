package dev.phonexr.lab;

import java.util.Arrays;
import org.json.JSONObject;
import org.json.JSONException;

/** Per-session counters. One snapshot per journal window, no images or poses saved. */
final class SheetMetrics {
    private static final class Series {
        private final long[] values = new long[128];
        private int n;
        private long last;
        void sample(long ns) {
            if (ns >= 0 && n < values.length) values[n++] = ns;
        }
        void tick(long ns) {
            if (last != 0 && ns > last) sample(ns - last);
            last = ns;
        }
        JSONObject take() throws JSONException {
            JSONObject data = new JSONObject().put("n", n);
            if (n > 0) {
                Arrays.sort(values,0,n);
                data.put("p50_ms", values[(n-1)/2]/1e6)
                        .put("p95_ms", values[(95*n-1)/100]/1e6)
                        .put("max_ms", values[n-1]/1e6);
            }
            n=0;
            return data;
        }
    }

    private final String strategy;
    private final Series input = new Series(), results = new Series(), video = new Series();
    private final Series frameAge = new Series(), overlayAge = new Series(), updateGap = new Series();
    private final Series cost = new Series(), lostTime = new Series();
    private int frames, visible, matched, dropped, followed, recovered, successes, attempts, searches, hits;
    private long lossSince, workNs;
    private boolean wasVisible;

    SheetMetrics(String strategy) { this.strategy=strategy; }

    synchronized void camera(long capturedNs) { input.tick(capturedNs); }
    synchronized void hands(long readyNs) { results.tick(readyNs); }

    synchronized void processed(long capturedNs, long ns, boolean valid, boolean searched,
                                boolean found, boolean tracked, boolean relocked) {
        attempts++;
        if (valid) successes++;
        if (searched) searches++;
        if (found) hits++;
        if (tracked) followed++;
        if (relocked) recovered++;
        cost.sample(ns);
        workNs+=ns;
        updateGap.tick(capturedNs);
    }

    synchronized void drawn(long frameNs, long sheetNs, boolean present, long nowNs) {
        frames++;
        video.tick(nowNs);
        frameAge.sample(nowNs-frameNs);
        if (present) {
            visible++;
            if (frameNs==sheetNs) matched++;
            overlayAge.sample(nowNs-sheetNs);
            if (lossSince!=0) { lostTime.sample(nowNs-lossSince); lossSince=0; }
        } else if (wasVisible) {
            dropped++;
            lossSince=nowNs;
        }
        wasVisible=present;
    }

    synchronized void appendTo(JSONObject row) throws JSONException {
        JSONObject data = new JSONObject().put("strategy",strategy)
                .put("frames",frames).put("visible_frames",visible).put("matched_frames",matched)
                .put("visible_to_hidden",dropped).put("hidden_duration",lostTime.take())
                .put("full_searches",searches).put("full_hits",hits)
                .put("tracked",followed).put("recovered",recovered)
                .put("input_gap",input.take()).put("hands_ready_gap",results.take())
                .put("video_draw_gap",video.take()).put("update_gap",updateGap.take())
                .put("frame_age_at_draw",frameAge.take()).put("sheet_age_at_draw",overlayAge.take())
                .put("work",cost.take());
        row.put("sheet_attempts",attempts).put("sheet_candidates",successes)
                .put("sheet_mean_ms",attempts==0 ? JSONObject.NULL : workNs/(1e6*attempts))
                .put("sheet_perf",data);
        frames=visible=matched=dropped=followed=recovered=successes=attempts=searches=hits=0;
        workNs=0;
    }
}
