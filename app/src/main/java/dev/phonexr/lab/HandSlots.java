package dev.phonexr.lab;

/** Keep gesture state attached to a nearby palm when the model flips its side label. */
final class HandSlots {
    private final float[] x = new float[2], y = new float[2];
    private final long[] last = new long[2];

    private double distance(int slot, float px, float py, long now) {
        if (last[slot] == 0 || now <= last[slot] || now - last[slot] > 150_000_000L)
            return Double.POSITIVE_INFINITY;
        return Math.hypot(px - x[slot], py - y[slot]);
    }

    int first(int suggested, float px, float py, float secondX, float secondY, long now) {
        double left = Math.min(.12, distance(0, px, py, now));
        double right = Math.min(.12, distance(1, px, py, now));
        if (Float.isFinite(secondX) && Float.isFinite(secondY)) {
            // Compare both assignments before updating either hand's history.
            left += Math.min(.12, distance(1, secondX, secondY, now));
            right += Math.min(.12, distance(0, secondX, secondY, now));
        }
        if (Math.abs(left - right) > .025) return left < right ? 0 : 1;
        return suggested;
    }

    void remember(int slot, float px, float py, long now) {
        x[slot] = px;
        y[slot] = py;
        last[slot] = now;
    }

    void forget(int slot) { last[slot] = 0; }
}
