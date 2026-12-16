package com.neroturbo.swap.v2;

import ai.onnxruntime.OrtException;
import java.util.Arrays;

/**
 * Isolated V2 still-image pipeline for development, with supplied five-point
 * landmarks and trusted local model paths. Used by the separate V2 photo and
 * video jobs; no input media is stored by this class. Not approved for release.
 */
public final class V2StillPipeline implements AutoCloseable {
    private final V2TensorRuntime runtime;
    private final boolean preserveMaskGaps;
    private final boolean preserveTargetMouth;
    /** Default on: colour-matching is a correction, not an experiment. */
    private final boolean colorMatch;
    /** Colour-match outcome of the most recent frame. Diagnostics only; never changes the output. */
    private V2ColorMatch.Stats lastColorStats = new V2ColorMatch.Stats();
    public V2ColorMatch.Stats lastColorStats() { return lastColorStats; }
    private final boolean wideTargetMouth;
    // Face-mask crop, from the top/bottom/left/right sliders: percent of the aligned crop
    // removed from each side, and the multiply mask that does it. Built once in
    // withMaskCrop() and then immutable, so frames can read it without synchronisation.
    private final float cropTop, cropBottom, cropLeft, cropRight;
    private final float[] cropMask;
    /** Brows and lashes handed back to the target frame. Null means "guard off". */
    private final float[] eyeGuardMask;
    private final V2OcclusionRuntime foreground;
    private V2StillPipeline(V2TensorRuntime runtime,boolean preserveMaskGaps,boolean preserveTargetMouth,boolean wideTargetMouth,V2OcclusionRuntime foreground) {
        this(runtime,preserveMaskGaps,preserveTargetMouth,wideTargetMouth,foreground,true);
    }
    private V2StillPipeline(V2TensorRuntime runtime,boolean preserveMaskGaps,boolean preserveTargetMouth,boolean wideTargetMouth,V2OcclusionRuntime foreground,boolean colorMatch) {
        // No crop: delegate so the crop fields are assigned in exactly one place.
        this(runtime,preserveMaskGaps,preserveTargetMouth,wideTargetMouth,foreground,colorMatch,0f,0f,0f,0f,null,null);
    }
    private V2StillPipeline(V2TensorRuntime runtime,boolean preserveMaskGaps,boolean preserveTargetMouth,boolean wideTargetMouth,V2OcclusionRuntime foreground,
                            boolean colorMatch,float cropTop,float cropBottom,float cropLeft,float cropRight,float[] cropMask,float[] eyeGuardMask) {
        this.runtime=runtime; this.preserveMaskGaps=preserveMaskGaps; this.preserveTargetMouth=preserveTargetMouth; this.wideTargetMouth=wideTargetMouth; this.foreground=foreground; this.colorMatch=colorMatch;
        this.cropTop=cropTop; this.cropBottom=cropBottom; this.cropLeft=cropLeft; this.cropRight=cropRight; this.cropMask=cropMask;
        this.eyeGuardMask=eyeGuardMask;
    }

