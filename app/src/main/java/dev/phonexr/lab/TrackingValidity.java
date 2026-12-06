package dev.phonexr.lab;

/** Time is measured from camera callback entry, not from inference completion. */
public final class TrackingValidity {
    public static final long MAX_AGE_NS = 250_000_000L;
    private TrackingValidity() {}
    public static boolean usable(long capturedNs, long nowNs, int resultWidth, int resultHeight,
                                 int frameWidth, int frameHeight) {
        return capturedNs > 0 && nowNs >= capturedNs && nowNs - capturedNs <= MAX_AGE_NS
                && resultWidth > 0 && resultHeight > 0
                && resultWidth == frameWidth && resultHeight == frameHeight;
    }
}
