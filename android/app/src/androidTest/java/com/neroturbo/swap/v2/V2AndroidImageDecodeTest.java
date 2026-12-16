package com.neroturbo.swap.v2;

import static org.junit.Assert.*;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.Arrays;

/** Original-resolution and orientation check using an invented, solid-color JPEG only. */
@RunWith(AndroidJUnit4.class)
public class V2AndroidImageDecodeTest {
    private static byte[] orientedJpeg() throws Exception {
        Bitmap bitmap = Bitmap.createBitmap(2000,1000,Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(Color.rgb(120,80,50));
        byte[] jpeg;
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG,90,out)); jpeg=out.toByteArray();
        } finally { bitmap.recycle(); }
        // Minimal little-endian EXIF IFD with orientation=6 (rotate 90° clockwise).
        byte[] exif = new byte[] {(byte)0xff,(byte)0xe1,0,0x22,'E','x','i','f',0,0,
            'I','I',0x2a,0,8,0,0,0,1,0,0x12,1,3,0,1,0,0,0,6,0,0,0,0,0,0,0};
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            out.write(jpeg,0,2); out.write(exif); out.write(jpeg,2,jpeg.length-2);
            return out.toByteArray();
        } finally { Arrays.fill(jpeg,(byte)0); }
    }
    @Test public void previewAndOriginalRespectExifOrientation() throws Exception {
        byte[] bytes=orientedJpeg(); Bitmap preview=null,full=null;
        try {
            preview=ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes)), (decoder,info,source)->{
                decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                int width=info.getSize().getWidth(),height=info.getSize().getHeight();
                int longest=Math.max(width,height);
                if(longest>1600) decoder.setTargetSize(Math.max(1,(int)Math.round(width*1600.0/longest)),Math.max(1,(int)Math.round(height*1600.0/longest)));
            });
            full=ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes)), (decoder,info,source)->decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE));
            assertEquals(1000,full.getWidth()); assertEquals(2000,full.getHeight());
            assertEquals(800,preview.getWidth()); assertEquals(1600,preview.getHeight());
            assertEquals(2_000_000L,(long)full.getWidth()*full.getHeight());
        } finally {
            Arrays.fill(bytes,(byte)0);
            if(preview!=null)preview.recycle(); if(full!=null)full.recycle();
        }
    }
}
