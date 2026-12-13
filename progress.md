# Semantic Photo Search — progress audit

## 1. Project Goal, Overview & Current Status

The MCA third-semester minor project aims to let people search their Android gallery by description while keeping photos, embeddings and queries on-device. The Python prototype uses CLIP image and text encoders, a local NumPy index, and a shared search backend for Streamlit and the terminal. The Android implementation is pending.

**Verification scope.** Four repeatable fixture tests cover index creation, incremental changes, ranking parity through the Streamlit entry point, and failure recovery. The benchmark ran with offline flags and cached CLIP weights on a 5,000-photo index. Browser rendering, CUDA performance and manually graded relevance remain open.

## 2. Completed Features (Verified in Codebase)

| Component | Implementation |
| --- | --- |
| Indexing pipeline | `src/image_indexer.py` scans JPG/JPEG, PNG and WebP files, identifies changes by SHA-256 and reuses matching content after moves. Use `--status`, default incremental mode or `--rebuild`. Gallery and index paths are configurable. Only pending encodes load CLIP. Hashless legacy rows are re-encoded on update. |
| Index safety | Missing or empty galleries, unreadable files, invalid archives and failed encodes abort the update. The writer flushes, syncs and validates a unique same-directory temporary NPZ, then calls `os.replace`. New and retained rows are unit-length float32. |
| Model and search | `src/clip_backend.py` handles tensor and pooled CLIP outputs and applies visual projection when pooled width differs from the output width. It validates NPZ keys, shapes, row counts and vector norms, converting legacy vectors once on load. `SemanticSearchEngine.search()` uses shared intent rewriting, text-only inference with truncation and padding, stable cosine ranking and bounded result counts. Empty indexes require no model. |
| Streamlit UI | Suggestion chips, a hero image and a three-column grid use the shared rankings. The best score below `0.22` produces a low-confidence guess. Grid results must score at least `max(0.22, best_score - 0.04)`. Index mtime invalidates the cached engine on rerun. Unreadable images surface a warning. |
| Offline setup and hygiene | Both clients and the indexer share cache-first loading for `openai/clip-vit-base-patch32`. Forced offline mode disables the online fallback. `README.md` documents setup and commands. `.gitignore` excludes model weights, datasets, indexes, environments and test artifacts. The unused empty launcher was removed. |

## 3. Audit of Current Gaps, Stubs & Technical Debt

- Indexing hashes every file and encodes changed images individually. The archive lacks model and schema version metadata. Atomic replacement protects readers, but concurrent writers can supersede each other's updates.
- On CPU, median search latency was 51.6 ms raw and 52.9 ms rewritten. Rewriting changed six of 18 top results. Both modes accepted all five expected no-match queries at the current floor. Manual grades are pending. See `eval/benchmark_report.md` for the sweep. Streamlit reloads the model along with the index when its timestamp changes.
- `src/extract_dataset.py` targets a hardcoded Windows pickle path and writes to `data/photos`. The indexer's default gallery is `data/coco_val2017/val2017`. The extractor creates its output directory on import.
- No Android scaffold, mobile model, Room schema or gallery integration exists yet.

## 4. Remaining Development Roadmap

### Part A — Python Prototype Polish

1. Exercise image encoding and Streamlit controls on a real gallery and measure CUDA performance where available.
2. Add concurrent-writer protection and persist model/schema identity before changing encoders.
3. Grade the benchmark's top-five results, compare Precision@5, Hit@5 and graded OOD false positives, then evaluate threshold changes.
4. Benchmark gallery scans and batched encoding. Make the optional extractor's input and output configurable.

### Part B — Native Android App Migration

All milestones below are pending.

1. Create a Kotlin/Jetpack Compose project and select target devices, Android versions and measurable latency, storage and battery budgets.
2. Evaluate a lightweight paired image/text model such as MobileCLIP. Export both encoders for ONNX Runtime or LiteRT, package tokenizer and image preprocessing assets, then evaluate quantization. Compare Android vectors and top-K results with the same model in Python before choosing a build.
3. Integrate MediaStore gallery access with version-appropriate permissions. Read through content URIs, decode bounded-size images and handle limited access, revoked permissions, edits and deletions.
4. Define a Room/SQLite schema for media identity, change metadata, hash, embedding blob and model version. Validate vector dimensions and implement local cosine top-K over normalized embeddings. Benchmark a linear scan before adding a vector index.
5. Implement unique, resumable WorkManager jobs for initial and incremental indexing. Checkpoint bounded batches, reconcile changed and deleted media transactionally, and test cancellation, retries, process death and model upgrades.
6. Build Compose screens for permission onboarding, indexing progress, search, low-confidence or empty results, and photo viewing. Keep inference and gallery processing local.
7. Test in airplane mode on target devices. Measure indexing throughput, memory, storage per photo, search latency, battery and thermal impact across gallery sizes. Compare retrieval quality with the Python baseline and verify that no photos or queries leave the device.

## 5. Prioritized Next Steps

- [x] Protect the previous index on failed scans, encodes and replacement. Verify with temporary fixtures.
- [x] Share one normalized scoring path and verify identical UI/CLI ordering on a small fixture.
- [x] Document cache provisioning, offline flags, indexing and both search entry points.
- [x] Run repeatable fixture tests and benchmark raw and rewritten retrieval using cached weights.
- [ ] Grade the contact sheet and evaluate labeled retrieval quality before adjusting thresholds.
- [ ] Establish the mobile encoder baseline on a target Android device.
