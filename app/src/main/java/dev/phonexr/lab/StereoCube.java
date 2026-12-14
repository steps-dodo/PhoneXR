package dev.phonexr.lab;

/** Unit-distance screen plane. Both eyes converge at the object's drag centre. */
final class StereoCube {
    static final int[][] EDGES = {
        {0,1},{1,3},{3,2},{2,0}, {4,5},{5,7},{7,6},{6,4}, {0,4},{1,5},{2,6},{3,7}
    };
    final float[] u = new float[8], v = new float[8];
    private final boolean[] ready = new boolean[2];
    private final long[] candidate = new long[2];
    int turns;

    void lost(int slot) {
        ready[slot] = false;
        candidate[slot] = 0;
    }

    // One discrete turn per thumb/middle pinch. A distinct open interval rearms it.
    void gesture(int slot, double middle, double index, boolean busy, long now) {
        if (busy || !Double.isFinite(middle) || !Double.isFinite(index)) {
            lost(slot);
            return;
        }
        if (middle > .48) ready[slot] = true;
        if (!ready[slot] || middle >= .24 || index <= .50) {
            candidate[slot] = 0;
            return;
        }
        if (candidate[slot] == 0) candidate[slot] = now;
        if (now - candidate[slot] >= 55_000_000L) {
            turns++;
            lost(slot);
        }
    }

    void project(float cx, float cy, float aspect, int eye) {
        double angle = Math.toRadians(25 + (turns % 12) * 30);
        double cos = Math.cos(angle), sin = Math.sin(angle);
        double size = .055 / Math.max(1f, aspect / 1.33f);
        double eyeX = eye == 0 ? -.035 : .035;
        for (int i = 0; i < 8; i++) {
            double x = (i & 1) == 0 ? -size : size;
            double y = (i & 2) == 0 ? -size : size;
            double z = (i & 4) == 0 ? -size : size;
            double horizontal = x * cos + z * sin;
            double depth = z * cos - x * sin;
            // Tilt the top toward the viewer by about 17 degrees.
            double vertical = .96 * y - .28 * depth;
            double distance = 1 + .28 * y + .96 * depth;
            u[i] = (float) (cx + eyeX + (horizontal - eyeX) / distance);
            v[i] = (float) (cy + aspect * vertical / distance);
        }
    }
}
