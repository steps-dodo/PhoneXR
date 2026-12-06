package dev.phonexr.lab;

import org.junit.Test;
import static org.junit.Assert.*;

public class TrackingValidityTest {
    private static final long SOURCE = 1_000_000_000L;
    @Test public void acceptsFreshMatchingFrame() {
        assertTrue(TrackingValidity.usable(SOURCE, SOURCE + 50_000_000, 480, 640, 480, 640));
    }
    @Test public void rejectsOldResultEvenIfInferenceJustCompleted() {
        assertFalse(TrackingValidity.usable(SOURCE, SOURCE + 251_000_000, 480, 640, 480, 640));
    }
    @Test public void expiryBoundaryIsInclusive() {
        assertTrue(TrackingValidity.usable(SOURCE, SOURCE + TrackingValidity.MAX_AGE_NS, 480, 640, 480, 640));
        assertFalse(TrackingValidity.usable(SOURCE, SOURCE + TrackingValidity.MAX_AGE_NS + 1, 480, 640, 480, 640));
    }
    @Test public void refusesChangedOrientationOrResolution() {
        assertFalse(TrackingValidity.usable(SOURCE, SOURCE, 480, 640, 640, 480));
        assertFalse(TrackingValidity.usable(SOURCE, SOURCE, 480, 640, 720, 1280));
    }
    @Test public void refusesMissingOrFutureTimestamp() {
        assertFalse(TrackingValidity.usable(0, 0, 480, 640, 480, 640));
        assertFalse(TrackingValidity.usable(SOURCE, SOURCE - 1, 480, 640, 480, 640));
    }
}
