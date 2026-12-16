package com.neroturbo.swap.v2;

import ai.onnxruntime.NodeInfo;
import ai.onnxruntime.OnnxJavaType;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OnnxTensorLike;
import ai.onnxruntime.OnnxValue;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import ai.onnxruntime.TensorInfo;
import java.nio.FloatBuffer;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Isolated, non-UI V2 tensor runtime for development. Not a complete renderer.
 * Input is already aligned RGB NCHW: source 112 with ImageNet normalization,
 * target 224 in [0,1]. No alignment, decoding, blending or image I/O occurs here.
 * Models must come from trusted local paths. The V2 UI uses this runtime via
 * an isolated pipeline; pretrained model rights remain an unresolved release gate.
 */
public final class V2TensorRuntime implements AutoCloseable {
    private static final long[] SRC = {1,3,112,112};
    private static final long[] EMB = {1,512};
    private static final long[] FEATURE = {1,512,7,7};
    private static final long[] TARGET = {1,3,224,224};
    private static final long[] MASK = {1,1,224,224};
    private static final long[][] PARAMS = {
        {1,3,4,4},{1,32,4,4},{1,64,4,4},{1,128,4,4},{1,256,4,4},
        {1,512,3,3},{1,512,3,3},{1,256,3,3},{1,128,3,3},
        {32,3,1,1},{64,32,1,1},{128,64,1,1},{256,128,1,1},
        {512,256,1,1},{256,512,1,1},{128,512,1,1},{64,256,1,1},{32,128,1,1}
    };
    private final OrtEnvironment env;
    private OrtSession identity;
    private OrtSession predictor;
    private final OrtSession swap;
    private OrtSession.Result prepared;
    private boolean closed;
    private boolean preparationReleased;

    public static final class Frame {
        public final float[] imageRgbNchw;
        public final float[] mask;
        public final double swapMs;
        private Frame(float[] image, float[] mask, double ms) {
            this.imageRgbNchw = image; this.mask = mask; this.swapMs = ms;
        }
    }
    public static final class PrepareTiming {
        public final double identityMs, predictorMs;
        private PrepareTiming(double identityMs, double predictorMs) {
            this.identityMs = identityMs; this.predictorMs = predictorMs;
        }
    }

    private V2TensorRuntime(OrtEnvironment env, OrtSession identity, OrtSession predictor, OrtSession swap) {
        this.env = env; this.identity = identity; this.predictor = predictor; this.swap = swap;
    }

    /** No session cache or derived model file is written. Paths must already be trusted. */
    public static V2TensorRuntime open(String identityPath, String predictorPath, String swapPath, int threads) throws OrtException {
        if (threads < 1 || threads > 8) throw new IllegalArgumentException("V2 threads must be 1–8");
        OrtEnvironment env = OrtEnvironment.getEnvironment();
        OrtSession id = null, pred = null, sw = null;
        boolean success = false;
        try (OrtSession.SessionOptions opts = new OrtSession.SessionOptions()) {
            opts.setIntraOpNumThreads(threads);
            opts.setInterOpNumThreads(1);
            opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
            id = env.createSession(identityPath, opts);
            pred = env.createSession(predictorPath, opts);
            sw = env.createSession(swapPath, opts);
            validateContracts(id, pred, sw);
            V2TensorRuntime result = new V2TensorRuntime(env, id, pred, sw);
            success = true;
            return result;
        } finally {
            if (!success) { closeQuietly(sw); closeQuietly(pred); closeQuietly(id); }
        }
    }

