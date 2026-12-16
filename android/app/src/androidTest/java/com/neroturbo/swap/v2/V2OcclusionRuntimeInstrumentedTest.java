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

/** Synthetic ONNX test model only. Does not test real foreground segmentation or speed. */
@RunWith(AndroidJUnit4.class)
public class V2OcclusionRuntimeInstrumentedTest {
    private File copyModel(String name) throws Exception {
        Context test=InstrumentationRegistry.getInstrumentation().getContext();
        Context app=InstrumentationRegistry.getInstrumentation().getTargetContext();
        File file=File.createTempFile("v2-occ-synthetic-", ".onnx", app.getCacheDir());
        try(InputStream in=test.getAssets().open("v2/"+name+".onnx"); FileOutputStream out=new FileOutputStream(file)) {
            byte[] bytes=new byte[4096]; int n;
            while((n=in.read(bytes))!=-1) out.write(bytes,0,n);
            return file;
        } catch(Throwable t) { file.delete(); throw t; }
    }
    @Test public void alignedOriginalFlowsThroughSyntheticModelAndOutputClears() throws Exception {
        File file=copyModel("synthetic_occlusion");
        try {
            V2OcclusionRuntime runtime=V2OcclusionRuntime.open(file.getAbsolutePath(),1);
            try {
                int n=224*224; float[] crop=new float[3*n]; Arrays.fill(crop,0,n,1f);
                V2OcclusionRuntime.Result result=runtime.infer(crop);
                try {
                    assertEquals(n,result.protection.length);
                    assertEquals(2f/3f,result.protection[112*224+112],1e-5f);
                    assertTrue(result.prepareMs>=0 && result.inferenceMs>=0 && result.postprocessMs>=0);
                    assertEquals(1f,crop[0],0f);
                } finally { result.close(); }
                assertEquals(0f,result.protection[112*224+112],0f);
                Arrays.fill(crop,0f);
                try(V2OcclusionRuntime.Result dark=runtime.infer(crop)) { assertEquals(1f,dark.protection[0],0f); }
            } finally { runtime.close(); }
            try { runtime.infer(new float[3*224*224]); fail("closed runtime accepted inference"); }
            catch(IllegalStateException expected) { }
        } finally { file.delete(); }
    }
    @Test public void syntheticProtectionFlowsThroughFullStillPipeline() throws Exception {
        File id=copyModel("identity"), predictor=copyModel("predictor"), swap=copyModel("dynamic_swap"), mask=copyModel("synthetic_occlusion");
        try {
            int n=224*224;
            int[] source=new int[n],target=new int[n]; Arrays.fill(source,0xffeeeeee); Arrays.fill(target,0xff000000);
            float[] landmarks={79,90,145,90,112,128,88,159,136,159};
            int[] normal,protectedPixels;
            try(V2StillPipeline p=V2StillPipeline.open(id.getAbsolutePath(),predictor.getAbsolutePath(),swap.getAbsolutePath(),1)) {
                p.prepareSource(source,224,224,landmarks);
                V2StillPipeline.Result r=p.swapTarget(target,224,224,landmarks);
                normal=r.pixelsArgb; assertEquals(0,r.protectionInferenceMs,0);
            }
            try(V2StillPipeline p=V2StillPipeline.openWithProtection(id.getAbsolutePath(),predictor.getAbsolutePath(),swap.getAbsolutePath(),mask.getAbsolutePath(),1,false,false)) {
                p.prepareSource(source,224,224,landmarks);
                V2StillPipeline.Result r=p.swapTarget(target,224,224,landmarks);
                protectedPixels=r.pixelsArgb; assertTrue(r.protectionInferenceMs>0);
            }
            int changed=0;
            for(int i=0;i<n;i++) { if(normal[i]!=target[i])changed++; assertEquals(target[i],protectedPixels[i]); }
            assertTrue("synthetic swap must affect pixels",changed>0);
            Arrays.fill(source,0); Arrays.fill(target,0); Arrays.fill(normal,0); Arrays.fill(protectedPixels,0);
        } finally { id.delete(); predictor.delete(); swap.delete(); mask.delete(); }
    }
    @Test public void rejectsAnUnrelatedModelContract() throws Exception {
        File file=copyModel("identity");
        try {
            try(V2OcclusionRuntime ignored=V2OcclusionRuntime.open(file.getAbsolutePath(),1)) { fail("bad contract accepted"); }
            catch(IllegalArgumentException expected) { }
        } finally { file.delete(); }
    }
}
