package dev.phonexr.lab;

import org.junit.Test;
import static org.junit.Assert.*;

public class TrackingFrameSizeTest {
    @Test public void wideVideoRetainsWholeFrameAt640By360() {
        TrackingFrameSize s = new TrackingFrameSize(1920, 1080, 640);
        assertEquals(640, s.width); assertEquals(360, s.height);
        assertEquals(1920, s.sourceWidth); assertEquals(1080, s.sourceHeight);
        assertTrue(s.needsResize());
    }
    @Test public void fourByThreeAndPortraitPreserveAspect() {
        TrackingFrameSize landscape = new TrackingFrameSize(1280, 960, 640);
        TrackingFrameSize portrait = new TrackingFrameSize(960, 1280, 640);
        assertEquals(640, landscape.width); assertEquals(480, landscape.height);
        assertEquals(480, portrait.width); assertEquals(640, portrait.height);
    }
    @Test public void originalAndSmallerSourcesAreNotUpscaled() {
        assertFalse(new TrackingFrameSize(1920, 1080, 0).needsResize());
        assertFalse(new TrackingFrameSize(640, 480, 640).needsResize());
        TrackingFrameSize s = new TrackingFrameSize(320, 240, 640);
        assertEquals(320, s.width); assertEquals(240, s.height);
    }
    @Test public void roundingAndExtremeAspectNeverProduceEmptyImage() {
        TrackingFrameSize odd = new TrackingFrameSize(1001, 751, 640);
        assertEquals(640, odd.width); assertEquals(480, odd.height);
        TrackingFrameSize thin = new TrackingFrameSize(1, 10000, 480);
        assertEquals(1, thin.width); assertEquals(480, thin.height);
    }
    @Test public void overlayValidityUsesSourceSizeNotReducedModelSize() {
        TrackingFrameSize s = new TrackingFrameSize(1920, 1080, 640);
        long start = 1_000_000_000L;
        assertTrue(TrackingValidity.usable(start, start + 40_000_000,
                s.sourceWidth, s.sourceHeight, 1920, 1080));
        assertFalse(TrackingValidity.usable(start, start + 40_000_000,
                s.sourceWidth, s.sourceHeight, 1080, 1920));
        assertFalse(TrackingValidity.usable(start, start + 251_000_000,
                s.sourceWidth, s.sourceHeight, 1920, 1080));
    }
    @Test(expected = IllegalArgumentException.class) public void rejectsEmptySource() {
        new TrackingFrameSize(0, 480, 640);
    }
    @Test(expected = IllegalArgumentException.class) public void rejectsNegativeLimit() {
        new TrackingFrameSize(640, 480, -1);
    }
}
