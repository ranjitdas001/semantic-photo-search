"""Measure local search, create a contact sheet, or grade saved rankings."""
import argparse
import base64
from datetime import datetime, timezone
from functools import lru_cache
from html import escape
from io import BytesIO
import json
from pathlib import Path
from statistics import mean, median
import sys
from time import perf_counter

import numpy as np
from PIL import Image, ImageOps

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))
from src.clip_backend import INDEX_FILE, MODEL_ID
from src.search_engine import SemanticSearchEngine, detect_intent

MODES = ("raw", "rewritten")
FLOOR, DROP = 0.22, 0.04


def passing(scores, floor, drop):
    cutoff = max(floor, scores[0] - drop)
    return sum(score >= cutoff for score in scores)


def measure(engine, queries):
    if not len(engine.image_paths):
        raise ValueError("The index is empty. Index a gallery before benchmarking.")
    engine.generate_text_embedding("a photo")
    rows = []
    for i, item in enumerate(queries):
        # Alternate first mode to distribute warm-cache and ordering effects.
        for mode in MODES[::1 if i % 2 == 0 else -1]:
            rewrite = mode == "rewritten"
            start = perf_counter()
            results = engine.search(item["query"], top_k=10, rewrite_prompt=rewrite)
            elapsed = (perf_counter() - start) * 1000
            scores = [r["score"] for r in results]
            rows.append({**item, "mode": mode,
                         "prompt": detect_intent(item["query"]) if rewrite else item["query"],
                         "latency_ms": elapsed, "top1_score": scores[0], "scores": scores,
                         "passing_count": passing(scores, FLOOR, DROP),
                         "low_confidence": scores[0] < FLOOR,
                         "top5": [dict(r, relevant=None) for r in results[:5]]})
    return {"model": MODEL_ID, "device": engine.device, "gallery_size": len(engine.image_paths),
            "timestamp": datetime.now(timezone.utc).isoformat(), "runs": rows}


@lru_cache(maxsize=200)
def thumbnail(path):
    try:
        with Image.open(HERE.parent / path) as image:
            image.thumbnail((144, 108))
            preview = ImageOps.exif_transpose(image).convert("RGB")
            buf = BytesIO()
            preview.save(buf, "JPEG", quality=75)
        data = base64.b64encode(buf.getvalue()).decode("ascii")
        return f'<img alt="" src="data:image/jpeg;base64,{data}">'
    except (OSError, ValueError, Image.DecompressionBombError):
        return "<em>Image unavailable</em>"


def review_sheet(rows):
    html = ['<!doctype html><meta charset="utf-8"><title>Photo relevance review</title>',
            '<style>body{font:16px system-ui;margin:2em}section{display:flex;gap:1em}'
            'figure{width:145px;margin:0}img{max-width:100%}small{overflow-wrap:anywhere}</style>',
            '<h1>Photo relevance review</h1><p>Set relevant to true or false in '
            'benchmark_results.json for each query, mode and rank.</p>']
    for qid in dict.fromkeys(r["id"] for r in rows):
        pair = sorted((r for r in rows if r["id"] == qid), key=lambda r: r["mode"])
        html.append(f'<h2>{escape(qid)} · {escape(pair[0]["query"])}</h2>')
        for r in pair:
            html.append(f'<h3>{r["mode"]} · {escape(r["prompt"])}</h3><section>')
            for rank, result in enumerate(r["top5"], 1):
                path = result["image_path"]
                html.append(f'<figure>{thumbnail(path)}<figcaption>#{rank} · {result["score"]:.3f}'
                            f'<br><small>{escape(Path(path).name)}</small></figcaption></figure>')
            html.append("</section>")
    return "\n".join(html)


