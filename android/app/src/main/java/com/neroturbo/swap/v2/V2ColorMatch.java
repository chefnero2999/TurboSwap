package com.neroturbo.swap.v2;

/**
 * Brings the swapped face's colour onto the face already in the target frame.
 *
 * Why this exists: the model returns the source person's face lit by the source photo,
 * and the compositor used to paste those pixels into the target frame untouched. A face
 * that is the wrong brightness or warmth inside a hard-edged mask reads as a mask stuck on
 * top, which is exactly the "peel-off" report this fixes. Feathering the seam cannot hide
 * a colour difference; only matching it can.
 *
 * Method: compare the two faces where they overlap (the mask interior, scaled down by
 * [INTERIOR] so the ring where old and new faces disagree is excluded), then correct each
 * channel with a gain that centres the new face's mean and standard deviation on the old
 * face's. Gain only, no offset: on an 8-bit image a gain of 1 leaves every pixel exactly
 * untouched, so a source whose colour already matches the target cannot be damaged by
 * this step.
 *
 * The correction is LOCAL, not one gain for the whole face. A single global gain is right in
 * the middle of the face and wrong at the jaw whenever the light falls across it: the chin keeps
 * the target's shadow while the cheek keeps the source's brightness, and a feathered seam
 * between two different colours still reads as a drawn-on face. The crop is split into a
 * [GRID] x [GRID] of cells, each cell gets its own gain from its own pixels, and the gains are
 * interpolated bilinearly between cell centres so there is no visible cell boundary.
 *
 * A cell with too few usable pixels falls back to the global gain rather than to 1.0: falling
 * back to 1.0 would leave an uncorrected patch next to corrected ones, which is a new seam.
 *
 * This is a colour transfer, not a relighting solve. It now follows a lighting gradient; it
 * still cannot reproduce a specular highlight or a cast shadow from an occluder.
 */
public final class V2ColorMatch {
    private V2ColorMatch() {}

    /** Percent of the crop half-width kept for statistics, to stay inside the face. */
    static final int INTERIOR = 80;
    /** Per-channel gain is held inside this range so a near-black target cannot blow out. */
    private static final double MIN_GAIN = 0.7, MAX_GAIN = 1.4;
    /** Below this many usable pixels the statistics are not trusted and nothing changes. */
    private static final int MIN_SAMPLES = 400;
    /**
     * The mask must cover this fraction of the statistics window. A tight or offset mask
     * would otherwise let the window measure brows, hair or background and paint that
     * colour onto the face, which is worse than no correction at all.
     */
    private static final double MIN_COVERAGE = 0.55;
    /** Cells per side for the local correction. 4 = 16 regions, interpolated. */
    static final int GRID = 4;
    /**
     * A cell needs this many mask-covered pixels before its own gain is trusted. 64 is roughly
     * a 8x8 patch of the 179px interior window; below that one eyebrow or one shadow edge would
     * set the gain for the whole cell.
     */
    static final int MIN_CELL_SAMPLES = 64;

    public static final class Stats {
        public final double[] mean = new double[3];
        public final double[] stdDev = new double[3];
        public int samples;
        /** True when both faces had enough pixels for a trustworthy comparison. */
        public boolean usable;
        /** Applied per-channel gain, 1.0 where no correction was made. The global fallback. */
        public final double[] gain = {1d, 1d, 1d};
        /**
         * Applied per-channel offset, 0 where no correction was made. A pure gain cannot move a
         * mean - out_mean = gain * new_mean - so brightness, the largest part of the seam, was
         * never corrected at all. The offset is what centres the new face on the old one.
         */
        public final double[] offset = {0d, 0d, 0d};
        /** True when the local (grid) correction was used rather than the global gain. */
        public boolean local;
        /** Cells that had enough pixels to set their own gain. */
        public int cellsUsed;
        /** Cells whose raw gain was outside [MIN_GAIN, MAX_GAIN] before clamping. */
        public int cellsClamped;
        /** True when the gain had to be clamped: the source and target lighting differ a lot. */
        public boolean clamped;
        /** True when correction was skipped for want of mask coverage. This used to be silent. */
        public boolean skippedForCoverage;
        /** True when correction was skipped for want of samples. */
        public boolean skippedForSamples;
    }

