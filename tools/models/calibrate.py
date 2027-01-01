# /// script
# requires-python = ">=3.11"
# dependencies = ["huggingface_hub>=0.26", "numpy>=2.0", "onnxruntime>=1.20", "pillow>=11.0", "tokenizers>=0.21,<1"]
# ///
"""Picks the per-tag thresholds in prepare.py from the photos in calib-out/.

uv run tools/models/calibrate.py
Reads calib-out/sources.json and calib-out/labels.json (file -> true tags, checked by eye), splits by source page,
tunes on one half and prints precision and recall on the other. Writes calib-out/result.json for prepare.py.
"""

import json
import sys
from pathlib import Path

import numpy as np
from PIL import Image

sys.path.insert(0, str(Path(__file__).parent))
import prepare  # noqa: E402

OUT = prepare.ROOT / "calib-out"
TARGET_PRECISION = 0.7
TUNE_PRECISION = 0.85
MIN_PREDICTED = 4
THRESHOLDS = [round(x, 3) for x in np.concatenate([np.arange(0.05, 0.95, 0.05), [0.97, 0.99, 0.995, 0.999]])]
LABELS = json.loads((prepare.OUT / "siglip2/labels.json").read_text())
LOGIT_SCALE, LOGIT_BIAS = LABELS["logit_scale"], LABELS["logit_bias"]
TAGS = [k for k in prepare.PROMPTS if k != "other"]


def image_embeddings(files: list[str]) -> np.ndarray:
    import onnxruntime as ort
    from huggingface_hub import hf_hub_download

    path = hf_hub_download(prepare.ONNX_REPO, prepare.VISION_FILE, revision=prepare.ONNX_REVISION)
    session = ort.InferenceSession(path)
    out = []
    for name in files:
        rgb = np.asarray(Image.open(OUT / "photos" / name).convert("RGB"))
        vec = session.run(["pooler_output"], {"pixel_values": prepare.pixel_values(rgb)})[0][0]
        out.append(vec / np.linalg.norm(vec))
    return np.array(out, dtype=np.float32)


def text_vectors(prompts: dict[str, list[str]]) -> dict[str, np.ndarray]:
    from huggingface_hub import hf_hub_download

    old = prepare.PROMPTS
    prepare.PROMPTS = prompts
    try:
        text = Path(hf_hub_download(prepare.ONNX_REPO, prepare.TEXT_FILE, revision=prepare.ONNX_REVISION))
        tok = Path(hf_hub_download(prepare.ONNX_REPO, "tokenizer.json", revision=prepare.ONNX_REVISION))
        return {k: np.array(v) for k, v in prepare.text_embeddings(text, tok).items()}
    finally:
        prepare.PROMPTS = old


def class_probabilities(images: np.ndarray, vectors: dict[str, np.ndarray]) -> tuple[list[str], np.ndarray]:
    """Mirrors scoreTags in TagScoring.kt: best prompt logit per class, then a softmax over the classes."""
    names = list(vectors)
    logits = np.stack([(LOGIT_SCALE * images @ vectors[n].T + LOGIT_BIAS).max(axis=1) for n in names], axis=1)
    exp = np.exp(logits - logits.max(axis=1, keepdims=True))
    return names, exp / exp.sum(axis=1, keepdims=True)


def counts(probs: np.ndarray, truth: np.ndarray, threshold: float) -> tuple[int, int, int]:
    predicted = probs >= threshold
    return int((predicted & truth).sum()), int(predicted.sum()), int(truth.sum())


def choose_threshold(probs: np.ndarray, truth: np.ndarray) -> float | None:
    best = None
    for threshold in THRESHOLDS:
        hit, predicted, actual = counts(probs, truth, threshold)
        if predicted >= MIN_PREDICTED and hit / predicted >= TUNE_PRECISION:
            if best is None or hit > best[1]:
                best = (threshold, hit)
    return best[0] if best else None


def evaluate(prompts: dict[str, list[str]], images, truth, tune, report) -> dict:
    names, probs = class_probabilities(images, text_vectors(prompts))
    result = {}
    for tag in TAGS:
        column, true = probs[:, names.index(tag)], truth[tag]
        threshold = choose_threshold(column[tune], true[tune])
        row = {"threshold": threshold, "tune": None, "report": None}
        if threshold is not None:
            for key, mask in (("tune", tune), ("report", report)):
                hit, predicted, actual = counts(column[mask], true[mask], threshold)
                row[key] = {"hit": hit, "predicted": predicted, "actual": actual}
        result[tag] = row
    return result


def main() -> None:
    sources = [r for r in json.loads((OUT / "sources.json").read_text()) if r["file"]]
    labels = json.loads((OUT / "labels.json").read_text())
    sources = [r for r in sources if r["file"] in labels]
    images = image_embeddings([r["file"] for r in sources])
    truth = {tag: np.array([tag in labels[r["file"]] for r in sources]) for tag in TAGS}
    tune = np.array([r["pageid"] % 2 == 0 for r in sources])
    report = ~tune
    print(f"{len(sources)} photos, {int(tune.sum())} tune, {int(report.sum())} report")
    candidates = json.loads((OUT / "candidates.json").read_text()) if (OUT / "candidates.json").exists() else {"current": prepare.PROMPTS}
    results = {}
    for name, prompts in candidates.items():
        forward = evaluate(prompts, images, truth, tune, report)
        backward = evaluate(prompts, images, truth, report, tune)
        results[name] = {tag: combine(forward[tag], backward[tag]) for tag in TAGS}
    (OUT / "result.json").write_text(json.dumps(results, indent=1))
    for name, result in results.items():
        print(f"{name}: kept {[t for t, r in result.items() if r['keep']]}")
        for tag, r in result.items():
            print(f"  {tag:15} keep {r['keep']!s:5} thr {r['threshold']}  precision {r['precision']}  recall {r['recall']}  held-out {r['held_out']}")


def combine(forward: dict, backward: dict) -> dict:
    """A tag is kept only when both halves, each tuned on itself, reach the target on the other; the stricter threshold wins."""
    folds = [f for f in (forward, backward) if f["threshold"] is not None and f["report"]]
    hit = sum(f["report"]["hit"] for f in folds)
    predicted = sum(f["report"]["predicted"] for f in folds)
    actual = sum(f["report"]["actual"] for f in folds)
    precision = hit / predicted if predicted else None
    keep = len(folds) == 2 and all(f["report"]["hit"] / max(f["report"]["predicted"], 1) >= TARGET_PRECISION for f in folds)
    return {
        "keep": keep, "threshold": max(f["threshold"] for f in folds) if keep else None,
        "precision": None if precision is None else round(precision, 2),
        "recall": round(hit / actual, 2) if actual else None,
        "held_out": [f["report"] for f in folds],
    }


if __name__ == "__main__":
    main()
