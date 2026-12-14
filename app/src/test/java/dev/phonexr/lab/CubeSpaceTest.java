package dev.phonexr.lab;

import org.junit.Test;
import static org.junit.Assert.*;

public class CubeSpaceTest {
    private static final long FRAME = 50_000_000L;

    private static void move(CubeSpace s, float scale, int from, int to) {
        for (int i = from; i <= to; i++) {
            s.drag(.5f, .35f, scale, i * FRAME, i * FRAME);
            s.advance(i * FRAME + 40_000_000L);
        }
    }

    private static float projectedWidth(CubeSpace s) {
        s.project(4f / 3, 0, 0);
        float min = 1, max = 0;
        for (float u : s.u) {
            min = Math.min(min, u);
            max = Math.max(max, u);
        }
        return max - min;
    }

    @Test public void approachingEnlargesCubeAndReversesDisparity() {
        CubeSpace s = new CubeSpace();
        s.begin(.20f, FRAME, FRAME);
        float original = projectedWidth(s);
        move(s, .31f, 2, 20);
        assertTrue(projectedWidth(s) > original);
        assertTrue(s.centreX(0) > s.centreX(1));
        assertTrue(s.z >= CubeSpace.NEAR);
        move(s, .10f, 21, 45);
        assertTrue(projectedWidth(s) < original);
        assertTrue(s.centreX(0) < s.centreX(1));
        assertTrue(s.z <= CubeSpace.FAR);
    }

    @Test public void missingPalmFreezesDepthAndRegrabResetsScale() {
        CubeSpace s = new CubeSpace();
        s.begin(.2f, FRAME, FRAME);
        move(s, .26f, 2, 12);
        float before = s.z;
        move(s, Float.NaN, 13, 16);
        assertEquals(before, s.z, .0001f);
        s.release(17 * FRAME);
        s.begin(Float.NaN, 18 * FRAME, 18 * FRAME);
        move(s, .09f, 19, 25);
        assertEquals(before, s.z, .0001f);
    }

    @Test public void interpolationIsBoundedAndDropEndsAtFloor() {
        CubeSpace s = new CubeSpace();
        s.begin(.17f, FRAME, FRAME);
        s.drag(.3f, .2f, .17f, 2 * FRAME, 2 * FRAME);
        assertTrue(s.advance(2 * FRAME + 16_000_000L));
        assertTrue(s.x > .3f && s.x < .58f);
        assertFalse(s.advance(3 * FRAME));
        assertEquals(.3f, s.x, .0001f);
        s.release(3 * FRAME);
        assertTrue(s.advance(5 * FRAME));
        assertTrue(s.y > .2f && s.y < s.restY(s.z));
        assertFalse(s.advance(9 * FRAME));
        assertEquals(s.restY(s.z), s.y, .0001f);
        assertEquals(.3f, s.x, .0001f);
    }

    @Test public void solidFacesAndFloorContactAreConsistentAcrossEyesAndAngles() {
        CubeSpace s = new CubeSpace();
        for (float aspect : new float[]{4f/3, 16f/9}) {
            for (float depth : new float[]{CubeSpace.NEAR, 1, CubeSpace.FAR}) {
                s.z = depth;
                s.project(aspect, 0, 0);
                s.y = s.restY(depth);
                for (int turns = 0; turns < 12; turns++) {
                    s.project(aspect, 0, turns);
                    float[] leftY = s.v.clone();
                    for (int eye = 0; eye < 2; eye++) {
                        s.project(aspect, eye, turns);
                        assertArrayEquals(leftY, s.v, .000001f);
                        int count = 0;
                        for (int[] face : CubeSpace.FACES) if (s.visible(face)) count++;
                        assertTrue(count >= 1 && count <= 3);
                        assertTrue(s.visible(CubeSpace.FACES[4]));
                        assertFalse(s.visible(CubeSpace.FACES[5]));
                        for (int i = 0; i < 8; i++) {
                            assertTrue(Float.isFinite(s.u[i]) && Float.isFinite(s.v[i]));
                            if ((i & 2) != 0) {
                                double angle = Math.toRadians(25 + 30 * turns);
                                double dx = (i & 1) == 0 ? -s.halfSize() : s.halfSize();
                                double dz = (i & 4) == 0 ? -s.halfSize() : s.halfSize();
                                float bottomDepth = (float) (depth + .28 * s.halfSize()
                                        + .96 * (dz * Math.cos(angle) - dx * Math.sin(angle)));
                                assertEquals(s.floorV(bottomDepth), s.v[i], .00001f);
                            }
                        }
                    }
                }
            }
        }
    }

    @Test public void movingHandCannotPushCubeThroughSupportPlane() {
        CubeSpace s = new CubeSpace();
        s.begin(.16f, FRAME, FRAME);
        s.drag(.5f, .99f, .24f, FRAME * 2, FRAME * 2);
        s.advance(FRAME * 3);
        assertEquals(s.restY(s.z), s.y, .00001f);
    }

    @Test public void fingerSelectsOnlyVisibleFacesInCentreView() {
        CubeSpace s = new CubeSpace();
        for (int turns = 0; turns < 12; turns++) {
            s.project(16f/9, -1, turns);
            for (int i = 0; i < CubeSpace.FACES.length; i++) {
                int[] face = CubeSpace.FACES[i];
                if (!s.visible(face)) continue;
                float px = 0, py = 0;
                for (int id : face) { px += s.u[id]/4; py += s.v[id]/4; }
                s.project(16f/9, 1, turns);
                assertEquals(i, s.faceAt(px, py, 16f/9, turns));
            }
        }
        assertEquals(-1, s.faceAt(.1f, .1f, 16f/9, 0));
        assertEquals(-1, s.faceAt(Float.NaN, s.y, 16f/9, 0));
    }

    @Test public void overlapRejectsSingleFramesAndResetsAfterLoss() {
        FingerContact c = new FingerContact();
        c.update(1, FRAME);
        c.update(1, FRAME);
        assertEquals(-1, c.face);
        c.update(2, 2 * FRAME);
        assertEquals(2, c.face);
        c.update(3, 3 * FRAME);
        assertEquals(1, c.count);
        c.update(-1, 4 * FRAME);
        assertEquals(-1, c.face);
        c.update(1, 5 * FRAME);
        c.update(1, 9 * FRAME);
        assertEquals(-1, c.face);
        c.update(1, 10 * FRAME);
        assertEquals(2, c.count);
        c.clear();
        assertEquals(-1, c.face);
    }
}
