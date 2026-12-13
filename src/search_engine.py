import argparse
from pathlib import Path

import numpy as np

if __package__:
    from .clip_backend import INDEX_FILE, feature_vector, load_clip, read_index
    from .gallery_search import gallery_search
    from .query_validation import query_error
else:  # Also support python src/search_engine.py
    from clip_backend import INDEX_FILE, feature_vector, load_clip, read_index
    from gallery_search import gallery_search
    from query_validation import query_error


def detect_intent(query):
    text = query.lower().strip()
    if text.startswith(("a ", "an ", "the ", "photo of", "image of", "picture of", "screenshot of")):
        return text
    for keywords, prefix in (
        (("screenshot", "code", "app", "ui", "chat", "message"), "a digital screenshot of"),
        (("receipt", "document", "text", "bill", "letter"), "a scanned document showing"),
        (("meme", "drawing", "art", "sketch", "logo", "icon"), "a graphic or illustration of"),
        (("selfie", "face", "portrait"), "a close-up portrait of"),
    ):
        if any(word in text.split() for word in keywords):
            return f"{prefix} {text}"
    return f"a high-quality photo of {text}"


class SemanticSearchEngine:
    def __init__(self, embeddings_file=None):
        self.image_embeddings, self.image_paths, _, _ = read_index(embeddings_file or INDEX_FILE)
        if len(self.image_paths):
            self.model, self.processor, self.device = load_clip()
            if self.image_embeddings.shape[1] != self.model.config.projection_dim:
                raise ValueError("Index dimensions differ from CLIP. Rebuild the index.")

    def generate_text_embedding(self, query):
        import torch

        inputs = self.processor(text=[query], return_tensors="pt", padding=True,
                                truncation=True).to(self.device)
        with torch.no_grad():
            output = self.model.get_text_features(**inputs)
            return feature_vector(output, self.model.text_projection)

    def search(self, query, top_k=5, *, rewrite_prompt=True, filter_matches=False):
        if filter_matches:
            return gallery_search(self, query, top_k, rewrite_prompt=rewrite_prompt)
        limit = max(0, min(top_k, len(self.image_paths)))
        if not limit or query_error(query, self.processor.tokenizer):
            return []
        vector = self.generate_text_embedding(detect_intent(query) if rewrite_prompt else query)
        scores = self.image_embeddings @ vector
        order = np.argsort(-scores, kind="stable")[:limit]
        return [{"image_path": str(self.image_paths[i]), "score": float(scores[i])} for i in order]


def main():
    parser = argparse.ArgumentParser(description="Search a local photo index")
    parser.add_argument("--index-file", type=Path, default=INDEX_FILE)
    args = parser.parse_args()
    try:
        engine = SemanticSearchEngine(args.index_file)
        if not len(engine.image_paths):
            print("Index is empty. Run the indexer to add photos.")
            return
        print("Semantic Photo Search (type 'exit' to quit)")
        while True:
            query = input("Describe the photo: ").strip()
            if query.lower() == "exit":
                break
            error = query_error(query, engine.processor.tokenizer)
            if error:
                print(error)
                continue
            for rank, result in enumerate(engine.search(query), 1):
                print(f"{rank}. {Path(result['image_path']).name} | Similarity: {result['score']:.4f}")
    except (ValueError, OSError, RuntimeError) as exc:
        parser.exit(1, f"Search failed: {exc}\n")


if __name__ == "__main__":
    main()
