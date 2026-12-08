package dev.phonexr.lab;

import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.CaptureResult;
import android.hardware.camera2.TotalCaptureResult;
import android.os.SystemClock;
import android.util.Range;
import org.json.JSONObject;

/** Latest camera result, not a result matched to an inference frame. No camera state is modified. */
public final class CameraTelemetry extends CameraCaptureSession.CaptureCallback {
    private static final class Sample {
        final TotalCaptureResult result;
        final long receivedNs = SystemClock.elapsedRealtimeNanos();
        Sample(TotalCaptureResult result) { this.result = result; }
    }
    private volatile Sample latest;

    @Override public void onCaptureCompleted(CameraCaptureSession session, CaptureRequest request,
                                              TotalCaptureResult result) {
        latest = new Sample(result);
    }

    public JSONObject snapshot() throws Exception {
        Sample sample = latest;
        JSONObject out = new JSONObject().put("available", sample != null)
                .put("scope", "latest_capture_result_not_matched_to_tracking_frame");
        if (sample == null) return out;
        TotalCaptureResult r = sample.result;
        out.put("callback_age_ms", (SystemClock.elapsedRealtimeNanos() - sample.receivedNs) / 1e6);
        out.put("sensor_timestamp_ns", nullable(r.get(CaptureResult.SENSOR_TIMESTAMP)));
        out.put("exposure_ns", nullable(r.get(CaptureResult.SENSOR_EXPOSURE_TIME)));
        out.put("frame_duration_ns", nullable(r.get(CaptureResult.SENSOR_FRAME_DURATION)));
        out.put("sensitivity_iso", nullable(r.get(CaptureResult.SENSOR_SENSITIVITY)));
        out.put("af_mode", nullable(r.get(CaptureResult.CONTROL_AF_MODE)));
        out.put("af_state", nullable(r.get(CaptureResult.CONTROL_AF_STATE)));
        out.put("ae_state", nullable(r.get(CaptureResult.CONTROL_AE_STATE)));
        out.put("focus_distance_diopters", nullable(r.get(CaptureResult.LENS_FOCUS_DISTANCE)));
        out.put("focal_length_mm", nullable(r.get(CaptureResult.LENS_FOCAL_LENGTH)));
        Range<Integer> range = r.get(CaptureResult.CONTROL_AE_TARGET_FPS_RANGE);
        out.put("ae_fps_min", range == null ? JSONObject.NULL : range.getLower());
        out.put("ae_fps_max", range == null ? JSONObject.NULL : range.getUpper());
        return out;
    }

    private static Object nullable(Object value) { return value == null ? JSONObject.NULL : value; }
}
