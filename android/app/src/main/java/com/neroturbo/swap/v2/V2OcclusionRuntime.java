package com.neroturbo.swap.v2;

import ai.onnxruntime.NodeInfo;
import ai.onnxruntime.OnnxJavaType;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OnnxValue;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import ai.onnxruntime.TensorInfo;
import java.nio.FloatBuffer;
import java.util.Arrays;
import java.util.Collections;
import java.util.Map;

/**
 * Research-only local ONNX occlusion inference. Not wired to app rendering.
 * It accepts an aligned ORIGINAL target crop; no input media is uploaded.
 * Model path must be verified by the caller; model and rights are separate.
 */
final class V2OcclusionRuntime implements AutoCloseable {
    private static final String INPUT = "xseg_input:0", OUTPUT = "xseg_output:0";
    private static final long[] INPUT_SHAPE = {1,256,256,3}, OUTPUT_SHAPE = {1,256,256,1};
    private final OrtEnvironment env;
    private final OrtSession session;
    private boolean closed;

    static final class Result implements AutoCloseable {
        final float[] protection;
        final double prepareMs, inferenceMs, postprocessMs;
        Result(float[] protection, double prepareMs, double inferenceMs, double postprocessMs) {
            this.protection=protection; this.prepareMs=prepareMs;
            this.inferenceMs=inferenceMs; this.postprocessMs=postprocessMs;
        }
        @Override public void close() { Arrays.fill(protection,0f); }
    }
    private V2OcclusionRuntime(OrtEnvironment env, OrtSession session) { this.env=env; this.session=session; }

    static V2OcclusionRuntime open(String path, int threads) throws OrtException {
        if(path==null || path.isEmpty() || threads<1 || threads>8) throw new IllegalArgumentException("Invalid occlusion runtime configuration");
        OrtEnvironment env=OrtEnvironment.getEnvironment();
        OrtSession session=null; boolean success=false;
        try(OrtSession.SessionOptions opts=new OrtSession.SessionOptions()) {
            opts.setIntraOpNumThreads(threads); opts.setInterOpNumThreads(1);
            opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
            session=env.createSession(path,opts);
            validateInfo(session.getInputInfo(),INPUT,INPUT_SHAPE);
            validateInfo(session.getOutputInfo(),OUTPUT,OUTPUT_SHAPE);
            V2OcclusionRuntime result=new V2OcclusionRuntime(env,session);
            success=true; return result;
        } finally { if(!success && session!=null) session.close(); }
    }
    private static void validateInfo(Map<String,NodeInfo> nodes, String name, long[] expected) {
        if(nodes.size()!=1 || !nodes.containsKey(name) || !(nodes.get(name).getInfo() instanceof TensorInfo))
            throw new IllegalArgumentException("Invalid occlusion model nodes");
        TensorInfo info=(TensorInfo)nodes.get(name).getInfo();
        long[] shape=info.getShape();
        if(info.type!=OnnxJavaType.FLOAT || shape.length!=4 || (shape[0]!=1 && shape[0]!=-1))
            throw new IllegalArgumentException("Invalid occlusion tensor contract");
        for(int i=1;i<4;i++) if(shape[i]!=expected[i]) throw new IllegalArgumentException("Invalid occlusion tensor shape");
    }
    /** Caller closes result, and retains/clears its own target input tensor. */
    synchronized Result infer(float[] targetRgbNchw) throws OrtException {
        if(closed) throw new IllegalStateException("Occlusion runtime closed");
        long t=System.nanoTime();
        float[] input=V2OcclusionPreparation.fromRgbNchw(targetRgbNchw);
        double prepareMs=(System.nanoTime()-t)/1_000_000.0;
        float[] raw=null, protection=null;
        try(OnnxTensor tensor=OnnxTensor.createTensor(env,FloatBuffer.wrap(input),INPUT_SHAPE)) {
            t=System.nanoTime();
            try(OrtSession.Result result=session.run(Collections.singletonMap(INPUT,tensor))) {
                double inferMs=(System.nanoTime()-t)/1_000_000.0;
                t=System.nanoTime();
                OnnxValue value=result.get(OUTPUT).orElseThrow(() -> new IllegalArgumentException("Missing occlusion output"));
                if(!(value instanceof OnnxTensor)) throw new IllegalArgumentException("Invalid occlusion output");
                OnnxTensor output=(OnnxTensor)value;
                if(!(output.getInfo() instanceof TensorInfo) || !Arrays.equals(((TensorInfo)output.getInfo()).getShape(), OUTPUT_SHAPE))
                    throw new IllegalArgumentException("Invalid occlusion output dimensions");
                FloatBuffer data=output.getFloatBuffer();
                if(data==null || data.remaining()!=256*256) throw new IllegalArgumentException("Invalid occlusion output length");
                raw=new float[256*256]; data.get(raw);
                protection=V2OcclusionPreparation.rawToProtection(raw);
                Result out=new Result(protection,prepareMs,inferMs,(System.nanoTime()-t)/1_000_000.0);
                protection=null; return out;
            }
        } finally {
            Arrays.fill(input,0f);
            if(raw!=null) Arrays.fill(raw,0f);
            if(protection!=null) Arrays.fill(protection,0f);
        }
    }
    @Override public synchronized void close() throws OrtException {
        if(!closed) { closed=true; session.close(); }
    }
}
