# Visora · Offline Semantic Photo Search

**Visora v1.0** searches local photos by description with `openai/clip-vit-base-patch32`. The native [Android app](#android-build-and-installation) runs both encoders on-device using ExecuTorch and stores embeddings in Room. The Python prototype uses PyTorch and a NumPy index shared by Streamlit and the terminal client.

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

## Android build and installation

Open `android/` in Android Studio or use PowerShell from the repository root. Install Android SDK 35, platform-tools and JDK 17 or a compatible Android Studio JBR. Use an Android 8.0+ device (API 26+) with USB debugging enabled. The first Gradle build may need network access.

1. Use the verified FP32 [export](#export-clip-for-android). Keep `export/parity_fixture.json` with its matching tokenizer and models. Gradle stages the fixture automatically.
2. Place the matching ExecuTorch **1.6.0 XNNPACK** AAR at `android/app/libs/executorch.aar`. The local file takes precedence over the Maven fallback. Keep the AAR and large `.pte` programs out of Git.
3. If the assets are not already staged, copy the matching set. Replacing a model may require rebuilding the index with a new model version.

```powershell
$assets = "android/app/src/main/assets"
New-Item -ItemType Directory -Force -Path $assets | Out-Null
foreach ($name in @("clip_image_xnnpack.pte", "clip_text_xnnpack.pte", "vocab.json", "merges.txt", "tokenizer_config.json", "sample_parity.jpg")) {
    Copy-Item "export/android_assets/$name" -Destination $assets -ErrorAction Stop
}
```

4. Set the paths for your installation, connect the phone, authorize debugging and run the Gradle wrapper.

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
Set-Location android
.\gradlew.bat testDebugUnitTest assembleDebug assembleRelease
& "$env:ANDROID_HOME\platform-tools\adb.exe" devices -l
.\gradlew.bat installDebug
```

The debug APK is at `android/app/build/outputs/apk/debug/app-debug.apk`. Allow room for the APK and the extracted model files. The app builds its own phone index. No desktop photos or NumPy index need to be copied.

### Visora v1.0 packaging

Visora uses version code `2` and version name `1.0`. The adaptive launcher icon includes a monochrome layer for themed icons. The native splash follows the device’s light or dark theme.

- For local testing, `installDebug` updates an existing debug installation when the signing key matches. To preserve the index, keep the existing installation and app data.
- `assembleRelease` builds `android/app/build/outputs/apk/release/app-release-unsigned.apk`. The release build uses R8 with `app/proguard-rules.pro` for ExecuTorch, JNI, SoLoader, the indexing worker and Room. Retain `android/app/build/outputs/mapping/release/mapping.txt` with the matching build for crash diagnostics.
- Before distribution, use **Build → Generate Signed Bundle / APK** in Android Studio with your release key. A differently signed build cannot replace the existing debug installation in place.

### Upgrading an existing phone index

The application ID remains `com.ranjit.semanticphotosearch`. Visora keeps Room version 2 and the existing CLIP embeddings and hashes. For older installations, Room migrates `gallery.db` from version 1 to 2 by adding nullable `dHash` and `sha256` columns to `photo_embeddings`. The CLIP model version stays the same. Missing hashes alone never trigger image inference. New index entries include a perceptual hash. Older entries receive hashes during a Similar scan.

### Photos and Find Similar

**Photos** shows accessible photos newest first by modification date, grouped under Today, Yesterday and older months. Tap a photo to swipe through the current list, pinch or double-tap to zoom, inspect metadata, share or open in another gallery. **Find Similar** compares the selected indexed photo with other visible embeddings in memory. It returns up to 24 neighbors with cosine similarity of at least 0.75. **Clear** returns to the previous gallery or text search.

Tap **Search Visora…** to reveal quick searches. Use **•••** in the empty search bar or beside **Clean up** to open Options. The Visora mark and offline caption appear above the controls. A successful indexing pass that accounts for the library, including unreadable photos it skipped, hides the indexing reminder.

Long-press any gallery, text search or Find Similar thumbnail to start selection. Tap other photos to toggle them. The top bar shows the count and lets you **Share** the selected photos or **Move to Trash**. Sharing grants the receiving app read access to those photos. Press Back or ✕ to clear selection. After Android confirms Trash, the app removes the corresponding index rows and refreshes the active results.

The Options sheet includes **Re-scan Gallery**, **Index** or **Re-index** and **Show similarity scores**. Re-index runs incremental sync. Expand **Diagnostics** to check the bundled assets and run the parity self-test.

### Similar and Trash

Tap **Similar → Scan**. The first pass may take longer while it saves thumbnail hashes. Cancel stops the scan and leaves completed hash batches available for the next run.

| Category | Matching rule | Suggested keeper |
| --- | --- | --- |
| Exact | Equal byte size and matching streamed SHA-256. This includes accessible photos without CLIP vectors. | Earliest modification date, then lowest media ID |
| Compressed | Indexed thumbnails with 64-bit difference hashes at most 6 bits apart | Highest resolution, then larger file, then earliest date |
| Bursts | Indexed image cosine ≥ 0.93, or ≥ 0.89 within five minutes by modification time | Same quality order as Compressed |

Each visual match must match the group's reference directly. Visual matches can include distinct photos. Tap thumbnails for full-screen comparison. Only **Exact** extras start checked. **Compressed** and **Bursts** start unchecked. Each category keeps its own selection. **Select suggested**, **Clear** and **Move to Trash** apply only to the open category. Suggestions exclude every **Best** photo, including references used in multiple categories.

The last completed scan is saved privately in `filesDir/similarity_report_cache.json` with the scan time, gallery count and indexed count. It contains group metadata and no image bytes or CLIP vectors. Reopening the app filters the report against accessible photos, recalculates storage and drops groups with fewer than two remaining photos. **Library changed · Scan to update** means the report may be incomplete. Tap **Scan** to include new photos. Missing or corrupt cache files can be replaced with a fresh scan.

On Android 11+, **Move to Trash** on the Similar tab shows a review of the active category and opens Android's confirmation. Cancelling preserves the local index. Approval removes the requested rows from Room, refreshes Photos and updates the report. The app never permanently deletes the files. Android 8–10 users can review groups and manage files manually in their gallery.

**Restore within 30 days from Google Photos or Files → Trash.** Look in the app that shows the trashed item and check its expiry. Android’s [default Trash retention](https://developer.android.com/reference/android/provider/MediaStore.MediaColumns#DATE_EXPIRES) is typically 30 days. Trashed files can still occupy storage.

- In [Google Photos](https://support.google.com/photos/answer/9343482?co=GENIE.Platform%3DAndroid&hl=en), go to **Collections → Trash**, select the photo and tap **Restore**.
- In [Files by Google](https://support.google.com/files/answer/10607740?hl=en), go to **Menu → Trash**, select the file and tap **Restore**.

After restoring, open Visora and use **••• → Re-scan Gallery** and **Re-index** to make the restored photos searchable.

### Airplane-mode check

1. Enable airplane mode and turn Wi-Fi off. Launch **Visora**. Open **••• → Diagnostics** from the empty search field, check all four assets and tap **Run Parity Self-Test** while indexing is idle. Expect the sample cosine to be within 0.01 of the fixture.
2. Grant photo access. On Android 14+, try a selection containing known subjects. Tap **Index**, watch the counts, then **Stop** and **Resume**. Completed batches should be reused. A second run on an unchanged library should finish without re-encoding photos.
3. Tap **Dog** or describe a known photo and press Search. Check the result count and latency. Enable **Show similarity scores** in Options to inspect thumbnail scores. Open a tile, check the preview and try **Open in Gallery**. This last action hands the selected URI to another app.
4. Try `d`, `aqewsz` and a description absent from the library. Invalid input should show guidance. Queries without a qualifying match should show no photos. Record false matches for evaluation.
5. Change the accessible selection or add a photo. Open Options and tap **Re-scan Gallery**, then **Index** or **Re-index**. Confirm removed photos are excluded.
6. With disposable test copies, compare **Find Similar** with the **Similar** scan. Check Best markers and switch categories to verify separate selections. Cancel at Android’s Trash prompt to verify the copies remain. Reopen the app to check the saved scan and timestamp. Restore your connectivity settings when finished.

Search returns up to 24 results and accepts descriptions of 3–256 characters after trimming. The local word check allows common typos. Score pills are optional for search results. Raw prompts gave higher Precision@5 in the [desktop benchmark](eval/benchmark_report.md). To experiment with rewriting, pass `config = SearchConfig(rewritePrompt = true)` when creating the repository in `SearchViewModel.kt`.
