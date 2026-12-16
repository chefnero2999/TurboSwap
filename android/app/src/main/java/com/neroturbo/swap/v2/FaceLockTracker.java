package com.neroturbo.swap.v2;

import java.util.ArrayList;
import java.util.List;

/**
 * Hard face lock: keeps one chosen person through a video that also shows other people.
 *
 * Identity, not position. The picked face's ArcFace embedding is the first "look". A frame swaps
 * a face only when it matches the locked person:
 *   - it matches some stored look at >= IDENTITY_MIN, AND
 *   - it matches the picked face (look 0) at >= ORIGIN_MIN, so a stranger who only resembles a
 *     learned look is rejected.
 * Confident matches of the picked face (>= LEARN_MIN) add new looks (turns, lighting), so a turned
 * face is still recognised. Looks that near-duplicate a stored one are not added. The gallery holds
 * at most MAX_LOOKS looks; the picked face is never removed.
 *
 * Without an embedding the older position-only rule applies.
 *
 * Pure Java: no android.* dependency, so it runs in the fast native test loop.
 * Coordinates for the position fallback: 5 points (x, y) = eyeL, eyeR, nose, mouthL, mouthR,
 * in units of the frame WIDTH.
 */
public final class FaceLockTracker {
    /** Cosine to some stored look at or above this is the locked person. ArcFace, normalised. */
    public static final float IDENTITY_MIN = 0.35f;
    /** Cosine to the picked face (look 0) at or above this is required too. Blocks look-alikes. */
    public static final float ORIGIN_MIN = 0.20f;
    /** A match to the picked face at or above this teaches the lock a new look. */
    public static final float LEARN_MIN = 0.50f;
    /** A new look this close to an existing look adds nothing, so it is not stored. */
    public static final float LEARN_MAX_SIM = 0.90f;
    /** Most looks kept, including the picked face. */
    public static final int MAX_LOOKS = 8;

    /** Position fallback only. */
    static final float FOLLOW_GATE_EYES = 1.5f;
    static final float SEED_GATE_EYES = 2.5f;
    static final float MIN_SIZE_RATIO = 0.6f;
    static final float MAX_SIZE_RATIO = 1.6f;

    private final float[] seed;
    private float[] last;
    /** Null = position-only. The first originCount looks are the picked faces and are never removed. */
    private final List<float[]> looks;
    /** How many picked faces (1 to 3) the lock was started with. */
    private final int originCount;
    private float lastSimilarity = Float.NaN;

    public FaceLockTracker(float[] seedKps) {
        this(seedKps, (List<float[]>) null);
    }

    public FaceLockTracker(float[] seedKps, float[] referenceEmbedding) {
        this(seedKps, referenceEmbedding == null ? null : java.util.Collections.singletonList(referenceEmbedding));
    }

    /** Several picked faces (up to MAX_PICKS), each with its ArcFace embedding. Any of them is locked. */
    public static FaceLockTracker withPicks(float[] seedKps, List<float[]> referenceEmbeddings) {
        return new FaceLockTracker(seedKps, referenceEmbeddings);
    }

    static final int MAX_PICKS = 3;

    private FaceLockTracker(float[] seedKps, List<float[]> referenceEmbeddings) {
        if (seedKps == null || seedKps.length < 10) {
            throw new IllegalArgumentException("lock seed needs 10 floats");
        }
        this.seed = seedKps.clone();
        this.last = seedKps.clone();
        if (referenceEmbeddings == null || referenceEmbeddings.isEmpty()) {
            this.looks = null;
            this.originCount = 0;
        } else {
            this.looks = new ArrayList<>();
            int n = 0;
            for (float[] e : referenceEmbeddings) {
                if (e == null || n >= MAX_PICKS) continue;
                this.looks.add(normalise(e));
                n++;
            }
            this.originCount = n;
        }
    }

    /** True when matching is by identity (the hard lock). */
    public boolean hasIdentity() {
        return looks != null;
    }

    /** Number of stored looks, including the picked face. 0 in position-only mode. */
    public int lookCount() {
        return looks == null ? 0 : looks.size();
    }

    /** Cosine of the last matched face to its closest look; NaN when nothing matched. */
    public float lastSimilarity() {
        return lastSimilarity;
    }

    /** Scene cut: only the position fallback needs this. Identity is unaffected. */
    public void reset() {
        last = seed.clone();
    }

