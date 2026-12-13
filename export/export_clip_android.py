"""Export fixed-shape CLIP encoders for the ExecuTorch Android runtime."""
import argparse
import json
import os
from pathlib import Path
from tempfile import TemporaryDirectory

import torch
from PIL import Image
from torch import nn
from torch.nn import functional as F
from transformers import CLIPImageProcessor, CLIPModel, CLIPTokenizer


HERE = Path(__file__).resolve().parent
ASSETS = HERE / "android_assets"
MODEL_ID = "openai/clip-vit-base-patch32"
PROMPTS = ("a dog", "a stop sign", "healthy meal")


def normalized(output, projection, field):
    if isinstance(output, torch.Tensor):
        features = output
    elif getattr(output, field, None) is not None:
        features = getattr(output, field)
    else:
        features = output.pooler_output
        # Newer Transformers releases already project the pooled features.
        if features.shape[-1] != projection.out_features:
            features = projection(features)
    if features.shape != (1, 512):
        raise ValueError(f"Unexpected feature shape {features.shape}")
    return F.normalize(features, p=2, dim=-1)


class ImageTower(nn.Module):
    def __init__(self, clip):
        super().__init__()
        self.clip = clip

    def forward(self, pixel_values):
        output = self.clip.get_image_features(pixel_values=pixel_values)
        return normalized(output, self.clip.visual_projection, "image_embeds")


class TextTower(nn.Module):
    def __init__(self, clip):
        super().__init__()
        self.clip = clip

    def forward(self, input_ids, attention_mask):
        output = self.clip.get_text_features(input_ids=input_ids, attention_mask=attention_mask)
        return normalized(output, self.clip.text_projection, "text_embeds")


def load_components():
    def load(local):
        options = {"local_files_only": local}
        tokenizer = CLIPTokenizer.from_pretrained(MODEL_ID, **options)
        processor = CLIPImageProcessor.from_pretrained(MODEL_ID, **options)
        model = CLIPModel.from_pretrained(MODEL_ID, attn_implementation="eager", **options)
        return model.float().eval(), tokenizer, processor

    try:
        return load(True)
    except OSError as exc:
        if any(os.getenv(key, "").upper() in {"1", "TRUE", "ON", "YES"}
               for key in ("HF_HUB_OFFLINE", "TRANSFORMERS_OFFLINE")):
            raise SystemExit(f"Cache incomplete for {MODEL_ID}. Run once online.") from exc
        return load(False)


def save_tokenizer(tokenizer, directory):
    tokenizer.save_pretrained(str(directory))
    # Fast tokenizers can save only tokenizer.json. Android also needs BPE files.
    if hasattr(tokenizer, "backend_tokenizer"):
        tokenizer.backend_tokenizer.model.save(str(directory))
    else:
        tokenizer.save_vocabulary(str(directory))
    for name in ("vocab.json", "merges.txt", "tokenizer_config.json"):
        if not (directory / name).stat().st_size:
            raise ValueError(f"Empty tokenizer asset: {name}")


def sample_pixels(processor, destination):
    gallery = HERE.parent / "data" / "coco_val2017" / "val2017"
    sample = min(gallery.glob("[0-9]*.jpg"), default=None)
    if sample:
        with Image.open(sample) as source:
            image = source.convert("RGB")
    else:
        image = Image.linear_gradient("L").convert("RGB")
    image.save(destination, quality=95)
    # Decode the exact bytes the Android test will receive.
    with Image.open(destination) as jpeg:
        return processor(images=jpeg.convert("RGB"), return_tensors="pt").pixel_values.contiguous()


def quantize_dynamic(graph, inputs):
    from executorch.backends.xnnpack.quantizer.xnnpack_quantizer import (
        XNNPACKQuantizer, get_symmetric_quantization_config,
    )
    from torchao.quantization.pt2e.quantize_pt2e import convert_pt2e, prepare_pt2e

    config = get_symmetric_quantization_config(is_per_channel=True, is_dynamic=True)
    prepared = prepare_pt2e(graph.module(), XNNPACKQuantizer().set_global(config))
    prepared(*inputs)
    converted = convert_pt2e(prepared)
    if not any(t.dtype == torch.int8 for t in converted.buffers()):
        raise RuntimeError("8da8w conversion produced no int8 weight buffers.")
    return torch.export.export(converted, inputs, strict=False)


