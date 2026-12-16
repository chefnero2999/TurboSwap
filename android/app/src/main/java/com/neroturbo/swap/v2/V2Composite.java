package com.neroturbo.swap.v2;

/** Experimental V2-only CPU compositing, separate from the current engine. */
public final class V2Composite {
    /** Crop resolution shared by the model tensor, the mask and this compositor. */
    static final int N=224;
    private V2Composite() {}
    public static final class Profile {
        public long rgbNs, maskNs, boundsCopyNs, warpBlendNs;
        // Filled only for explicitly requested, local-only diagnostic capture.
        boolean captureAlpha;
        float[] diagnosticAlpha;
    }
    // This face-crop edge taper is independent of video, identity and frame, so it is built
    // once. It now comes from V2MaskTaper: a ~14% of the crop smooth edge (about 31 px at
    // N=224) instead of the old 10 px hard border blurred by radius 3. The old one left a
    // near-hard seam, which is what "the face does not blend into the layer below" looked
    // like next to tools that fade roughly 17% of a 512 crop.
    private static final float[] EDGE_ALPHA = V2MaskTaper.build(N);
    /**
     * Landmarks for a face that fills the crop, used only when a saturated mask arrives with no
     * landmarks to shape it. Proportions are those of a frontal crop: eyes a third down, mouth
     * corners two thirds down, spanning roughly half the crop width each.
     */
    static float[] centredLandmarks() {
        float cx = N * 0.5f;
        return new float[] {
            cx - N * 0.16f, N * 0.36f,   // left eye
            cx + N * 0.16f, N * 0.36f,   // right eye
            cx,             N * 0.50f,   // nose
            cx - N * 0.11f, N * 0.64f,   // left mouth corner
            cx + N * 0.11f, N * 0.64f,   // right mouth corner
        };
    }

