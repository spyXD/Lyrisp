"""Pre-download Demucs htdemucs and CUE-DETR models into pc-audio-engine/models for offline app bundles."""
import os
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent
MODELS_DIR = Path(sys.argv[1]).resolve() if len(sys.argv) > 1 else (ROOT / "models")
TORCH_DIR = MODELS_DIR / "torch"
HF_DIR = MODELS_DIR / "huggingface"
TORCH_DIR.mkdir(parents=True, exist_ok=True)
HF_DIR.mkdir(parents=True, exist_ok=True)

os.environ["TORCH_HOME"] = str(TORCH_DIR)
os.environ["HF_HOME"] = str(HF_DIR)
os.environ["HF_HUB_DISABLE_SYMLINKS_WARNING"] = "1"

print(f"Downloading Demucs htdemucs into {TORCH_DIR}...")
from demucs.pretrained import get_model
_ = get_model("htdemucs")
print("Demucs htdemucs ready.")

print(f"Downloading CUE-DETR into {HF_DIR}...")
from transformers import DetrForObjectDetection, DetrImageProcessor
_ = DetrImageProcessor.from_pretrained(
    "facebook/detr-resnet-50",
    revision="1d5f47bd3bdd2c4bbfa585418ffe6da5028b4c0b",
)
_ = DetrForObjectDetection.from_pretrained(
    "disco-eth/cue-detr",
    revision="caca89ab48f3187a98beb0fdf782e7f0626dcad2",
)
print("CUE-DETR ready.")