    private static void checkNodes(Map<String, NodeInfo> info, Map<String, long[]> expected) {
        if (!info.keySet().equals(expected.keySet())) throw new IllegalArgumentException("V2 model names do not match its required contract");
        for (Map.Entry<String,long[]> entry : expected.entrySet()) {
            Object value = info.get(entry.getKey()).getInfo();
            if (!(value instanceof TensorInfo)) throw new IllegalArgumentException("V2 requires tensor inputs and outputs");
            TensorInfo tensor = (TensorInfo)value;
            if (tensor.type != OnnxJavaType.FLOAT || !Arrays.equals(tensor.getShape(), entry.getValue()))
                throw new IllegalArgumentException("V2 tensor shape or type mismatch: " + entry.getKey());
        }
    }
    private static Map<String,long[]> single(String name, long[] shape) {
        return Collections.singletonMap(name, shape);
    }
    private static void validateContracts(OrtSession id, OrtSession pred, OrtSession sw) throws OrtException {
        checkNodes(id.getInputInfo(), single("image", SRC));
        Map<String,long[]> idOut = new LinkedHashMap<>();
        idOut.put("fetch_name_0", EMB); idOut.put("fetch_name_1", FEATURE);
        checkNodes(id.getOutputInfo(), idOut);
        Map<String,long[]> predIn = new LinkedHashMap<>();
        predIn.put("embedding", EMB); predIn.put("feature", FEATURE);
        checkNodes(pred.getInputInfo(), predIn);
        Map<String,long[]> predOut = new LinkedHashMap<>();
        Map<String,long[]> swIn = new LinkedHashMap<>();
        swIn.put("data", TARGET);
        for (int i = 0; i < PARAMS.length; i++) {
            predOut.put("fetch_name_" + i, PARAMS[i]); swIn.put("param_" + i, PARAMS[i]);
        }
        checkNodes(pred.getOutputInfo(), predOut);
        checkNodes(sw.getInputInfo(), swIn);
        Map<String,long[]> swOut = new LinkedHashMap<>();
        swOut.put("fetch_name_0", TARGET); swOut.put("fetch_name_1", MASK);
        checkNodes(sw.getOutputInfo(), swOut);
    }
    private static void validFloats(float[] data, int count, boolean unitRange) {
        if (data == null || data.length != count) throw new IllegalArgumentException("Invalid V2 tensor size");
        for (float f : data) {
            if (!Float.isFinite(f) || (unitRange && (f < 0f || f > 1f)))
                throw new IllegalArgumentException("Invalid V2 tensor value");
        }
    }
    private static OnnxTensor output(OrtSession.Result result, String name) {
        OnnxValue value = result.get(name).orElseThrow(() -> new IllegalArgumentException("Missing V2 output"));
        if (!(value instanceof OnnxTensor)) throw new IllegalArgumentException("Invalid V2 output type");
        return (OnnxTensor)value;
    }
    private static float[] copy(OnnxTensor tensor, int count) {
        float[] values = new float[count];
        FloatBuffer data = tensor.getFloatBuffer();
        if (data == null || data.remaining() != count) throw new IllegalArgumentException("Invalid V2 output size");
        data.get(values);
        validFloats(values, count, false);
        return values;
    }
    private void requireOpen() { if (closed) throw new IllegalStateException("V2 runtime is closed"); }
    private void requirePreparationAvailable() {
        requireOpen();
        if (preparationReleased) throw new IllegalStateException("V2 preparation sessions already released");
    }
    /**
     * One-way transition for a video with a prepared identity. Frees the source
     * sessions while retaining their independently owned predictor result for
     * frame rendering. No new identity can be prepared afterward; create a new
     * pipeline instead. This reduces sessions retained during render but does
     * not reduce initial loading peak or guarantee a measured memory saving.
     */
    public synchronized void releasePreparationSessions() throws OrtException {
        requireOpen();
        if (preparationReleased) {
            if (identity != null || predictor != null) throw new IllegalStateException("V2 source-session release failed");
            return;
        }
        if (prepared == null) throw new IllegalStateException("Prepare a V2 source first");
        preparationReleased = true;
        OrtException failure = null;
        try { identity.close(); identity = null; } catch (OrtException e) { failure = e; }
        try { predictor.close(); predictor = null; } catch (OrtException e) {
            if (failure == null) failure = e; else failure.addSuppressed(e);
        }
        if (failure != null) { clearIdentity(); throw failure; }
    }
    public synchronized void clearIdentity() {
        if (prepared != null) { prepared.close(); prepared = null; }
    }

    /** A failed identity preparation leaves no previous identity active. */
    public synchronized PrepareTiming prepare(float[] source) throws OrtException {
        requirePreparationAvailable(); clearIdentity();
        validFloats(source, 3 * 112 * 112, false);
        long start = System.nanoTime();
        try (OnnxTensor in = OnnxTensor.createTensor(env, FloatBuffer.wrap(source), SRC);
             OrtSession.Result idOut = identity.run(Collections.singletonMap("image", in))) {
            double identityMs = (System.nanoTime() - start) / 1_000_000.0;
            float[] embedding = copy(output(idOut, "fetch_name_0"), 512);
            double sum = 0;
            for (float v : embedding) sum += (double)v * v;
            if (!Double.isFinite(sum) || sum < 1e-12) throw new IllegalArgumentException("Invalid V2 identity embedding");
            double norm = Math.sqrt(sum);
            for (int i = 0; i < embedding.length; i++) embedding[i] = (float)(embedding[i] / norm);
            try (OnnxTensor emb = OnnxTensor.createTensor(env, FloatBuffer.wrap(embedding), EMB)) {
                Map<String,OnnxTensorLike> feed = new LinkedHashMap<>();
                feed.put("embedding", emb); feed.put("feature", output(idOut, "fetch_name_1"));
                start = System.nanoTime();
                OrtSession.Result result = predictor.run(feed);
                double predictorMs = (System.nanoTime() - start) / 1_000_000.0;
                try {
                    for (int i=0; i<PARAMS.length; i++) {
                        OnnxTensor p = output(result, "fetch_name_" + i);
                        if (!Arrays.equals(((TensorInfo)p.getInfo()).getShape(), PARAMS[i])) throw new IllegalArgumentException("Invalid V2 parameters");
                    }
                    prepared = result;
                } catch (Throwable t) { result.close(); throw t; }
                return new PrepareTiming(identityMs, predictorMs);
            } finally { Arrays.fill(embedding, 0f); }
        }
    }