    private static int reflect101(int x, int len) {
        while(x<0 || x>=len) { if(x<0) x=-x; if(x>=len) x=2*len-x-2; }
        return x;
    }
    // The mask is binary at this stage. A sliding population count produces exactly
    // the same clipped 11-pixel windows as the old min/max implementation in O(N²).
    private static float[] morphology(float[] src, boolean dilate) {
        float[] tmp=new float[N*N],out=new float[N*N];
        for(int y=0;y<N;y++) {
            int base=y*N, count=0;
            for(int x=0;x<=5;x++) if(src[base+x]!=0f) count++;
            for(int x=0;x<N;x++) {
                int size=Math.min(N-1,x+5)-Math.max(0,x-5)+1;
                tmp[base+x]=(dilate ? count>0 : count==size)?1f:0f;
                if(x-5>=0 && src[base+x-5]!=0f) count--;
                if(x+6<N && src[base+x+6]!=0f) count++;
            }
        }
        for(int x=0;x<N;x++) {
            int count=0;
            for(int y=0;y<=5;y++) if(tmp[y*N+x]!=0f) count++;
            for(int y=0;y<N;y++) {
                int size=Math.min(N-1,y+5)-Math.max(0,y-5)+1;
                out[y*N+x]=(dilate ? count>0 : count==size)?1f:0f;
                if(y-5>=0 && tmp[(y-5)*N+x]!=0f) count--;
                if(y+6<N && tmp[(y+6)*N+x]!=0f) count++;
            }
        }
        return out;
    }
    // Input values here are binary or one box-blur pass of binary values.
    // Accumulate in double, as before, with the same reflected border.
    private static float[] blur(float[] src,int radius) {
        float[] tmp=new float[N*N],out=new float[N*N]; int size=2*radius+1;
        for(int y=0;y<N;y++) {
            int base=y*N; double sum=0;
            for(int k=-radius;k<=radius;k++) sum+=src[base+reflect101(k,N)];
            for(int x=0;x<N;x++) {
                tmp[base+x]=(float)(sum/size);
                sum-=src[base+reflect101(x-radius,N)];
                sum+=src[base+reflect101(x+radius+1,N)];
            }
        }
        for(int x=0;x<N;x++) {
            double sum=0;
            for(int k=-radius;k<=radius;k++) sum+=tmp[reflect101(k,N)*N+x];
            for(int y=0;y<N;y++) {
                out[y*N+x]=(float)(sum/size);
                sum-=tmp[reflect101(y-radius,N)*N+x];
                sum+=tmp[reflect101(y+radius+1,N)*N+x];
            }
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
    // Same interpolation and rounding as the checked samplers, for the common
    // case where all four aligned-crop neighbors are known to be in bounds.
    private static double sampleMaskInside(float[] a,int x,int y,float fx,float fy) {
        int p=y*N+x;
        return lerp(lerp(a[p],a[p+1],fx),lerp(a[p+N],a[p+N+1],fx),fy);
    }
    private static int sampleRgbInside(byte[] a,int c,int x,int y,float fx,float fy) {
        int p=c*N*N+y*N+x;
        return roundedByte(lerp(lerp(a[p]&255,a[p+1]&255,fx),
            lerp(a[p+N]&255,a[p+N+1]&255,fx),fy));
    }
    /** Full-size opaque ARGB output. forward is source-image to aligned-face 2x3. */
    public static int[] blend(int[] original,int width,int height,double[] forward,float[] image,float[] mask) {
        return blendImpl(original,width,height,forward,image,mask,true,false,null,null);
    }

    /** Optional experiment: retain small gaps present in the model mask. This is not
     * an occlusion detector and cannot protect objects the model mask does not exclude. */
    public static int[] blendPreservingMaskGaps(int[] original,int width,int height,double[] forward,float[] image,float[] mask) {
        return blendImpl(original,width,height,forward,image,mask,true,true,null,null);
    }

    /** Optional experiments. Target mouth landmarks are five-point input landmarks;
     * preservation is a geometric approximation, not mouth segmentation. */
    public static int[] blendExperimental(int[] original,int width,int height,double[] forward,float[] image,float[] mask,
                                          boolean preserveMaskGaps,float[] targetMouthLandmarks) {
        return blendImpl(original,width,height,forward,image,mask,true,preserveMaskGaps,targetMouthLandmarks,null);
    }

    /**
     * Research boundary for a separately predicted aligned-crop protection mask.
     * Protection 1 keeps original pixels; 0 allows the existing swap blend.
     * This method does not detect occluders and is not wired to the app UI.
     */
    static int[] blendWithProtection(int[] original,int width,int height,double[] forward,float[] image,float[] mask,
                                     boolean preserveMaskGaps,float[] mouth,float[] protection) {
        return blendImpl(original,width,height,forward,image,mask,true,preserveMaskGaps,mouth,null,protection);
    }

    /** Profile bounded work without changing the output pixel math. */
    static int[] blendProfiled(int[] original,int width,int height,double[] forward,float[] image,float[] mask,
                               boolean preserveMaskGaps,float[] mouth,Profile profile) {
        return blendImpl(original,width,height,forward,image,mask,true,preserveMaskGaps,mouth,profile);
    }

    /** Profile foreground protection separately from model inference; for local experiments only. */
    static int[] blendProfiledWithProtection(int[] original,int width,int height,double[] forward,float[] image,float[] mask,
                                              boolean preserveMaskGaps,float[] mouth,Profile profile,float[] protection) {
        return blendImpl(original,width,height,forward,image,mask,true,preserveMaskGaps,mouth,profile,protection);
    }

    /**
     * Mask crop from the top/bottom/left/right sliders. [cropMask] is the multiply mask from
     * {@link V2MaskCrop}, in aligned-crop space; 1 keeps, 0 drops.
     */
    static int[] blendProfiledWithCrop(int[] original,int width,int height,double[] forward,float[] image,float[] mask,
                                       boolean preserveMaskGaps,float[] mouth,Profile profile,float[] protection,float[] cropMask) {
        return blendImpl(original,width,height,forward,image,mask,true,preserveMaskGaps,mouth,profile,protection,false,cropMask,null);
    }
    /**
     * Crop and the eye/brow guard, kept as two separate multiplies.
     *
     * They used to arrive pre-multiplied into one array, so the guard was applied twice and the
     * crop lost its own values - which is how a render produced a frame that looked untouched
     * while every counter reported the face as swapped. Order between the two cannot matter:
     * both are multiply-only.
     */
    static int[] blendProfiledWithCrop(int[] original,int width,int height,double[] forward,float[] image,float[] mask,
                                       boolean preserveMaskGaps,float[] mouth,Profile profile,float[] protection,float[] cropMask,float[] eyeGuard) {
        return blendImpl(original,width,height,forward,image,mask,true,preserveMaskGaps,mouth,profile,protection,false,cropMask,eyeGuard);
    }

    static int[] blendProfiledWideMouthWithCrop(int[] original,int width,int height,double[] forward,float[] image,float[] mask,
                                                boolean preserveMaskGaps,float[] mouth,Profile profile,float[] protection,float[] cropMask) {
        return blendImpl(original,width,height,forward,image,mask,true,preserveMaskGaps,mouth,profile,protection,true,cropMask,null);
    }
    static int[] blendProfiledWideMouthWithCrop(int[] original,int width,int height,double[] forward,float[] image,float[] mask,
                                                boolean preserveMaskGaps,float[] mouth,Profile profile,float[] protection,float[] cropMask,float[] eyeGuard) {
        return blendImpl(original,width,height,forward,image,mask,true,preserveMaskGaps,mouth,profile,protection,true,cropMask,eyeGuard);
    }

    /** Wider geometric mouth preservation, not object segmentation. */
    static int[] blendProfiledWideMouth(int[] original,int width,int height,double[] forward,float[] image,float[] mask,
                                        boolean preserveMaskGaps,float[] mouth,Profile profile,float[] protection) {
        return blendImpl(original,width,height,forward,image,mask,true,preserveMaskGaps,mouth,profile,protection,true);
    }

    // Test-only reference: identical original pixel loop without region pruning.
    static int[] blendReference(int[] original,int width,int height,double[] forward,float[] image,float[] mask) {
        return blendImpl(original,width,height,forward,image,mask,false,false,null,null);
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

    private static int[] blendImpl(int[] original,int width,int height,double[] forward,float[] image,float[] mask,boolean prune,boolean preserveMaskGaps,float[] mouth,Profile profile) {
        return blendImpl(original,width,height,forward,image,mask,prune,preserveMaskGaps,mouth,profile,null);
    }

    private static int[] blendImpl(int[] original,int width,int height,double[] forward,float[] image,float[] mask,boolean prune,boolean preserveMaskGaps,float[] mouth,Profile profile,float[] protection) {
        return blendImpl(original,width,height,forward,image,mask,prune,preserveMaskGaps,mouth,profile,protection,false);
    }

    private static int[] blendImpl(int[] original,int width,int height,double[] forward,float[] image,float[] mask,boolean prune,boolean preserveMaskGaps,float[] mouth,Profile profile,float[] protection,boolean wideMouth) {
        return blendImpl(original,width,height,forward,image,mask,prune,preserveMaskGaps,mouth,profile,protection,wideMouth,null);
    }

    private static int[] blendImpl(int[] original,int width,int height,double[] forward,float[] image,float[] mask,boolean prune,boolean preserveMaskGaps,float[] mouth,Profile profile,float[] protection,boolean wideMouth,float[] crop) {
        return blendImpl(original,width,height,forward,image,mask,prune,preserveMaskGaps,mouth,profile,protection,wideMouth,crop,null);
    }
    private static int[] blendImpl(int[] original,int width,int height,double[] forward,float[] image,float[] mask,boolean prune,boolean preserveMaskGaps,float[] mouth,Profile profile,float[] protection,boolean wideMouth,float[] crop,float[] eyeGuard) {
        if(original==null || width<=0 || height<=0 || (long)width*height!=original.length || forward==null || forward.length!=6 || image==null || image.length!=3*N*N || mask==null || mask.length!=N*N)
            throw new IllegalArgumentException("Invalid V2 composite input");
        for(double f:forward) if(!Double.isFinite(f)) throw new IllegalArgumentException("Invalid V2 transform");
        if(protection!=null) {
            if(protection.length!=N*N) throw new IllegalArgumentException("Invalid V2 protection dimensions");
            for(float p:protection) if(!Float.isFinite(p) || p<0f || p>1f)
                throw new IllegalArgumentException("Invalid V2 protection confidence");
        }
        long stageStart=profile==null?0:System.nanoTime();
        byte[] rgb=new byte[image.length];
        for(int i=0;i<image.length;i++) {
            if(!Float.isFinite(image[i])) throw new IllegalArgumentException("Invalid V2 image tensor");
            rgb[i]=(byte)(int)Math.max(0,Math.min(255,image[i]*255f));
        }
        if(profile!=null) { profile.rgbNs+=System.nanoTime()-stageStart; stageStart=System.nanoTime(); }
        float[] alpha=new float[N*N];
        boolean anyMask=false, allMask=true;
        for(int p=0;p<N*N;p++) {
            if(!Float.isFinite(mask[p])) throw new IllegalArgumentException("Invalid V2 mask tensor");
            boolean covered=mask[p]>0.001f;
            anyMask|=covered; allMask&=covered;
            alpha[p]=covered?1f:0f;
        }
        // Build 115: a full mask is NOT the same as a face.
        //
        // This branch used to copy EDGE_ALPHA straight in, reasoning that morphology and blur of a
        // constant binary mask leave it constant. True, but a taper is not a mask - it is a
        // soft-edged RECTANGLE (zero at the border, 0.78 at 14% in, never 1). So whenever the
        // swapper returned a saturated mask, the composite blended a translucent rectangular patch
        // of the source photo over the target frame: visible as low-opacity source imagery across
        // the whole crop, which is the "peel-off mask / the top layer's opacity looks low" report.
        //
        // A real mask is now built in every case:
        //   - full or partial mask  -> the model's own mask, holes filled, taper as edge fade only
        //   - no usable mask        -> a feathered oval derived from the landmarks, never a square
        //   - no landmarks either   -> taper AND-ed with a centred oval, so it cannot be a rectangle
        boolean anyLandmarks = mouth!=null && mouth.length==10;
        if(allMask && !anyLandmarks) {
            // Saturated mask and nothing to shape it: fall back to a centred oval rather than the
            // rectangle. This is rare (a swapper returning a full mask must have found a face) but
            // it must not produce the rectangle if it happens.
            alpha = V2FaceOvalMask.build(N, centredLandmarks());
            for(int i=0;i<alpha.length;i++) alpha[i]*=EDGE_ALPHA[i];
        } else if(allMask) {
            // Saturated mask WITH landmarks: the oval is the shape we can justify.
            alpha = V2FaceOvalMask.build(N, mouth);
        } else if(anyMask) {
            // Unchanged by build 115 on purpose. Only the FULL-mask path above changed: the owner
            // reported source photo showing through as a translucent layer, which is the rectangle
            // that path produced. Partial masks already use the model's real face shape and look
            // correct, so touching this would be an unrequested change to working behaviour.
            // A test pins this path against the frozen reference exactly.
            float[] gapSupport=preserveMaskGaps?blur(alpha,1):null;
            alpha=blur(morphology(morphology(morphology(alpha,true),false),false),3);
            for(int i=0;i<alpha.length;i++) alpha[i]*=EDGE_ALPHA[i]*(gapSupport==null?1f:gapSupport[i]);
        }
        if(mouth!=null) {
            if(mouth.length!=10) throw new IllegalArgumentException("Five V2 landmarks required");
            for(float v:mouth) if(!Float.isFinite(v)) throw new IllegalArgumentException("Invalid landmark");
            double x1=forward[0]*mouth[6]+forward[1]*mouth[7]+forward[2];
            double y1=forward[3]*mouth[6]+forward[4]*mouth[7]+forward[5];
            double x2=forward[0]*mouth[8]+forward[1]*mouth[9]+forward[2];
            double y2=forward[3]*mouth[8]+forward[4]*mouth[9]+forward[5];
            double dx=x2-x1,dy=y2-y1,dist=Math.hypot(dx,dy);
            if(!Double.isFinite(dist) || dist<2 || dist>160) throw new IllegalArgumentException("Invalid mouth landmarks");
            double ex=dx/dist,ey=dy/dist,cx=(x1+x2)/2,cy=(y1+y2)/2;
            // Wider mode retains more of the original lower face; it can also produce
            // a visible identity/colour seam and cannot recognize foreground objects.
            double rx=dist*(wideMouth?1.05:.65),ry=dist*(wideMouth?.58:.30);
            for(int y=0;y<N;y++) for(int x=0;x<N;x++) {
                double a=x-cx,b=y-cy,u=(a*ex+b*ey)/rx,v=(-a*ey+b*ex)/ry;
                double radius=Math.sqrt(u*u+v*v);
                float support=(float)Math.max(0,Math.min(1,(radius-.70)/.30));
                alpha[y*N+x]*=support;
            }
        }
        // User mask crop (top/bottom/left/right): a multiply, applied last so it can trim
        // whatever the model mask and the mouth preservation produced. See V2MaskCrop.
        if(crop!=null) {
            if(crop.length!=N*N) throw new IllegalArgumentException("Invalid V2 mask crop");
            for(int i=0;i<alpha.length;i++) alpha[i]*=crop[i];
        }
        // Brows, lashes and the eye band go back to the target frame. A separate multiply, after
        // the crop - folding the two together is what made the guard apply twice.
        if(eyeGuard!=null) {
            if(eyeGuard.length!=N*N) throw new IllegalArgumentException("Invalid V2 eye guard");
            for(int i=0;i<alpha.length;i++) alpha[i]*=eyeGuard[i];
        }
        if(profile!=null) {
            if(profile.captureAlpha) profile.diagnosticAlpha=alpha.clone();
            profile.maskNs+=System.nanoTime()-stageStart; stageStart=System.nanoTime();
        }
        // All output alpha is zero; clone without traversing the image. Input,
        // image/mask, protection and optional mouth validation still ran above.
        if(!anyMask) {
            long copyStart=profile==null?0:System.nanoTime();
            int[] unchanged=original.clone();
            if(profile!=null) profile.boundsCopyNs+=System.nanoTime()-copyStart;
            return unchanged;
        }
        int[] region=prune?bounds(width,height,forward):null;
        int[] result=region==null?new int[original.length]:original.clone();
        int left=region==null?0:region[0],top=region==null?0:region[1];
        int right=region==null?width:region[2],bottom=region==null?height:region[3];
        if(profile!=null) { profile.boundsCopyNs+=System.nanoTime()-stageStart; stageStart=System.nanoTime(); }
        for(int y=top;y<bottom;y++) for(int x=left;x<right;x++) {
            double px=forward[0]*x+forward[1]*y+forward[2],py=forward[3]*x+forward[4]*y+forward[5];
            long qx=Math.round(px*32),qy=Math.round(py*32);
            // For positive power-of-two 32, arithmetic shift and low bits are exactly
            // floorDiv/floorMod for signed longs, including negative coordinates.
            int ix=(int)(qx >> 5),iy=(int)(qy >> 5);
            if(ix < -1 || iy < -1 || ix >= N || iy >= N) { result[y*width+x]=original[y*width+x]; continue; }
            float fx=(qx & 31L)/32f,fy=(qy & 31L)/32f;
            boolean inside=ix>=0 && iy>=0 && ix<N-1 && iy<N-1;
            double a=inside?sampleMaskInside(alpha,ix,iy,fx,fy):sampleMask(alpha,ix,iy,fx,fy);
            // Sample the protection separately after the face mask has been processed,
            // so face-mask morphology cannot erase a foreground hole.
            if(protection!=null) a*=1.0-(inside?sampleMaskInside(protection,ix,iy,fx,fy):sampleMask(protection,ix,iy,fx,fy));
            int orig=original[y*width+x];
            if(a==0.0) { result[y*width+x]=orig; continue; }
            if(a==1.0) {
                int red=inside?sampleRgbInside(rgb,0,ix,iy,fx,fy):sampleRgb(rgb,0,ix,iy,fx,fy);
                int green=inside?sampleRgbInside(rgb,1,ix,iy,fx,fy):sampleRgb(rgb,1,ix,iy,fx,fy);
                int blue=inside?sampleRgbInside(rgb,2,ix,iy,fx,fy):sampleRgb(rgb,2,ix,iy,fx,fy);
                result[y*width+x]=(orig & 0xff000000)|(red<<16)|(green<<8)|blue;
                continue;
            }
            int out=(orig & 0xff000000);
            for(int c=0;c<3;c++) {
                int shift=16-8*c,base=(orig>>>shift)&255;
                int swapped=inside?sampleRgbInside(rgb,c,ix,iy,fx,fy):sampleRgb(rgb,c,ix,iy,fx,fy);
                int mix=(int)Math.max(0,Math.min(255,swapped*a+base*(1-a)));
                out|=mix<<shift;
            }
            result[y*width+x]=out;
        }
        if(profile!=null) profile.warpBlendNs+=System.nanoTime()-stageStart;
        return result;
    }
}
