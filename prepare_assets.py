#!/usr/bin/env python3
"""Generate the sounds and fetch the verified scene model before an Android build."""
import runpy
from pathlib import Path

ROOT = Path(__file__).resolve().parent


def main():
    runpy.run_path(str(ROOT / "generate_sounds.py"), run_name="__main__")
    # [BARU] Fetch and verify the Apache-2.0 PP-MobileSeg model during CI.
    # Append ArgMax so Android receives only class IDs, not 150 full-size float planes.
    import hashlib, urllib.request, onnx
    from onnx import helper, TensorProto
    assets = ROOT / "app/src/main/assets"
    assets.mkdir(parents=True, exist_ok=True)
    source = "https://huggingface.co/srom5/pp-mobileseg-base-ade20k-onnx/resolve/main/pp-mobileseg-base.onnx"
    expected = "7ce5e6dd5ca4496bab5b995dc14b6c5218d48f75c0abbb5c90093473614c033f"
    with urllib.request.urlopen(source, timeout=120) as response:
        data = response.read(24139152)
    if len(data) != 24139151 or hashlib.sha256(data).hexdigest() != expected:
        raise SystemExit("Scene model checksum mismatch")
    model = onnx.load_model_from_string(data)
    original = model.graph.output[0].name
    model.graph.node.append(helper.make_node("ArgMax", [original], ["lockstudio_scene_ids"], axis=1, keepdims=0))
    del model.graph.output[:]
    model.graph.output.append(helper.make_tensor_value_info("lockstudio_scene_ids", TensorProto.INT64, [1,512,512]))
    onnx.checker.check_model(model)
    onnx.save(model, assets / "scene_depth.onnx")
    with urllib.request.urlopen("https://www.apache.org/licenses/LICENSE-2.0.txt", timeout=60) as response:
        (assets / "scene_model_LICENSE.txt").write_bytes(response.read(65536))
    (assets / "scene_model_NOTICE.txt").write_text("PP-MobileSeg-Base ADE20K, PaddlePaddle/PaddleSeg (Apache-2.0). ONNX export srom5/pp-mobileseg-base-ade20k-onnx. LockStudio adds ArgMax output only. Original SHA256: "+expected+"\\n", encoding="utf-8")
    print("Verified scene model packaged")


if __name__ == "__main__":
    main()
