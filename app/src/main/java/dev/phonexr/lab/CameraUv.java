package dev.phonexr.lab;

/** CameraX crop in raw buffer coordinates -> upright UV -> SurfaceTexture input coordinates.
 * The shader subsequently applies the actual SurfaceTexture matrix (including device crop/insets).
 * Back camera only. Cancel its predicted natural-orientation transform, then apply our target rotation.
 */
public final class CameraUv {
    private CameraUv() { }

    public static float[] texturePoint(float u, float v, int width, int height,
                                      int left, int top, int right, int bottom,
                                      int rotation, int sensorOrientation, boolean cameraTransform) {
        if (width <= 0 || height <= 0 || left < 0 || top < 0 || right > width || bottom > height
                || right <= left || bottom <= top) throw new IllegalArgumentException("Invalid crop");
        float x, y;
        switch (rotation) {
            case 0: x = u; y = v; break;
            case 90: x = v; y = 1-u; break;
            case 180: x = 1-u; y = 1-v; break;
            case 270: x = 1-v; y = u; break;
            default: throw new IllegalArgumentException("Rotation must be a quarter turn");
        }
        x = (left + x * (right-left)) / width;
        y = (top + y * (bottom-top)) / height;
        // Inverse of predicted SurfaceTexture transform: vertical flip, then inverse sensor rotation.
        y = 1-y;
        if (cameraTransform) {
            float oldX = x;
            switch (sensorOrientation) {
                case 0: break;
                case 90: x = y; y = 1-oldX; break;
                case 180: x = 1-x; y = 1-y; break;
                case 270: x = 1-y; y = oldX; break;
                default: throw new IllegalArgumentException("Invalid sensor orientation");
            }
        }
        return new float[]{x,y};
    }

    public static boolean sameAspect(int width, int height, int otherWidth, int otherHeight) {
        if (width < 1 || height < 1 || otherWidth < 1 || otherHeight < 1) return false;
        // ViewPort may round crop boundaries by a pixel between differently sized streams.
        return Math.abs((double) width / height - (double) otherWidth / otherHeight)
                <= 2.0 / Math.min(height, otherHeight);
    }
}
