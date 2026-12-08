"""Shared CLIP inference and local index format."""
import os
from pathlib import Path
from zipfile import BadZipFile

import numpy as np

ROOT = Path(__file__).resolve().parents[1]
INDEX_FILE = ROOT / "image_embeddings.npz"
MODEL_ID = "openai/clip-vit-base-patch32"


def load_clip():
    import torch
    from transformers import CLIPModel, CLIPProcessor

    offline = any(os.getenv(key, "").upper() in {"1", "YES", "TRUE", "ON"}
                  for key in ("HF_HUB_OFFLINE", "TRANSFORMERS_OFFLINE"))

    def load(local):
        processor = CLIPProcessor.from_pretrained(MODEL_ID, local_files_only=local)
        model = CLIPModel.from_pretrained(MODEL_ID, local_files_only=local)
        return model, processor

    try:
        model, processor = load(True)
    except OSError as exc:
        if offline:
            raise RuntimeError(f"{MODEL_ID} is missing from the local cache. "
                               "Follow the README model setup step while online.") from exc
        model, processor = load(False)
    device = "cuda" if torch.cuda.is_available() else "cpu"
    return model.eval().to(device), processor, device


def feature_vector(output, projection):
    """Accept projected tensors and pooled outputs returned across CLIP versions."""
    import torch

    if isinstance(output, torch.Tensor):
        features = output
    elif getattr(output, "pooler_output", None) is not None:
        features = output.pooler_output
        if features.shape[-1] != projection.out_features:
            features = projection(features)
    elif getattr(output, "image_embeds", None) is not None:
        features = output.image_embeds
    elif getattr(output, "text_embeds", None) is not None:
        features = output.text_embeds
    else:
        features = output[0]
    if features.shape != (1, projection.out_features):
        raise ValueError(f"Unexpected CLIP feature shape {features.shape}")
    return unit_rows(features.detach().float().cpu().numpy())[0][0]


def unit_rows(rows):
    if rows.ndim != 2 or rows.shape[1] == 0 or rows.dtype.kind != "f":
        raise ValueError("Expected a 2D floating-point embedding matrix")
    norms = np.linalg.norm(rows.astype(np.float64), axis=1, keepdims=True)
    if not np.isfinite(norms).all() or (norms == 0).any():
        raise ValueError("Index contains zero or non-finite embeddings")
    changed = not np.allclose(norms, 1, rtol=1e-6, atol=0)
    values = rows / norms if changed else rows
    return values.astype(np.float32, copy=False), changed or rows.dtype != np.float32


def read_index(path):
    try:
        with np.load(path, allow_pickle=False) as data:
            rows = data["embeddings"]
            paths = data["image_paths"]
            hashes = data["hashes"] if "hashes" in data else None
            # Early versions wrote three shape-(0,) arrays for an empty index.
            if paths.shape == (0,) and rows.shape == (0,) and rows.dtype.kind == "f":
                rows = rows.reshape(0, 512)
            rows, changed = unit_rows(rows)
            if paths.shape != (len(rows),) or (len(paths) and paths.dtype.kind != "U"):
                raise ValueError("Invalid image_paths or embedding row count")
            if len(set(paths)) != len(paths):
                raise ValueError("Duplicate image paths in index")
            if hashes is not None and (hashes.shape != paths.shape or
                                       (len(paths) and hashes.dtype.kind != "U")):
                raise ValueError("Invalid hashes or hash row count")
            return rows, paths, hashes, changed
    except (BadZipFile, KeyError, OSError, ValueError, EOFError, TypeError) as exc:
        raise ValueError(f"Cannot read index {path}: {exc}") from exc
