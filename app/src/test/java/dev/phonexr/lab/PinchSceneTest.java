package dev.phonexr.lab;

import org.junit.Test;
import static org.junit.Assert.*;

public class PinchSceneTest {
    @Test public void buttonRequiresFreshPinchAfterLossOrHold() {
        PinchScene scene = new PinchScene();
        float x = PinchScene.BUTTON_X, y = PinchScene.BUTTON_Y;
        scene.update(0, x, y, true);
        assertEquals(0, scene.presses);
        scene.update(0, x, y, false);
        scene.update(0, x, y, true);
        scene.update(0, x, y, true);
        scene.lost(0);
        scene.update(0, x, y, true);
        assertEquals(1, scene.presses);
    }

    @Test public void dragKeepsOffsetAndCannotBeTakenByOtherHand() {
        PinchScene scene = new PinchScene();
        float x = scene.blockX, y = scene.blockY;
        scene.update(0, x+.02f, y, false);
        scene.update(0, x+.02f, y, true);
        scene.update(1, x, y, false);
        scene.update(1, x, y, true);
        scene.update(0, .52f, .4f, true);
        assertEquals(.5f, scene.blockX, .0001f);
        assertEquals(.4f, scene.blockY, .0001f);
        scene.lost(0);
        scene.update(1, .5f, .4f, true);
        assertEquals(-1, scene.owner);
    }

    @Test public void nearbyPalmRetainsSlotEvenWhenLabelFlips() {
        HandSlots slots = new HandSlots();
        slots.remember(0, .25f, .4f, 1);
        assertEquals(0, slots.first(1, .28f, .4f, Float.NaN, Float.NaN, 40_000_001));
        assertEquals(1, slots.first(0, .7f, .5f, .25f, .4f, 40_000_001));
        assertEquals(1, slots.first(1, .28f, .4f, Float.NaN, Float.NaN, 190_000_001));
        slots.forget(0);
        assertEquals(1, slots.first(1, .25f, .4f, Float.NaN, Float.NaN, 50_000_001));
    }

    @Test public void middlePinchTurnsOnceAndRequiresRearming() {
        StereoCube cube = new StereoCube();
        cube.gesture(0, .8, .8, false, 1);
        cube.gesture(0, .13, .8, false, 50_000_000);
        assertEquals(0, cube.turns);
        cube.gesture(0, .14, .8, false, 120_000_000);
        cube.gesture(0, .14, .8, false, 240_000_000);
        assertEquals(1, cube.turns);
        cube.gesture(0, .8, .8, false, 300_000_000);
        cube.gesture(0, .14, .8, true, 400_000_000);
        cube.gesture(0, .14, .8, false, 500_000_000);
        assertEquals(1, cube.turns);
    }

    @Test public void stereoHasOppositeDisparityInFrontAndBehindScreen() {
        StereoCube cube = new StereoCube();
        cube.project(.5f, .5f, 4f/3, 0);
        float[] left = cube.u.clone(), vertical = cube.v.clone();
        cube.project(.5f, .5f, 4f/3, 1);
        assertArrayEquals(vertical, cube.v, .00001f);
        assertTrue(left[1] > cube.u[1]);
        assertTrue(left[6] < cube.u[6]);
        for (int i = 0; i < 8; i++) assertTrue(Math.abs(left[i] - cube.u[i]) < .01f);
    }
}
