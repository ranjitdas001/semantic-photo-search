import argparse
import hashlib
import os
from pathlib import Path
import sys
import tempfile

import numpy as np

if __package__:
    from .clip_backend import INDEX_FILE, feature_vector, load_clip, read_index
else:  # Also support python src/image_indexer.py
    from clip_backend import INDEX_FILE, feature_vector, load_clip, read_index

DATA_DIR = Path("data/coco_val2017/val2017")
SUPPORTED_FORMATS = (".jpg", ".jpeg", ".png", ".webp")


def compute_sha256(filepath):
    with open(filepath, "rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def save_index_atomically(index_file, records):
    temporary = None
    try:
        with tempfile.NamedTemporaryFile(dir=index_file.parent, suffix=".npz", delete=False) as stream:
            temporary = stream.name
            np.savez_compressed(stream, image_paths=np.array(list(records)),
                                hashes=np.array([digest for digest, _ in records.values()]),
                                embeddings=np.stack([row for _, row in records.values()]))
            stream.flush()
            os.fsync(stream.fileno())
        _, _, _, needs_normalization = read_index(temporary)
        if needs_normalization:
            raise ValueError("Staged index does not contain unit float32 vectors")
        os.replace(temporary, index_file)
    finally:
        if temporary is not None:
            Path(temporary).unlink(missing_ok=True)


def encode_image(path, model, processor, device):
    import torch
    from PIL import Image

    with Image.open(path) as image:
        inputs = processor(images=image.convert("RGB"), return_tensors="pt").to(device)
    with torch.no_grad():
        return feature_vector(model.get_image_features(**inputs), model.visual_projection)


def scan_error(exc):
    raise exc


def update_index(args):
    if not args.data_dir.is_dir():
        raise ValueError(f"Gallery directory missing: {args.data_dir}")
    files = sorted(os.path.join(root, name)
                   for root, _, names in os.walk(args.data_dir, onerror=scan_error)
                   for name in names if name.lower().endswith(SUPPORTED_FORMATS))
    if not files:
        raise ValueError(f"No supported images in {args.data_dir}")

    existing = {}
    needs_save = False
    if not args.rebuild and args.index_file.exists():
        rows, paths, hashes, needs_save = read_index(args.index_file)
        # A legacy row without a digest cannot establish that its file is unchanged.
        digests = hashes if hashes is not None else [None] * len(paths)
        existing = dict(zip(paths, zip(digests, rows)))

    by_hash = {digest: row for digest, row in existing.values() if digest}
    records = {}
    pending = {}
    unchanged = reused = modified = 0
    for path in files:
        digest = compute_sha256(path)
        prior = existing.get(path)
        if prior is not None and prior[0] == digest:
            records[path] = prior
            unchanged += 1
        elif digest in by_hash:
            records[path] = (digest, by_hash[digest])
            reused += 1
        else:
            pending[path] = digest
            modified += prior is not None

    deleted = len(existing.keys() - set(files))
    print(f"On disk: {len(files)} | Indexed: {len(existing)} | Unchanged: {unchanged} | "
          f"Reused by hash: {reused} | Deleted: {deleted}\n"
          f"To encode: {len(pending)} (new: {len(pending) - modified}, modified: {modified})")
    if args.status:
        return
    if not (pending or reused or deleted or needs_save):
        print("Index is up to date.")
        return
    if pending:
        model, processor, device = load_clip()
        for path, digest in pending.items():
            try:
                row = encode_image(path, model, processor, device)
            except Exception as exc:
                raise RuntimeError(f"Could not encode {path}: {exc}") from exc
            records[path] = (digest, row)

    save_index_atomically(args.index_file, records)
    print(f"Saved {len(records)} images to {args.index_file}")


def main():
    parser = argparse.ArgumentParser(description="Incrementally index local photos")
    parser.add_argument("--data-dir", type=Path, default=DATA_DIR)
    parser.add_argument("--index-file", type=Path, default=INDEX_FILE)
    parser.add_argument("--rebuild", action="store_true", help="Ignore the existing index")
    parser.add_argument("--status", action="store_true", help="Report changes without writing")
    try:
        update_index(parser.parse_args())
    except Exception as exc:
        print(f"Index update failed. Previous index preserved. {exc}", file=sys.stderr)
        sys.exit(1)


if __name__ == "__main__":
    main()