def report(data, graded=False):
    rows = data["runs"]
    lines = ["# Photo search benchmark", "",
             f'{data["timestamp"]} · {data["model"]} · {data["device"]} · {data["gallery_size"]} photos',
             "", "One warmed search per query and mode. Latency includes text encoding and ranking. "
             "Loading and thumbnail generation are excluded. P95 uses linear interpolation.",
             "", "| Mode | Queries | Median ms | P95 ms | OOD queries accepted |",
             "| --- | ---: | ---: | ---: | ---: |"]
    for mode in MODES:
        group = [r for r in rows if r["mode"] == mode]
        times = [r["latency_ms"] for r in group]
        ood = [r for r in group if not r["expect_match"]]
        lines.append(f"| {mode} | {len(group)} | {median(times):.1f} | {np.percentile(times, 95):.1f} "
                     f"| {mean(not r['low_confidence'] for r in ood):.0%} |")
    lines += ["", "## Top-1 cosine scores", "",
              "| Category | Mode | Min | Median | Max |", "| --- | --- | ---: | ---: | ---: |"]
    for category in dict.fromkeys(r["category"] for r in rows):
        for mode in MODES:
            scores = [r["top1_score"] for r in rows if (r["category"], r["mode"]) == (category, mode)]
            lines.append(f"| {category} | {mode} | {min(scores):.3f} | {median(scores):.3f} | {max(scores):.3f} |")
    raw = {r["id"]: r for r in rows if r["mode"] == "raw"}
    rewritten = [r for r in rows if r["mode"] == "rewritten"]
    changed = sum(raw[r["id"]]["top5"][0]["image_path"] != r["top5"][0]["image_path"] for r in rewritten)
    delta = mean(r["top1_score"] - raw[r["id"]]["top1_score"] for r in rewritten)
    lines += ["", f"Rewriting changed the first result for {changed}/{len(raw)} queries. "
              f"Mean paired change in top-1 cosine score was {delta:+.3f}.",
              "", "## Threshold sweep", "",
              "Retention and OOD false-positive rate count queries with a confident result, using "
              "the expected domain as provisional ground truth. The floor controls acceptance. "
              "Drop-off affects how many of the UI’s first ten candidates remain.", "",
              "| Mode | Floor | Drop-off | In-domain retained | OOD false-positive rate | Mean photos passing |",
              "| --- | ---: | ---: | ---: | ---: | ---: |"]
    for mode in MODES:
        group = [r for r in rows if r["mode"] == mode]
        for floor in (0.20, 0.22, 0.24, 0.25):
            for drop in (0.02, 0.03, 0.04):
                counts = [passing(r["scores"], floor, drop) for r in group]
                retained = mean(n > 0 for n, r in zip(counts, group) if r["expect_match"])
                fpr = mean(n > 0 for n, r in zip(counts, group) if not r["expect_match"])
                lines.append(f"| {mode} | {floor:.2f} | {drop:.2f} | {retained:.0%} | {fpr:.0%} | {mean(counts):.2f} |")
    lines += ["", "## Manual relevance grades", ""]
    if not graded:
        lines.append("Pending review of the top five results per query and mode.")
    else:
        lines += ["Precision@5 and Hit@5 average over in-domain queries. Missing ranks count as misses. "
                  "Graded OOD FPR counts a confident response among OOD queries with zero relevant "
                  "photos in the reviewed five. The denominator is shown for each mode.", "",
                  "| Mode | Precision@5 | Hit@5 | Graded OOD FPR |", "| --- | ---: | ---: | ---: |"]
        for mode in MODES:
            relevant_counts = []
            negatives = []
            for r in (row for row in rows if row["mode"] == mode):
                labels = [result["relevant"] for result in r["top5"]]
                if any(type(label) is not bool for label in labels):
                    raise ValueError(f"Fill all true/false labels, including {r['id']} ({mode}).")
                if r["expect_match"]:
                    relevant_counts.append(sum(labels))
                elif not any(labels):
                    negatives.append(not r["low_confidence"])
            fpr = f"{mean(negatives):.0%} ({sum(negatives)}/{len(negatives)})" if negatives else "N/A (0 reviewed negatives)"
            lines.append(f"| {mode} | {mean(relevant_counts)/5:.1%} | {mean(n > 0 for n in relevant_counts):.1%} | {fpr} |")
    return "\n".join(lines) + "\n"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--score-labels", type=Path, metavar="JSON")
    args = parser.parse_args()
    path = HERE / "benchmark_results.json"
    try:
        if args.score_labels:
            data = json.loads(args.score_labels.read_text(encoding="utf-8-sig"))
        else:
            if path.exists():
                previous = json.loads(path.read_text(encoding="utf-8-sig"))
                if any(result["relevant"] is not None for r in previous["runs"] for result in r["top5"]):
                    raise ValueError("Back up and move the labeled results before starting a new run.")
            queries = json.loads((HERE / "queries.json").read_text(encoding="utf-8"))
            data = measure(SemanticSearchEngine(INDEX_FILE), queries)
            path.write_text(json.dumps(data, indent=2), encoding="utf-8")
            (HERE / "review_sheet.html").write_text(review_sheet(data["runs"]), encoding="utf-8")
        output = HERE / "benchmark_report.md"
        output.write_text(report(data, graded=bool(args.score_labels)), encoding="utf-8")
        print(f"Report written to {output}")
    except (OSError, ValueError, RuntimeError, KeyError) as exc:
        parser.exit(1, f"Benchmark failed: {exc}\n")


if __name__ == "__main__":
    main()
