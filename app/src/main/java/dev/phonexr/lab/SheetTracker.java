package dev.phonexr.lab;

/**
 * Follows a bright rectangular sheet on a darker surface in the current camera image.
 * Coordinates are image UV, never a metric pose. Owned by a single camera analyzer.
 */
final class SheetTracker {
    private static final long REFRESH_NS = 100_000_000L;
    private static final long RESET_NS = 150_000_000L;
    private static final int SAMPLES = 17;
    private final SheetDetector detector = new SheetDetector();
    private final float[] x = new float[4], y = new float[4];
    private final float[] a = new float[4], b = new float[4], c = new float[4];
    private final float[] offsets = new float[SAMPLES];
    private SheetDetector.Quad previous;
    private long lastFrame, lastSearch;
    private int width, height;
    boolean searched, found, followed, recovered;

    SheetDetector.Quad update(int[] pixels, int w, int h, long ns) {
        searched = found = followed = recovered = false;
        if (width != w || height != h || ns <= lastFrame || ns-lastFrame > RESET_NS) {
            previous = null;
            width = w;
            height = h;
        }
        lastFrame = ns;
        SheetDetector.Quad tracked = previous == null ? null : fit(pixels, previous);
        if (tracked == null || ns-lastSearch >= REFRESH_NS) {
            searched = true;
            lastSearch = ns;
            SheetDetector.Quad full = detector.detect(pixels, w, h);
            found = full != null;
            if (full != null && tracked == null) {
                // A missing edge must not snap the overlay onto another surface.
                if (previous != null && distance(previous, full) > .14f) {
                    previous = null;
                    return null;
                }
                recovered = previous != null;
                SheetDetector.Quad precise = fit(pixels, full);
                previous = precise == null ? full : precise;
                return previous;
            }
            if (full != null) {
                // Periodically re-seed from a matching contour if local edges drift.
                // A larger unrelated bright object must not steal a live lock.
                float difference = distance(tracked, full);
                if (difference > .012f && difference < .055f) {
                    SheetDetector.Quad corrected = fit(pixels, full);
                    if (corrected != null && distance(corrected, full) < difference)
                        tracked = corrected;
                }
            }
        }
        if (tracked != null) {
            followed = true;
            // Attenuate only subpixel noise. Never coast through a missed observation.
            float movement = distance(previous, tracked) * Math.max(w, h);
            if (movement < 1.6f) {
                float gain = .32f + .68f * movement / 1.6f;
                for (int i=0; i<4; i++) {
                    int u = (i==1 || i==2) ? 1 : 0, v = i/2;
                    x[i] = previous.x(u,v) + gain*(tracked.x(u,v)-previous.x(u,v));
                    y[i] = previous.y(u,v) + gain*(tracked.y(u,v)-previous.y(u,v));
                }
                tracked = checkedQuad();
            }
        }
        previous = tracked;
        return previous;
    }

    private static float distance(SheetDetector.Quad q, SheetDetector.Quad r) {
        float max = 0;
        for (int i=0; i<4; i++) {
            int u=i%2, v=i/2;
            max = Math.max(max, Math.abs(q.x(u,v)-r.x(u,v)));
            max = Math.max(max, Math.abs(q.y(u,v)-r.y(u,v)));
        }
        return max;
    }

    private SheetDetector.Quad fit(int[] pixels, SheetDetector.Quad q) {
        for (int i=0; i<4; i++) {
            int u=(i==1 || i==2) ? 1 : 0, v=i/2;
            x[i]=q.x(u,v)*width-.5f;
            y[i]=q.y(u,v)*height-.5f;
        }
        for (int i=0; i<4; i++) if (!edge(pixels, i)) return null;
        for (int i=0; i<4; i++) {
            int j=(i+3)%4;
            float det = a[j]*b[i]-b[j]*a[i];
            if (Math.abs(det)<.24f) return null;
            x[i] = ((c[j]*b[i]-c[i]*b[j])/det+.5f)/width;
            y[i] = ((a[j]*c[i]-a[i]*c[j])/det+.5f)/height;
        }
        SheetDetector.Quad result = checkedQuad();
        if (result == null || result.area < .65f*q.area || result.area > 1.55f*q.area
                || distance(q,result) > .12f) return null;
        return result;
    }

