package com.neroturbo.swap.v2;
import java.nio.ByteBuffer;
/** Host test declaration only; no app/UI integration or runtime library loading. */
final class V2NeonJniResearch {
    static native boolean convert(ByteBuffer y,int yPosition,int yLimit,int yRow,int yPixel,
        ByteBuffer u,int uPosition,int uLimit,int uRow,int uPixel,ByteBuffer v,int vPosition,int vLimit,int vRow,int vPixel,
        int width,int height,int left,int top,int right,int bottom,int rotation,int matrix709,int fullRange,int[] output);
}
