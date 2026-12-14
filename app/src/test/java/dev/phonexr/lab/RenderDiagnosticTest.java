package dev.phonexr.lab;

import org.junit.Test;
import static org.junit.Assert.*;

public class RenderDiagnosticTest {
    private static long sec(long n) { return n * 1_000_000_000L; }

    @Test public void exactSwitchesAndCompletion() {
        assertEquals(-1, RenderDiagnostic.phase(-1));
        assertEquals(0, RenderDiagnostic.phase(0));
        assertEquals(0, RenderDiagnostic.phase(sec(30)-1));
        assertEquals(1, RenderDiagnostic.phase(sec(30)));
        assertEquals(2, RenderDiagnostic.phase(sec(60)));
        assertEquals(3, RenderDiagnostic.phase(sec(90)));
        assertEquals(3, RenderDiagnostic.phase(Long.MAX_VALUE));
    }
    @Test public void onlyBeforeAndAfterDraw() {
        assertFalse(RenderDiagnostic.draws(-1));
        assertTrue(RenderDiagnostic.draws(0));
        assertFalse(RenderDiagnostic.draws(1));
        assertTrue(RenderDiagnostic.draws(2));
        assertFalse(RenderDiagnostic.draws(3));
    }
    @Test public void excludesWarmupAndSettlingWindows() {
        assertEquals(-1, RenderDiagnostic.stablePhase(sec(9), sec(11)));
        assertEquals(0, RenderDiagnostic.stablePhase(sec(10), sec(11)));
        assertEquals(-1, RenderDiagnostic.stablePhase(sec(31), sec(33)));
        assertEquals(1, RenderDiagnostic.stablePhase(sec(32), sec(33)));
        assertEquals(2, RenderDiagnostic.stablePhase(sec(62), sec(63)));
    }
    @Test public void rejectsMixedAndInvalidIntervals() {
        assertEquals(-1, RenderDiagnostic.stablePhase(sec(29), sec(30)));
        assertEquals(-1, RenderDiagnostic.stablePhase(sec(59), sec(61)));
        assertEquals(-1, RenderDiagnostic.stablePhase(sec(89), sec(90)));
        assertEquals(-1, RenderDiagnostic.stablePhase(sec(91), sec(92)));
        assertEquals(-1, RenderDiagnostic.stablePhase(sec(20), sec(20)));
        assertEquals(-1, RenderDiagnostic.stablePhase(sec(20), sec(19)));
    }
}
