package com.neroturbo.swap.v2;

/**
 * The face-mask crop sliders: top, bottom, left, right, each as a percentage of the aligned
 * face crop that is <em>removed</em> from the swap mask before blending.
 *
 * This deliberately copies the control that most desktop maskers ship — in FaceFusion and
 * RoopUnleashed you drag the bottom slider down and the mouth, chin and jaw simply stop being
 * rendered by the swap. It is cruder than a mouth segmentation, but it is predictable, and the
 * user can see exactly what it does while scrubbing.
 *
 * Two rules make it behave like a film gate rather than a bug:
 *  - the cut edges are feathered, not hard, so pulling the bottom slider does not draw a line
 *    across the chin;
 *  - the four sides cannot meet: a 0% crop on all sides is "no change", and any configuration
 *    that would erase the face entirely is clamped back.
 *
 * Percentages are of the crop side (224 px in the app), and are applied in aligned-crop space,
 * which is the same space the mask lives in, so no landmark maths is involved.
 */
public final class V2MaskCrop {
    private V2MaskCrop() {}

    /**
     * Feather width for a cut edge, as a fraction of the crop. 0.06 of 224 is ~13 px — wide
     * enough that pulling the bottom slider does not draw a line across the chin. A first
     * attempt used 0.03 (7 px) and read as a hard edge in test, which is what this number is
     * for: the feather is the difference between "the swap stops here" and "there is a seam".
     */
    public static final float FEATHER = 0.06f;
    /** Below this much retained area the crop is treated as a mistake and clamped. */
    private static final float MIN_RETAINED = 0.15f;

    /** Immutable result. [mask] is multiply-only: 1 keep, 0 drop. */
    public static final class Result {
        public final float[] mask;
        public final boolean noop;
        Result(float[] mask, boolean noop) { this.mask = mask; this.noop = noop; }
    }

    /**
     * @param top,bottom,left,right percent of the crop removed from that side, 0..100
     * @return a multiplicative mask covering the retained window, feathered on cut edges only
     */
    public static Result build(int side, float top, float bottom, float left, float right) {
        if (side < 2) throw new IllegalArgumentException("Side too small for a crop");
        for (float v : new float[]{top, bottom, left, right}) {
            if (!Float.isFinite(v) || v < 0f || v > 100f)
                throw new IllegalArgumentException("Crop percentage must be 0..100");
        }
        if ((double) side * side * (1 - (top + bottom) / 100.0) * (1 - (left + right) / 100.0)
                < MIN_RETAINED * side * side)
            throw new IllegalArgumentException("Crop would remove almost the whole face");

        if (top == 0f && bottom == 0f && left == 0f && right == 0f)
            return new Result(null, true);

        final float feather = side * FEATHER;
        final float[] out = new float[side * side];
        for (int y = 0; y < side; y++) {
            final float ry = edge(y, side, top, bottom, feather);
            if (ry <= 0f) continue;
            final int base = y * side;
            for (int x = 0; x < side; x++) {
                final float rx = edge(x, side, left, right, feather);
                if (rx <= 0f) continue;
                out[base + x] = rx * ry;
            }
        }
        return new Result(out, false);
    }

    public static Result build(int side) { return build(side, 0f, 0f, 0f, 0f); }

    /**
     * Whether these four values describe a usable crop. Callers use this to reject a bad
     * slider combination with a message instead of surfacing an exception mid-render.
     */
    public static boolean isUsable(float top, float bottom, float left, float right) {
        try {
            build(64, top, bottom, left, right);   // validity does not depend on the side
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /**
     * 1 inside the retained window, ramping to 0 across [feather] px at each cut edge.
     *
     * A side that is not being cut contributes no constraint at all (infinite distance), so
     * a bottom-only crop leaves the top edge at exactly 1 instead of quietly fading it.
     */
    private static float edge(int position, int side, float startPct, float endPct, float feather) {
        // The end cut is measured from the opposite side, so express it as a coordinate.
        final float start = side * startPct / 100f;
        final float end = side - side * endPct / 100f;
        // Evaluate at the pixel centre, not its index. Without the half-pixel the two ends of
        // an axis are one pixel out of step with each other and a symmetric crop is not
        // symmetric — which V2MaskCropTest's mirror test caught.
        final float centre = position + 0.5f;
        float d = Float.POSITIVE_INFINITY;
        if (startPct > 0f) d = Math.min(d, centre - start);
        if (endPct > 0f) d = Math.min(d, end - centre);
        if (d == Float.POSITIVE_INFINITY) return 1f;    // nothing cut on this axis
        if (d <= 0f) return 0f;
        if (d >= feather) return 1f;
        float t = d / feather;
        return t * t * (3f - 2f * t);      // smoothstep, same shape as V2MaskTaper
    }

    /** Human-readable description for the render report, so a build states its settings. */
    public static String describe(float top, float bottom, float left, float right) {
        if (top == 0f && bottom == 0f && left == 0f && right == 0f) return "off";
        return "top " + trim(top) + "% / bottom " + trim(bottom) + "% / left " + trim(left)
                + "% / right " + trim(right) + "%";
    }

    private static String trim(float v) {
        return v == Math.rint(v) ? String.valueOf((int) v) : String.valueOf(v);
    }
}