    /**
     * @param original full-size opaque ARGB target frame
     * @param width    frame width
     * @param height   frame height
     * @param rgb      model output, planar RGB, 3 * 224 * 224, values 0..1
     * @param alpha    face mask at crop resolution, 224 * 224, 0..1
     * @return the same array when nothing could be measured, otherwise a corrected copy
     */
    public static float[] match(int[] original, int width, int height, float[] rgb, float[] alpha, Stats out) {
        if (original == null || width <= 0 || height <= 0 || (long) width * height != original.length)
            throw new IllegalArgumentException("Invalid V2 colour-match frame");
        if (rgb == null || rgb.length != 3 * V2Composite.N * V2Composite.N)
            throw new IllegalArgumentException("Invalid V2 colour-match image");
        if (alpha == null || alpha.length != V2Composite.N * V2Composite.N)
            throw new IllegalArgumentException("Invalid V2 colour-match mask");
        for (float v : rgb) if (!Float.isFinite(v)) throw new IllegalArgumentException("Invalid V2 image tensor");

        final int n = V2Composite.N;
        // INTERIOR percent of the crop's width (224 * 0.80 = 179), centred.
        final int crop = Math.min(n, Math.max(8, Math.round(n * INTERIOR / 100f)));
        final int half = crop / 2;
        final int left = n / 2 - half, top = n / 2 - half;

        double[] newSum = new double[3], newSq = new double[3];
        double[] oldSum = new double[3], oldSq = new double[3];
        int samples = 0;

        for (int y = top; y < top + crop; y++) {
            for (int x = left; x < left + crop; x++) {
                int p = y * n + x;
                float a = alpha[p];
                if (!(a > 0.5f)) continue;          // only where the swap really lands
                // Crop coordinates scaled to frame coordinates, so a frame that is not
                // exactly 224 wide still maps to the same relative place on the face.
                int fy = (int) ((long) y * height / n), fx = (int) ((long) x * width / n);
                int o = original[fy * width + fx];
                for (int c = 0; c < 3; c++) {
                    double nv = clamp01(rgb[c * n * n + p]) * 255.0;
                    double ov = (o >>> (16 - 8 * c)) & 255;
                    newSum[c] += nv; newSq[c] += nv * nv;
                    oldSum[c] += ov; oldSq[c] += ov * ov;
                }
                samples++;
            }
        }

        if (out != null) {
            out.samples = samples;
            out.usable = false;
            out.local = false;
            out.cellsUsed = 0;
            out.cellsClamped = 0;
            out.clamped = false;
            out.skippedForCoverage = false;
            out.skippedForSamples = false;
            for (int c = 0; c < 3; c++) out.gain[c] = 1d;
        }
        // Skips used to be indistinguishable from "the correction decided 1.0", so a clip where
        // correction silently switched on and off looked like a stable render. Each skip now
        // has its own flag.
        if (samples < MIN_SAMPLES) {
            if (out != null) out.skippedForSamples = true;
            return rgb;
        }
        if (samples < MIN_COVERAGE * (double) crop * crop) {
            if (out != null) out.skippedForCoverage = true;
            return rgb;
        }

        // ---- global gain: the fallback, and the value every unusable cell inherits ----
        double[] gain = new double[3];
        double[] offset = new double[3];
        boolean anyClamp = false;
        for (int c = 0; c < 3; c++) {
            double newMean = newSum[c] / samples, oldMean = oldSum[c] / samples;
            double newVar = Math.max(0d, newSq[c] / samples - newMean * newMean);
            double oldVar = Math.max(0d, oldSq[c] / samples - oldMean * oldMean);
            double newSd = Math.sqrt(newVar), oldSd = Math.sqrt(oldVar);
            // A perfectly flat face has no spread to match; a mean shift is still correct, so
            // the gain stays 1 and only the offset moves.
            double g = 1d;
            if (newSd >= 2.0 && oldSd >= 2.0 && newMean > 1e-6) {
                double raw = oldSd / newSd;                     // match the spread
                if (!Double.isFinite(raw)) raw = 1d;
                if (raw < MIN_GAIN || raw > MAX_GAIN) anyClamp = true;
                g = Math.max(MIN_GAIN, Math.min(MAX_GAIN, raw));
            }
            gain[c] = g;
            // Then centre the mean exactly. out = g*v + b, so b = old_mean - g*new_mean.
            double b = oldMean - g * newMean;
            if (!Double.isFinite(b)) b = 0d;
            offset[c] = b;
        }
        if (out != null) {
            out.usable = true;
            out.clamped = anyClamp;
            System.arraycopy(gain, 0, out.gain, 0, 3);
            System.arraycopy(offset, 0, out.offset, 0, 3);
        }

        // ---- per-cell gains over a GRID x GRID of the interior window ----
        int cells = GRID * GRID;
        double[] cellGain = new double[cells * 3];
        double[] cellOffset = new double[cells * 3];
        boolean[] cellOk = new boolean[cells];
        int cellsUsed = 0, cellsClamped = 0;
        for (int cy = 0; cy < GRID; cy++) {
            for (int cx = 0; cx < GRID; cx++) {
                int ci = cy * GRID + cx;
                int x0 = left + (crop * cx) / GRID;
                int x1 = left + (crop * (cx + 1)) / GRID;
                int y0 = top + (crop * cy) / GRID;
                int y1 = top + (crop * (cy + 1)) / GRID;
                double[] ns = new double[3], nq = new double[3], os = new double[3], oq = new double[3];
                int cn = 0;
                for (int y = y0; y < y1; y++) {
                    for (int x = x0; x < x1; x++) {
                        int p = y * n + x;
                        if (!(alpha[p] > 0.5f)) continue;
                        int fy = (int) ((long) y * height / n), fx = (int) ((long) x * width / n);
                        int o = original[fy * width + fx];
                        for (int c = 0; c < 3; c++) {
                            double nv = clamp01(rgb[c * n * n + p]) * 255.0;
                            double ov = (o >>> (16 - 8 * c)) & 255;
                            ns[c] += nv; nq[c] += nv * nv;
                            os[c] += ov; oq[c] += ov * ov;
                        }
                        cn++;
                    }
                }
                boolean ok = cn >= MIN_CELL_SAMPLES;
                for (int c = 0; c < 3; c++) {
                    double cg = gain[c];        // inherit the global correction unless this cell earns its own
                    double cb = offset[c];
                    if (ok) {
                        double nMean = ns[c] / cn, oMean = os[c] / cn;
                        double nVar = Math.max(0d, nq[c] / cn - nMean * nMean);
                        double oVar = Math.max(0d, oq[c] / cn - oMean * oMean);
                        double nSd = Math.sqrt(nVar), oSd = Math.sqrt(oVar);
                        if (nSd >= 2.0 && oSd >= 2.0 && nMean > 1e-6) {
                            double raw = oSd / nSd;
                            if (Double.isFinite(raw)) {
                                if (raw < MIN_GAIN || raw > MAX_GAIN) cellsClamped++;
                                cg = Math.max(MIN_GAIN, Math.min(MAX_GAIN, raw));
                            }
                        }
                        // Centre this cell's mean exactly, whatever its gain ended up as.
                        double b = oMean - cg * nMean;
                        if (Double.isFinite(b)) cb = b;
                    }
                    cellGain[ci * 3 + c] = cg;
                    cellOffset[ci * 3 + c] = cb;
                }
                cellOk[ci] = ok;
                if (ok) cellsUsed++;
            }
        }

        boolean allOne = true;
        for (int c = 0; c < 3; c++) {
            if (Math.abs(gain[c] - 1) >= 1e-4 || Math.abs(offset[c]) >= 1e-3) allOne = false;
        }
        boolean anyCellDiffers = false;
        for (int ci = 0; ci < cells; ci++) {
            if (!cellOk[ci]) continue;
            for (int c = 0; c < 3; c++) {
                if (Math.abs(cellGain[ci * 3 + c] - gain[c]) >= 1e-3
                    || Math.abs(cellOffset[ci * 3 + c] - offset[c]) >= 1e-3) { anyCellDiffers = true; break; }
            }
            if (anyCellDiffers) break;
        }

        if (out != null) {
            out.cellsUsed = cellsUsed;
            out.cellsClamped = cellsClamped;
        }
        // Tolerance, not equality: floating point means even an ideal match yields
        // something like 1.0000000004, and a 0.0001% correction is not worth a copy.
        boolean useLocal = cellsUsed > 0 && (anyCellDiffers || !allOne);
        if (!useLocal) {
            if (allOne) return rgb;
            useLocal = false;   // fall through to the global path
        }
        if (out != null) out.local = useLocal;

        float[] corrected = new float[rgb.length];
        int plane = n * n;

        if (!useLocal) {
            // No usable cells: apply the single global gain, exactly as before.
            for (int c = 0; c < 3; c++) {
                float g = (float) gain[c];
                float b = (float) (offset[c] / 255.0);   // statistics are in 0..255, the tensor in 0..1
                int base = c * plane;
                for (int i = 0; i < plane; i++) corrected[base + i] = clamp01(rgb[base + i] * g + b);
            }
            return corrected;
        }

        // Bilinear interpolation between cell centres, so the gain field is continuous. The
        // corners of the crop clamp to the nearest cell centre; the interior window is inset
        // from the crop edge, so this never invents a gain outside the measured region.
        for (int c = 0; c < 3; c++) {
            int base = c * plane;
            for (int y = 0; y < n; y++) {
                double gy = (y - (top + crop * 0.5 / GRID)) * GRID / (double) crop;
                int cy0 = (int) Math.floor(gy);
                double fy = gy - cy0;
                int cy0c = clampInt(cy0, 0, GRID - 1), cy1c = clampInt(cy0 + 1, 0, GRID - 1);
                for (int x = 0; x < n; x++) {
                    double gx = (x - (left + crop * 0.5 / GRID)) * GRID / (double) crop;
                    int cx0 = (int) Math.floor(gx);
                    double fx = gx - cx0;
                    int cx0c = clampInt(cx0, 0, GRID - 1), cx1c = clampInt(cx0 + 1, 0, GRID - 1);
                    double g00 = cellGain[(cy0c * GRID + cx0c) * 3 + c];
                    double g10 = cellGain[(cy0c * GRID + cx1c) * 3 + c];
                    double g01 = cellGain[(cy1c * GRID + cx0c) * 3 + c];
                    double g11 = cellGain[(cy1c * GRID + cx1c) * 3 + c];
                    double gTop = g00 + (g10 - g00) * fx;
                    double gBot = g01 + (g11 - g01) * fx;
                    double g = gTop + (gBot - gTop) * fy;
                    double b00 = cellOffset[(cy0c * GRID + cx0c) * 3 + c];
                    double b10 = cellOffset[(cy0c * GRID + cx1c) * 3 + c];
                    double b01 = cellOffset[(cy1c * GRID + cx0c) * 3 + c];
                    double b11 = cellOffset[(cy1c * GRID + cx1c) * 3 + c];
                    double bTop = b00 + (b10 - b00) * fx;
                    double bBot = b01 + (b11 - b01) * fx;
                    double off = (bTop + (bBot - bTop) * fy) / 255.0;
                    corrected[base + y * n + x] = clamp01((float) (rgb[base + y * n + x] * g + off));
                }
            }
        }
        return corrected;
    }

    private static int clampInt(int v, int lo, int hi) { return v < lo ? lo : (v > hi ? hi : v); }

    private static float clamp01(float v) { return v < 0f ? 0f : (v > 1f ? 1f : v); }
}
