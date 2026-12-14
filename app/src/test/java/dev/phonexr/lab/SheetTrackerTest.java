package dev.phonexr.lab;

import org.junit.Test;
import java.util.Arrays;
import static org.junit.Assert.*;

public class SheetTrackerTest {
    private static final int W=640, H=480;
    private static final long FRAME=33_333_333L;
    private static final int DARK=0xff4c3424;
    private final SheetTracker tracker = new SheetTracker();

    private int[] sheet(int dx, int dy, int slope) {
        int[] pixels=new int[W*H];
        Arrays.fill(pixels,DARK);
        for (int y=0;y<200;y++) {
            int row=(120+dy+y)*W;
            int edge=slope*y/200;
            Arrays.fill(pixels,row+150+dx-edge,row+490+dx+edge,0xffeeeeee);
        }
        return pixels;
    }

    @Test public void followsEveryFrameAndReversesWithoutCoasting() {
        int[] path={0,6,12,18,24,24,16,8,0,-8,-16};
        for (int i=0;i<path.length;i++) {
            int dx=path[i];
            SheetDetector.Quad q=tracker.update(sheet(dx,-dx,0),W,H,FRAME*(i+1));
            assertNotNull(q);
            assertEquals(320+dx,q.x(.5f,.5f)*W,1.5f);
            assertEquals(320-dx,q.y(.5f,1)*H,1.5f);
            if (i==1 || i==2) { assertTrue(tracker.followed); assertFalse(tracker.searched); }
            if (i==4) assertTrue(tracker.searched);
        }
    }

    @Test public void followsChangingPerspective() {
        for (int i=0;i<=6;i++) {
            SheetDetector.Quad q=tracker.update(sheet(i*2,0,20+i*4),W,H,FRAME*(i+1));
            assertNotNull(q);
            assertEquals(150+i*2,q.x(0,0)*W,2);
            assertEquals(490+i*2+20+i*4,q.x(1,1)*W,2);
            if (i>0) assertTrue(tracker.followed);
        }
    }

    @Test public void tracksPastOccludedCorner() {
        tracker.update(sheet(0,0,0),W,H,FRAME);
        int[] partial=sheet(6,5,0);
        for(int j=110;j<175;j++) Arrays.fill(partial,j*W+100,j*W+210,0xffb56c43);
        SheetDetector.Quad q=tracker.update(partial,W,H,2*FRAME);
        assertTrue(tracker.followed);
        assertNotNull(q);
        assertEquals(156,q.x(0,0)*W,2);
        assertEquals(125,q.y(0,0)*H,2);
    }

    @Test public void blankDropsImmediatelyAndReturnStartsFresh() {
        tracker.update(sheet(0,0,0),W,H,FRAME);
        assertNull(tracker.update(new int[W*H],W,H,FRAME*2));
        assertFalse(tracker.followed);
        assertTrue(tracker.searched);
        SheetDetector.Quad q=tracker.update(sheet(-80,35,0),W,H,3*FRAME);
        assertNotNull(q);
        assertFalse(tracker.followed);
        assertEquals(240,q.x(.5f,.5f)*W,2);
    }

    @Test public void staleOrResizedInputCannotUsePreviousEdges() {
        int[] pixels=sheet(0,0,0);
        tracker.update(pixels,W,H,FRAME);
        assertNotNull(tracker.update(pixels,W,H,8*FRAME));
        assertTrue(tracker.searched);
        assertFalse(tracker.followed);
        assertNull(tracker.update(new int[320*240],320,240,9*FRAME));
        assertFalse(tracker.followed);
        assertTrue(tracker.searched);
    }

    @Test public void jumpToAnotherSurfaceIsNotAnInterpolatedMove() {
        tracker.update(sheet(-110,0,0),W,H,FRAME);
        int[] other=sheet(110,0,0);
        assertNull(tracker.update(other,W,H,2*FRAME));
        assertNotNull(tracker.update(other,W,H,3*FRAME));
    }

    @Test public void suddenMoveCanRecoverOnSameFrame() {
        tracker.update(sheet(0,0,0),W,H,FRAME);
        SheetDetector.Quad q=tracker.update(sheet(48,0,0),W,H,2*FRAME);
        assertTrue(tracker.recovered);
        assertNotNull(q);
        assertEquals(368,q.x(.5f,.5f)*W,2);
    }
}
