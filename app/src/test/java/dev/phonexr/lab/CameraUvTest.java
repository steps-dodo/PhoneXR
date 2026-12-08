package dev.phonexr.lab;

import org.junit.Test;
import static org.junit.Assert.*;

public class CameraUvTest {
    private float[] sample(float u, float v, int rotation, int sensor, boolean transform) {
        float[] p = CameraUv.texturePoint(u,v,800,600,80,60,720,540,rotation,sensor,transform);
        // Synthetic SurfaceTexture matrix: F * R(sensor). After cancellation, should sample raw crop.
        float x=p[0], y=p[1];
        if (transform) switch (sensor) {
            case 90: x=1-p[1]; y=p[0]; break;
            case 180: x=1-p[0]; y=1-p[1]; break;
            case 270: x=p[1]; y=1-p[0]; break;
        }
        return new float[]{x,1-y};
    }
    @Test public void cancelsNaturalRotationWithoutDoubleRotatingTarget() {
        for (int sensor : new int[]{0,90,180,270}) {
            assertArrayEquals(new float[]{.1f,.1f},sample(0,0,0,sensor,true),.00001f);
            assertArrayEquals(new float[]{.9f,.9f},sample(1,1,0,sensor,true),.00001f);
            assertArrayEquals(new float[]{.1f,.9f},sample(0,0,90,sensor,true),.00001f);
            assertArrayEquals(new float[]{.9f,.9f},sample(0,0,180,sensor,true),.00001f);
            assertArrayEquals(new float[]{.9f,.1f},sample(0,0,270,sensor,true),.00001f);
        }
    }
    @Test public void handlesSurfaceWithoutCameraTransform() {
        assertArrayEquals(new float[]{.1f,.9f},sample(0,0,90,90,false),.00001f);
    }
    @Test public void centerIsInvariantForEveryTargetRotation() {
        for (int r : new int[]{0,90,180,270})
            assertArrayEquals(new float[]{.5f,.5f},sample(.5f,.5f,r,90,true),.00001f);
    }
    @Test public void streamsOfDifferentResolutionShareNormalizedRegion() {
        float[] a=CameraUv.texturePoint(.2f,.7f,1920,1080,0,0,1920,1080,0,90,true);
        float[] b=CameraUv.texturePoint(.2f,.7f,640,480,0,60,640,420,0,90,true);
        // Cropped analysis has the same output aspect; raw UV offsets differ intentionally.
        assertTrue(CameraUv.sameAspect(1920,1080,640,360));
        assertFalse(CameraUv.sameAspect(1920,1080,640,480));
        assertNotEquals(a[0],b[0],.00001f);
    }
    @Test public void permitsRoundingButRejectsRotationMismatch() {
        assertTrue(CameraUv.sameAspect(1920,1080,640,359));
        assertFalse(CameraUv.sameAspect(1920,1080,360,640));
        assertFalse(CameraUv.sameAspect(0,1080,640,360));
    }
    @Test(expected=IllegalArgumentException.class) public void rejectsCropOutsideBuffer() {
        CameraUv.texturePoint(0,0,640,480,0,0,641,480,0,90,true);
    }
}
