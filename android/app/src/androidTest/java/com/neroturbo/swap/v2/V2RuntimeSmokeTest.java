package com.neroturbo.swap.v2;

import static org.junit.Assert.*;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import android.content.Context;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.Arrays;

/** Synthetic graphs only: tests the Android ORT Java/tensor plumbing, not real V2 models or quality. */
@RunWith(AndroidJUnit4.class)
public class V2RuntimeSmokeTest {
    private static File model(Context testContext, Context targetContext, String name) throws Exception {
        File file = File.createTempFile("v2-synthetic-", ".onnx", targetContext.getCacheDir());
        try (InputStream in = testContext.getAssets().open("v2/" + name + ".onnx");
             FileOutputStream out = new FileOutputStream(file)) {
            byte[] buf = new byte[4096]; int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            return file;
        } catch (Throwable t) { file.delete(); throw t; }
    }
    private static float[] source(float r, float g, float b) {
        int plane = 112*112;
        float[] a = new float[3*plane];
        Arrays.fill(a, 0, plane, r); Arrays.fill(a, plane, 2*plane, g); Arrays.fill(a, 2*plane, 3*plane, b);
        return a;
    }
    @Test public void alignedSourcePreparationMatchesRawMultiSourcePath() throws Exception {
        Context testContext = InstrumentationRegistry.getInstrumentation().getContext();
        Context targetContext = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File identity = null, predictor = null, swap = null;
        try {
            identity = model(testContext,targetContext,"identity"); predictor = model(testContext,targetContext,"predictor");
            swap = model(testContext,targetContext,"dynamic_swap");
            int[] first = new int[64*64], second = new int[64*64], target = new int[64*64];
            Arrays.fill(first,0xff995533); Arrays.fill(second,0xff337799); Arrays.fill(target,0xff776655);
            float[] points={18,20,45,20,32,30,23,43,41,43};
            V2Alignment.Aligned a=V2Alignment.prepare(first,64,64,points);
            V2Alignment.Aligned b=V2Alignment.prepare(second,64,64,points);
            try (V2StillPipeline p=V2StillPipeline.open(identity.getAbsolutePath(),predictor.getAbsolutePath(),swap.getAbsolutePath(),1)) {
                p.prepareSourcesExperimental(new int[][] {first,second},new int[] {64,64},new int[] {64,64},new float[][] {points,points});
                int[] expected=p.swapTarget(target,64,64,points).pixelsArgb;
                p.prepareAlignedSources(new float[][] {a.sourceRgbNchw,b.sourceRgbNchw});
                int[] actual=p.swapTarget(target,64,64,points).pixelsArgb;
                assertArrayEquals(expected,actual);
            } finally {
                Arrays.fill(a.sourceRgbNchw,0f); Arrays.fill(a.targetRgbNchw,0f);
                Arrays.fill(b.sourceRgbNchw,0f); Arrays.fill(b.targetRgbNchw,0f);
                Arrays.fill(first,0); Arrays.fill(second,0); Arrays.fill(target,0);
            }
        } finally {
            if(identity!=null) identity.delete(); if(predictor!=null) predictor.delete(); if(swap!=null) swap.delete();
        }
    }

    @Test public void diagnosticCaptureMatchesNormalOutputAndClearsOnCallbackFailure() throws Exception {
        Context testContext=InstrumentationRegistry.getInstrumentation().getContext();
        Context targetContext=InstrumentationRegistry.getInstrumentation().getTargetContext();
        File identity=null,predictor=null,swap=null;
        int[] source=new int[64*64],target=new int[64*64];
        float[] points={18,20,45,20,32,30,23,43,41,43};
        Arrays.fill(source,0xff995533); Arrays.fill(target,0xff776655);
        try {
            identity=model(testContext,targetContext,"identity"); predictor=model(testContext,targetContext,"predictor");
            swap=model(testContext,targetContext,"dynamic_swap");
            try(V2StillPipeline p=V2StillPipeline.open(identity.getAbsolutePath(),predictor.getAbsolutePath(),swap.getAbsolutePath(),1)) {
                p.prepareSource(source,64,64,points);
                int[] expected=p.swapTarget(target,64,64,points).pixelsArgb;
                final V2FrameDiagnostics[] seen={null};
                int[] actual=p.swapTargetWithDiagnostics(target,64,64,points,12345,view -> {
                    seen[0]=view;
                    assertEquals(12345,view.presentationTimeUs);
                    assertArrayEquals(target,view.originalArgb);
                    assertArrayEquals(expected,view.compositeArgb);
                    assertEquals(224*224,view.processedAlpha.length);
                    assertEquals(224*224,view.rawMask.length);
                    assertTrue(Float.isFinite(view.modelImageRgb[0]));
                }).pixelsArgb;
                assertArrayEquals(expected,actual);
                assertEquals(0,seen[0].originalArgb[0]);
                assertEquals(0f,seen[0].rawMask[0],0f);
                try {
                    p.swapTargetWithDiagnostics(target,64,64,points,1,view -> { seen[0]=view; throw new IllegalStateException("test"); });
                    fail("listener failure should propagate");
                } catch(IllegalStateException expectedFailure) { assertEquals("test",expectedFailure.getMessage()); }
                assertEquals(0,seen[0].originalArgb[0]);
                assertEquals(0f,seen[0].modelImageRgb[0],0f);
            }
        } finally {
            Arrays.fill(source,0); Arrays.fill(target,0); Arrays.fill(points,0f);
            if(identity!=null) identity.delete(); if(predictor!=null) predictor.delete(); if(swap!=null) swap.delete();
        }
    }

