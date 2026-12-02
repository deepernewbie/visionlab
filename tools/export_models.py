"""
Exports the deep learning models used by the app to ONNX.
Runs on GitHub Actions before the Android build. Usage:

    python tools/export_models.py general      # YOLO11n, 80 everyday object classes
    python tools/export_models.py industrial   # YOLO-World, classes from models/vocabulary.txt
    python tools/export_models.py defect       # ResNet18 patch-feature extractor (PatchCore-style)

Every model is written to app/src/main/assets/models/ together with a small
JSON file describing it, and is test-run with onnxruntime before the build.
"""
import json
import shutil
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "app" / "src" / "main" / "assets" / "models"
OUT.mkdir(parents=True, exist_ok=True)
WORK = ROOT / "build_models"
WORK.mkdir(exist_ok=True)

OPSET = 17

COCO_TR = {
    "person": "İnsan", "bicycle": "Bisiklet", "car": "Araba", "motorcycle": "Motosiklet",
    "airplane": "Uçak", "bus": "Otobüs", "train": "Tren", "truck": "Kamyon", "boat": "Tekne",
    "traffic light": "Trafik ışığı", "fire hydrant": "Yangın musluğu", "stop sign": "Dur levhası",
    "parking meter": "Parkmetre", "bench": "Bank", "bird": "Kuş", "cat": "Kedi", "dog": "Köpek",
    "horse": "At", "sheep": "Koyun", "cow": "İnek", "elephant": "Fil", "bear": "Ayı",
    "zebra": "Zebra", "giraffe": "Zürafa", "backpack": "Sırt çantası", "umbrella": "Şemsiye",
    "handbag": "El çantası", "tie": "Kravat", "suitcase": "Valiz", "frisbee": "Frizbi",
    "skis": "Kayak", "snowboard": "Snowboard", "sports ball": "Top", "kite": "Uçurtma",
    "baseball bat": "Beyzbol sopası", "baseball glove": "Beyzbol eldiveni",
    "skateboard": "Kaykay", "surfboard": "Sörf tahtası", "tennis racket": "Tenis raketi",
    "bottle": "Şişe", "wine glass": "Kadeh", "cup": "Bardak", "fork": "Çatal", "knife": "Bıçak",
    "spoon": "Kaşık", "bowl": "Kase", "banana": "Muz", "apple": "Elma", "sandwich": "Sandviç",
    "orange": "Portakal", "broccoli": "Brokoli", "carrot": "Havuç", "hot dog": "Sosisli",
    "pizza": "Pizza", "donut": "Donut", "cake": "Pasta", "chair": "Sandalye", "couch": "Kanepe",
    "potted plant": "Saksı bitkisi", "bed": "Yatak", "dining table": "Masa", "toilet": "Klozet",
    "tv": "Ekran", "laptop": "Dizüstü bilgisayar", "mouse": "Fare", "remote": "Kumanda",
    "keyboard": "Klavye", "cell phone": "Telefon", "microwave": "Mikrodalga", "oven": "Fırın",
    "toaster": "Tost makinesi", "sink": "Lavabo", "refrigerator": "Buzdolabı", "book": "Kitap",
    "clock": "Saat", "vase": "Vazo", "scissors": "Makas", "teddy bear": "Oyuncak ayı",
    "hair drier": "Saç kurutma makinesi", "toothbrush": "Diş fırçası",
}


def fix_ir_version(path: Path):
    """Keep the file loadable by older onnxruntime builds."""
    import onnx
    m = onnx.load(str(path))
    if m.ir_version > 8:
        m.ir_version = 8
        onnx.save(m, str(path))


def smoke_test(path: Path, size):
    import numpy as np
    import onnxruntime as ort
    sess = ort.InferenceSession(str(path), providers=["CPUExecutionProvider"])
    inp = sess.get_inputs()[0]
    x = np.random.rand(1, 3, size, size).astype(np.float32)
    outs = sess.run(None, {inp.name: x})
    print(f"  OK {path.name}: input {inp.name} {inp.shape} -> outputs {[o.shape for o in outs]}"
          f"  ({path.stat().st_size / 1e6:.1f} MB)")


