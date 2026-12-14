package dev.phonexr.lab;

import org.junit.Test;
import static org.junit.Assert.*;

public class PinchTest {
    @Test public void hysteresisPreventsChattering() {
        Pinch pinch = new Pinch();
        assertFalse(pinch.update(0.38));
        assertTrue(pinch.update(0.25));
        assertTrue(pinch.update(0.38));
        assertFalse(pinch.update(0.50));
    }
    @Test public void lostHandCannotRemainPinched() {
        Pinch pinch = new Pinch();
        pinch.update(0.20);
        pinch.reset();
        assertFalse(pinch.update(0.38));
        pinch.update(0.20);
        assertFalse(pinch.update(Double.NaN));
    }

    @Test public void closeWorldTipsCanConfirmAnObliquePinch() {
        Pinch pinch = new Pinch();
        assertTrue(pinch.update(0.49, 0.16));
        assertTrue(pinch.update(0.58, 0.28));
        assertFalse(pinch.update(0.58, 0.50));
    }

    @Test public void widerImageGateRequiresCloseTipsInBothEstimates() {
        Pinch pinch = new Pinch();
        assertFalse(pinch.update(0.49, 0.75));
        assertFalse(pinch.update(0.85, 0.12));
        assertFalse(pinch.update(0.49, Double.NaN));
        assertFalse(pinch.update(Double.NaN, 0.12));
    }

    @Test public void edgeOnHandUsesLengthWhenWidthCollapses() {
        Pinch pinch = new Pinch();
        double edge = Pinch.palmRatio(12, 8, 100);
        assertTrue(pinch.update(1.5, edge, .31, 1));
        assertTrue(pinch.update(3.0, .34, .50, 50_000_001));
        assertFalse(pinch.update(3.0, .80, .90, 90_000_001));
        assertFalse(pinch.update(1.5, edge, .90, 130_000_001));
        assertTrue(Double.isNaN(Pinch.palmRatio(0, 0, 0)));
    }

    @Test public void oneMarginalResultCannotDropOrStartDrag() {
        Pinch pinch = new Pinch();
        assertFalse(pinch.update(.7, .41, .47, 1));
        assertTrue(pinch.update(.2, .2, .24, 40_000_001));
        assertTrue(pinch.update(.7, .41, .47, 80_000_001));
        assertTrue(pinch.update(.7, .41, .47, 120_000_001));
        assertFalse(pinch.update(.7, .41, .47, 150_000_001));
        pinch.reset();
        assertFalse(pinch.update(.7, .41, .47, 160_000_001));
    }
}
