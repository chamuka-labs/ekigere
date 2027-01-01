# /// script
# requires-python = ">=3.11"
# dependencies = [
#   "huggingface_hub>=0.26",
#   "numpy>=2.0",
#   "onnxruntime>=1.20",
#   "pillow>=11.0",
#   "tokenizers>=0.21,<1",
#   "transformers>=4.49",
# ]
# ///
"""Prepare the on-tablet reading models in models-out/, then copy that folder to the tablet's models dir over USB.

uv run tools/models/prepare.py            downloads everything and writes siglip2/labels.json
uv run tools/models/prepare.py --reference writes only the preprocessing fixture used by the JVM test
uv run tools/models/prepare.py --siglip    rewrites siglip2/labels.json (prompts and thresholds) only
"""

import argparse
import base64
import hashlib
import json
import shutil
import struct
import sys
import urllib.request
from pathlib import Path

import numpy as np
from PIL import Image

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "models-out"
FIXTURE = ROOT / "app/src/test/resources/reads/siglip_preprocess.json"

# Apache-2.0. ONNX export of google/siglip2-base-patch16-224 by onnx-community.
ONNX_REPO = "onnx-community/siglip2-base-patch16-224-ONNX"
ONNX_REVISION = "dedd1e35000301332db9d8d769b3c0f9d5af72ad"
VISION_FILE = "onnx/vision_model_int8.onnx"
TEXT_FILE = "onnx/text_model_int8.onnx"
# Apache-2.0. The original weights, read only for logit_scale and logit_bias.
SOURCE_REPO = "google/siglip2-base-patch16-224"
SOURCE_REVISION = "75de2d55ec2d0b4efc50b3e9ad70dba96a7b2fa2"

# Whisper weights are MIT (OpenAI); sherpa-onnx export by its author.
WHISPER_REPO = "csukuangfj/sherpa-onnx-whisper-base.en"
WHISPER_REVISION = "59eea950fc76df2453efb57e6c0fd334548e8ffe"
WHISPER_FILES = {
    "base.en-encoder.int8.onnx": "ef6b936f4c9b1d90a3b68634b60c4ed8576b26172b33c2535ec0e933c9edb823",
    "base.en-decoder.int8.onnx": "f7162ad6db2dbef16cfaeaa7f945b9d7dd9c1b8d472f6aca82f2273d185e4d41",
    "base.en-tokens.txt": None,
}

IMAGE_SIZE = 224
TEXT_LENGTH = 64
LABELS_VERSION = 1

# The keys are LandTag serial names in core/Model.kt. SigLIP2 was trained on lowercase text.
# Chosen with tools/models/calibrate.py; see CALIBRATION.md.
PROMPTS = {
    "good_grass": [
        "a photo of green grass pasture",
        "a photo of a lush green meadow with tall grass",
        "a photo of cattle grazing land with healthy grass",
    ],
    "thin_grass": [
        "a photo of overgrazed pasture with patchy grass",
        "a photo of dry sparse grass and bare ground",
        "a photo of short thin grass with soil showing",
    ],
    "bare_soil": [
        "a photo of bare red soil",
        "a photo of dry bare ground",
        "a photo of a dirt field with nothing growing",
    ],
    "bush": [
        "a photo of a thorn bush",
        "a photo of a landscape with scattered shrubs",
        "a photo of thick brush and weeds",
    ],
    "standing_water": [
        "a photo of a flooded field",
        "a photo of a puddle of water on the ground",
        "a photo of muddy standing water",
    ],
    "erosion": [
        "a photo of a deep gully in the ground",
        "a photo of a steep eroded earth bank",
        "a photo of soil washed away by water",
    ],
    "fence": [
        "a photo of a barbed wire fence",
        "a photo of a fence with wooden posts",
        "a photo of a wire mesh fence",
    ],
    "track": [
        "a photo of a dirt road",
        "a photo of a red earth track through the countryside",
        "a photo of an unpaved farm track",
    ],
    "structure": [
        "a photo of a farm building with a roof",
        "a photo of a water storage tank",
        "a photo of a cattle pen with metal rails",
    ],
    "other": [
        "a photo of the sky",
        "a photo of a person",
        "a photo of a cow",
        "a photo of a car",
        "a blurry photo",
        "a photo of trees",
    ],
}

