package dev.phonexr.lab;
import java.util.Arrays;
import org.junit.Test;
import static org.junit.Assert.*;

/** Geometric replay only. A assumes a perfect 10 Hz schedule with no pipeline delay. */
public class SheetMotionTest {
    @Test public void lowerEdgeFollowsMovingTrapezoid() {
        final int W=640,H=480;
        int[] p=new int[W*H];
        SheetTracker t=new SheetTracker(); SheetDetector a=new SheetDetector(),b=new SheetDetector();
        SheetDetector.Quad qa=null;
        double[] mae=new double[3], worst=new double[3];
        int[] miss=new int[3];
        for(int i=0;i<300;i++){
            int dy=(int)Math.round(56*Math.sin(2*Math.PI*i/48)),dx=(int)Math.round(42*Math.sin(2*Math.PI*i/84));
            Arrays.fill(p,0xff664122);
            for(int y=0;y<200;y++)Arrays.fill(p,(y+120+dy)*W+150+dx-y/6,(y+120+dy)*W+490+dx+y/6,0xffececec);
            if(i%3==0)qa=a.detect(p,W,H);
            SheetDetector.Quad[] values={qa,b.detect(p,W,H),t.update(p,W,H,(i+1)*33333333L)};
            for(int j=0;j<3;j++){
                if(values[j]==null){miss[j]++;continue;}
                double e=Math.abs(values[j].y(.5f,1)*H-(320+dy));
                mae[j]+=e; worst[j]=Math.max(e,worst[j]);
            }
        }
        assertArrayEquals(new int[]{0,0,0}, miss);
        assertTrue(mae[1] < mae[0]);
        assertTrue(mae[2] < mae[1]);
        assertTrue(worst[2] < 1.5);
    }
}
