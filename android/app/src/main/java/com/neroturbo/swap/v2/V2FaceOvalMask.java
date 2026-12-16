package com.neroturbo.swap.v2;

import java.util.Arrays;

/**
 * The face-shaped alpha used when the swapper returns a saturated (or unusable) mask.
 *
 * Why this exists. {@link V2Composite} used to short-circuit a full mask to
 * {@link V2MaskTaper} alone, on the theory that "morphology and blur of a constant binary mask
 * remain that constant". They do, but a taper is not a mask. It is a soft-edged RECTANGLE: zero at
 * the crop border, 0.78 at 14% in, never 1. That meant the composite blended a translucent
 * rectangular patch of the SOURCE PHOTO over the target frame, strongest in the middle and still
 * nearly 80% opaque at the face edge - the owner's report, over about thirty builds, of "the top
 * layer looks like its opacity is set low, I can see it right away", and of the result looking
 * like a peel-off mask.
 *
 * A face is not a rectangle. When the model hands us nothing usable, the honest fallback is the
 * shape we can actually justify: an oval spanning the landmarks we already have (eyes, nose,
 * mouth corners) slightly enlarged to cover forehead, cheeks and chin, faded at its own edge.
 *
 * Everything outside that oval is exactly zero, which is what keeps source photo off the
 * background, the hair and the clothes.
 */
public final class V2FaceOvalMask {
    private V2FaceOvalMask() {}

    /** Fraction of the half-axis that fades. Matches V2MaskTaper's documented 14%. */
    public static final float DEFAULT_FEATHER = V2MaskTaper.DEFAULT_INSET;

    /**
     * Build a feathered oval from five landmarks, in crop-normalised space.
     *
     * @param side    crop resolution (224)
     * @param mouth   ten floats: left eye (0,1), right eye (2,3), nose (4,5),
     *                left mouth corner (6,7), right mouth corner (8,9)
     * @param feather fraction of the half-axis faded at the edge, 0..0.45
     * @return side*side alpha, 0 outside the oval, 1 in its core
     */
    public static float[] build(int side, float[] mouth, float feather) {
        if (side < 2) throw new IllegalArgumentException("Side too small for a face oval");
        if (mouth == null || mouth.length != 10) throw new IllegalArgumentException("Five landmarks required");
        if (!Float.isFinite(feather) || feather <= 0f || feather > 0.45f)
            throw new IllegalArgumentException("Feather out of range");
        for (float v : mouth) if (!Float.isFinite(v)) throw new IllegalArgumentException("Invalid landmark");

        // Size the oval on inter-ocular distance (IOD), the standard reference for face scale.
        // The eye corners and mouth corners span only the middle of a face, so deriving the size
        // from the landmark bounding box alone gives an oval far too small to cover forehead,
        // cheeks and chin. IOD is stable under expression and head pose, unlike the mouth-corner
        // span, which collapses when the subject talks.
        float eyeLx = mouth[0], eyeLy = mouth[1], eyeRx = mouth[2], eyeRy = mouth[3];
        float iod = (float) Math.hypot(eyeRx - eyeLx, eyeRy - eyeLy);
        if (iod < 1e-3f) iod = side * 0.32f;                  // degenerate landmarks: assume typical

        // A frontal face oval is roughly 2.2 IOD wide and 2.9 IOD tall.
        float halfX = iod * 1.10f;
        float halfY = iod * 1.45f;

        // Centre: x midway between the eyes, y a little below the eye line - the face centre sits
        // between the eyes and the mouth, not on either.
        float eyeMidY = (eyeLy + eyeRy) * 0.5f;
        float mouthMidY = (mouth[7] + mouth[9]) * 0.5f;
        float cx = (eyeLx + eyeRx) * 0.5f;
        float cy = eyeMidY + 0.45f * (mouthMidY - eyeMidY);

        int ramp = Math.max(1, Math.round(Math.min(halfX, halfY) * feather));
        float[] out = new float[side * side];
        for (int y = 0; y < side; y++) {
            float dy = (y - cy) / halfY;
            for (int x = 0; x < side; x++) {
                float dx = (x - cx) / halfX;
                // Normalised radial distance: 1 on the oval boundary, <1 inside.
                float r = (float) Math.sqrt(dx * dx + dy * dy);
                if (r >= 1f) continue;                        // outside: exactly zero
                // Distance from the boundary, in pixels, so the feather is a real pixel width.
                float edgePx = (1f - r) * Math.min(halfX, halfY);
                float a;
                if (edgePx >= ramp) a = 1f;
                else {
                    float t = Math.max(0f, edgePx / ramp);
                    a = t * t * (3f - 2f * t);                // smoothstep, no visible ridge
                }
                out[y * side + x] = a;
            }
        }
        return out;
    }

    public static float[] build(int side, float[] mouth) { return build(side, mouth, DEFAULT_FEATHER); }

    /**
     * How much of the crop this oval covers, as a fraction. Reported so a build can state its
     * coverage instead of implying it. Used by tests to prove the shape is face-like: far too
     * large and it is a rectangle again, far too small and it will clip the chin.
     */
    public static float coverage(float[] alpha) {
        if (alpha == null || alpha.length == 0) return 0f;
        int covered = 0;
        for (float v : alpha) if (v > 0f) covered++;
        return covered / (float) alpha.length;
    }

    /** Convenience for tests and diagnostics: does any pixel outside this oval carry weight? */
    public static boolean isZero(float[] alpha, int x, int y, int side) {
        return alpha[y * side + x] == 0f;
    }

    static float[] filled(int side) {
        float[] a = new float[side * side];
        Arrays.fill(a, 1f);
        return a;
    }
}
