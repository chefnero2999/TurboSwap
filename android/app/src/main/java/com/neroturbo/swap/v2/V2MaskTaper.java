package com.neroturbo.swap.v2;

/**
 * Builds the face-mask edge taper, separately from {@link V2Composite}, so its shape can be
 * tested without a render.
 *
 * Why: the old taper was a single box blur of radius 3 on a 224 crop and a hard border 10 px
 * in. FaceFusion, the reference implementation this app is measured against, runs a 512 crop
 * and fades roughly 38 px of that (about 17% of the side); ours faded about 1.3%. A tight
 * edge around a face that is even slightly the wrong colour is what "does not blend into the
 * layer below" looks like.
 *
 * The taper is a plain radial product rather than a blur because it has to be exactly
 * reproducible in tests, and because a product of two 1-D ramps gives the same soft-edge
 * behaviour as the separable blur without rounding noise:
 *
 *     alpha = rampX * rampY          (both 0 at the border, 1 at [inset])
 *
 * [inset] is a fraction of the crop, so the edge scales with resolution instead of being
 * pinned to a pixel count.
 */
public final class V2MaskTaper {
    private V2MaskTaper() {}

    /** Fraction of the crop side that is faded. 0.14 of 224 is ~31 px. */
    public static final float DEFAULT_INSET = 0.14f;
    /** Never fade so far that the centre of the face is touched. */
    private static final float MAX_INSET = 0.45f;

    /**
     * @param side  crop resolution (224 in the app)
     * @param inset fraction of [side] faded at each border, 0..[MAX_INSET]
     * @return side*side mask, 0 at the border rising smoothly to 1 inside
     */
    public static float[] build(int side, float inset) {
        if (side < 2) throw new IllegalArgumentException("Side too small for a taper");
        if (!Float.isFinite(inset) || inset <= 0f || inset > MAX_INSET)
            throw new IllegalArgumentException("Inset out of range");
        final int ramp = Math.max(1, Math.round(side * inset));
        final float[] out = new float[side * side];
        for (int y = 0; y < side; y++) {
            float ry = rampAt(y, ramp, side);
            if (ry == 0f) continue;                       // whole row is outside the face
            int base = y * side;
            for (int x = 0; x < side; x++) {
                float rx = rampAt(x, ramp, side);
                // smoothstep, so there is no visible ridge where the ramp meets the flat top
                out[base + x] = rx * ry;
            }
        }
        return out;
    }

    public static float[] build(int side) { return build(side, DEFAULT_INSET); }

    /** 0 at the border, 1 at [ramp] pixels in, smoothstepped between. */
    private static float rampAt(int position, int ramp, int side) {
        int edge = Math.min(position, side - 1 - position);
        if (edge <= 0) return 0f;
        if (edge >= ramp) return 1f;
        float t = edge / (float) ramp;
        return t * t * (3f - 2f * t);
    }

    /**
     * How wide the soft edge ends up, in pixels, for a given crop. Reported so a build can
     * state its seam width instead of implying it.
     */
    public static int edgeWidthPx(int side, float inset) {
        return Math.max(1, Math.round(side * inset));
    }
}
