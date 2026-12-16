package com.neroturbo.swap.v2;

/** Experimental V2-only CPU compositing, separate from the current engine. */
final class V2CompositeLegacyReference {
    private static final int N=224;
    private V2CompositeLegacyReference() {}
    private static int reflect101(int x, int len) {
        while(x<0 || x>=len) { if(x<0) x=-x; if(x>=len) x=2*len-x-2; }
        return x;
    }
    // Binary square morphology; separability preserves the same square kernel.
    private static float[] morphology(float[] src, boolean dilate) {
        float[] tmp=new float[N*N],out=new float[N*N];
        for(int y=0;y<N;y++) for(int x=0;x<N;x++) {
            float v=dilate?0:1;
            for(int k=-5;k<=5;k++) if(x+k>=0 && x+k<N) v=dilate?Math.max(v,src[y*N+x+k]):Math.min(v,src[y*N+x+k]);
            tmp[y*N+x]=v;
        }
        for(int y=0;y<N;y++) for(int x=0;x<N;x++) {
            float v=dilate?0:1;
            for(int k=-5;k<=5;k++) if(y+k>=0 && y+k<N) v=dilate?Math.max(v,tmp[(y+k)*N+x]):Math.min(v,tmp[(y+k)*N+x]);
            out[y*N+x]=v;
        }
        return out;
    }
    private static float[] blur(float[] src,int radius) {
        float[] tmp=new float[N*N],out=new float[N*N]; int size=2*radius+1;
        for(int y=0;y<N;y++) for(int x=0;x<N;x++) {
            double sum=0; for(int k=-radius;k<=radius;k++) sum+=src[y*N+reflect101(x+k,N)];
            tmp[y*N+x]=(float)(sum/size);
        }
        for(int y=0;y<N;y++) for(int x=0;x<N;x++) {
            double sum=0; for(int k=-radius;k<=radius;k++) sum+=tmp[reflect101(y+k,N)*N+x];
            out[y*N+x]=(float)(sum/size);
        }
        return out;
    }
    private static float value(float[] a,int x,int y) { return x<0||y<0||x>=N||y>=N?0:a[y*N+x]; }
    private static int rgb(byte[] a,int plane,int x,int y) { return x<0||y<0||x>=N||y>=N?0:a[plane*N*N+y*N+x]&255; }
    private static float lerp(float a,float b,float f) { return a+(b-a)*f; }
    private static int roundedByte(double x) { return (int)Math.max(0,Math.min(255,Math.round(x))); }
    private static double sampleMask(float[] a,int x,int y,float fx,float fy) {
        return lerp(lerp(value(a,x,y),value(a,x+1,y),fx),lerp(value(a,x,y+1),value(a,x+1,y+1),fx),fy);
    }
    private static int sampleRgb(byte[] a,int c,int x,int y,float fx,float fy) {
        return roundedByte(lerp(lerp(rgb(a,c,x,y),rgb(a,c,x+1,y),fx),lerp(rgb(a,c,x,y+1),rgb(a,c,x+1,y+1),fx),fy));
    }
    /** Full-size opaque ARGB output. forward is source-image to aligned-face 2x3. */
    public static int[] blend(int[] original,int width,int height,double[] forward,float[] image,float[] mask) {
        return blendImpl(original,width,height,forward,image,mask,true);
    }

    // Test-only reference: identical original pixel loop without region pruning.
    static int[] blendReference(int[] original,int width,int height,double[] forward,float[] image,float[] mask) {
        return blendImpl(original,width,height,forward,image,mask,false);
    }