def export_yolo(model, imgsz, out_name, names, display, kind, default_conf):
    p = Path(model.export(format="onnx", imgsz=imgsz, opset=OPSET, simplify=False, dynamic=False))
    dst = OUT / f"{out_name}.onnx"
    shutil.copy(p, dst)
    fix_ir_version(dst)
    meta = {
        "kind": kind,
        "imgsz": imgsz,
        "names": names,
        "display": display,
        "defaultConf": default_conf,
    }
    (OUT / f"{out_name}.json").write_text(json.dumps(meta, ensure_ascii=False, indent=1), encoding="utf-8")
    smoke_test(dst, imgsz)


def general():
    from ultralytics import YOLO
    import os
    os.chdir(WORK)
    m = YOLO("yolo11n.pt")
    names = [m.names[i] for i in range(len(m.names))]
    display = [COCO_TR.get(n, n) for n in names]
    export_yolo(m, 640, "general", names, display, "yolo", 0.35)


def read_vocabulary():
    prompts, display = [], []
    for raw in (ROOT / "models" / "vocabulary.txt").read_text(encoding="utf-8").splitlines():
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        if "=" in line:
            en, tr = [s.strip() for s in line.split("=", 1)]
        else:
            en, tr = line, line
        if en and en not in prompts:
            prompts.append(en)
            display.append(tr or en)
    if not prompts:
        raise SystemExit("models/vocabulary.txt is empty")
    return prompts, display


def industrial():
    from ultralytics import YOLOWorld
    import os
    os.chdir(WORK)
    prompts, display = read_vocabulary()
    print(f"  vocabulary: {len(prompts)} classes")
    m = YOLOWorld("yolov8s-worldv2.pt")
    m.set_classes(prompts)
    names = [m.names[i] for i in range(len(m.names))]
    if len(names) != len(prompts):
        raise SystemExit(f"class count mismatch: {len(names)} vs {len(prompts)}")
    export_yolo(m, 640, "industrial", names, display, "yolo", 0.12)


def defect():
    import torch
    import torch.nn as nn
    import torch.nn.functional as F
    import torchvision

    class PatchFeatures(nn.Module):
        """ResNet18 layer2+layer3 features, locally averaged, randomly projected to 128-D.
        Input: 1x3x256x256 RGB in 0..1. Output: 1x128x32x32."""

        def __init__(self):
            super().__init__()
            r = torchvision.models.resnet18(weights=torchvision.models.ResNet18_Weights.IMAGENET1K_V1)
            self.stem = nn.Sequential(r.conv1, r.bn1, r.relu, r.maxpool, r.layer1)
            self.l2, self.l3 = r.layer2, r.layer3
            g = torch.Generator().manual_seed(1234)
            proj = torch.randn(128, 384, generator=g) / (128 ** 0.5)
            self.register_buffer("proj", proj[:, :, None, None])
            self.register_buffer("mean", torch.tensor([0.485, 0.456, 0.406]).view(1, 3, 1, 1))
            self.register_buffer("std", torch.tensor([0.229, 0.224, 0.225]).view(1, 3, 1, 1))

        def forward(self, x):
            x = (x - self.mean) / self.std
            f2 = self.l2(self.stem(x))
            f3 = self.l3(f2)
            f2 = F.avg_pool2d(f2, 3, 1, 1)
            f3 = F.avg_pool2d(f3, 3, 1, 1)
            f3 = F.interpolate(f3, size=(f2.shape[2], f2.shape[3]), mode="bilinear", align_corners=False)
            f = torch.cat([f2, f3], 1)
            return F.conv2d(f, self.proj)

    model = PatchFeatures().eval()
    dst = OUT / "defect.onnx"
    with torch.no_grad():
        args = dict(opset_version=OPSET, input_names=["images"], output_names=["features"],
                    do_constant_folding=True)
        try:
            torch.onnx.export(model, torch.rand(1, 3, 256, 256), str(dst), dynamo=False, **args)
        except TypeError:  # older torch without the dynamo switch
            torch.onnx.export(model, torch.rand(1, 3, 256, 256), str(dst), **args)
    fix_ir_version(dst)
    (OUT / "defect.json").write_text(json.dumps({"kind": "patchcore", "imgsz": 256, "dim": 128, "grid": 32}),
                                     encoding="utf-8")
    smoke_test(dst, 256)


if __name__ == "__main__":
    what = sys.argv[1] if len(sys.argv) > 1 else "general"
    print(f"== exporting {what} ==")
    {"general": general, "industrial": industrial, "defect": defect}[what]()
