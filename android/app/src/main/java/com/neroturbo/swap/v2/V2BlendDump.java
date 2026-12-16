package com.neroturbo.swap.v2;

import android.graphics.Bitmap;
import android.graphics.Color;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Locale;

/**
 * Writes one frame's blend stages to PNGs so a visual problem can be LOOKED AT instead of guessed.
 *
 * Why this exists. The owner has reported "the source image looks like its opacity is set low, I
 * can see it right away" across roughly thirty builds. Half a dozen plausible culprits were
 * changed in that time: mask taper width, mask crop, colour matching, the eye band, and finally the
 * allMask short-circuit that was stamping a translucent rectangle. Some were real bugs. None was
 * verified against a picture of what the mask actually covers, because nothing ever wrote one.
 *
 * {@link V2FrameDiagnostics} already captures every stage - the aligned source, the raw model mask,
 * the final composited alpha, target and composite frames - and {@link V2StillPipeline} already
 * accepts a listener. No caller had ever passed one. This is that caller.
 *
 * Output, for one frame, in the app's files directory under blend_dump/:
 *
 *   mask_hot.png      raw model mask, nearest-neighbour, white = swapped
 *   alpha_hot.png     final alpha after crop / taper / eye guard, red where it will blend
 *   masked_source.png aligned source with the FINAL alpha applied over black
 *   target.png        the target frame before any blend
 *   composite.png     the target frame after the blend
 *   side_by_side.png  target | composite, half scale
 *
 * The question these answer in one look: does the alpha cover the face, or does it cover a
 * rectangle? If the alpha is a rectangle, the peel is the mask shape. If the alpha is a clean face
 * and the peel is still visible, the problem is colour or the warp, not the mask - and I stop
 * changing masks.
 *
 * This is a diagnostic, not a feature. It writes at most a couple of frames, refuses to run
 * concurrently, and cleans up after itself. Nothing here is on a render path.
 */
public final class V2BlendDump {
    private V2BlendDump() {}

    /** Frames written so far, so a caller can stop after one or two. */
    public static final int MAX_FRAMES = 2;

    private static final int N = V2Alignment.SIZE;
    private static volatile boolean busy;

    /**
     * Writes the dump for one frame. Returns the directory that was written, or null if skipped.
     *
     * @param frame   a captured diagnostic stage set; must not be retained by the caller after this
     * @param root    directory to write into, created if needed
     * @param index   frame ordinal, used in file names so two frames cannot overwrite each other
     */
    public static File write(V2FrameDiagnostics frame, File root, int index) throws IOException {
        if (frame == null) throw new IllegalArgumentException("No frame to dump");
        if (root == null) throw new IllegalArgumentException("No dump directory");
        if (busy) return null;                      // never queue: a diagnostic must not add latency
        busy = true;
        try {
            File dir = new File(root, String.format(Locale.US, "frame_%02d", index));
            if (!dir.exists() && !dir.mkdirs()) throw new IOException("Cannot create " + dir);
            deleteIfPresent(dir);

            // Raw mask as the model produced it. White is swapped.
            writeMaskScaled(new File(dir, "mask_hot.png"),
                    frame.rawMask, 0xFFFFFFFF, 0xFF101418, N, 4);
            // Final alpha, after crop, taper and eye guard. Red where blending will happen.
            writeMaskScaled(new File(dir, "alpha_hot.png"),
                    frame.processedAlpha, 0xFFFF3B30, 0xFF101418, N, 4);
            // Source face with the real alpha applied - this is what gets laid over the target.
            writeMaskedSource(new File(dir, "masked_source.png"), frame);

            Bitmap target = argb(frame.originalArgb, frame.width, frame.height);
            Bitmap composite = argb(frame.compositeArgb, frame.width, frame.height);
            try {
                writePng(target, new File(dir, "target.png"));
                writePng(composite, new File(dir, "composite.png"));
                writeComparison(target, composite, new File(dir, "side_by_side.png"));
            } finally {
                target.recycle();
                composite.recycle();
            }
            return dir;
        } finally {
            busy = false;
        }
    }

