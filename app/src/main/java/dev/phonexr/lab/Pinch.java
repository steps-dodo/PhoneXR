package dev.phonexr.lab;

/** Distance ratios use the same upright image as the displayed hand. */
public final class Pinch {
    private boolean active;
    private long uncertainSinceNs = -1;

    public boolean update(double ratio) {
        return update(ratio, Double.NaN);
    }

    public boolean update(double ratio, double worldRatio) {
        return update(ratio, Double.NaN, worldRatio, 0);
    }

    static double palmRatio(double gap, double width, double length) {
        double scale = Math.max(width, 0.75 * length);
        return scale >= 1 ? gap / scale : Double.NaN;
    }

    public boolean update(double image, double palm, double world, long capturedNs) {
        boolean hasImage = valid(image), hasPalm = valid(palm), hasWorld = valid(world);
        boolean closed;
        if (active) {
            closed = (hasImage && image <= 0.45)
                    || (hasWorld && hasImage && image <= 0.75 && world <= 0.35)
                    || (hasWorld && hasPalm && palm <= 0.38 && world <= 0.65);
        } else {
            closed = (hasImage && image < 0.30)
                    || (hasWorld && hasImage && image < 0.60 && world < 0.20)
                    || (hasWorld && hasPalm && palm < 0.25 && world < 0.45);
        }
        // A marginal observation in a rotating hand can interrupt a drag for one result.
        // A clearly open hand, missing input, or explicit reset releases immediately.
        if (active && !closed && hasPalm && hasWorld && palm < 0.55 && world < 0.80 && capturedNs > 0) {
            if (uncertainSinceNs < 0) uncertainSinceNs = capturedNs;
            if (capturedNs - uncertainSinceNs < 65_000_000L) return true;
        }
        uncertainSinceNs = -1;
        active = closed;
        return active;
    }

    private static boolean valid(double value) { return Double.isFinite(value) && value >= 0; }

    public void reset() { active = false; uncertainSinceNs = -1; }
}