# Softmax share over all tags and "other" a tag needs. A tag missing here is never suggested: it did not reach 0.7 precision on held-out photos.
THRESHOLDS = {"standing_water": 0.55}


def resized_rgb(rgb: np.ndarray) -> np.ndarray:
    """Exactly what SiglipImageProcessor does to a uint8 image: PIL bilinear resize to 224 by 224, no crop."""
    return np.asarray(Image.fromarray(rgb, "RGB").resize((IMAGE_SIZE, IMAGE_SIZE), Image.Resampling.BILINEAR))


def pixel_values(rgb: np.ndarray) -> np.ndarray:
    rescaled = (resized_rgb(rgb).astype(np.float64) * (1 / 255)).astype(np.float32)
    normalized = (rescaled - np.float32(0.5)) / np.float32(0.5)
    return normalized.transpose(2, 0, 1)[None].astype(np.float32)


def synthetic(width: int, height: int) -> np.ndarray:
    """The same formula is in the Kotlin test, so the fixture stores only the size."""
    y, x, c = np.meshgrid(np.arange(height), np.arange(width), np.arange(3), indexing="ij")
    return (((x * 31 + y * 17 + c * 101) ^ (x * y)) & 255).astype(np.uint8)


def write_reference() -> None:
    from transformers import SiglipImageProcessor

    hf = SiglipImageProcessor.from_pretrained(SOURCE_REPO, revision=SOURCE_REVISION)
    cases = []
    for width, height in [(50, 37), (300, 200), (451, 229)]:
        rgb = synthetic(width, height)
        ours = pixel_values(rgb)
        theirs = hf(images=Image.fromarray(rgb, "RGB"), return_tensors="np")["pixel_values"].astype(np.float32)
        if not np.array_equal(ours, theirs):
            sys.exit(f"Reference does not match the Hugging Face processor at {width}x{height}")
        flat = ours.reshape(-1)
        cases.append({
            "width": width,
            "height": height,
            "resized_rgb_base64": base64.b64encode(resized_rgb(rgb).tobytes()).decode(),
            "tensor_float32_le_sha256": hashlib.sha256(flat.astype("<f4").tobytes()).hexdigest(),
            "samples": {str(i): float(flat[i]) for i in range(0, flat.size, 9973)},
        })
    FIXTURE.parent.mkdir(parents=True, exist_ok=True)
    FIXTURE.write_text(json.dumps({"size": IMAGE_SIZE, "layout": "NCHW", "cases": cases}, indent=1))
    print(f"wrote {FIXTURE}")


def safetensor(repo: str, revision: str, filename: str, names: list[str]) -> dict[str, float]:
    """Reads single float32 values with range requests, so the 1.5 GB file is never downloaded."""
    url = f"https://huggingface.co/{repo}/resolve/{revision}/{filename}"

    def get(start: int, end: int) -> bytes:
        request = urllib.request.Request(url, headers={"Range": f"bytes={start}-{end}"})
        with urllib.request.urlopen(request, timeout=60) as response:
            return response.read()

    header_length = struct.unpack("<Q", get(0, 7))[0]
    header = json.loads(get(8, 8 + header_length - 1))
    values = {}
    for name in names:
        entry = header[name]
        if entry["dtype"] != "F32":
            sys.exit(f"{name} is {entry['dtype']}, expected F32")
        begin, finish = entry["data_offsets"]
        values[name] = struct.unpack("<f", get(8 + header_length + begin, 8 + header_length + finish - 1)[:4])[0]
    return values


