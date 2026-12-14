# Visora v1.0 — Semantic Photo Search progress audit

## 1. Project Goal, Overview & Current Status

This MCA third-semester minor project lets people find gallery photos by description while keeping indexing and search on the phone. The Python prototype uses CLIP, NumPy, Streamlit and a terminal client. Visora v1.0 connects MediaStore, ExecuTorch, Room and a Compose gallery. Core offline search works on the Moto G62 5G. Retrieval quality and device performance still need measurement.

## 2. Completed Features (Verified in Codebase)

### Python and model export

| Component | Implementation |
| --- | --- |
| Indexing pipeline | `src/image_indexer.py` scans JPG/JPEG, PNG and WebP files, identifies changes by SHA-256 and reuses matching content after moves. Use `--status`, default incremental mode or `--rebuild`. Gallery and index paths are configurable. Only pending encodes load CLIP. Hashless legacy rows are re-encoded on update. |
| Index safety | Missing or empty galleries, unreadable files, invalid archives and failed encodes abort the update. The writer flushes, syncs and validates a unique same-directory temporary NPZ, then calls `os.replace`. New and retained rows are unit-length float32. |
| Model and search | `src/clip_backend.py` handles tensor and pooled CLIP outputs and applies visual projection when pooled width differs from the output width. It validates NPZ keys, shapes, row counts and vector norms, converting legacy vectors once on load. `SemanticSearchEngine.search()` uses shared intent rewriting, text-only inference with truncation and padding, stable cosine ranking and bounded result counts. Empty indexes require no model. |
| Streamlit UI | `app.py` uses `src/query_validation.py` for offline word and typo checks and `src/gallery_search.py` for confidence filtering and multi-part scene checks. The gallery can display one possible match or no relevant photos. |
| Offline setup and hygiene | Both clients and the indexer share cache-first loading for `openai/clip-vit-base-patch32`. Forced offline mode disables the online fallback. `README.md` documents setup and commands. `.gitignore` excludes model weights, datasets, indexes, environments and test artifacts. The unused empty launcher was removed. |
| Android export | `export/export_clip_android.py` exports normalized image and text towers for ExecuTorch XNNPACK, tokenizer assets and a parity fixture. The FP32 path is the baseline. Quantization is optional. |

### Android migration

Paths below are relative to `android/app/src/main/java/com/ranjit/semanticphotosearch/`.

| Milestone | Implementation |
| --- | --- |
| Visora v1.0 | Version code 2 retains `com.ranjit.semanticphotosearch` and Room v2. The launcher includes adaptive, round and monochrome icon layers. A light/dark AndroidX splash hands off to the Compose gallery. |
| Release packaging | R8 optimization is enabled with explicit keep rules for ExecuTorch, JNI, SoLoader, WorkManager’s gallery worker and Room. Distribution requires release signing. |
| Native inference | Kotlin, Compose and the local ExecuTorch 1.6.0 AAR. `ml/` handles image preprocessing, byte-level BPE and independent image/text modules. Options → Diagnostics checks assets and runs the sample cosine comparison. |
| Gallery access | `media/` handles full, selected and denied access, content URIs and sampled software decoding. Search rechecks visible IDs on resume and re-scan. |
| Local storage | `data/db/` stores 512 float32 values per image (2,048 bytes), MediaStore identity, modification time, size and model version. Incremental sync compares metadata and reconciles deletions. |
| Background indexing | `worker/` checkpoints up to 16 encodings per batch. Unique WorkManager jobs support foreground `dataSync`, cancellation, linear backoff and foreground recovery for queued work. |
| Search | `search/` validates input locally, serializes text inference, and ranks accessible rows in a contiguous in-memory snapshot updated by Room. The default limit is 24. Raw prompts are the default. |
| Photos | The chronological three-column grid uses one search pill, contextual chips and a three-dot Options menu. Long-press selects photos for Share or Android Trash in all grids. The swipeable viewer retains zoom, metadata and **Find Similar** (cosine ≥ 0.75, limit 24). |
| Room v2 | `AppDatabase.MIGRATION_1_2` adds nullable dHash and SHA-256 columns with ALTER TABLE. Existing vector bytes and model version are preserved. The worker hashes new photos at decode time. Scans backfill old rows in batches. |
| Similar | Size plus SHA-256 identifies exact files. dHash distance ≤ 6 suggests resized copies. Parallel CLIP comparisons use cosine ≥ 0.93 or ≥ 0.89 within 300 seconds. Each visual group compares directly with its best-quality representative. |
| Cleanup | **Similar → Clean up** shows a compact scan summary and independent Exact, Compressed and Bursts selections. Only exact extras start selected. Android 11+ confirms Trash for the open category. Approval prunes the index, results and report. Restore within 30 days from Google Photos or Files → Trash. Android 8–10 require manual cleanup. |
| Report cache | Android JSON and atomic replacement preserve the last scan, timestamp and counts in app-private storage. Restore filters inaccessible photos, recalculates storage and flags library changes. Room stays at v2. Both tabs count skipped files from successful indexing runs. |

