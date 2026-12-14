package dev.phonexr.lab;

/**
 * Camera-relative workspace. The image plane is at z=1. The floor normal and the
 * cube's vertical axis are both (0, .96, .28) in right/down/forward coordinates.
 */
final class CubeSpace {
    static final float NEAR = .80f, FAR = 1.35f;
    static final int[][] FACES = {
        {0, 2, 3, 1}, {4, 5, 7, 6}, {0, 4, 6, 2},
        {1, 3, 7, 5}, {0, 1, 5, 4}, {2, 6, 7, 3}
    };
    final float[] u = new float[8], v = new float[8];
    float x = .58f, y = .67f, z = 1f;
    private float fromX = x, fromY = y, fromZ = z;
    private float toX = x, toY = y, toZ = z;
    private float grabScale, grabZ, aspect = 4f/3;
    private long startNs, durationNs, lastCaptureNs;
    private boolean dropping;

    float halfSize() { return .055f * Math.min(1, 1.33f / aspect); }

    // The projected resting centre is at 67% of frame height at the screen plane.
    private float floorOffset() { return .28f + .96f * .17f / aspect + halfSize(); }

    float floorV(float depth) {
        return .5f + aspect * (floorOffset() / depth - .28f) / .96f;
    }

    float restY(float depth) {
        return floorV(depth) - aspect * halfSize() / (.96f * depth);
    }

    float radiusX() { return 1.35f * halfSize() / z; }
    float radiusY() { return radiusX() * aspect; }

    void begin(float palmScale, long capturedNs, long nowNs) {
        advance(nowNs);
        grabScale = usable(palmScale) ? palmScale : 0;
        grabZ = z;
        lastCaptureNs = capturedNs;
        durationNs = 0;
        dropping = false;
        toZ = z;
    }

    private static boolean usable(float scale) {
        return Float.isFinite(scale) && scale > .015f;
    }

    void drag(float targetX, float targetY, float palmScale, long capturedNs, long nowNs) {
        if (capturedNs <= lastCaptureNs) return;
        advance(nowNs);
        long elapsed = capturedNs - lastCaptureNs;
        lastCaptureNs = capturedNs;
        if (usable(palmScale)) {
            if (grabScale == 0) grabScale = palmScale;
            float targetZ = Math.max(NEAR, Math.min(FAR, grabZ * grabScale / palmScale));
            // Reject small scale fluctuations and limit abrupt changes on occlusion.
            float delta = targetZ - toZ;
            if (Math.abs(delta) > .018f) {
                float step = Math.min(.09f, elapsed / 550_000_000f);
                toZ += Math.max(-step, Math.min(step, .4f * delta));
            }
        }
        float margin = 1.65f * halfSize() / toZ;
        margin = Math.max(margin, .5f - (.4f - 1.45f * halfSize()) / toZ);
        toX = Math.max(margin, Math.min(1 - margin, targetX));
        toY = Math.max(margin * aspect, Math.min(restY(toZ), targetY));
        // The latest measurement is reached within one video period, with no queue.
        animate(nowNs, Math.min(33_000_000L, elapsed));
    }

    void release(long nowNs) {
        advance(nowNs);
        toX = x;
        toZ = z;
        toY = restY(z);
        dropping = true;
        animate(nowNs, 220_000_000L);
    }

    private void animate(long nowNs, long interval) {
        fromX = x;
        fromY = y;
        fromZ = z;
        startNs = nowNs;
        durationNs = interval;
    }

    boolean advance(long nowNs) {
        if (durationNs == 0) return false;
        float t = Math.max(0, Math.min(1, (nowNs - startNs) / (float) durationNs));
        if (dropping) t *= t;
        x = fromX + t * (toX - fromX);
        z = fromZ + t * (toZ - fromZ);
        y = Math.min(restY(z), fromY + t * (toY - fromY));
        if (t >= 1) durationNs = 0;
        return durationNs > 0;
    }

    static float screenX(float worldX, float depth, int eye) {
        float eyeX = eye < 0 ? 0 : (eye == 0 ? -.035f : .035f);
        return .5f + eyeX + (worldX - eyeX) / depth;
    }

    float centreX(int eye) { return screenX((x - .5f) * z, z, eye); }

    void project(float imageAspect, int eye, int turns) {
        aspect = imageAspect;
        double angle = Math.toRadians(25 + (turns % 12) * 30);
        float cos = (float) Math.cos(angle), sin = (float) Math.sin(angle);
        float size = halfSize();
        for (int i = 0; i < 8; i++) {
            float dx = (i & 1) == 0 ? -size : size;
            float dy = (i & 2) == 0 ? -size : size;
            float dz = (i & 4) == 0 ? -size : size;
            float forward = dz * cos - dx * sin;
            float depth = z + .28f * dy + .96f * forward;
            u[i] = screenX((x - .5f) * z + dx * cos + dz * sin, depth, eye);
            v[i] = .5f + ((y - .5f) * z + aspect * (.96f * dy - .28f * forward)) / depth;
        }
    }

    // Centre camera, independent of the last eye drawn. This tests the image
    // silhouette only. It does not imply a measured fingertip distance.
    int faceAt(float px, float py, float imageAspect, int turns) {
        if (!Float.isFinite(px) || !Float.isFinite(py)) return -1;
        project(imageAspect, -1, turns);
        for (int i = 0; i < FACES.length; i++) {
            int[] face = FACES[i];
            if (!visible(face)) continue;
            boolean inside = true;
            for (int j = 0; j < 4; j++) {
                int a = face[j], b = face[(j+1)%4];
                if ((u[b]-u[a])*(py-v[a]) - (v[b]-v[a])*(px-u[a]) > 1e-7f) {
                    inside = false;
                    break;
                }
            }
            if (inside) return i;
        }
        return -1;
    }

    boolean visible(int[] face) {
        int a = face[0], b = face[1], c = face[2];
        return (u[b] - u[a]) * (v[c] - v[a]) - (v[b] - v[a]) * (u[c] - u[a]) < 0;
    }
}