    @Test public void syntheticModelsIdentitySwitchAndCleanup() throws Exception {
        Context testContext = InstrumentationRegistry.getInstrumentation().getContext();
        Context targetContext = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File identity = null, predictor = null, swap = null;
        try {
            identity = model(testContext,targetContext,"identity");
            predictor = model(testContext,targetContext,"predictor");
            swap = model(testContext,targetContext,"dynamic_swap");
            try (V2TensorRuntime rt = V2TensorRuntime.open(identity.getAbsolutePath(),predictor.getAbsolutePath(),swap.getAbsolutePath(),1)) {
                float[] a = source(.1f,.2f,.3f), b = source(.8f,.2f,.1f);
                float[] target = new float[3*224*224]; Arrays.fill(target,.2f);
                rt.prepare(a); V2TensorRuntime.Frame first = rt.swap(target);
                assertEquals(3*224*224, first.imageRgbNchw.length); assertEquals(224*224, first.mask.length);
                assertTrue(Float.isFinite(first.imageRgbNchw[0])); assertTrue(Float.isFinite(first.mask[0]));
                rt.prepare(b); V2TensorRuntime.Frame second = rt.swap(target);
                assertTrue("Synthetic identities should produce different results", Math.abs(first.imageRgbNchw[0] - second.imageRgbNchw[0]) > 1e-5f);
                rt.prepare(a); V2TensorRuntime.Frame again = rt.swap(target);
                assertArrayEquals(first.imageRgbNchw, again.imageRgbNchw, 0f);
                assertArrayEquals(first.mask, again.mask, 0f);
                rt.prepareManyExperimental(new float[][] {a, a});
                assertEquals(first.imageRgbNchw[0], rt.swap(target).imageRgbNchw[0], 2e-6f);
                rt.prepareManyExperimental(new float[][] {a, a, a, a, a, a});
                assertEquals(first.imageRgbNchw[0], rt.swap(target).imageRgbNchw[0], 2e-6f);
                rt.prepareManyExperimental(new float[][] {a, b}); float ab = rt.swap(target).imageRgbNchw[0];
                final float[][] previous={null};
                rt.prepareStreaming(2,index -> {
                    if(previous[0]!=null) for(float v:previous[0]) assertEquals(0f,v,0f);
                    previous[0]=(index==0?a:b).clone();return previous[0];
                });
                for(float v:previous[0]) assertEquals(0f,v,0f);
                assertEquals(ab,rt.swap(target).imageRgbNchw[0],0f);
                rt.prepareStreaming(1,index -> { previous[0]=a.clone(); return previous[0]; });
                for(float v:previous[0]) assertEquals(0f,v,0f);
                assertEquals(first.imageRgbNchw[0],rt.swap(target).imageRgbNchw[0],0f);
                try { rt.prepareStreaming(2,index -> { if(index==1) throw new IllegalStateException("loader failed"); previous[0]=a.clone(); return previous[0]; }); fail("loader failure ignored"); }
                catch(IllegalStateException expected) { assertEquals("loader failed",expected.getMessage()); }
                for(float v:previous[0]) assertEquals(0f,v,0f);
                try { rt.swap(target); fail("loader failure left stale identity"); } catch(IllegalStateException expected) {}
                rt.prepareManyExperimental(new float[][] {b, a}); float ba = rt.swap(target).imageRgbNchw[0];
                assertEquals(ab, ba, 2e-6f);
                assertTrue(Math.abs(ab - first.imageRgbNchw[0]) > 1e-5f);
                try { rt.prepareManyExperimental(new float[][] {a, new float[] {Float.NaN}}); fail("invalid multi-source accepted"); } catch (IllegalArgumentException expected) {}
                try { rt.swap(target); fail("multi-source failure left stale identity"); } catch (IllegalStateException expected) {}
                try { rt.prepare(new float[] {Float.NaN}); fail("invalid source accepted"); } catch (IllegalArgumentException expected) {}
                try { rt.swap(target); fail("stale identity accepted"); } catch (IllegalStateException expected) {}
                rt.prepareStreaming(2,index -> (index==0?a:b).clone());
                V2TensorRuntime.Frame beforeRelease=rt.swap(target);
                rt.releasePreparationSessions(); rt.releasePreparationSessions();
                V2TensorRuntime.Frame afterRelease=rt.swap(target);
                assertArrayEquals(beforeRelease.imageRgbNchw,afterRelease.imageRgbNchw,0f);
                assertArrayEquals(beforeRelease.mask,afterRelease.mask,0f);
                try { rt.prepare(a); fail("released sessions accepted new source"); } catch (IllegalStateException expected) {}
                assertArrayEquals(beforeRelease.imageRgbNchw,rt.swap(target).imageRgbNchw,0f);
                rt.clearIdentity();
                try { rt.swap(target); fail("cleared source accepted"); } catch (IllegalStateException expected) {}
            }
        } finally {
            if (identity != null) identity.delete(); if (predictor != null) predictor.delete(); if (swap != null) swap.delete();
        }
    }
}