**Ranking rules.** Scores below 0.22 are rejected. A single-concept best score from 0.22 to below 0.25 yields one possible match. Otherwise keep scores at least `max(0.22, best - 0.04)`. For recognized two-part scenes, both cues must score at least 0.22 on the same photo and the best surviving full-query score must reach 0.25.

**Evidence.** The [Python benchmark](eval/benchmark_report.md) reports 89.2% raw versus 87.7% rewritten Precision@5 across 13 in-domain queries. Both achieved 100% Hit@5. The five additional queries all had relevant images after the gallery changed. Android JVM tests cover assets, tokenization, sampling, serialization, incremental changes, scheduler configuration, search ranking, selection changes and filtering with synthetic vectors.

**Verification scope.** All 39 JVM tests passed. Gradle built both APKs and installed the v1.0 debug update over v0.1 on the Moto G62 5G. ADB confirmed version code 2 with the original installation time. Both APKs contain the uncompressed CLIP models. The release APK is unsigned. R8 preserved the protected class names. Gradle packaged four native libraries without stripping their symbols.

**Device checks remaining.** Verify the launcher, splash, indexed photo count and [cleanup workflow](README.md#similar-and-trash) using disposable photos. Test the signed release separately.

**Manual device check.** The user confirmed that gallery indexing and photo search work, the app works offline, and both gibberish and single-character queries trigger validation messages. Rejection of meaningful descriptions with no matching photo still needs testing.

## 3. Audit of Current Gaps, Stubs & Technical Debt

- No confirmed no-match benchmark exists yet. CLIP similarity is a heuristic, and the local vocabulary can reject unfamiliar names. Android adds a 256-character query limit.
- Each Room update rebuilds the in-memory snapshot. Measure peak memory during indexing and search, especially on large galleries. The bundled FP32 weights also require app-private extraction space.
- Android image resizing and decoding can differ from desktop preprocessing. Check retrieval on the same photos and queries across both platforms.
- Indexing hashes every file and encodes changed images individually. The archive lacks model and schema version metadata. Atomic replacement protects readers, but concurrent writers can supersede each other's updates.
- `src/extract_dataset.py` targets a hardcoded Windows pickle path and writes to `data/photos`. The indexer's default gallery is `data/coco_val2017/val2017`. The extractor creates its output directory on import.

## 4. Remaining Development Roadmap

### Part A — Python Prototype Polish

1. Label genuinely absent scenes and compare rejection rates with recall on known positives before tuning thresholds.
2. Measure batched indexing, add writer coordination and schema metadata, and make the optional extractor configurable.

### Part B — Native Android App Migration

1. Follow the [airplane-mode checklist](README.md#airplane-mode-check) on a real device. Cover permission changes, process interruption, incremental updates and preview failures.
2. Record cold and warm latency, memory, storage, throughput, battery and thermal impact across gallery sizes. Compare top-K results with Python using identical prompts.
3. Evaluate smaller or quantized models against the FP32 baseline. Version any incompatible embeddings and test rebuilds before distribution.

## 5. Prioritized Next Steps

- [x] Verify indexing, photo search, input validation and offline operation on the Moto G62 5G.
- [ ] Verify the Visora launcher, themed icon and light/dark cold starts on a phone. Compare the indexed count after an in-place update and test Find Similar.
- [ ] Sign the release with the distribution key and test inference, Room and worker recovery on the optimized build.
- [ ] Test multi-select Share and Trash on disposable photos in the gallery, text results and Find Similar.
- [ ] Check per-category selections, cache restore after restart, permission changes, system cancellation and Trash recovery.
- [ ] Check full-screen preview, Open in Gallery and indexing recovery after an interruption.
- [ ] Test limited access and revocation on Android 14+.
- [ ] Measure no-match errors and on-device retrieval quality.
- [ ] Profile full-gallery indexing and search before optimizing model size or snapshot updates.