    /** Conservative bounds for the bilinear support, or null if numerically unsafe. */
    private static int[] bounds(int width,int height,double[] m) {
        double det=m[0]*m[4]-m[1]*m[3];
        if(!Double.isFinite(det) || Math.abs(det)<1e-6) return null;
        // The legacy sampler narrows to int after a 5-bit quantization. Avoid pruning
        // when narrowing might wrap or an extreme transform makes inversion unreliable.
        for(int y:new int[]{0,height-1}) for(int x:new int[]{0,width-1}) {
            double px=m[0]*x+m[1]*y+m[2], py=m[3]*x+m[4]*y+m[5];
            if(!Double.isFinite(px) || !Double.isFinite(py) || Math.abs(px)>1e7 || Math.abs(py)>1e7) return null;
        }
        double minX=Double.POSITIVE_INFINITY,minY=Double.POSITIVE_INFINITY;
        double maxX=Double.NEGATIVE_INFINITY,maxY=Double.NEGATIVE_INFINITY;
        // Bilinear support fits within [-1,224); widen by a full pixel plus four
        // source pixels to cover quantization and floating-point inversion errors.
        for(double v:new double[]{-2.0,225.0}) for(double u:new double[]{-2.0,225.0}) {
            double dx=u-m[2],dy=v-m[5];
            double x=(m[4]*dx-m[1]*dy)/det, y=(-m[3]*dx+m[0]*dy)/det;
            if(!Double.isFinite(x) || !Double.isFinite(y) || Math.abs(x)>1e12 || Math.abs(y)>1e12) return null;
            minX=Math.min(minX,x); maxX=Math.max(maxX,x);
            minY=Math.min(minY,y); maxY=Math.max(maxY,y);
        }
        int left=(int)Math.max(0,Math.min(width,Math.floor(minX)-4));
        int top=(int)Math.max(0,Math.min(height,Math.floor(minY)-4));
        int right=(int)Math.max(0,Math.min(width,Math.ceil(maxX)+5));
        int bottom=(int)Math.max(0,Math.min(height,Math.ceil(maxY)+5));
        return new int[]{left,top,right,bottom};
    }

    private static int[] blendImpl(int[] original,int width,int height,double[] forward,float[] image,float[] mask,boolean prune) {
        if(original==null || width<=0 || height<=0 || (long)width*height!=original.length || forward==null || forward.length!=6 || image==null || image.length!=3*N*N || mask==null || mask.length!=N*N)
            throw new IllegalArgumentException("Invalid V2 composite input");
        for(double f:forward) if(!Double.isFinite(f)) throw new IllegalArgumentException("Invalid V2 transform");
        byte[] rgb=new byte[image.length];
        for(int i=0;i<image.length;i++) {
            if(!Float.isFinite(image[i])) throw new IllegalArgumentException("Invalid V2 image tensor");
            rgb[i]=(byte)(int)Math.max(0,Math.min(255,image[i]*255f));
        }
        float[] alpha=new float[N*N];
        for(int y=0;y<N;y++) for(int x=0;x<N;x++) {
            int p=y*N+x;
            if(!Float.isFinite(mask[p])) throw new IllegalArgumentException("Invalid V2 mask tensor");
            alpha[p]=mask[p]>0.001f?1:0;

        }
        alpha=blur(morphology(morphology(morphology(alpha,true),false),false),3);
        // Shares the production taper (see V2CompositePreEdgeReference for the same note).
        float[] edge=V2MaskTaper.build(N);
        for(int i=0;i<alpha.length;i++) alpha[i]*=edge[i];
        int[] region=prune?bounds(width,height,forward):null;
        int[] result=region==null?new int[original.length]:original.clone();
        int left=region==null?0:region[0],top=region==null?0:region[1];
        int right=region==null?width:region[2],bottom=region==null?height:region[3];
        for(int y=top;y<bottom;y++) for(int x=left;x<right;x++) {
            double px=forward[0]*x+forward[1]*y+forward[2],py=forward[3]*x+forward[4]*y+forward[5];
            long qx=Math.round(px*32),qy=Math.round(py*32);
            int ix=(int)Math.floorDiv(qx,32),iy=(int)Math.floorDiv(qy,32);
            if(ix < -1 || iy < -1 || ix >= N || iy >= N) { result[y*width+x]=original[y*width+x]; continue; }
            float fx=Math.floorMod(qx,32)/32f,fy=Math.floorMod(qy,32)/32f;
            double a=sampleMask(alpha,ix,iy,fx,fy); int orig=original[y*width+x];
            int out=(orig & 0xff000000);
            for(int c=0;c<3;c++) {
                int shift=16-8*c,base=(orig>>>shift)&255;
                int swapped=sampleRgb(rgb,c,ix,iy,fx,fy);
                int mix=(int)Math.max(0,Math.min(255,swapped*a+base*(1-a)));
                out|=mix<<shift;
            }
            result[y*width+x]=out;
        }
        return result;
    }
}
