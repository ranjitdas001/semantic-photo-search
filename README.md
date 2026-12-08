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