    public static final class Result {
        public final int[] pixelsArgb;
        public final double alignmentMs, inferenceMs, compositeMs;
        public final double protectionPrepareMs, protectionInferenceMs, protectionPostMs;
        public final long compositeRgbNs, compositeMaskNs, compositeCopyNs, compositeWarpNs;
        private Result(int[] pixels,double alignmentMs,double inferenceMs,double compositeMs,V2Composite.Profile profile,
                       double protectionPrepareMs,double protectionInferenceMs,double protectionPostMs) {
            pixelsArgb=pixels; this.alignmentMs=alignmentMs; this.inferenceMs=inferenceMs; this.compositeMs=compositeMs;
            this.protectionPrepareMs=protectionPrepareMs; this.protectionInferenceMs=protectionInferenceMs; this.protectionPostMs=protectionPostMs;
            compositeRgbNs=profile.rgbNs; compositeMaskNs=profile.maskNs; compositeCopyNs=profile.boundsCopyNs; compositeWarpNs=profile.warpBlendNs;
        }
    }
    public static V2StillPipeline open(String identityPath,String predictorPath,String swapPath,int threads) throws OrtException {
        return open(identityPath,predictorPath,swapPath,threads,false,false);
    }
    public static V2StillPipeline open(String identityPath,String predictorPath,String swapPath,int threads,boolean preserveMaskGaps,boolean preserveTargetMouth) throws OrtException {
        return open(identityPath,predictorPath,swapPath,threads,preserveMaskGaps,preserveTargetMouth,false);
    }
    /**
     * Same pipeline with the face-mask crop applied: the desktop-masker behaviour of pulling
     * the bottom slider down so the mouth and chin are simply not rendered by the swap.
     *
     * A copy is returned rather than the receiver being mutated, because frame callbacks can
     * be holding the runtime; both instances share it and closing either closes it, which is
     * already how the app's job classes behave. The crop mask is geometry only, so it is built
     * here once instead of per frame.
     */
    public V2StillPipeline withMaskCrop(float top,float bottom,float left,float right) {
        V2MaskCrop.Result crop=V2MaskCrop.build(V2Composite.N,top,bottom,left,right);
        return new V2StillPipeline(runtime,preserveMaskGaps,preserveTargetMouth,wideTargetMouth,foreground,
                colorMatch,top,bottom,left,right,crop.mask,eyeGuardMask);
    }
    /**
     * Hands the brows, lashes and eye band back to the target frame. Same immutable-copy
     * contract as {@link #withMaskCrop}: geometry only, built once per job, safe to read from
     * frame callbacks. Combining with the crop is order-independent because both are
     * multiplies.
     */
    public V2StillPipeline withEyeGuard(boolean enabled) {
        V2EyeBandMask.Result guard=V2EyeBandMask.build(V2Composite.N,enabled);
        if(V2EyeBandMask.isNoop(guard.mask)) return this;
        // Multiply into the existing crop rather than adding a fifth mask path through the
        // compositor: both are multiply-only geometry, and one array keeps the per-frame
        // composite loop exactly as it was. Built once here, then immutable.
        // Keep the two masks separate. They used to be pre-multiplied into the crop field, and
        // then `effectiveCrop()` handed that product to the compositor as the crop - so the
        // guard was applied twice and the crop lost its own values. Both are plain multiplies,
        // so the compositor can do them in sequence without any change to the pixel math.
        return new V2StillPipeline(runtime,preserveMaskGaps,preserveTargetMouth,wideTargetMouth,foreground,
                colorMatch,cropTop,cropBottom,cropLeft,cropRight,cropMask,guard.mask);
    }
    /** Reporting only. */
    public boolean eyeGuardEnabled() { return eyeGuardMask != null; }
    /** The mask the compositor multiplies: the crop alone, or null. */
    private float[] effectiveCrop() { return cropMask; }
    /** The eye/brow band, multiplied after the crop. Null means the guard is off. */
    private float[] effectiveEyeGuard() { return eyeGuardMask; }
    /** Reporting only: the crop as the sliders read it, or null when the crop is off. */
    public String maskCropDescription() {
        return V2MaskCrop.describe(cropTop,cropBottom,cropLeft,cropRight);
    }

