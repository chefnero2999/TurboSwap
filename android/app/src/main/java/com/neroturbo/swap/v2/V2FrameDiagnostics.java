package com.neroturbo.swap.v2;

import java.util.Arrays;

/**
 * One explicit, in-memory view of matched stages of a single swap. RGB tensors
 * are planar 224x224 in [0,1]; modelImage is the model's target-mixed output,
 * not necessarily a pure generated face. processedAlpha is the aligned alpha
 * before foreground protection is applied during warp. The optional protection
 * signal is included separately. All arrays are owned by this object and zeroed
 * when closed; no files are created. A callback must not retain any arrays or
 * make uncontrolled copies. This is a diagnostic primitive, not an app feature.
 */
public final class V2FrameDiagnostics implements AutoCloseable {
    private static final int N=V2Alignment.SIZE;
    // Bound the two full-resolution copies to 32 MiB plus small crop buffers.
    private static final long MAX_PIXELS=4_194_304L;
    public interface Listener { void onFrame(V2FrameDiagnostics frame); }
    public final int width,height;
    public final long presentationTimeUs;
    public final boolean preserveMaskGaps,preserveTargetMouth,wideTargetMouth;
    public final int[] originalArgb,compositeArgb;
    public final float[] landmarks,alignedTargetRgb,modelImageRgb,rawMask,processedAlpha,protection;
    public final double[] forward;
    private boolean closed;

    static void validateFrameSize(int width,int height) {
        if(width<=0 || height<=0 || (long)width*height>MAX_PIXELS)
            throw new IllegalArgumentException("Diagnostic frame size exceeds memory limit");
    }
    static V2FrameDiagnostics capture(int width,int height,long pts,int[] original,float[] points,double[] transform,
            float[] aligned,float[] model,float[] mask,float[] alpha,float[] protection,int[] composite,
            boolean gaps,boolean mouth,boolean wide) {
        validateFrameSize(width,height);
        if(original==null || original.length!=(long)width*height || composite==null || composite.length!=original.length ||
           points==null || points.length!=10 || transform==null || transform.length!=6 ||
           aligned==null || aligned.length!=3*N*N || model==null || model.length!=3*N*N ||
           mask==null || mask.length!=N*N || alpha==null || alpha.length!=N*N ||
           (protection!=null && protection.length!=N*N))
            throw new IllegalArgumentException("Invalid diagnostic stages");
        return new V2FrameDiagnostics(width,height,pts,original,points,transform,aligned,model,mask,alpha,protection,composite,gaps,mouth,wide);
    }
    private V2FrameDiagnostics(int w,int h,long pts,int[] original,float[] points,double[] transform,
            float[] aligned,float[] model,float[] mask,float[] alpha,float[] guard,int[] composite,
            boolean gaps,boolean mouth,boolean wide) {
        width=w; height=h; presentationTimeUs=pts;
        preserveMaskGaps=gaps; preserveTargetMouth=mouth; wideTargetMouth=wide;
        originalArgb=original.clone(); compositeArgb=composite.clone(); landmarks=points.clone(); forward=transform.clone();
        alignedTargetRgb=aligned.clone(); modelImageRgb=model.clone(); rawMask=mask.clone(); processedAlpha=alpha.clone();
        protection=guard==null?null:guard.clone();
    }
    @Override public void close() {
        if(closed) return;
        closed=true;
        Arrays.fill(originalArgb,0); Arrays.fill(compositeArgb,0); Arrays.fill(landmarks,0f);
        Arrays.fill(forward,0d); Arrays.fill(alignedTargetRgb,0f); Arrays.fill(modelImageRgb,0f);
        Arrays.fill(rawMask,0f); Arrays.fill(processedAlpha,0f);
        if(protection!=null) Arrays.fill(protection,0f);
    }
}
