package com.neroturbo.swap.v2;

/**
 * Experimental V2-specific five-point affine alignment and input preparation.
 * Separate from the existing swap engine. No image storage or I/O occurs here.
 * Geometry and pixel parity still require Android and end-to-end validation.
 */
public final class V2Alignment {
    public static final int SIZE = 224;
    private static final double[][] TEMPLATE = {
        {30.29459953+8,51.69630051},{65.53179932+8,51.50139999},
        {48.02519989+8,71.73660278},{33.54930115+8,92.3655014},{62.72990036+8,92.20410156}
    };
    private static final float[] MEAN = {.485f,.456f,.406f};
    private static final float[] STD = {.229f,.224f,.225f};
    private V2Alignment() {}

    public static final class Aligned {
        public final float[] targetRgbNchw;
        public final float[] sourceRgbNchw;
        public final double[] forward, inverse;
        private Aligned(float[] target, float[] source, double[] fwd, double[] inv) {
            targetRgbNchw=target; sourceRgbNchw=source; forward=fwd; inverse=inv;
        }
    }

    /** Row-major 2x3 source-to-aligned and aligned-to-source full affine matrices. */
    public static double[][] affine(float[] landmarks) {
        if (landmarks == null || landmarks.length != 10) throw new IllegalArgumentException("Five V2 landmarks required");
        double sx=0,sy=0,dx=0,dy=0;
        for (int i=0;i<5;i++) {
            if (!Float.isFinite(landmarks[2*i]) || !Float.isFinite(landmarks[2*i+1])) throw new IllegalArgumentException("Invalid landmark");
            sx+=landmarks[2*i]; sy+=landmarks[2*i+1]; dx+=TEMPLATE[i][0]*2; dy+=TEMPLATE[i][1]*2;
        }
        sx/=5; sy/=5; dx/=5; dy/=5;
        double xx=0,xy=0,yy=0, ux=0,uy=0,vx=0,vy=0;
        for (int i=0;i<5;i++) {
            double x=landmarks[i*2]-sx,y=landmarks[i*2+1]-sy;
            double u=TEMPLATE[i][0]*2-dx,v=TEMPLATE[i][1]*2-dy;
            xx+=x*x; xy+=x*y; yy+=y*y; ux+=x*u; uy+=y*u; vx+=x*v; vy+=y*v;
        }
        double det=xx*yy-xy*xy;
        if (!Double.isFinite(det) || det <= 1e-9 * Math.max(1,xx*yy)) throw new IllegalArgumentException("Degenerate landmarks");
        double a=(ux*yy-uy*xy)/det, b=(uy*xx-ux*xy)/det;
        double c=(vx*yy-vy*xy)/det, d=(vy*xx-vx*xy)/det;
        double e=dx-a*sx-b*sy, f=dy-c*sx-d*sy;
        double invDet=a*d-b*c;
        if (!Double.isFinite(invDet) || Math.abs(invDet)<1e-12) throw new IllegalArgumentException("Non-invertible alignment");
        double[] fw={a,b,e,c,d,f};
        double[] inv={d/invDet,-b/invDet,(b*f-d*e)/invDet,-c/invDet,a/invDet,(c*e-a*f)/invDet};
        return new double[][] {fw,inv};
    }
    private static int pixel(int[] pixels,int width,int height,int x,int y) {
        if (x<0 || y<0 || x>=width || y>=height) return 0;
        return pixels[y*width+x];
    }
    /** Input is an unpremultiplied opaque ARGB pixel array. */
    public static Aligned prepare(int[] pixels,int width,int height,float[] landmarks) {
        return prepareInternal(pixels,width,height,landmarks,true);
    }

    /** Target video frames do not use the normalized source tensor. Avoid generating it. */
    static Aligned prepareTarget(int[] pixels,int width,int height,float[] landmarks) {
        return prepareInternal(pixels,width,height,landmarks,false);
    }

    private static Aligned prepareInternal(int[] pixels,int width,int height,float[] landmarks,boolean includeSource) {
        if (pixels == null || width <= 0 || height <= 0 || (long)width*height != pixels.length)
            throw new IllegalArgumentException("Invalid V2 image");
        double[][] matrices=affine(landmarks); double[] m=matrices[1];
        byte[] rgb=new byte[SIZE*SIZE*3];
        for (int y=0;y<SIZE;y++) for (int x=0;x<SIZE;x++) {
            // OpenCV INTER_LINEAR uses a 5-bit fractional lookup table.
            double px=m[0]*x+m[1]*y+m[2], py=m[3]*x+m[4]*y+m[5];
            long qx=Math.round(px*32), qy=Math.round(py*32);
            // For a positive power-of-two divisor, shift and low bits have
            // exactly the floorDiv/floorMod behavior even for negative values.
            int ix=(int)(qx >> 5), iy=(int)(qy >> 5);
            double fx=(qx & 31L)/32.0, fy=(qy & 31L)/32.0;
            // Load each neighbor once rather than once per color channel.
            int p00=pixel(pixels,width,height,ix,iy), p10=pixel(pixels,width,height,ix+1,iy);
            int p01=pixel(pixels,width,height,ix,iy+1), p11=pixel(pixels,width,height,ix+1,iy+1);
            int pos=(y*SIZE+x)*3;
            for (int c=0;c<3;c++) {
                int shift=16-8*c;
                double top=((p00>>>shift)&255)*(1-fx)+((p10>>>shift)&255)*fx;
                double bottom=((p01>>>shift)&255)*(1-fx)+((p11>>>shift)&255)*fx;
                rgb[pos+c]=(byte)Math.max(0,Math.min(255,(int)Math.round(top*(1-fy)+bottom*fy)));
            }
        }
        float[] target=new float[3*SIZE*SIZE];
        for(int i=0;i<SIZE*SIZE;i++) for(int c=0;c<3;c++) target[c*SIZE*SIZE+i]=(rgb[3*i+c]&255)/255f;
        int half=SIZE/2; float[] source=includeSource?new float[3*half*half]:new float[0];
        if(includeSource) for(int y=0;y<half;y++) for(int x=0;x<half;x++) for(int c=0;c<3;c++) {
            int p=(2*y*SIZE+2*x)*3+c;
            int sum=(rgb[p]&255)+(rgb[p+3]&255)+(rgb[p+SIZE*3]&255)+(rgb[p+SIZE*3+3]&255);
            // OpenCV's 2x bilinear downsample produces an 8-bit intermediate.
            float v=((sum+2)/4)/255f;
            source[c*half*half+y*half+x]=(v-MEAN[c])/STD[c];
        }
        return new Aligned(target,source,matrices[0],matrices[1]);
    }
}
