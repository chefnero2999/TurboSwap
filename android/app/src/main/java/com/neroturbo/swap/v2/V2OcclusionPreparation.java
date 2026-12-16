package com.neroturbo.swap.v2;

/**
 * Research-only adapter for an ONNX occlusion model. This class does not detect
 * occlusion itself or load a model. Target input is an original aligned V2 crop
 * in RGB NCHW, 224x224, with byte-derived [0,1] values. Output is BGR NHWC,
 * 256x256. Mask conversion yields a 224x224 protection mask (1=keep original).
 * Exact compatibility with any model/reference must be validated independently.
 */
final class V2OcclusionPreparation {
    static final int CROP = 224, MODEL = 256;
    private static final float CUBIC_A = -.75f;
    // The resize geometry is constant. Precompute it once, not once per frame.
    private static final int[][] INDICES = new int[MODEL][4];
    private static final float[][] WEIGHTS = new float[MODEL][4];
    static {
        for (int i=0; i<MODEL; i++) {
            float p = (i+.5f)*CROP/MODEL - .5f;
            int base = (int)Math.floor(p);
            for (int k=0; k<4; k++) {
                INDICES[i][k] = clamp(base+k-1, 0, CROP-1);
                WEIGHTS[i][k] = cubic(p-(base+k-1));
            }
        }
    }
    private V2OcclusionPreparation() {}

    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }
    private static float cubic(float distance) {
        float x = Math.abs(distance), x2 = x*x, x3 = x2*x;
        if (x <= 1f) return (CUBIC_A + 2f)*x3 - (CUBIC_A + 3f)*x2 + 1f;
        if (x < 2f) return CUBIC_A*x3 - 5f*CUBIC_A*x2 + 8f*CUBIC_A*x - 4f*CUBIC_A;
        return 0f;
    }
    /** Caller owns and must clear returned NHWC floats. */
    static float[] fromRgbNchw(float[] input) {
        final int plane = CROP*CROP;
        if (input == null || input.length != 3*plane) throw new IllegalArgumentException("Invalid aligned crop");
        // Convert each input channel once rather than repeatedly rounding it for
        // all cubic taps. The integer operation is identical to the old path.
        byte[] rgb = new byte[input.length];
        float[] tmp = new float[CROP*MODEL*3];
        float[] result = new float[MODEL*MODEL*3];
        try {
            for (int i=0;i<input.length;i++) {
                float v=input[i];
                if (!Float.isFinite(v) || v < 0 || v > 1) throw new IllegalArgumentException("Invalid aligned pixels");
                rgb[i]=(byte)Math.round(v*255f);
            }
            for (int y=0; y<CROP; y++) for (int x=0; x<MODEL; x++) for (int c=0; c<3; c++) {
                float sum=0;
                for (int k=0; k<4; k++) {
                    // Recover byte values because the reference resizes an 8-bit crop.
                    int sample=rgb[c*plane+y*CROP+INDICES[x][k]]&255;
                    sum+=WEIGHTS[x][k]*sample;
                }
                tmp[(y*MODEL+x)*3+c]=sum;
            }
            for (int y=0; y<MODEL; y++) for (int x=0; x<MODEL; x++) for (int c=0; c<3; c++) {
                float sum=0;
                for (int k=0; k<4; k++) sum+=WEIGHTS[y][k]*tmp[(INDICES[y][k]*MODEL+x)*3+c];
                int byteValue=clamp((int)Math.rint(sum),0,255);
                // RGB -> BGR and NCHW -> NHWC.
                result[(y*MODEL+x)*3+(2-c)]=byteValue/255f;
            }
            return result;
        } catch (Throwable t) {
            java.util.Arrays.fill(result, 0f);
            throw t;
        } finally { java.util.Arrays.fill(rgb, (byte)0); java.util.Arrays.fill(tmp, 0f); }
    }

    /** Caller owns and must clear the returned 224x224 soft protection mask. */
    static float[] rawToProtection(float[] modelOutput) {
        if (modelOutput == null || modelOutput.length != MODEL*MODEL) throw new IllegalArgumentException("Invalid occlusion output");
        for (float v:modelOutput) if (!Float.isFinite(v)) throw new IllegalArgumentException("Nonfinite occlusion output");
        float[] keep=new float[MODEL*MODEL], result=new float[CROP*CROP];
        try {
            for (int i=0; i<keep.length; i++) {
                float v=Math.max(0f,Math.min(1f,modelOutput[i]));
                keep[i]=1f-(v<.1f?0f:v);
            }
            for (int y=0; y<CROP; y++) for (int x=0; x<CROP; x++) {
                float px=(x+.5f)*MODEL/CROP-.5f, py=(y+.5f)*MODEL/CROP-.5f;
                int bx=(int)Math.floor(px), by=(int)Math.floor(py);
                float fx=px-bx, fy=py-by;
                int x0=clamp(bx,0,MODEL-1),x1=clamp(bx+1,0,MODEL-1);
                int y0=clamp(by,0,MODEL-1),y1=clamp(by+1,0,MODEL-1);
                float top=keep[y0*MODEL+x0]*(1-fx)+keep[y0*MODEL+x1]*fx;
                float bottom=keep[y1*MODEL+x0]*(1-fx)+keep[y1*MODEL+x1]*fx;
                result[y*CROP+x]=Math.max(0f,Math.min(1f,top*(1-fy)+bottom*fy));
            }
            return result;
        } catch (Throwable t) {
            java.util.Arrays.fill(result, 0f);
            throw t;
        } finally { java.util.Arrays.fill(keep, 0f); }
    }
}