    private static void deleteIfPresent(File dir) {
        File[] existing = dir.listFiles();
        if (existing == null) return;
        for (File f : existing) {
            if (f.isFile()) { //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        }
    }

    /** The model's raw mask, enlarged with nearest-neighbour so its shape is unmistakable. */
    private static void writeMaskScaled(File out, float[] values, int onColour, int offColour,
                                        int side, int scale) throws IOException {
        if (values == null || values.length != side * side)
            throw new IllegalArgumentException("Mask size mismatch for dump");
        int dim = side * scale;
        Bitmap bmp = Bitmap.createBitmap(dim, dim, Bitmap.Config.ARGB_8888);
        try {
            int[] row = new int[dim];
            for (int y = 0; y < dim; y++) {
                int sourceRow = y / scale;
                int base = sourceRow * side;
                for (int x = 0; x < dim; x++) {
                    float v = values[base + x / scale];
                    // Preserve partial weight: blend toward the "on" colour so a value of 0.4 looks
                    // like 0.4 rather than being rounded to on or off.
                    row[x] = lerpColour(offColour, onColour, v);
                }
                bmp.setPixels(row, 0, dim, 0, y, dim, 1);
            }
            writePng(bmp, out);
        } finally {
            bmp.recycle();
        }
    }

    /**
     * The aligned source face with the final alpha over black. This is the picture that answers the
     * owner's description: if a rectangular slab of face is visible, the mask shape is the problem.
     */
    private static void writeMaskedSource(File out, V2FrameDiagnostics frame) throws IOException {
        float[] rgb = frame.modelImageRgb;
        float[] alpha = frame.processedAlpha;
        if (rgb == null || rgb.length != 3 * N * N) throw new IllegalStateException("No aligned source");
        if (alpha == null || alpha.length != N * N) throw new IllegalStateException("No alpha");

        Bitmap bmp = Bitmap.createBitmap(N, N, Bitmap.Config.ARGB_8888);
        try {
            int[] pixels = new int[N * N];
            int plane = N * N;
            for (int p = 0; p < N * N; p++) {
                float a = alpha[p];
                if (a < 0f) a = 0f; else if (a > 1f) a = 1f;
                int r = channel(rgb[p] * a);
                int g = channel(rgb[p + plane] * a);
                int b = channel(rgb[p + 2 * plane] * a);
                pixels[p] = Color.argb(0xFF, r, g, b);
            }
            bmp.setPixels(pixels, 0, N, 0, 0, N, N);
            writePng(bmp, out);
        } finally {
            bmp.recycle();
        }
    }

    private static void writeComparison(Bitmap target, Bitmap composite, File out) throws IOException {
        int w = Math.max(1, target.getWidth() / 2);
        int h = Math.max(1, target.getHeight() / 2);
        Bitmap left = Bitmap.createScaledBitmap(target, w, h, true);
        Bitmap right = Bitmap.createScaledBitmap(composite, w, h, true);
        Bitmap joined = Bitmap.createBitmap(w * 2 + 2, h, Bitmap.Config.ARGB_8888);
        try {
            int[] leftPixels = new int[w * h];
            int[] rightPixels = new int[w * h];
            left.getPixels(leftPixels, 0, w, 0, 0, w, h);
            right.getPixels(rightPixels, 0, w, 0, 0, w, h);
            int[] row = new int[w * 2 + 2];
            for (int y = 0; y < h; y++) {
                System.arraycopy(leftPixels, y * w, row, 0, w);
                row[w] = 0xFF00E5C3;                       // the app's split-line colour
                row[w + 1] = 0xFF00E5C3;
                System.arraycopy(rightPixels, y * w, row, w + 2, w);
                joined.setPixels(row, 0, w * 2 + 2, 0, y, w * 2 + 2, 1);
            }
            writePng(joined, out);
        } finally {
            left.recycle();
            right.recycle();
            joined.recycle();
        }
    }

    private static Bitmap argb(int[] pixels, int width, int height) {
        if (pixels == null || pixels.length != width * height)
            throw new IllegalArgumentException("Frame size mismatch for dump");
        Bitmap bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        bmp.setPixels(pixels, 0, width, 0, 0, width, height);
        return bmp;
    }

    private static void writePng(Bitmap bmp, File out) throws IOException {
        try (FileOutputStream stream = new FileOutputStream(out)) {
            if (!bmp.compress(Bitmap.CompressFormat.PNG, 100, stream))
                throw new IOException("PNG encode failed for " + out);
        }
    }

    private static int channel(float v) {
        if (v <= 0f) return 0;
        if (v >= 1f) return 255;
        return Math.round(v * 255f);
    }

    /** Alpha-weighted mix from [off] to [on], so weight 0.4 shows as 0.4. */
    private static int lerpColour(int off, int on, float t) {
        if (t <= 0f) return off;
        if (t >= 1f) return on;
        int a = Math.round(Color.alpha(off) + (Color.alpha(on) - Color.alpha(off)) * t);
        int r = Math.round(Color.red(off) + (Color.red(on) - Color.red(off)) * t);
        int g = Math.round(Color.green(off) + (Color.green(on) - Color.green(off)) * t);
        int b = Math.round(Color.blue(off) + (Color.blue(on) - Color.blue(off)) * t);
        return Color.argb(a, r, g, b);
    }
}
