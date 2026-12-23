"""
Closed-loop AutoMix micro-model trainer for Zennith Desktop.

Reads collected mix_events (.jsonl or .csv), balances per-user sample weights
(`1 / sqrt(count_for_user)`), labels smooth transitions cleanly, trains a
compact logistic regression model (pure NumPy fallback with zero extra runtime
dependencies, plus optional LightGBM/skl2onnx export), and outputs `< 50 KB`
JSON weights for real-time inference inside `engine.py`.
"""

from __future__ import annotations

import argparse
import csv
import json
import math
import tempfile
from collections import Counter
from pathlib import Path
from typing import Any

import numpy as np

FEATURE_NAMES = [
    "bpm_a",
    "bpm_b",
    "bpm_diff",
    "key_diff",
    "energy_a",
    "energy_b",
    "out_sec",
    "out_beat",
    "in_sec",
    "in_beat",
    "crossfade_sec",
]

CAMEL_CASE_ALIASES = {
    "bpm_a": "bpmA",
    "bpm_b": "bpmB",
    "bpm_diff": "bpmDiff",
    "key_diff": "keyDiff",
    "energy_a": "energyA",
    "energy_b": "energyB",
    "out_sec": "outSec",
    "out_beat": "outBeat",
    "in_sec": "inSec",
    "in_beat": "inBeat",
    "crossfade_sec": "crossfadeSec",
    "skip_early": "skipEarly",
    "user_hash": "userHash",
}


def _get_field(row: dict[str, Any], key: str, default: Any = 0.0) -> Any:
    if key in row and row[key] not in ("", None):
        return row[key]
    alias = CAMEL_CASE_ALIASES.get(key)
    if alias and alias in row and row[alias] not in ("", None):
        return row[alias]
    return default


def _parse_bool(val: Any) -> bool:
    if isinstance(val, bool):
        return val
    if isinstance(val, (int, float)):
        return val != 0
    return str(val).strip().lower() in ("1", "true", "yes")


def load_events(path: Path) -> list[dict[str, Any]]:
    suffix = path.suffix.lower()
    rows: list[dict[str, Any]] = []
    if suffix == ".csv":
        with path.open("r", encoding="utf-8", newline="") as fh:
            for row in csv.DictReader(fh):
                rows.append(dict(row))
    else:
        with path.open("r", encoding="utf-8") as fh:
            for line in fh:
                line = line.strip()
                if not line:
                    continue
                try:
                    obj = json.loads(line)
                    if isinstance(obj, dict):
                        rows.append(obj)
                except Exception:
                    continue
    return rows


def prepare_dataset(rows: list[dict[str, Any]]) -> tuple[np.ndarray, np.ndarray, np.ndarray]:
    if not rows:
        raise ValueError("No mix events found in input")

    user_counts: Counter[str] = Counter()
    for row in rows:
        uh = str(_get_field(row, "user_hash", "anon"))
        user_counts[uh] += 1

    x_list: list[list[float]] = []
    y_list: list[float] = []
    w_list: list[float] = []

    for row in rows:
        uh = str(_get_field(row, "user_hash", "anon"))
        rating_raw = _get_field(row, "rating", 0)
        try:
            rating = int(float(rating_raw))
        except Exception:
            rating = 1 if str(rating_raw).strip().lower() == "smooth" else (-1 if str(rating_raw).strip().lower() == "clashing" else 0)
        skip_early = _parse_bool(_get_field(row, "skip_early", False))
        positive = (rating == 1) or ((not skip_early) and rating >= 0)

        feats = []
        for fname in FEATURE_NAMES:
            try:
                feats.append(float(_get_field(row, fname, 0.0)))
            except Exception:
                feats.append(0.0)
        x_list.append(feats)
        y_list.append(1.0 if positive else 0.0)
        w_list.append(1.0 / math.sqrt(max(1, user_counts[uh])))

    return (
        np.asarray(x_list, dtype=np.float64),
        np.asarray(y_list, dtype=np.float64),
        np.asarray(w_list, dtype=np.float64),
    )


def _sigmoid(z: np.ndarray) -> np.ndarray:
    z_clip = np.clip(z, -30.0, 30.0)
    return 1.0 / (1.0 + np.exp(-z_clip))


def train_logistic_numpy(
    x: np.ndarray,
    y: np.ndarray,
    sample_weights: np.ndarray,
    epochs: int = 400,
    lr: float = 0.08,
    l2: float = 1e-3,
) -> dict[str, Any]:
    n = len(x)
    rng = np.random.default_rng(42)
    perm = rng.permutation(n)
    split = max(1, int(n * 0.8)) if n >= 5 else n
    tr_idx = perm[:split]
    va_idx = perm[split:] if split < n else perm

    x_tr, y_tr, w_tr = x[tr_idx], y[tr_idx], sample_weights[tr_idx]
    x_va, y_va = x[va_idx], y[va_idx]

    mean = x_tr.mean(axis=0)
    std = np.where(x_tr.std(axis=0) > 1e-6, x_tr.std(axis=0), 1.0)
    x_tr_n = (x_tr - mean) / std
    x_va_n = (x_va - mean) / std

    w_norm = w_tr / max(1e-9, float(w_tr.mean()))
    weights = np.zeros(x.shape[1], dtype=np.float64)
    bias = 0.0

    for _ in range(epochs):
        logits = x_tr_n @ weights + bias
        preds = _sigmoid(logits)
        err = (preds - y_tr) * w_norm
        grad_w = (x_tr_n.T @ err) / len(x_tr_n) + l2 * weights
        grad_b = float(np.mean(err))
        weights -= lr * grad_w
        bias -= lr * grad_b

    va_preds = (_sigmoid(x_va_n @ weights + bias) >= 0.5).astype(np.float64)
    val_acc = float(np.mean(va_preds == y_va))

    return {
        "version": 1,
        "type": "logistic_regression",
        "feature_names": list(FEATURE_NAMES),
        "mean": [round(float(v), 6) for v in mean],
        "std": [round(float(v), 6) for v in std],
        "weights": [round(float(v), 6) for v in weights],
        "bias": round(float(bias), 6),
        "val_accuracy": round(val_acc, 4),
        "n_samples": int(n),
    }


