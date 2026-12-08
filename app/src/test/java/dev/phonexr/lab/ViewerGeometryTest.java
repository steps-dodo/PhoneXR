package dev.phonexr.lab;

import org.junit.Test;
import static org.junit.Assert.*;

public class ViewerGeometryTest {
    @Test public void neutralProfileFitsAspectWithoutStretching() {
        ViewerGeometry g = new ViewerGeometry(2400, 1080, 640, 480, 0, ViewerGeometry.Profile.defaults());
        assertEquals(600, g.x(.5f, .5f), .001);
        assertEquals(540, g.y(.5f, .5f), .001);
        assertEquals(0, g.x(0, 0), .001);
        assertEquals(90, g.y(0, 0), .001);
        assertEquals(4f / 3, g.imageWidth / g.imageHeight, .0001);
    }

    @Test public void eyeImagesDifferOnlyBySymmetricHorizontalPlacement() {
        ViewerGeometry.Profile p = new ViewerGeometry.Profile(.8f, .56f, -.07f, .22f, false);
        ViewerGeometry left = new ViewerGeometry(2772, 1280, 1280, 720, 0, p);
        ViewerGeometry right = new ViewerGeometry(2772, 1280, 1280, 720, 1, p);
        for (int i = 0; i <= 20; i++) {
            float u = i / 20f, v = 1 - u;
            assertEquals(2772 * .56f, right.x(u, v) - left.x(u, v), .001);
            assertEquals(left.y(u, v), right.y(u, v), .001);
        }
    }

    @Test public void meshVerticesAndOverlayMappingCoincide() {
        ViewerGeometry g = new ViewerGeometry(2772, 1280, 640, 480, 1,
                new ViewerGeometry.Profile(1.25f, .5f, .1f, -.1f, true));
        float[] mesh = g.mesh();
        assertEquals((ViewerGeometry.COLS + 1) * (ViewerGeometry.ROWS + 1) * 2, mesh.length);
        int i = 0;
        for (int y = 0; y <= ViewerGeometry.ROWS; y++) for (int x = 0; x <= ViewerGeometry.COLS; x++) {
            float u = x / (float) ViewerGeometry.COLS, v = y / (float) ViewerGeometry.ROWS;
            assertEquals(g.x(u, v), mesh[i++], .0001);
            assertEquals(g.y(u, v), mesh[i++], .0001);
        }
    }

    @Test public void extremeAllowedProfilesDoNotFoldTheSourceGrid() {
        for (float radial : new float[]{-.1f, 0, .35f}) for (int sw : new int[]{480, 640, 1280}) {
            ViewerGeometry g = new ViewerGeometry(2772, 1280, sw, 640, 0,
                    new ViewerGeometry.Profile(1.5f, .68f, .15f, radial, true));
            for (int row = 0; row <= 20; row++) {
                float fixed = row / 20f;
                for (int col = 1; col <= 100; col++) {
                    float a = (col - 1) / 100f, b = col / 100f;
                    assertTrue(g.x(b, fixed) > g.x(a, fixed));
                    assertTrue(g.y(fixed, b) > g.y(fixed, a));
                }
            }
        }
    }

    @Test public void damagedSavedValuesAreBoundedAndFinite() {
        ViewerGeometry.Profile p = new ViewerGeometry.Profile(Float.NaN, 10, Float.POSITIVE_INFINITY, -10, false);
        assertEquals(1, p.zoom, 0); assertEquals(.68f, p.separation, 0);
        assertEquals(0, p.vertical, 0); assertEquals(-.1f, p.radial, 0);
        for (float v : new ViewerGeometry(2772, 1280, 640, 480, 0, p).mesh()) assertTrue(Float.isFinite(v));
    }

    @Test public void warpPreservesCenterAndMovesEdgesInExpectedDirection() {
        ViewerGeometry neutral = new ViewerGeometry(2400, 1080, 640, 480, 0, ViewerGeometry.Profile.defaults());
        ViewerGeometry warped = new ViewerGeometry(2400, 1080, 640, 480, 0,
                new ViewerGeometry.Profile(1, .5f, 0, .2f, false));
        assertEquals(neutral.x(.5f, .5f), warped.x(.5f, .5f), 0);
        assertEquals(neutral.y(.5f, .5f), warped.y(.5f, .5f), 0);
        assertTrue(warped.x(1, .5f) > neutral.x(1, .5f));
        assertTrue(warped.x(0, .5f) < neutral.x(0, .5f));
    }

    @Test(expected = IllegalArgumentException.class) public void rejectsZeroSourceSize() {
        new ViewerGeometry(2400, 1080, 0, 480, 0, ViewerGeometry.Profile.defaults());
    }
}
