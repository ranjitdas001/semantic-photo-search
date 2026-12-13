# Semantic Photo Search

Search a local gallery with natural-language descriptions. This Python prototype uses PyTorch and `openai/clip-vit-base-patch32` to encode images and text. Streamlit and the terminal client rank the same local NumPy index by cosine similarity. The native Android app is planned.

## Set up on Windows

Run from the repository root with Python 3.11 or newer. The commands below use PowerShell.

```powershell
python -m venv .venv
.\.venv\Scripts\Activate.ps1
python -m pip install -r requirements.txt
```

With internet access, cache the model and processor once under the same user account that will run the app. Leave both offline flags unset for this step.

```powershell
python -c "from src.clip_backend import load_clip; load_clip()"
```

Subsequent runs try the local cache first. Set the following variable in each shell to require offline operation. `TRANSFORMERS_OFFLINE=1` is also honored.

```powershell
$env:HF_HUB_OFFLINE = "1"
```

## Index photos

Place JPG, JPEG, PNG or WebP images in `data/coco_val2017/val2017/`, or pass `--data-dir` to use your own folder. Run from the same directory each time when using relative paths. Use an absolute folder path for a gallery elsewhere on disk.

```powershell
python -m src.image_indexer --status
python -m src.image_indexer
python -m src.image_indexer --rebuild
```

Status hashes files and reports pending work without writing. A default run reuses SHA-256 matches, including moved files, then replaces the index after validating the staged archive. A rebuild re-encodes the gallery and replaces the previous index on success. Missing or empty galleries, unreadable files and invalid existing indexes stop the update. If an archive is damaged, back it up and use `--rebuild` to recover. Run one writer at a time.

## Search

```powershell
streamlit run app.py
python -m src.search_engine
```

Enter a description such as “an orange sunset.” Type `exit` to leave the CLI. Both clients default to the repository-root `image_embeddings.npz` and apply the same prompt rewriting. Streamlit filters the displayed results by confidence and refreshes its index on the next rerun after replacement. For isolated experiments, both the indexer and the terminal client accept `--index-file PATH`.

## Test and benchmark

Run the fixture tests from the repository root. They use a temporary gallery and a deterministic encoder.

```powershell
python -m unittest discover -s tests -v
```

With the model cached and an existing index, run the 18-query benchmark locally.

```powershell
$env:HF_HUB_OFFLINE = "1"
python eval/run_benchmark.py
```

Read `eval/benchmark_report.md` for warmed latency, raw and rewritten scores, and a threshold sweep. Open `eval/review_sheet.html` locally and grade each ranked photo against the original query. In `eval/benchmark_results.json`, replace every `"relevant": null` with `true` or `false`. Then update the report without loading the gallery or model:

```powershell
python eval/run_benchmark.py --score-labels eval/benchmark_results.json
```

The JSON and HTML stay out of Git because they contain local paths and thumbnails. Back up and move a labeled JSON before rerunning retrieval.

## Export CLIP for Android

Use a separate environment so ExecuTorch can install its compatible PyTorch version. From the repository root in 64-bit Windows PowerShell, run the following using Python 3.13.

```powershell
py -3.13 -m venv .venv-export
& .\.venv-export\Scripts\Activate.ps1
python -m pip install --upgrade pip
python -m pip install "executorch==1.6.0" torch "transformers>=4.53,<6" Pillow
python export/export_clip_android.py --verify
```

The exporter tries the local Hugging Face cache first. Set `$env:HF_HUB_OFFLINE = "1"` before running it to require cached files. A first download needs network access with both offline flags unset.

The FP32 export writes two XNNPACK programs in `export/android_assets/`. Both return a normalized float32 vector of shape `[1, 512]`.

| Program | Inputs |
| --- | --- |
| `clip_image_xnnpack.pte` | RGB float32 `pixel_values` in NCHW order `[1, 3, 224, 224]`. Resize the shorter edge to 224 with bicubic sampling, center crop, divide by 255, then normalize using the fixture mean and standard deviation. |
| `clip_text_xnnpack.pte` | Int64 `input_ids` followed by int64 `attention_mask`, both `[1, 77]`. Use the saved CLIP vocabulary, BPE merges and tokenizer config with special tokens, truncation and right padding. |

`--verify` runs both saved programs through the desktop ExecuTorch runtime. It checks one decoded `sample_parity.jpg` and three prompts against the original PyTorch model. The sample comes from the local COCO validation folder when available, with a generated gradient as fallback. Use `export/parity_fixture.json` to check Android tokenization, embeddings and the cosine matrix in the recorded order. The maximum allowed cosine deviation and pairwise score error are 0.001 for FP32 and 0.05 for quantized export. These are smoke-test tolerances.

For optional 8da8w quantization of supported layers, keep a copy of the FP32 outputs first. A successful run replaces the same filenames.

```powershell
python -m pip install "executorch==1.6.0" torchao
python export/export_clip_android.py --quantize --verify
```