def maybe_export_onnx(x: np.ndarray, y: np.ndarray, sample_weights: np.ndarray, onnx_path: Path) -> bool:
    try:
        from skl2onnx import convert_sklearn  # type: ignore
        from skl2onnx.common.data_types import FloatTensorType  # type: ignore
        from sklearn.linear_model import LogisticRegression  # type: ignore
        from sklearn.pipeline import Pipeline  # type: ignore
        from sklearn.preprocessing import StandardScaler  # type: ignore

        pipe = Pipeline([("scaler", StandardScaler()), ("clf", LogisticRegression(max_iter=500))])
        pipe.fit(x, y, clf__sample_weight=sample_weights)
        onx = convert_sklearn(pipe, initial_types=[("float_input", FloatTensorType([None, x.shape[1]]))])
        onnx_path.write_bytes(onx.SerializeToString())
        return True
    except Exception:
        return False


def _generate_synthetic_events(n: int = 120) -> list[dict[str, Any]]:
    rng = np.random.default_rng(123)
    rows: list[dict[str, Any]] = []
    for i in range(n):
        bpm_a = float(rng.uniform(90, 140))
        is_good = (i % 2 == 0)
        bpm_diff = float(rng.uniform(0.0, 3.0) if is_good else rng.uniform(14.0, 35.0))
        key_diff = int(rng.integers(0, 2) if is_good else rng.integers(4, 7))
        energy_a = float(rng.uniform(0.35, 0.85))
        energy_b = float(np.clip(energy_a + (rng.uniform(-0.1, 0.1) if is_good else rng.uniform(0.25, 0.5)), 0.0, 1.0))
        rows.append({
            "user_hash": f"user_{i % 5}",
            "rating": 1 if is_good else -1,
            "skip_early": False if is_good else True,
            "bpm_a": round(bpm_a, 2),
            "bpm_b": round(bpm_a + bpm_diff, 2),
            "bpm_diff": round(bpm_diff, 2),
            "key_diff": key_diff,
            "energy_a": round(energy_a, 4),
            "energy_b": round(energy_b, 4),
            "out_sec": 180.0,
            "out_beat": 360,
            "in_sec": 8.0,
            "in_beat": 16,
            "crossfade_sec": 12.0 if is_good else 4.0,
        })
    return rows


def main() -> int:
    ap = argparse.ArgumentParser(description="Train compact AutoMix micro-ML model.")
    ap.add_argument("--input", type=Path, help="Path to mix_events.jsonl or mix_events.csv")
    ap.add_argument("--output", type=Path, default=Path("automix_model.json"), help="Output JSON model path")
    ap.add_argument("--self-test", action="store_true", help="Run synthetic training dry-run")
    args = ap.parse_args()

    if args.self_test:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_dir = Path(tmp)
            in_path = tmp_dir / "synthetic_mix_events.jsonl"
            out_path = tmp_dir / "automix_model.json"
            events = _generate_synthetic_events(120)
            in_path.write_text("\n".join(json.dumps(e) for e in events) + "\n", encoding="utf-8")
            x, y, w = prepare_dataset(load_events(in_path))
            model = train_logistic_numpy(x, y, w)
            raw_json = json.dumps(model, indent=2)
            out_path.write_text(raw_json, encoding="utf-8")
            assert len(raw_json.encode("utf-8")) < 50 * 1024
            assert model["val_accuracy"] >= 0.80, f"unexpected low synthetic val_accuracy={model['val_accuracy']}"
            print(f"SELF_TEST_OK samples={model['n_samples']} val_accuracy={model['val_accuracy']} bytes={len(raw_json)}")
        return 0

    if not args.input or not args.input.exists():
        raise SystemExit("Please pass --input <mix_events.jsonl|csv> or --self-test")

    rows = load_events(args.input)
    x, y, w = prepare_dataset(rows)
    model = train_logistic_numpy(x, y, w)
    raw_json = json.dumps(model, indent=2)
    if len(raw_json.encode("utf-8")) >= 50 * 1024:
        raise RuntimeError("Exported model exceeds 50 KB budget")
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(raw_json, encoding="utf-8")
    onnx_ok = maybe_export_onnx(x, y, w, args.output.with_suffix(".onnx"))
    print(f"Trained AutoMix model ({model['n_samples']} samples, val_acc={model['val_accuracy']:.4f}, onnx={onnx_ok}) -> {args.output}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