    private SheetDetector.Quad checkedQuad() {
        float twiceArea=0;
        for (int i=0; i<4; i++) {
            int j=(i+1)%4, k=(i+2)%4;
            if (!(x[i]>0 && y[i]>0 && x[i]<1 && y[i]<1)) return null;
            float turn=(x[j]-x[i])*(y[k]-y[j])-(y[j]-y[i])*(x[k]-x[j]);
            if (turn<.009f) return null;
            twiceArea+=x[i]*y[j]-x[j]*y[i];
        }
        return twiceArea>=.06f ? new SheetDetector.Quad(x,y,twiceArea*.5f) : null;
    }

    // Sample along the inward edge normal. Fit a straight line to the supported
    // transitions, so a partially occluded corner does not define the whole side.
    private boolean edge(int[] pixels, int i) {
        int j=(i+1)%4;
        float dx=x[j]-x[i], dy=y[j]-y[i], len=(float)Math.hypot(dx,dy);
        if (len<12f) return false;
        float nx=-dy/len, ny=dx/len;
        int range=Math.min(48,Math.max(6,Math.round(.055f*Math.min(width,height))));
        for (int n=0; n<SAMPLES; n++) {
            float t=(n+2f)/(SAMPLES+3f), px=x[i]+t*dx, py=y[i]+t*dy;
            float best=18, offset=Float.NaN;
            for (int d=-range; d<=range; d++) {
                int ix=Math.round(px+nx*(d+1)), iy=Math.round(py+ny*(d+1));
                int ox=Math.round(px+nx*(d-1)), oy=Math.round(py+ny*(d-1));
                if (ix<0 || iy<0 || ox<0 || oy<0 || ix>=width || ox>=width || iy>=height || oy>=height)
                    continue;
                int rgb=pixels[iy*width+ix];
                int r=(rgb>>16)&255, g=(rgb>>8)&255, blue=rgb&255;
                int inside=(r+2*g+blue)/4;
                if (inside<130 || Math.max(r,Math.max(g,blue))-Math.min(r,Math.min(g,blue))>68) continue;
                int out=pixels[oy*width+ox];
                float score=inside-(((out>>16)&255)+2*((out>>8)&255)+(out&255))/4-.55f*Math.abs(d);
                if (score>best) { best=score; offset=d; }
            }
            offsets[n]=offset;
        }
        // Choose the line with most inliers, then do least squares on those inliers.
        int support=0;
        float intercept=0, slope=0, tol=Math.max(1.6f, .003f*width);
        for (int l=0; l<SAMPLES; l++) for (int r=l+5; r<SAMPLES; r++) {
            float m=(offsets[r]-offsets[l])/(r-l), p=offsets[l]-m*l;
            if (!Float.isFinite(m)) continue;
            int votes=0;
            for (int n=0; n<SAMPLES; n++) if (Math.abs(offsets[n]-p-m*n)<=tol) votes++;
            if (votes>support) { support=votes; slope=m; intercept=p; }
        }
        if (support<10) return false;
        float sumT=0, sumD=0, sumTT=0, sumTD=0;
        for (int n=0; n<SAMPLES; n++) {
            if (!(Math.abs(offsets[n]-intercept-slope*n)<=tol)) continue;
            float t=(n+2f)/(SAMPLES+3f);
            sumT+=t; sumD+=offsets[n]; sumTT+=t*t; sumTD+=t*offsets[n];
        }
        float tilt=(support*sumTD-sumT*sumD)/(support*sumTT-sumT*sumT);
        float shift=(sumD-tilt*sumT)/support;
        a[i]=-(dy+ny*tilt)/len;
        b[i]=(dx+nx*tilt)/len;
        c[i]=a[i]*(x[i]+shift*nx)+b[i]*(y[i]+shift*ny);
        return true;
    }
}
