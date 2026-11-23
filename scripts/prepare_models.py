#!/usr/bin/env python3
"""
Downloads (into /var/tmp/models cache) and builds the lightweight TurboSwap v0.9.0
quantized/FP16 ONNX pack into dist_models/ (for optional mirror hosting or local import):
  1. arcface_r50_int8.onnx        (ArcFace w600k_r50 -> QUInt8 with final Gemm/MatMul protected)
  2. crossface_hififace_fp16.onnx (CrossFace converter -> FP16 for zero identity drift)
  3. hififace_256_int8.onnx       (HiFiFace 256 -> selective QUInt8 preserving input/output Convs)
  4. bisenet_r18_int8.onnx        (BiSeNet ResNet18 face parser -> selective QUInt8, MIT)
"""
import os
import sys
import urllib.request
import onnx
from onnxruntime.quantization import quantize_dynamic, QuantType

CACHE_DIR = "/var/tmp/models"
OUT_DIR = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "dist_models")

SOURCES = {
    "arcface_w600k_r50.onnx": "https://huggingface.co/facefusion/models-3.0.0/resolve/main/arcface_w600k_r50.onnx",
    "crossface_hififace.onnx": "https://huggingface.co/facefusion/models-3.4.0/resolve/main/crossface_hififace.onnx",
    "hififace_unofficial_256.onnx": "https://huggingface.co/facefusion/models-3.1.0/resolve/main/hififace_unofficial_256.onnx",
    "bisenet_resnet_18.onnx": "https://huggingface.co/facefusion/models-3.1.0/resolve/main/bisenet_resnet_18.onnx",
}


def ensure_cached(filename: str, url: str) -> str:
    os.makedirs(CACHE_DIR, exist_ok=True)
    dst = os.path.join(CACHE_DIR, filename)
    if not os.path.exists(dst) or os.path.getsize(dst) < 1024 * 1024:
        print(f"Downloading {filename}...")
        urllib.request.urlretrieve(url, dst)
    return dst


def main() -> int:
    os.makedirs(OUT_DIR, exist_ok=True)

    p_arc = ensure_cached("arcface_w600k_r50.onnx", SOURCES["arcface_w600k_r50.onnx"])
    p_conv = ensure_cached("crossface_hififace.onnx", SOURCES["crossface_hififace.onnx"])
    p_hf = ensure_cached("hififace_unofficial_256.onnx", SOURCES["hififace_unofficial_256.onnx"])
    p_bis = ensure_cached("bisenet_resnet_18.onnx", SOURCES["bisenet_resnet_18.onnx"])

    out_arc = os.path.join(OUT_DIR, "arcface_r50_int8.onnx")
    out_conv = os.path.join(OUT_DIR, "crossface_hififace_fp16.onnx")
    out_hf = os.path.join(OUT_DIR, "hififace_256_int8.onnx")
    out_bis = os.path.join(OUT_DIR, "bisenet_r18_int8.onnx")

    if not os.path.exists(out_arc):
        print("Quantizing arcface_r50 -> INT8 (protecting final fc projection)...")
        m = onnx.load(p_arc)
        fc_nodes = [n.name for n in m.graph.node if n.op_type in ("Gemm", "MatMul")]
        exclude = fc_nodes[-2:] if fc_nodes else []
        quantize_dynamic(p_arc, out_arc, weight_type=QuantType.QUInt8, nodes_to_exclude=exclude)

    if not os.path.exists(out_conv):
        print("Converting crossface_hififace -> FP16...")
        try:
            from onnxconverter_common import float16
            m = onnx.load(p_conv)
            m_fp16 = float16.convert_float_to_float16(m, keep_io_types=True)
            onnx.save(m_fp16, out_conv)
        except ImportError:
            import shutil
            print("onnxconverter_common not installed; copying FP32 crossface_hififace.onnx")
            shutil.copyfile(p_conv, os.path.join(OUT_DIR, "crossface_hififace.onnx"))

    if not os.path.exists(out_hf):
        print("Selective-INT8 quantizing hififace_256...")
        m = onnx.load(p_hf)
        conv_names = [n.name for n in m.graph.node if n.op_type == "Conv"]
        exclude = [conv_names[0], conv_names[-1]] if len(conv_names) >= 2 else []
        quantize_dynamic(p_hf, out_hf, weight_type=QuantType.QUInt8, nodes_to_exclude=exclude)

    if not os.path.exists(out_bis):
        print("Selective-INT8 quantizing bisenet_resnet_18...")
        m = onnx.load(p_bis)
        conv_names = [n.name for n in m.graph.node if n.op_type == "Conv"]
        exclude = conv_names[-2:] if len(conv_names) >= 2 else []
        quantize_dynamic(p_bis, out_bis, weight_type=QuantType.QUInt8, nodes_to_exclude=exclude)

    for p in os.listdir(OUT_DIR):
        fp = os.path.join(OUT_DIR, p)
        print(f"Ready: {fp} ({os.path.getsize(fp) / 1e6:.2f} MB)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