    public static V2StillPipeline open(String identityPath,String predictorPath,String swapPath,int threads,boolean preserveMaskGaps,boolean preserveTargetMouth,boolean wideTargetMouth) throws OrtException {
        return open(identityPath,predictorPath,swapPath,threads,preserveMaskGaps,preserveTargetMouth,wideTargetMouth,true);
    }
    /** [colorMatch] exists so the correction can be switched off and measured against. */
    public static V2StillPipeline open(String identityPath,String predictorPath,String swapPath,int threads,boolean preserveMaskGaps,boolean preserveTargetMouth,boolean wideTargetMouth,boolean colorMatch) throws OrtException {
        return new V2StillPipeline(V2TensorRuntime.open(identityPath,predictorPath,swapPath,threads),preserveMaskGaps,preserveTargetMouth,wideTargetMouth,null,colorMatch);
    }
    /** Research-only; verified local path is supplied by caller. Not yet exposed in the app. */
    static V2StillPipeline openWithProtection(String identityPath,String predictorPath,String swapPath,String protectionPath,
                                              int threads,boolean preserveMaskGaps,boolean preserveTargetMouth) throws OrtException {
        V2TensorRuntime swap=V2TensorRuntime.open(identityPath,predictorPath,swapPath,threads);
        try { return new V2StillPipeline(swap,preserveMaskGaps,preserveTargetMouth,false,V2OcclusionRuntime.open(protectionPath,threads)); }
        catch (Throwable t) { swap.close(); throw t; }
    }
    public synchronized V2TensorRuntime.PrepareTiming prepareSource(int[] argb,int width,int height,float[] landmarks) throws OrtException {
        // Clear the old identity even when alignment itself rejects the new source.
        runtime.clearIdentity();
        V2Alignment.Aligned a=V2Alignment.prepare(argb,width,height,landmarks);
        try { return runtime.prepare(a.sourceRgbNchw); }
        finally { Arrays.fill(a.sourceRgbNchw,0f); Arrays.fill(a.targetRgbNchw,0f); }
    }
    /** Experimental multi-source identity fusion. Caller retains and clears the input images. */
    public synchronized V2TensorRuntime.PrepareTiming prepareSourcesExperimental(int[][] images,int[] widths,int[] heights,float[][] landmarks) throws OrtException {
        runtime.clearIdentity();
        if(images==null || widths==null || heights==null || landmarks==null || images.length<1 || images.length>4 ||
            widths.length!=images.length || heights.length!=images.length || landmarks.length!=images.length)
            throw new IllegalArgumentException("One to four V2 sources required");
        if(images.length==1) return prepareSource(images[0],widths[0],heights[0],landmarks[0]);
        float[][] sources=new float[images.length][];
        try {
            for(int i=0;i<images.length;i++) {
                V2Alignment.Aligned aligned=V2Alignment.prepare(images[i],widths[i],heights[i],landmarks[i]);
                sources[i]=aligned.sourceRgbNchw;
                Arrays.fill(aligned.targetRgbNchw,0f);
            }
            return runtime.prepareManyExperimental(sources);
        } finally { for(float[] source:sources) if(source!=null) Arrays.fill(source,0f); }
    }
    /** Prepare already aligned, caller-owned source tensors; caller must clear them. */
    public synchronized V2TensorRuntime.PrepareTiming prepareAlignedSources(float[][] sources) throws OrtException {
        runtime.clearIdentity();
        if(sources==null || sources.length<1) throw new IllegalArgumentException("At least one V2 source is required");
        return sources.length==1 ? runtime.prepare(sources[0]) : runtime.prepareManyExperimental(sources);
    }
    /** Loader transfers each tensor to the runtime, which clears it before loading the next. */
    public synchronized V2TensorRuntime.PrepareTiming prepareStreamingSources(int count,V2TensorRuntime.SourceLoader loader) throws OrtException {
        return runtime.prepareStreaming(count,loader);
    }
    public synchronized Result swapTarget(int[] argb,int width,int height,float[] landmarks) throws OrtException {
        return swapTargetInternal(argb,width,height,landmarks,0L,null);
    }
    /** Explicit one-frame diagnostic; callback runs synchronously and must not retain arrays.
     * No images are written to disk. PTS is supplied by the caller in microseconds.
     * Not wired into the UI; callers must obtain user consent and minimize exposure.
     */
    public synchronized Result swapTargetWithDiagnostics(int[] argb,int width,int height,float[] landmarks,
                                                          long presentationTimeUs,V2FrameDiagnostics.Listener listener) throws OrtException {
        if(listener==null) throw new IllegalArgumentException("Diagnostic listener required");
        V2FrameDiagnostics.validateFrameSize(width,height);
        return swapTargetInternal(argb,width,height,landmarks,presentationTimeUs,listener);
    }
    private Result swapTargetInternal(int[] argb,int width,int height,float[] landmarks,long presentationTimeUs,
                                      V2FrameDiagnostics.Listener listener) throws OrtException {
        long t=System.nanoTime();
        V2Alignment.Aligned a=V2Alignment.prepareTarget(argb,width,height,landmarks);
        double alignMs=(System.nanoTime()-t)/1_000_000.0;
        V2TensorRuntime.Frame frame=null;
        float[] matched=null;
        V2OcclusionRuntime.Result foregroundResult=null;
        final V2ColorMatch.Stats colorStats=new V2ColorMatch.Stats();
        V2Composite.Profile profile=new V2Composite.Profile();
        profile.captureAlpha=listener!=null;
        try {
            frame=runtime.swap(a.targetRgbNchw);
            if(foreground!=null) foregroundResult=foreground.infer(a.targetRgbNchw);
            t=System.nanoTime();
            // Match the swapped face's colour to the face already in this frame before it is
            // pasted in. Without this the crop keeps the source photo's lighting and the blend
            // edge is the only thing tying it to the target, which is what reads as a mask.
            matched = frame.imageRgbNchw;
            if(colorMatch) {
                try {
                    // The stats are kept, not discarded: a clamped gain or a skipped correction is
                    // the difference between "the seam is gone" and "the seam is still there but
                    // nothing says why". Reported through the frame's own diagnostics.
                    matched = V2ColorMatch.match(argb,width,height,frame.imageRgbNchw,frame.mask,colorStats);
                } catch(RuntimeException e) {
                    // A colour correction is a polish step, never a reason to lose the frame.
                    matched = frame.imageRgbNchw;
                }
            }
            float[] mouth = preserveTargetMouth?landmarks:null;
            float[] protection = foregroundResult==null?null:foregroundResult.protection;
            // Crop-aware overloads only differ by the extra multiply; with no crop set they
            // are the same call as before.
            boolean wide=wideTargetMouth && mouth!=null;
            int[] result;
            final float[] crop=effectiveCrop();
            final float[] guard=effectiveEyeGuard();
            if(crop==null && guard==null) {
                result=wide
                    ? V2Composite.blendProfiledWideMouth(argb,width,height,a.forward,matched,frame.mask,preserveMaskGaps,mouth,profile,protection)
                    : V2Composite.blendProfiledWithProtection(argb,width,height,a.forward,matched,frame.mask,preserveMaskGaps,mouth,profile,protection);
            } else {
                result=wide
                    ? V2Composite.blendProfiledWideMouthWithCrop(argb,width,height,a.forward,matched,frame.mask,preserveMaskGaps,mouth,profile,protection,crop,guard)
                    : V2Composite.blendProfiledWithCrop(argb,width,height,a.forward,matched,frame.mask,preserveMaskGaps,mouth,profile,protection,crop,guard);
            }
            double compositeMs=(System.nanoTime()-t)/1_000_000.0;
            if(listener!=null) {
                try (V2FrameDiagnostics snapshot=V2FrameDiagnostics.capture(width,height,presentationTimeUs,
                        argb,landmarks,a.forward,a.targetRgbNchw,frame.imageRgbNchw,frame.mask,
                        profile.diagnosticAlpha,protection,result,preserveMaskGaps,preserveTargetMouth,wideTargetMouth)) {
                    listener.onFrame(snapshot);
                }
            }
            lastColorStats = colorStats;
            return new Result(result,alignMs,frame.swapMs,compositeMs,profile,
                foregroundResult==null?0:foregroundResult.prepareMs,foregroundResult==null?0:foregroundResult.inferenceMs,
                foregroundResult==null?0:foregroundResult.postprocessMs);
        } finally {
            Arrays.fill(a.sourceRgbNchw,0f); Arrays.fill(a.targetRgbNchw,0f);
            if(frame!=null) { Arrays.fill(frame.imageRgbNchw,0f); Arrays.fill(frame.mask,0f); }
            // matched may be its own array; never leave corrected face pixels in memory.
            if(matched!=null && (frame==null || matched!=frame.imageRgbNchw)) Arrays.fill(matched,0f);
            if(foregroundResult!=null) foregroundResult.close();
            if(profile.diagnosticAlpha!=null) Arrays.fill(profile.diagnosticAlpha,0f);
        }
    }
    /** One-way video-only memory experiment; new sources require a new pipeline. */
    public synchronized void releasePreparationSessions() throws OrtException { runtime.releasePreparationSessions(); }
    public synchronized void clearSource() { runtime.clearIdentity(); }
    @Override public synchronized void close() {
        try { if(foreground!=null) foreground.close(); }
        catch(OrtException e) { throw new IllegalStateException("Could not close protection runtime",e); }
        finally { runtime.close(); }
    }
}
