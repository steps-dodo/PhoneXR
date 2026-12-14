package dev.phonexr.lab;

/**
 * Diagnostic for a single, fully visible light sheet on a dark background.
 * The quad maps a unit square to camera UV. No metric pose or world tracking.
 */
final class SheetDetector {
    static final class Quad {
        private final float a, b, c, d, e, f, g, h;
        final float area;
        Quad(float[] x, float[] y, float area) {
            this.area = area;
            float dx1=x[1]-x[2], dx2=x[3]-x[2], dx3=x[0]-x[1]+x[2]-x[3];
            float dy1=y[1]-y[2], dy2=y[3]-y[2], dy3=y[0]-y[1]+y[2]-y[3];
            float det = dx1*dy2 - dx2*dy1;
            g = (dx3*dy2 - dx2*dy3) / det;
            h = (dx1*dy3 - dx3*dy1) / det;
            a=x[1]-x[0]+g*x[1]; b=x[3]-x[0]+h*x[3]; c=x[0];
            d=y[1]-y[0]+g*y[1]; e=y[3]-y[0]+h*y[3]; f=y[0];
        }
        float x(float u, float v) { return (a*u + b*v + c)/(1+g*u+h*v); }
        float y(float u, float v) { return (d*u + e*v + f)/(1+g*u+h*v); }
    }

    private int[] queue = new int[0];
    private byte[] mask = new byte[0];
    private final int[] extreme = new int[4];
    private final float[] lengths = new float[4];
    private final float[] x = new float[4], y = new float[4];

    Quad detect(int[] argb, int width, int height) {
        int step = Math.max(1, (Math.max(width,height)+191)/192);
        int w=width/step, h=height/step, n=w*h;
        if (w<12 || h<12) return null;
        if (queue.length < n) { queue=new int[n]; mask=new byte[n]; }
        int total = 0;
        for (int j=0, k=0; j<h; j++) {
            int row = (j*step+step/2)*width + step/2;
            for (int i=0; i<w; i++, k++) {
                int rgb=argb[row+i*step];
                int r=(rgb>>16)&255, g=(rgb>>8)&255, b=rgb&255;
                int lum=(r+2*g+b)/4;
                total += lum;
                mask[k] = (byte)(Math.max(r,Math.max(g,b))-Math.min(r,Math.min(g,b)) <= 65 ? lum : 0);
            }
        }
        int cutoff=Math.max(145, total/n+26);
        Quad best=null;
        for (int k=0; k<n; k++) {
            if ((mask[k]&255)<cutoff) continue;
            int end=enqueue(k,0,cutoff);
            boolean clipped=false;
            java.util.Arrays.fill(extreme, Integer.MIN_VALUE);
            for (int start=0; start<end; start++) {
                int id=queue[start], i=id%w, j=id/w;
                if (i==0 || i==w-1 || j==0 || j==h-1) clipped=true;
                corner(0,-i-j,i,j); corner(1,i-j,i,j);
                corner(2,i+j,i,j); corner(3,j-i,i,j);
                if (i>0) end=enqueue(id-1,end,cutoff);
                if (i<w-1) end=enqueue(id+1,end,cutoff);
                if (j>0) end=enqueue(id-w,end,cutoff);
                if (j<h-1) end=enqueue(id+w,end,cutoff);
            }
            if (clipped || end<n*.045f) continue;
            float area=0;
            boolean convex=true;
            for (int i=0; i<4; i++) {
                int j=(i+1)%4, m=(i+2)%4;
                area += (x[i]*y[j]-x[j]*y[i])*.5f;
                float cross=(x[j]-x[i])*(y[m]-y[i])-(y[j]-y[i])*(x[m]-x[i]);
                lengths[i] = (float) Math.hypot(x[j]-x[i], y[j]-y[i]);
                if (cross<n*.018f || lengths[i] < Math.min(w,h)*.12f)
                    convex=false;
            }
            // Reject extreme foreshortening. Corners are too ambiguous for a useful grid there.
            for (int i=0; i<4; i++) if (lengths[i] < .35f*lengths[(i+2)%4]) convex=false;
            if (!convex || area<=0 || end/area < .86f || end/area > 1.18f) continue;
            if (best != null && best.area >= area/n) continue;
            for (int i=0; i<4; i++) {
                x[i]=(x[i]*step+step/2+.5f)/width;
                y[i]=(y[i]*step+step/2+.5f)/height;
            }
            best=new Quad(x,y,area/n);
        }
        return best;
    }

    private int enqueue(int id, int end, int cutoff) {
        if ((mask[id]&255)>=cutoff) {
            mask[id]=0;
            queue[end++]=id;
        }
        return end;
    }

    private void corner(int i, int score, int px, int py) {
        if (score>extreme[i]) { extreme[i]=score; x[i]=px; y[i]=py; }
    }
}