def text_embeddings(text_model: Path, tokenizer_file: Path) -> dict[str, list[list[float]]]:
    import onnxruntime as ort
    from tokenizers import Tokenizer

    tokenizer = Tokenizer.from_file(str(tokenizer_file))
    tokenizer.enable_padding(length=TEXT_LENGTH, pad_id=tokenizer.token_to_id("<pad>"), pad_token="<pad>")
    tokenizer.enable_truncation(TEXT_LENGTH)
    session = ort.InferenceSession(str(text_model))
    input_name = session.get_inputs()[0].name
    outputs = [o.name for o in session.get_outputs()]
    pooled = "pooler_output" if "pooler_output" in outputs else outputs[-1]
    result = {}
    for key, texts in PROMPTS.items():
        ids = np.array([e.ids for e in tokenizer.encode_batch([t.lower() for t in texts])], dtype=np.int64)
        vectors = session.run([pooled], {input_name: ids})[0]
        vectors = vectors / np.linalg.norm(vectors, axis=1, keepdims=True)
        result[key] = vectors.astype(np.float32).tolist()
    return result


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as f:
        for block in iter(lambda: f.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest()


def check_embedding(session) -> list[float]:
    """The app compares its own answer with this before it trusts the model on a device."""
    values = pixel_values(synthetic(IMAGE_SIZE, IMAGE_SIZE))
    name = "pooler_output" if "pooler_output" in [o.name for o in session.get_outputs()] else session.get_outputs()[-1].name
    return session.run([name], {session.get_inputs()[0].name: values})[0].reshape(-1).tolist()


def prepare_siglip() -> None:
    from huggingface_hub import hf_hub_download

    import onnxruntime as ort

    target = OUT / "siglip2"
    target.mkdir(parents=True, exist_ok=True)
    vision = Path(hf_hub_download(ONNX_REPO, VISION_FILE, revision=ONNX_REVISION))
    text = Path(hf_hub_download(ONNX_REPO, TEXT_FILE, revision=ONNX_REVISION))
    tokenizer = Path(hf_hub_download(ONNX_REPO, "tokenizer.json", revision=ONNX_REVISION))
    shutil.copyfile(vision, target / "vision_model_int8.onnx")
    session = ort.InferenceSession(str(vision))
    outputs = [o.name for o in session.get_outputs()]
    logits = safetensor(SOURCE_REPO, SOURCE_REVISION, "model.safetensors", ["logit_scale", "logit_bias"])
    labels = {
        "version": LABELS_VERSION,
        "model": "siglip2-base-patch16-224 vision int8",
        "repository": ONNX_REPO,
        "revision": ONNX_REVISION,
        "file": VISION_FILE,
        "file_sha256": sha256(target / "vision_model_int8.onnx"),
        "licence": "Apache-2.0",
        "input": session.get_inputs()[0].name,
        "output": "pooler_output" if "pooler_output" in outputs else outputs[-1],
        "image_size": IMAGE_SIZE,
        "logit_scale": float(np.exp(logits["logit_scale"])),
        "logit_bias": logits["logit_bias"],
        "thresholds": THRESHOLDS,
        "check_embedding": check_embedding(session),
        "prompts": [
            {"tag": key, "text": t, "embedding": v}
            for key, vectors in text_embeddings(text, tokenizer).items()
            for t, v in zip(PROMPTS[key], vectors)
        ],
    }
    (target / "labels.json").write_text(json.dumps(labels))
    print(f"siglip2: input {labels['input']}, output {labels['output']}, scale {labels['logit_scale']:.3f}, bias {labels['logit_bias']:.3f}")


def prepare_whisper() -> None:
    from huggingface_hub import hf_hub_download

    target = OUT / "whisper"
    target.mkdir(parents=True, exist_ok=True)
    for name, expected in WHISPER_FILES.items():
        path = Path(hf_hub_download(WHISPER_REPO, name, revision=WHISPER_REVISION))
        if expected and sha256(path) != expected:
            sys.exit(f"{name} does not match its pinned sha256")
        shutil.copyfile(path, target / name.removeprefix("base.en-"))
    print(f"whisper: {sorted(p.name for p in target.iterdir())}")


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--reference", action="store_true", help="write only the preprocessing fixture")
    parser.add_argument("--siglip", action="store_true", help="write only siglip2/labels.json")
    args = parser.parse_args()
    if args.siglip:
        prepare_siglip()
        return
    write_reference()
    if args.reference:
        return
    prepare_siglip()
    prepare_whisper()
    print(f"Copy {OUT} to the tablet folder Android/data/io.github.chamukalabs.ekigere/files/models/")


if __name__ == "__main__":
    main()
