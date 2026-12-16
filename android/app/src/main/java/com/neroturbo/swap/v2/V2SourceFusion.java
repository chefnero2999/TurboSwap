package com.neroturbo.swap.v2;

import java.util.Arrays;

/**
 * In-memory fixed-size accumulator for experimental equal-weight source fusion.
 * Caller supplies the expected count before the first source so the numerical
 * operation/order matches the existing implementation. Not identity verification.
 * Returned arrays are caller-owned and must be cleared. No disk or network I/O.
 */
final class V2SourceFusion implements AutoCloseable {
    static final int EMBEDDING=512, FEATURE=512*7*7;
    private final int expected;
    private final double[] embeddingSum=new double[EMBEDDING], featureSum=new double[FEATURE];
    private int count;
    private boolean closed, finished;
    V2SourceFusion(int expected) {
        if(expected<2) throw new IllegalArgumentException("At least two sources required");
        this.expected=expected;
    }
    static final class Result implements AutoCloseable {
        final float[] embedding, feature;
        Result(float[] embedding,float[] feature) { this.embedding=embedding; this.feature=feature; }
        @Override public void close() { Arrays.fill(embedding,0f); Arrays.fill(feature,0f); }
    }
    private static void valid(float[] a,int n) {
        if(a==null || a.length!=n)throw new IllegalArgumentException("Invalid source fusion tensor");
        for(float v:a)if(!Float.isFinite(v))throw new IllegalArgumentException("Invalid source fusion values");
    }
    void add(float[] embedding,float[] feature) {
        if(closed || finished || count>=expected)throw new IllegalStateException("Source fusion is not accepting inputs");
        valid(embedding,EMBEDDING); valid(feature,FEATURE);
        double norm2=0; for(float v:embedding)norm2+=(double)v*v;
        if(!Double.isFinite(norm2) || norm2<1e-12)throw new IllegalArgumentException("Invalid V2 identity embedding");
        double norm=Math.sqrt(norm2);
        for(int i=0;i<embedding.length;i++)embeddingSum[i]+=embedding[i]/norm;
        for(int i=0;i<feature.length;i++)featureSum[i]+=feature[i]/(double)expected;
        count++;
    }
    Result finish() {
        if(closed || finished || count!=expected)throw new IllegalStateException("Incomplete source fusion");
        double norm2=0; for(double v:embeddingSum)norm2+=v*v;
        if(!Double.isFinite(norm2) || norm2<1e-12)throw new IllegalArgumentException("Incompatible V2 source embeddings");
        double norm=Math.sqrt(norm2);
        float[] embedding=new float[EMBEDDING],feature=new float[FEATURE];
        try {
            for(int i=0;i<embedding.length;i++)embedding[i]=(float)(embeddingSum[i]/norm);
            for(int i=0;i<feature.length;i++)feature[i]=(float)featureSum[i];
            valid(embedding,EMBEDDING);valid(feature,FEATURE);
            finished=true;
            return new Result(embedding,feature);
        } catch(Throwable t) { Arrays.fill(embedding,0f);Arrays.fill(feature,0f);throw t; }
    }
    @Override public void close() {
        if(!closed){closed=true;Arrays.fill(embeddingSum,0d);Arrays.fill(featureSum,0d);}
    }
}