    /**
     * Research-only equal-weight fusion of aligned same-person source tensors.
     * Used only for explicitly selected additional V2 source photos. Real-model visual
     * quality and identity consistency are unverified. All intermediate arrays are memory-only.
     * One source delegates to the existing path. Any failure invalidates old identity.
     */
    public synchronized PrepareTiming prepareManyExperimental(float[][] sources) throws OrtException {
        requirePreparationAvailable(); clearIdentity();
        if (sources == null || sources.length < 1)
            throw new IllegalArgumentException("At least one V2 source is required");
        return prepareSequence(sources.length, i -> sources[i], false);
    }

    /** Returns a newly owned source tensor; the runtime clears it after each source. */
    public interface SourceLoader { float[] load(int index); }

    /** Decode/align one source at a time. Caller must check cancellation/version inside loader. */
    public synchronized PrepareTiming prepareStreaming(int count, SourceLoader loader) throws OrtException {
        requirePreparationAvailable(); clearIdentity();
        if (count < 1 || loader == null) throw new IllegalArgumentException("At least one V2 source is required");
        return prepareSequence(count, loader, true);
    }

    private PrepareTiming prepareSequence(int count, SourceLoader loader, boolean clearLoaded) throws OrtException {
        if (count == 1) {
            float[] source = loader.load(0);
            try { return prepare(source); }
            finally { if (clearLoaded && source != null) Arrays.fill(source, 0f); }
        }
        double identityMs = 0;
        try (V2SourceFusion fusion = new V2SourceFusion(count)) {
            for (int sourceIndex=0; sourceIndex<count; sourceIndex++) {
                float[] source = loader.load(sourceIndex);
                try {
                validFloats(source, 3 * 112 * 112, false);
                long start = System.nanoTime();
                try (OnnxTensor in = OnnxTensor.createTensor(env, FloatBuffer.wrap(source), SRC);
                     OrtSession.Result idOut = identity.run(Collections.singletonMap("image", in))) {
                    identityMs += (System.nanoTime() - start) / 1_000_000.0;
                    float[] e = copy(output(idOut, "fetch_name_0"), 512);
                    float[] f = null;
                    try {
                        f = copy(output(idOut, "fetch_name_1"), 512 * 7 * 7);
                        fusion.add(e, f);
                    } finally { Arrays.fill(e, 0f); if (f != null) Arrays.fill(f, 0f); }
                }
                } finally { if (clearLoaded && source != null) Arrays.fill(source, 0f); }
            }
            try (V2SourceFusion.Result fused = fusion.finish();
                 OnnxTensor emb = OnnxTensor.createTensor(env, FloatBuffer.wrap(fused.embedding), EMB);
                 OnnxTensor feat = OnnxTensor.createTensor(env, FloatBuffer.wrap(fused.feature), FEATURE)) {
                Map<String,OnnxTensorLike> feed = new LinkedHashMap<>();
                feed.put("embedding", emb); feed.put("feature", feat);
                long start = System.nanoTime();
                OrtSession.Result result = predictor.run(feed);
                double predictorMs = (System.nanoTime() - start) / 1_000_000.0;
                try {
                    for (int i=0; i<PARAMS.length; i++) {
                        OnnxTensor p = output(result, "fetch_name_" + i);
                        if (!Arrays.equals(((TensorInfo)p.getInfo()).getShape(), PARAMS[i]))
                            throw new IllegalArgumentException("Invalid V2 parameters");
                    }
                    prepared = result;
                } catch (Throwable t) { result.close(); throw t; }
                return new PrepareTiming(identityMs, predictorMs);
            }
        }
    }

    public synchronized Frame swap(float[] target) throws OrtException {
        requireOpen();
        if (prepared == null) throw new IllegalStateException("Prepare a V2 source first");
        validFloats(target, 3 * 224 * 224, true);
        try (OnnxTensor in = OnnxTensor.createTensor(env, FloatBuffer.wrap(target), TARGET)) {
            Map<String,OnnxTensorLike> feed = new LinkedHashMap<>();
            feed.put("data", in);
            for (int i=0; i<PARAMS.length; i++) feed.put("param_" + i, output(prepared, "fetch_name_" + i));
            long start = System.nanoTime();
            try (OrtSession.Result result = swap.run(feed)) {
                double ms = (System.nanoTime() - start) / 1_000_000.0;
                return new Frame(copy(output(result, "fetch_name_0"), 3 * 224 * 224), copy(output(result, "fetch_name_1"), 224 * 224), ms);
            }
        }
    }
    private static void closeQuietly(OrtSession s) { if (s != null) try { s.close(); } catch (OrtException ignored) {} }
    @Override public synchronized void close() {
        if (closed) return;
        clearIdentity(); closed = true;
        closeQuietly(swap); closeQuietly(predictor); closeQuietly(identity);
    }
}
