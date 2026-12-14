package dev.phonexr.lab;

/** Fixed on/off/on schedule relative to the first ready Preview texture. */
public final class RenderDiagnostic {
    public static final long PHASE_NS = 30_000_000_000L;
    public static final long TOTAL_NS = 3 * PHASE_NS;
    private RenderDiagnostic() { }

    public static int phase(long elapsedNs) {
        if (elapsedNs < 0) return -1;
        return (int) Math.min(3, elapsedNs / PHASE_NS);
    }
    public static String name(int phase) {
        switch (phase) {
            case 0: return "video_before";
            case 1: return "video_paused";
            case 2: return "video_after";
            case 3: return "complete";
            default: return "waiting";
        }
    }
    public static boolean draws(int phase) { return phase == 0 || phase == 2; }

    /** Exclude crossing windows, initial warmup and the first 2 s after each switch. */
    public static int stablePhase(long startNs, long endNs) {
        int p = phase(startNs);
        if (p < 0 || p > 2 || endNs <= startNs || phase(endNs) != p) return -1;
        long settle = p == 0 ? 10_000_000_000L : 2_000_000_000L;
        return startNs >= p * PHASE_NS + settle ? p : -1;
    }
}