    /**
     * Identity match.
     *
     * @param candidates faces in this frame, each 10 floats in frame-width units
     * @param embeddings one normalised ArcFace embedding per candidate; null entries are skipped
     * @return the matched face (10 floats, frame-width units), or null when the locked person is not visible
     */
    public float[] select(List<float[]> candidates, List<float[]> embeddings) {
        if (looks == null) return select(candidates);
        lastSimilarity = Float.NaN;
        if (candidates == null || embeddings == null) return null;
        int best = -1;
        float bestSim = -2f;
        float bestOrigin = -2f;
        for (int i = 0; i < candidates.size() && i < embeddings.size(); i++) {
            float[] face = candidates.get(i);
            float[] emb = embeddings.get(i);
            if (face == null || face.length < 10 || emb == null || emb.length != looks.get(0).length) continue;
            float sBest = -2f;
            for (float[] look : looks) sBest = Math.max(sBest, dot(look, emb));
            float sOrigin = -2f;
            for (int o = 0; o < originCount; o++) sOrigin = Math.max(sOrigin, dot(looks.get(o), emb));
            if (sBest < IDENTITY_MIN || sOrigin < ORIGIN_MIN) continue;
            if (sBest > bestSim) {
                bestSim = sBest;
                bestOrigin = sOrigin;
                best = i;
            }
        }
        if (best < 0) return null;
        lastSimilarity = bestSim;
        if (bestOrigin >= LEARN_MIN) learn(embeddings.get(best));
        last = candidates.get(best).clone();
        return last.clone();
    }

    /** Stores a confident new look, unless it is a near-duplicate. Keeps the gallery bounded. */
    private void learn(float[] emb) {
        float nearest = -2f;
        for (float[] look : looks) nearest = Math.max(nearest, dot(look, emb));
        if (nearest >= LEARN_MAX_SIM) return;
        float[] fresh = normalise(emb);
        if (looks.size() < MAX_LOOKS) {
            looks.add(fresh);
            return;
        }
        // Full: replace the stored look (not the picked face) that the new look most resembles.
        int victim = -1;
        float worst = -2f;
        for (int j = originCount; j < looks.size(); j++) {
            float s = dot(looks.get(j), fresh);
            if (s > worst) {
                worst = s;
                victim = j;
            }
        }
        if (victim >= originCount) looks.set(victim, fresh);
    }

    /** Position fallback: a candidate near where the lock was last seen, or near the picked face. */
    public float[] select(List<float[]> candidates) {
        if (candidates == null || candidates.isEmpty()) return null;
        float[] hit = nearest(candidates, last, FOLLOW_GATE_EYES);
        if (hit == null) hit = nearest(candidates, seed, SEED_GATE_EYES);
        if (hit == null) return null;
        last = hit.clone();
        return hit.clone();
    }

    static float[] nearest(List<float[]> candidates, float[] ref, float gateEyes) {
        float refEye = eyeDistance(ref);
        float rx = centerX(ref);
        float ry = centerY(ref);
        float best = Float.MAX_VALUE;
        float[] bestFace = null;
        for (float[] c : candidates) {
            if (c == null || c.length < 10) continue;
            float ratio = eyeDistance(c) / refEye;
            if (ratio < MIN_SIZE_RATIO || ratio > MAX_SIZE_RATIO) continue;
            float d = (float) Math.hypot(centerX(c) - rx, centerY(c) - ry);
            if (d > gateEyes * refEye) continue;
            if (d < best) {
                best = d;
                bestFace = c;
            }
        }
        return bestFace;
    }

    static float dot(float[] a, float[] b) {
        float s = 0f;
        for (int i = 0; i < a.length && i < b.length; i++) s += a[i] * b[i];
        return s;
    }

    static float[] normalise(float[] v) {
        float[] out = v.clone();
        normaliseInPlace(out);
        return out;
    }

    static void normaliseInPlace(float[] v) {
        double n = 0;
        for (float x : v) n += (double) x * x;
        if (n < 1e-12) return;
        float inv = (float) (1.0 / Math.sqrt(n));
        for (int i = 0; i < v.length; i++) v[i] *= inv;
    }

    static float eyeDistance(float[] k) {
        return Math.max(1e-5f, (float) Math.hypot(k[2] - k[0], k[3] - k[1]));
    }

    static float centerX(float[] k) {
        return (k[0] + k[2] + k[4] + k[6] + k[8]) / 5f;
    }

    static float centerY(float[] k) {
        return (k[1] + k[3] + k[5] + k[7] + k[9]) / 5f;
    }
}
