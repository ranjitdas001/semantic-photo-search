"""Select photos to display from the engine's unfiltered cosine ranking."""
import re

import numpy as np


CONFIDENT_SCORE = 0.25
MIN_SCORE = 0.22
MAX_DROP = 0.04


def scene_parts(query):
    """Keep multi-word subjects intact when checking a scene's visual cues."""
    text = " ".join(query.lower().split())
    for pattern in (r" (?:in|on|under|beside|behind|next to|with|and) ",
                    r" (?:riding|catching|holding|playing|orbiting|flying over) "):
        parts = re.split(pattern, text, maxsplit=1)
        if len(parts) == 2:
            return parts
    return []


def gallery_search(engine, query, top_k, *, rewrite_prompt=True):
    if top_k <= 0 or not query.strip():
        return []
    # Check the same candidate pool even when the user asks for just one photo.
    pool_size = max(20, top_k)
    if rewrite_prompt:
        ranked = engine.search(query, pool_size)
    else:
        ranked = engine.search(query, pool_size, rewrite_prompt=False)
    if not ranked or ranked[0]["score"] < MIN_SCORE:
        return []

    parts = scene_parts(query)
    if parts:
        positions = {path: i for i, path in enumerate(engine.image_paths)}
        indices = [positions[result["image_path"]] for result in ranked]
        candidates = engine.image_embeddings[indices]
        keep = np.ones(len(ranked), dtype=bool)
        for part in parts:
            keep &= candidates @ engine.generate_text_embedding(part) >= MIN_SCORE
        ranked = [result for result, matches in zip(ranked, keep) if matches]

        # A barely related scene can pass both weak cue checks by chance.
        if not ranked or ranked[0]["score"] < CONFIDENT_SCORE:
            return []
    best = ranked[0]["score"]
    if best < CONFIDENT_SCORE:
        return ranked[:1]
    cutoff = max(MIN_SCORE, best - MAX_DROP)
    return [result for result in ranked[:top_k] if result["score"] >= cutoff]
