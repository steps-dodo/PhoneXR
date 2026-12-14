package dev.phonexr.lab;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.ImageFormat;
import android.hardware.Sensor;
import android.hardware.SensorManager;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.os.BatteryManager;
import android.os.Build;
import android.os.PowerManager;
import android.util.Size;
import android.view.Display;
import org.json.JSONArray;
import org.json.JSONObject;

public final class DeviceReport {
    private DeviceReport() {}
    public static JSONObject runtime(Context context) {
        JSONObject out = new JSONObject();
        try {
            Intent battery = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (battery != null) {
                out.put("battery_temperature_c", battery.hasExtra(BatteryManager.EXTRA_TEMPERATURE)
                        ? battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10.0 : JSONObject.NULL);
                int level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
                out.put("battery_percent", level >= 0 && scale > 0 ? 100.0 * level / scale : JSONObject.NULL);
                out.put("plugged", battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0));
            }
            PowerManager power = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            out.put("thermal_status", Build.VERSION.SDK_INT >= 29 ? power.getCurrentThermalStatus() : JSONObject.NULL);
            out.put("java_heap_used_bytes", Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory());
        } catch (Exception e) { try { out.put("error", e.toString()); } catch (Exception ignored) {} }
        return out;
    }

    public static JSONObject collect(Activity activity) throws Exception {
        JSONObject out = new JSONObject();
        out.put("manufacturer", Build.MANUFACTURER);
        out.put("model", Build.MODEL);
        out.put("device", Build.DEVICE);
        out.put("android_release", Build.VERSION.RELEASE);
        out.put("sdk", Build.VERSION.SDK_INT);
        out.put("supported_abis", new JSONArray(Build.SUPPORTED_ABIS));
        if (Build.VERSION.SDK_INT >= 31) {
            out.put("soc_manufacturer", Build.SOC_MANUFACTURER);
            out.put("soc_model", Build.SOC_MODEL);
        }
        ActivityManager manager = (ActivityManager) activity.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
        manager.getMemoryInfo(memory);
        out.put("ram_total_bytes", memory.totalMem);
        out.put("ram_available_bytes", memory.availMem);
        out.put("advertised_gl_es_version", manager.getDeviceConfigurationInfo().getGlEsVersion());
        JSONArray modes = new JSONArray();
        Display display = activity.getWindowManager().getDefaultDisplay();
        for (Display.Mode mode : display.getSupportedModes()) {
            modes.put(new JSONObject().put("width", mode.getPhysicalWidth()).put("height", mode.getPhysicalHeight())
                    .put("refresh_hz", mode.getRefreshRate()));
        }
        out.put("display_modes", modes);
        JSONArray sensors = new JSONArray();
        SensorManager sensorManager = (SensorManager) activity.getSystemService(Context.SENSOR_SERVICE);
        for (Sensor sensor : sensorManager.getSensorList(Sensor.TYPE_ALL)) {
            sensors.put(new JSONObject().put("name", sensor.getName()).put("type", sensor.getType())
                    .put("vendor", sensor.getVendor()).put("min_delay_us", sensor.getMinDelay()));
        }
        out.put("sensors", sensors);
        JSONArray cameras = new JSONArray();
        CameraManager cameraManager = (CameraManager) activity.getSystemService(Context.CAMERA_SERVICE);
        for (String id : cameraManager.getCameraIdList()) {
            JSONObject camera = new JSONObject().put("id", id);
            try {
                CameraCharacteristics c = cameraManager.getCameraCharacteristics(id);
                camera.put("facing", c.get(CameraCharacteristics.LENS_FACING));
                camera.put("hardware_level", c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL));
                camera.put("sensor_orientation", c.get(CameraCharacteristics.SENSOR_ORIENTATION));
                camera.put("timestamp_source", c.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE));
                camera.put("fps_ranges", String.valueOf(java.util.Arrays.toString(c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES))));
                camera.put("focal_lengths_mm", String.valueOf(java.util.Arrays.toString(c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS))));
                if (Build.VERSION.SDK_INT >= 28) camera.put("physical_ids", new JSONArray(c.getPhysicalCameraIds()));
                StreamConfigurationMap map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
                JSONArray sizes = new JSONArray();
                Size[] values = map == null ? null : map.getOutputSizes(ImageFormat.YUV_420_888);
                if (values != null) for (Size size : values) sizes.put(size.toString());
                camera.put("yuv_sizes", sizes);
                float[] intrinsics = c.get(CameraCharacteristics.LENS_INTRINSIC_CALIBRATION);
                android.util.SizeF sensor = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE);
                android.graphics.Rect active = c.get(CameraCharacteristics.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE);
                camera.put("intrinsics_pre_correction_px", intrinsics == null ? JSONObject.NULL : new JSONArray(intrinsics));
                if (sensor != null) camera.put("sensor_size_mm", new JSONArray().put(sensor.getWidth()).put(sensor.getHeight()));
                if (active != null) camera.put("pre_correction_array_px",
                        new JSONArray().put(active.left).put(active.top).put(active.right).put(active.bottom));
            } catch (Exception e) { camera.put("error", e.toString()); }
            cameras.put(camera);
        }
        out.put("cameras", cameras);
        // Installed services are a hint only. SDK availability and session creation
        // must still be checked before using ARCore or its optional Depth mode.
        try {
            android.content.pm.PackageInfo info = activity.getPackageManager().getPackageInfo("com.google.ar.core", 0);
            out.put("ar_services_version", info.versionName);
        } catch (android.content.pm.PackageManager.NameNotFoundException | SecurityException e) {
            out.put("ar_services_version", JSONObject.NULL);
        }
        out.put("arcore_support", "NOT_CHECKED: requires an ARCore availability/session test; hardware specs are insufficient");
        out.put("runtime", runtime(activity));
        return out;
    }
}
