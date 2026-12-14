package dev.phonexr.lab;

import org.junit.Test;
import java.util.Arrays;
import static org.junit.Assert.*;

public class SheetDetectorTest {
    private static final int W = 160, H = 120;

    @Test public void trapezoidProjectsCentreAtDiagonalIntersection() {
        int[] pixels = new int[W*H];
        for (int j=20; j<=100; j++) {
            int edge = 40 - (j-20)/4;
            Arrays.fill(pixels, j*W+edge, j*W+161-edge, 0xffeeeeee);
        }
        SheetDetector.Quad q = new SheetDetector().detect(pixels, W, H);
        assertNotNull(q);
        assertEquals(40.5f/W, q.x(0,0), .001f);
        assertEquals(140.5f/W, q.x(1,1), .001f);
        assertEquals(80.5f/W, q.x(.5f,.5f), .001f);
        assertEquals(52.5f/H, q.y(.5f,.5f), .001f);
    }

    @Test public void clippedSheetAndBlankImageClearPreviousDetection() {
        SheetDetector detector = new SheetDetector();
        int[] pixels = new int[W*H];
        for (int j=30; j<90; j++) Arrays.fill(pixels,j*W+35,j*W+125,-1);
        assertNotNull(detector.detect(pixels,W,H));
        for (int j=30; j<90; j++) Arrays.fill(pixels,j*W,j*W+36,-1);
        assertNull(detector.detect(pixels,W,H));
        Arrays.fill(pixels,-1);
        assertNull(detector.detect(pixels,W,H));
        Arrays.fill(pixels,0);
        assertNull(detector.detect(pixels,W,H));
    }

    @Test public void rejectsTriangleAndSmallReflections() {
        int[] pixels = new int[W*H];
        for (int j=20; j<100; j++) Arrays.fill(pixels,j*W+24,j*W+24+j-19,-1);
        for (int j=20; j<28; j++) Arrays.fill(pixels,j*W+130,j*W+138,-1);
        assertNull(new SheetDetector().detect(pixels,W,H));
    }

    @Test public void rejectsNarrowTrapezoid() {
        int[] pixels = new int[W*H];
        for (int j=20; j<100; j++) Arrays.fill(pixels,j*W+24,j*W+24+j,-1);
        assertNull(new SheetDetector().detect(pixels,W,H));
    }

    @Test public void atFullCameraSizeSelectsLargestCandidate() {
        int[] pixels = new int[640*480];
        for (int j=60; j<420; j++) Arrays.fill(pixels,j*640+50,j*640+390,-1);
        for (int j=140; j<340; j++) Arrays.fill(pixels,j*640+480,j*640+590,-1);
        SheetDetector.Quad q = new SheetDetector().detect(pixels,640,480);
        assertNotNull(q);
        assertEquals(220f/640, q.x(.5f,.5f), .01f);
        assertEquals(.5f, q.y(.5f,.5f), .01f);
    }
}
