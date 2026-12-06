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
}