def export_tower(tower, inputs, destination, quantize):
    from executorch.backends.xnnpack.partition.xnnpack_partitioner import XnnpackPartitioner
    from executorch.exir import to_edge_transform_and_lower

    graph = torch.export.export(tower, inputs, strict=False)
    if quantize:
        graph = quantize_dynamic(graph, inputs)
    edge = to_edge_transform_and_lower(graph, partitioner=[XnnpackPartitioner()])
    if not any("executorch_call_delegate" in str(n.target)
               for n in edge.exported_program().graph.nodes):
        raise RuntimeError(f"No XNNPACK delegation for {destination.name}")
    program = edge.to_executorch()
    with destination.open("wb") as stream:
        program.write_to_file(stream)
    print(f"Exported {destination.name} ({destination.stat().st_size / 2**20:.1f} MiB)")


def run_program(path, batches):
    from executorch.runtime import Runtime

    program = Runtime.get().load_program(str(path))
    method = program.load_method("forward")
    # Runtime memory may be reused by the next invocation.
    return [method.execute(list(inputs))[0].clone() for inputs in batches]


def verify(paths, pixels, texts, reference, quantize, processor):
    actual = run_program(paths[0], [(pixels,)]) + run_program(paths[1], texts)
    tolerance = 0.05 if quantize else 0.001
    for name, output in zip(("image", *PROMPTS), actual):
        if output.shape != (1, 512) or not torch.isfinite(output).all():
            raise ValueError(f"Invalid runtime output for {name}")
        torch.testing.assert_close(output.norm(), torch.tensor(1.0), atol=0.001, rtol=0)
    actual = torch.cat(actual)
    agreement = F.cosine_similarity(actual, reference)
    expected = reference @ reference.T
    error = (actual @ actual.T - expected).abs().max().item()
    print(f"Minimum embedding cosine {agreement.min():.6f}, max pairwise error {error:.6f}")
    if agreement.min() < 1 - tolerance or error > tolerance:
        raise ValueError("ExecuTorch parity check failed")
    return {
        "model": MODEL_ID, "precision": "8da8w" if quantize else "fp32",
        "image": "sample_parity.jpg", "image_embedding": reference[0].tolist(),
        "image_mean": processor.image_mean, "image_std": processor.image_std,
        "queries": [
            {"query": prompt, "input_ids": ids[0].tolist(), "attention_mask": mask[0].tolist(),
             "text_embedding": embedding.tolist(), "image_cosine": score.item()}
            for prompt, (ids, mask), embedding, score in zip(
                PROMPTS, texts, reference[1:], expected[0, 1:])
        ],
        "pairwise_order": ["image", *PROMPTS],
        "expected_pairwise_cosines": expected.tolist(),
        "runtime_embedding_cosines": agreement.tolist(), "max_pairwise_error": error,
    }


@torch.no_grad()
def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--verify", action="store_true", help="Run both programs and save parity data")
    parser.add_argument("--quantize", action="store_true", help="Use torchao PT2E dynamic 8da8w")
    args = parser.parse_args()
    from importlib.util import find_spec
    if not find_spec("executorch"):
        parser.error("Install executorch in .venv-export as described in README.md")
    if args.quantize and not find_spec("torchao"):
        parser.error("--quantize requires torchao in .venv-export")

    clip, tokenizer, processor = load_components()
    image_tower, text_tower = ImageTower(clip).eval(), TextTower(clip).eval()
    tokens = tokenizer(list(PROMPTS), padding="max_length", max_length=77,
                       truncation=True, return_attention_mask=True, return_tensors="pt")
    texts = list(zip(tokens.input_ids.split(1), tokens.attention_mask.split(1)))
    ASSETS.mkdir(exist_ok=True)
    with TemporaryDirectory(dir=HERE) as temp:
        stage = Path(temp)
        save_tokenizer(tokenizer, stage)
        pixels = torch.zeros(1, 3, 224, 224)
        if args.verify:
            pixels = sample_pixels(processor, stage / "sample_parity.jpg")
            # Independent joint CLIP forward provides the FP32 reference before quantization.
            baseline = clip(pixel_values=pixels, input_ids=tokens.input_ids,
                            attention_mask=tokens.attention_mask)
            reference = torch.cat([baseline.image_embeds, baseline.text_embeds]).clone()
        paths = [stage / f"clip_{name}_xnnpack.pte" for name in ("image", "text")]
        export_tower(image_tower, (pixels,), paths[0], args.quantize)
        export_tower(text_tower, texts[0], paths[1], args.quantize)
        if args.verify:
            fixture = verify(paths, pixels, texts, reference, args.quantize, processor)
        for asset in stage.iterdir():
            asset.replace(ASSETS / asset.name)
        if args.verify:
            (HERE / "parity_fixture.json").write_text(
                json.dumps(fixture, indent=2, allow_nan=False), encoding="utf-8")


if __name__ == "__main__":
    main()
