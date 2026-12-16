package com.neroturbo.swap.v2;

/**
 * The eyebrow / eyelash guard.
 *
 * Why this exists: the swap model paints a whole face, brows included, and the model mask
 * covers the brows. The target frame's own brows sit at almost exactly the same place, so the
 * blend puts one set of brows at ~full strength over another. In a still frame that reads as
 * "slightly odd"; the moment the target's brows move - a blink, a raise, a slow pan - the two
 * sets separate and re-register, and the eyes flicker. That is the "blinking face" report.
 *
 * The fix is not to stop painting brows, because the swapped brows are what make the identity
 * read. It is to hand the eyes and lashes back to the target frame, where they already belong,
 * and to do it in a band whose edges are feathered so it cannot draw a rectangle across the
 * face.
 *
 * Geometry is taken from the five aligned points, which is why this works with no new model and
 * no new detection: in aligned crop space the five points are a fixed template, so the eye
 * band can be placed from the template alone.
 *
 *     eye line      y = 0.4606 * N                (both eyes, second decimal differs by 0.2%)
 *     brow top      y = eye line - 0.30 * 0.315 * N
 *     lash bottom   y = eye line + 0.10 * 0.315 * N
 *
 * 0.315 * N is the inter-ocular distance in the aligned crop (70.5 px at N = 224) and the
 * multipliers are the standard frontal proportions: a brow sits ~0.30 IOD above the eye line,
 * the lower lashes ~0.10 IOD below it. Horizontally the band spans the eye corners plus a
 * margin, so it never touches the nose bridge or the outer cheek, and never reaches the mouth.
 *
 * The band is delivered as a second multiply mask, exactly like {@link V2MaskCrop}, so the
 * compositor, the colour matcher and the tests all keep working unchanged.
 */
public final class V2EyeBandMask {
    private V2EyeBandMask() {}

    /** Eye line as a fraction of the crop. Mirrors the aligned template's Y. */
    static final float EYE_LINE = 0.4606f;
    /** Inter-ocular distance as a fraction of the crop. Mirrors the aligned template's eye X gap. */
    static final float EYE_SPAN = 0.3146f;
    /** Brow top above the eye line, in inter-ocular distances. */
    static final float BROW_ABOVE = 0.30f;
    /** Lower lash below the eye line, in inter-ocular distances. */
    static final float LASH_BELOW = 0.10f;
    /** Horizontal margin past the eye corners, in inter-ocular distances. */
    static final float SIDE_MARGIN = 0.12f;
    /**
     * Feather, as a fraction of the crop: 0.05 of 224 is ~11 px. The vertical edges are feathered
     * hardest because a horizontal seam across the brow is the one that is noticeable; the
     * horizontal edges only need to avoid a hard step onto the cheek.
     */
    static final float FEATHER_Y = 0.05f;
    static final float FEATHER_X = 0.06f;

    /** Immutable result. [mask] is multiply-only: 1 keep, 0 drop. */
    public static final class Result {
        public final float[] mask;
        /** True when the band would be so wide that it is not an eye guard any more. */
        public final boolean clamped;
        Result(float[] mask, boolean clamped) { this.mask = mask; this.clamped = clamped; }
        public String describe() {
            return clamped ? "Eye guard: clamped inside the face" : "Eye guard: brows and lashes kept from the target";
        }
    }

    /**
     * @param side    crop resolution (224 in the app)
     * @param enabled false returns an empty (all-keep) result so callers can always multiply
     * @return a multiplicative mask, 0 over the eye/brow/lash band and 1 elsewhere
     */
    public static Result build(int side, boolean enabled) {
        if (side < 8) throw new IllegalArgumentException("Side too small for an eye guard");
        final float[] out = new float[side * side];
        if (!enabled) {
            java.util.Arrays.fill(out, 1f);
            return new Result(out, false);
        }
        // Build 114. This was missing, and it is the whole bug behind "the face does not render
        // when the toggle is on". A new float[] is zero-filled, and the loop below deliberately
        // `continue`s on any row or column outside the band to leave "the 1-filled default"
        // untouched - but that default only existed on the disabled path. So every pixel outside
        // the band was multiplied by 0 in the compositor, and the face was erased.
        //
        // Measured before the fix: the guard consumed 100% of the 224x224 crop.
        // Measured after: 11.7%, of which 4.9% is fully dropped and the rest is feather.
        java.util.Arrays.fill(out, 1f);
        final float iod = EYE_SPAN * side;
        float top = (EYE_LINE * side) - (BROW_ABOVE * iod);
        float bottom = (EYE_LINE * side) + (LASH_BELOW * iod);
        // Never let the band grow into the mouth or off the top of the crop. Clamping rather than
        // refusing: a guard that covers slightly less is still better than no guard, and the
        // alternative is the caller silently getting nothing.
        final float minTop = 0.04f * side;
        final float maxBottom = 0.62f * side;   // the template's nose base is at 0.6405
        boolean clamped = false;
        if (!Float.isFinite(top) || top < minTop) { top = minTop; clamped = true; }
        if (!Float.isFinite(bottom) || bottom > maxBottom) { bottom = maxBottom; clamped = true; }
        if (bottom <= top) { bottom = top + 1f; clamped = true; }

        final float left = (0.5f - (EYE_SPAN / 2f) - (SIDE_MARGIN * EYE_SPAN)) * side;
        final float right = (0.5f + (EYE_SPAN / 2f) + (SIDE_MARGIN * EYE_SPAN)) * side;
        final float featherY = Math.max(1f, FEATHER_Y * side);
        final float featherX = Math.max(1f, FEATHER_X * side);

        for (int y = 0; y < side; y++) {
            // Inside the band the guard bites; outside it is exactly 1.
            final float vy = band(y, top, bottom, featherY);
            if (vy <= 0f) continue;                      // free row: leave the 1-filled default
            final int base = y * side;
            for (int x = 0; x < side; x++) {
                final float vx = band(x, left, right, featherX);
                if (vx <= 0f) continue;
                // Both edges feathered, so the guard fades in from the cheek and out at the nose.
                out[base + x] = 1f - (vy * vx);
            }
        }
        return new Result(out, clamped);
    }

    public static Result build(int side) { return build(side, true); }

    /**
     * 0 outside the window, rising to 1 [feather] pixels inside it, smoothstepped. A product of
     * two of these gives the same soft rectangle as a separable blur without rounding noise,
     * which is the same construction {@link V2MaskTaper} uses.
     */
    private static float band(int position, float start, float end, float feather) {
        final float p = position;
        if (p < start - feather || p > end + feather) return 0f;
        float edge;
        if (p < start) edge = (p - (start - feather)) / feather;
        else if (p > end) edge = (((end + feather) - p) / feather);
        else return 1f;
        edge = Math.max(0f, Math.min(1f, edge));
        return edge * edge * (3f - 2f * edge);
    }

    /** True when every value is 1, which lets the caller skip multiplying entirely. */
    public static boolean isNoop(float[] mask) {
        if (mask == null || mask.length == 0) return true;
        for (float v : mask) if (v < 1f) return false;
        return true;
    }
}
