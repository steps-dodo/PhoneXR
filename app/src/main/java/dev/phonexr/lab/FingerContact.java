package dev.phonexr.lab;

/** Two fresh samples confirm an overlap. Sliding across an edge is one contact. */
final class FingerContact {
    int face = -1;
    int count;
    private long previousNs;

    void clear() {
        face = -1;
        previousNs = 0;
    }

    void update(int hit, long capturedNs) {
        if (hit < 0) { clear(); return; }
        if (capturedNs <= previousNs) return;
        if (previousNs == 0 || capturedNs - previousNs > 125_000_000L) {
            face = -1;
        } else {
            if (face < 0) count++;
            face = hit;
        }
        previousNs = capturedNs;
    }
}
