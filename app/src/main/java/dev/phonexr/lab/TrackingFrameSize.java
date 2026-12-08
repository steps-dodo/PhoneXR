package dev.phonexr.lab;

/** Downscale the complete upright source; never crop, upscale or change the landmark coordinate space. */
public final class TrackingFrameSize {
    public final int sourceWidth, sourceHeight, width, height;

    public TrackingFrameSize(int sourceWidth, int sourceHeight, int maxEdge) {
        if (sourceWidth < 1 || sourceHeight < 1 || maxEdge < 0)
            throw new IllegalArgumentException("Invalid tracking size");
        this.sourceWidth = sourceWidth;
        this.sourceHeight = sourceHeight;
        double scale = maxEdge == 0 ? 1 : Math.min(1, (double) maxEdge / Math.max(sourceWidth, sourceHeight));
        width = Math.max(1, (int) Math.round(sourceWidth * scale));
        height = Math.max(1, (int) Math.round(sourceHeight * scale));
    }

    public boolean needsResize() { return width != sourceWidth || height != sourceHeight; }
}
