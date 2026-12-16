package com.neroturbo.swap.v2

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Geometry-only identity lock. Not face recognition; crossings can still confuse it. */
internal data class V2FaceCandidate(val left: Float, val top: Float, val right: Float, val bottom: Float,
                                    val points: FloatArray) {
    val width: Double get() = (right - left).toDouble()
    val height: Double get() = (bottom - top).toDouble()
    val area: Double get() = width * height
    fun valid() = listOf(left, top, right, bottom).all { it.isFinite() } && width > 0 && height > 0 &&
        points.size == 10 && points.all { it.isFinite() }
}

/**
 * Experimental continuity lock. First usable frame chooses its largest face. A missing,
 * ambiguous, or implausible match returns null (original frame). After maxMissing frames
 * the lock is lost. Optional geometric reacquisition is not identity recognition.
 */
internal class V2FaceTracker(
    private val maxMissing: Int = 8,
    val allowReacquire: Boolean = false,
    /**
     * The face the owner picked, 10 floats in frame-width units (eyeL, eyeR, nose, mouthL, mouthR).
     * When set, the lock starts on the candidate nearest this face instead of the largest face, and
     * after a loss it looks for the face near this position again. Null keeps the original rules.
     */
    private val seedWidthUnits: FloatArray? = null,
    /**
     * ArcFace embedding of the picked face (512, any scale). When set, this is the HARD lock: a
     * candidate is the locked face only if its embedding matches (cosine >= IDENTITY_MIN). Position is
     * not used, so a stranger who stands where the picked person was is never swapped.
     */
    seedEmbedding: FloatArray? = null,
    /** Up to MAX_PICKS picked faces. Any of them is locked. Used instead of seedEmbedding when set. */
    seedEmbeddings: List<FloatArray>? = null,
) {
    init { require(maxMissing in 1..120) }
    /**
     * Gallery of looks of the locked person, each normalised. Index 0 is the picked face and is never
     * removed. Null = geometry mode. Same rules as FaceLockTracker (Java), kept in step with it.
     */
    private val looks: MutableList<FloatArray>? = (seedEmbeddings ?: seedEmbedding?.let { listOf(it) })
        ?.let { picks ->
            val out = mutableListOf<FloatArray>()
            for (e in picks) {
                if (out.size >= MAX_PICKS) break
                var n = 0.0
                for (v in e) n += v.toDouble() * v
                if (n >= 1e-12) out.add(FloatArray(e.size) { i -> (e[i] / kotlin.math.sqrt(n)).toFloat() })
            }
            if (out.isEmpty()) null else out
        }
    /** The first originCount looks are the picked faces and are never removed. */
    private val originCount: Int = looks?.size ?: 0
    /** True when this tracker matches by identity (the hard lock). */
    val hasIdentity: Boolean get() = looks != null
    /** Stored looks, including the picked face. 0 in geometry mode. */
    val lookCount: Int get() = looks?.size ?: 0
    /** Cosine of the last identity match; NaN when nothing matched. */
    var lastSimilarity: Double = Double.NaN
        private set
    /** Frames where the picked person was not among the faces (identity mode). */
    var identityMisses = 0L
        private set
    /** Frames in identity mode where no candidate had an ArcFace embedding (ArcFace did not run). */
    var noEmbeddingFrames = 0L
        private set
    /** Highest similarity to any locked look seen in identity mode, even below the threshold. -1 = none. */
    var bestIdentitySimilarity = -1.0
        private set
    /** Eye distance and centre of the picked face, in pixels of the current frame. */
    private fun seedCenter(frameWidthPx: Float): Triple<Double, Double, Double>? {
        val s = seedWidthUnits ?: return null
        if (s.size < 10) return null
        val p = FloatArray(10) { s[it] * frameWidthPx }
        val cx = (p[0] + p[2] + p[4] + p[6] + p[8]) / 5.0
        val cy = (p[1] + p[3] + p[5] + p[7] + p[9]) / 5.0
        val eye = max(1e-3, hypot((p[2] - p[0]).toDouble(), (p[3] - p[1]).toDouble()))
        return Triple(cx, cy, eye)
    }
    /** The candidate nearest the picked face, within 2.5 eye distances and a similar size. */
    private fun nearestToSeed(valid: List<V2FaceCandidate>, frameWidthPx: Float): V2FaceCandidate? {
        val (sx, sy, eye) = seedCenter(frameWidthPx) ?: return null
        return valid.mapNotNull { f ->
            val p = f.points
            val cx = (p[0] + p[2] + p[4] + p[6] + p[8]) / 5.0
            val cy = (p[1] + p[3] + p[5] + p[7] + p[9]) / 5.0
            val d = hypot(cx - sx, cy - sy) / eye
            val ratio = hypot((p[2] - p[0]).toDouble(), (p[3] - p[1]).toDouble()) / eye
            if (d <= 2.5 && ratio in 0.6..1.6) f to d else null
        }.minByOrNull { it.second }?.first
    }
    private data class Box(val left: Double, val top: Double, val right: Double, val bottom: Double) {
        val width get() = right - left
        val height get() = bottom - top
        val area get() = width * height
        val centerX get() = (left + right) / 2
        val centerY get() = (top + bottom) / 2
    }
    private var previous: Box? = null
    private var template: Box? = null
    private var vx = 0.0
    private var vy = 0.0
    private var missing = 0
    private var lost = false
    /** Frames rejected for ambiguity. Reported separately from true misses. */
    var ambiguousFrames = 0L
        private set
    val isLost: Boolean get() = lost

    companion object {
        /** Cosine to some stored look at or above this is the locked person (ArcFace, normalised). */
        const val IDENTITY_MIN = 0.35
        /** Cosine to the picked face at or above this is required too. Blocks look-alikes. */
        const val ORIGIN_MIN = 0.20
        /** A match to the picked face at or above this teaches the lock a new look. */
        const val LEARN_MIN = 0.50
        /** A new look this close to a stored one adds nothing. */
        const val LEARN_MAX_SIM = 0.90
        /** Most looks kept, including the picked faces. */
        const val MAX_LOOKS = 8
        /** Most faces the owner can lock at once. */
        const val MAX_PICKS = 3
    }

    /**
     * Identity match against the gallery. A candidate is the locked person when it matches some stored
     * look at >= IDENTITY_MIN AND the picked face at >= ORIGIN_MIN. Geometry is not used. No match
     * returns null (original frame).
     */
    private fun selectByIdentity(
        faces: List<V2FaceCandidate>,
        embeddings: List<FloatArray?>?,
        looks: MutableList<FloatArray>,
    ): V2FaceCandidate? {
        lastSimilarity = Double.NaN
        if (embeddings == null || embeddings.none { it != null }) {
            noEmbeddingFrames++; identityMisses++; return null
        }
        var best: V2FaceCandidate? = null
        var bestSim = -2.0
        var bestOrigin = -2.0
        var bestEmb: FloatArray? = null
        for (i in faces.indices) {
            val f = faces[i]
            if (!f.valid()) continue
            val e = embeddings.getOrNull(i) ?: continue
            if (e.size != looks[0].size) continue
            var sBest = -2.0
            for (look in looks) sBest = kotlin.math.max(sBest, dot(look, e))
            if (sBest > bestIdentitySimilarity) bestIdentitySimilarity = sBest
            var sOrigin = -2.0
            for (o in 0 until originCount) sOrigin = kotlin.math.max(sOrigin, dot(looks[o], e))
            if (sBest < IDENTITY_MIN || sOrigin < ORIGIN_MIN) continue
            if (sBest > bestSim) { bestSim = sBest; bestOrigin = sOrigin; best = f; bestEmb = e }
        }
        if (best == null || bestEmb == null) { identityMisses++; return null }
        lastSimilarity = bestSim
        if (bestOrigin >= LEARN_MIN) learnLook(looks, bestEmb, originCount)
        previous = box(best); template = previous; missing = 0; lost = false; vx = 0.0; vy = 0.0
        return best
    }

    private fun dot(a: FloatArray, b: FloatArray): Double {
        var s = 0.0
        for (j in a.indices) s += a[j].toDouble() * b[j]
        return s
    }

    /** Stores a confident new look unless it near-duplicates one. Full gallery replaces the closest non-picked look. */
    private fun learnLook(looks: MutableList<FloatArray>, emb: FloatArray, originCount: Int) {
        var nearest = -2.0
        for (look in looks) nearest = kotlin.math.max(nearest, dot(look, emb))
        if (nearest >= LEARN_MAX_SIM) return
        var n = 0.0
        for (v in emb) n += v.toDouble() * v
        if (n < 1e-12) return
        val fresh = FloatArray(emb.size) { i -> (emb[i] / kotlin.math.sqrt(n)).toFloat() }
        if (looks.size < MAX_LOOKS) { looks.add(fresh); return }
        var victim = -1
        var worst = -2.0
        for (j in originCount until looks.size) {
            val s = dot(looks[j], fresh)
            if (s > worst) { worst = s; victim = j }
        }
        if (victim >= originCount) looks[victim] = fresh
    }

    /**
     * @param embeddings one ArcFace embedding per entry of [faces], same order. Used only in identity
     * mode; null means the frame has no embeddings, so nothing is swapped.
     */
    fun select(
        faces: List<V2FaceCandidate>,
        frameWidthPx: Float = 1f,
        embeddings: List<FloatArray?>? = null,
    ): V2FaceCandidate? {
        looks?.let { return selectByIdentity(faces, embeddings, it) }
        return selectByGeometry(faces, frameWidthPx)
    }

    private fun box(face: V2FaceCandidate) = Box(face.left.toDouble(), face.top.toDouble(), face.right.toDouble(), face.bottom.toDouble())
    private fun score(old: Box, candidate: Box): Double? {
        val ratio = candidate.area / old.area
        if (!ratio.isFinite() || ratio < 0.40 || ratio > 2.5) return null
        val intersection = max(0.0, min(old.right, candidate.right) - max(old.left, candidate.left)) *
            max(0.0, min(old.bottom, candidate.bottom) - max(old.top, candidate.top))
        val union = old.area + candidate.area - intersection
        val overlap = if (union > 0) intersection / union else 0.0
        val distance = hypot(candidate.centerX - old.centerX, candidate.centerY - old.centerY) /
            max(1.0, hypot(old.width, old.height))
        if (overlap < 0.12 && distance > 0.40) return null
        return overlap + (1.0 - min(1.0, distance)) * 0.30
    }
    private fun selectByGeometry(faces: List<V2FaceCandidate>, frameWidthPx: Float): V2FaceCandidate? {
        if (lost && !allowReacquire) return null
        val valid = faces.filter { it.valid() }
        if (seedWidthUnits != null && (lost || previous == null)) {
            // Picked-face mode: start on, or come back to, the face the owner chose.
            val pick = nearestToSeed(valid, frameWidthPx) ?: return null
            previous = box(pick); template = previous; missing = 0; lost = false; vx = 0.0; vy = 0.0
            return pick
        }
        if (lost) {
            val t = template ?: return null
            // Geometry alone cannot identify a person: require a clear, plausible candidate.
            val scored = valid.mapNotNull { f ->
                val b = box(f)
                val ratio = b.area / t.area
                val aspectDelta = kotlin.math.abs(b.width / b.height - t.width / t.height)
                if (ratio !in 0.45..2.2 || aspectDelta > 0.35) null
                else f to (1.0 - kotlin.math.abs(kotlin.math.ln(ratio)) * 0.30 - aspectDelta * 0.25)
            }.sortedByDescending { it.second }
            val best = scored.firstOrNull() ?: return null
            if (best.second < 0.55 || (scored.size > 1 && best.second - scored[1].second < 0.12)) return null
            previous = box(best.first); missing = 0; lost = false; vx = 0.0; vy = 0.0
            return best.first
        }
        val old = previous
        if (old == null) {
            val first = valid.maxByOrNull { it.area } ?: return null
            previous = box(first)
            template = previous
            return first
        }
        val decay = if (missing > 0) 1.0 / (missing + 1) else 0.0
        val predicted = Box(old.left + vx * decay, old.top + vy * decay, old.right + vx * decay, old.bottom + vy * decay)
        val scored = valid.mapNotNull { f -> score(predicted, box(f))?.let { f to it } }.sortedByDescending { it.second }
        val best = scored.firstOrNull()
        val ambiguous = scored.size > 1 && scored[0].second - scored[1].second < 0.15
        if (best == null) {
            // Nothing matched the predicted position: the face may genuinely have gone.
            missing++
            if (missing > maxMissing) lost = true
            return null
        }
        if (ambiguous) {
            // Two candidates scored almost equally. The face is still visible - the choice is
            // just unclear - so this must not count toward losing the lock. Counting it was
            // what made two-face frames and hand-near-face frames drop the tracker and skip
            // every following frame.
            //
            // Hysteresis: keep the *previously chosen* face instead of returning null. A null
            // here means "skip the swap and encode the original frame", so a scene that sits
            // near the tie threshold flapped between swapped and unswapped frames - the
            // sub-second blink the owner sees. Rejecting only the current frame cannot fix
            // that: the artifact is produced by the alternation, so the right answer is to stay
            // on the incumbent candidate and let the ambiguity counters decide when to give up.
            ambiguousFrames++
            val incumbent = scored.firstOrNull { c ->
                val b = box(c.first)
                kotlin.math.abs(b.centerX - old.centerX) + kotlin.math.abs(b.centerY - old.centerY) <
                    max(1.0, hypot(old.width, old.height)) * 0.25
            }
            if (incumbent != null) {
                missing = 0
                val next = box(incumbent.first)
                vx = (next.centerX - old.centerX).coerceIn(-old.width, old.width)
                vy = (next.centerY - old.centerY).coerceIn(-old.height, old.height)
                previous = next
                return incumbent.first
            }
            // Persistent ambiguity still has to give up eventually - a tracker that can never
            // choose is not tracking anyone. It just takes far longer than a true absence,
            // so a hand crossing the face costs a few frames rather than the rest of the clip.
            if (ambiguousFrames > maxMissing * 3L) lost = true
            return null
        }
        missing = 0
        val next = box(best.first)
        vx = (next.centerX - old.centerX).coerceIn(-old.width, old.width)
        vy = (next.centerY - old.centerY).coerceIn(-old.height, old.height)
        previous = next
        return best.first
    }
}
