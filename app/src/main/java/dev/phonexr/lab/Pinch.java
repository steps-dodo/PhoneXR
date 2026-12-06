package dev.phonexr.lab;

/** Dimensionless thumb/index distance divided by palm width. Hysteresis reduces chatter. */
public final class Pinch {
    private boolean active;
    public boolean update(double ratio) {
        if (!Double.isFinite(ratio) || ratio < 0) { active = false; return false; }
        if (ratio < 0.30) active = true;
        else if (ratio > 0.45) active = false;
        return active;
    }
    public void reset() { active = false; }
}
