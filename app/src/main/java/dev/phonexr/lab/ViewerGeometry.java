package dev.phonexr.lab;

/** Experimental symmetric screen-space calibration, NOT a physical Cardboard viewer profile.
 * One normalized source image is mapped to each eye. Positive radial expands the edges.
 */
public final class ViewerGeometry {
    public static final int COLS = 32, ROWS = 24;
    public final float centerX, centerY, imageWidth, imageHeight;
    private final float radial;

    public static final class Profile {
        public final float zoom, separation, vertical, radial;
        public final boolean grid;
        public Profile(float zoom, float separation, float vertical, float radial, boolean grid) {
            this.zoom = clamp(zoom, .5f, 1.5f, 1f);
            this.separation = clamp(separation, .32f, .68f, .5f);
            this.vertical = clamp(vertical, -.15f, .15f, 0f);
            this.radial = clamp(radial, -.10f, .35f, 0f);
            this.grid = grid;
        }
        public static Profile defaults() { return new Profile(1, .5f, 0, 0, false); }
        private static float clamp(float x, float min, float max, float fallback) {
            return Float.isFinite(x) ? Math.max(min, Math.min(max, x)) : fallback;
        }
    }

    public ViewerGeometry(int width, int height, int sourceWidth, int sourceHeight, int eye, Profile p) {
        if (width < 2 || height < 1 || sourceWidth < 1 || sourceHeight < 1 || eye < 0 || eye > 1)
            throw new IllegalArgumentException("Invalid viewport or source");
        centerX = width * (.5f + (eye == 0 ? -.5f : .5f) * p.separation);
        centerY = height * (.5f + p.vertical);
        float scale = Math.min(width * .5f / sourceWidth, (float) height / sourceHeight) * p.zoom;
        imageWidth = sourceWidth * scale;
        imageHeight = sourceHeight * scale;
        radial = p.radial;
    }

    public float x(float u, float v) { return centerX + (u - .5f) * imageWidth * factor(u, v); }
    public float y(float u, float v) { return centerY + (v - .5f) * imageHeight * factor(u, v); }
    private float factor(float u, float v) {
        float r = Math.max(imageWidth, imageHeight) * .5f;
        float dx = (u - .5f) * imageWidth / r, dy = (v - .5f) * imageHeight / r;
        return 1 + radial * (dx * dx + dy * dy);
    }
    public float[] mesh() {
        float[] vertices = new float[(COLS + 1) * (ROWS + 1) * 2];
        int i = 0;
        for (int row = 0; row <= ROWS; row++) for (int col = 0; col <= COLS; col++) {
            float u = (float) col / COLS, v = (float) row / ROWS;
            vertices[i++] = x(u, v); vertices[i++] = y(u, v);
        }
        return vertices;
    }
}
