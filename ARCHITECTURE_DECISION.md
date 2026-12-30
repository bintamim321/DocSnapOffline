# Architecture Decision Record: DocSnap Offline

**Date:** 2026-12-31  
**Target Hardware:** Mid-range Android ARM64-v8a devices (6–8 GB RAM, peak app RSS strictly < 1.2 GB)  
**Compliance:** 100% Offline (no `android.permission.INTERNET`), zero telemetry, permissive FOSS licenses only (Apache-2.0 / MIT / BSD)

---

## 1. Executive Summary

Heavy Python-based server pipelines (MinerU, Marker, PyTorch-based Transformers) cannot run natively inside an Android APK within a 1.2 GB RAM budget. After evaluating candidate runtimes, layout detectors, table recognizers, math OCR models, and multilingual text engines—including licensing checks—**DocSnap Offline** uses a **sequentially loaded hybrid C++/JNI/ONNX pipeline**:

1. **Preprocessing & Perspective Dewarp:** OpenCV Android (`org.opencv:opencv:4.11.0`, Apache-2.0) for live quad detection, perspective transform, adaptive de-shadowing, and deskewing.
2. **Document Layout Analysis:** `PP-DocLayout-M` ONNX (`m92/pp-doclayout-m-onnx`, Apache-2.0, **22.4 MB**), with `PP-DocLayout-S` ONNX (`m92/pp-doclayout-s-onnx`, **4.69 MB**) as a low-memory fallback profile.
3. **Table Structure Recognition:** `SLANet_plus` ONNX (`opticsWolf/slanet-plus-onnx`, Apache-2.0, **7.4 MB**) outputting cell bounding boxes and HTML structure tags converted deterministically to GitHub-Flavored Markdown tables.
4. **Formula / Math Recognition:** `Pix2Text-MFR` ONNX (`breezedeus/pix2text-mfr`, MIT, **112.2 MB** combined encoder+decoder), loaded on-demand only when a `formula` region is detected.
5. **Multilingual OCR (English + Bengali):** **Tesseract OCR 5.5.1** via `Tesseract4Android` (`cz.adaptech.tesseract4android:tesseract4android:4.9.0`, Apache-2.0) using `tessdata_best` (`eng.traineddata` + `ben.traineddata`, **25.2 MB** total) for accurate Bengali conjuncts (*juktakkhor*) mixed with English.

**Why DocLayout-YOLO was rejected:** `opendatalab/DocLayout-YOLO` is licensed under **AGPL-3.0** (inherited from Ultralytics YOLOv10, confirmed in GitHub Issue #110), violating the strict Apache-2.0 / MIT / BSD requirement.  
**Why PaddleOCR alone was rejected for Bengali:** Official PaddleOCR (`PP-OCRv4` / `PP-OCRv5` / `PP-OCRv3`) does not ship an official Bengali (`ben`) recognition model (tracked in PaddleOCR Discussion #17751). Tesseract 5 `tessdata_best` (`ben+eng`) natively handles Bengali script, conjunct ligatures, and English mixed paragraphs offline.

---

## 2. Verified Open-Source Model Stack

| Stage | Model / Library | License | Exact Download URL | Verified Size | Peak RAM (Sequential) |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **Inference Runtime** | ONNX Runtime Android `1.20.0` (`com.microsoft.onnxruntime:onnxruntime-android`) | MIT | Maven Central | ~12 MB (arm64-v8a AAR slice) | ~40 MB runtime overhead |
| **Image Preprocessing** | OpenCV Android `4.11.0` (`org.opencv:opencv`) | Apache-2.0 | Maven Central | ~28 MB (arm64-v8a split) | ~30–60 MB per 12 MP page |
| **Layout Detection (Default)** | `PP-DocLayout-M` ONNX (PicoDet-L, 23 classes, mAP@0.5 = 75.2%) | Apache-2.0 | `https://huggingface.co/m92/pp-doclayout-m-onnx/resolve/main/inference.onnx` | **23,499,360 B (22.4 MB)** | ~140 MB |
| **Layout Detection (Compact)** | `PP-DocLayout-S` ONNX (PicoDet-S, 23 classes, mAP@0.5 = 70.9%) | Apache-2.0 | `https://huggingface.co/m92/pp-doclayout-s-onnx/resolve/main/inference.onnx` | **4,917,852 B (4.69 MB)** | ~55 MB |
| **Table Structure** | `SLANet_plus` ONNX (488×488 input, cell bboxes + structure tokens) | Apache-2.0 | `https://huggingface.co/opticsWolf/slanet-plus-onnx/resolve/main/slanet-plus.onnx` | **7,758,305 B (7.4 MB)** | ~95 MB |
| **Table Structure (Alt)** | `SLANet-1M` ONNX (9.2M params, transformer-free) | MIT | `https://huggingface.co/bdatdo0601/slanet-1m-onnx/resolve/main/slanet_1m.onnx` | **7,671,589 B (7.3 MB)** | ~90 MB |
| **Formula Recognition** | `Pix2Text-MFR` Encoder ONNX | MIT | `https://huggingface.co/breezedeus/pix2text-mfr/resolve/main/encoder_model.onnx` | **87,496,990 B (83.4 MB)** | ~240 MB (on-demand) |
| **Formula Recognition** | `Pix2Text-MFR` Decoder ONNX | MIT | `https://huggingface.co/breezedeus/pix2text-mfr/resolve/main/decoder_model.onnx` | **30,114,937 B (28.7 MB)** | ~120 MB (with encoder) |
| **Formula Tokenizer** | `Pix2Text-MFR` Tokenizer JSON | MIT | `https://huggingface.co/breezedeus/pix2text-mfr/resolve/main/tokenizer.json` | **39,161 B (38 KB)** | < 2 MB |
| **OCR (Bengali)** | Tesseract `tessdata_best/ben.traineddata` | Apache-2.0 | `https://github.com/tesseract-ocr/tessdata_best/raw/main/ben.traineddata` | **11,045,427 B (10.5 MB)** | ~110 MB (eng+ben) |
| **OCR (English)** | Tesseract `tessdata_best/eng.traineddata` | Apache-2.0 | `https://github.com/tesseract-ocr/tessdata_best/raw/main/eng.traineddata` | **15,400,601 B (14.7 MB)** | (shared TessBaseAPI) |
| **OCR Fast Alt (Bengali)** | Tesseract `tessdata_fast/ben.traineddata` | Apache-2.0 | `https://github.com/tesseract-ocr/tessdata_fast/raw/main/ben.traineddata` | **855,841 B (0.82 MB)** | ~45 MB |
| **OCR Fast Alt (English)** | Tesseract `tessdata_fast/eng.traineddata` | Apache-2.0 | `https://github.com/tesseract-ocr/tessdata_fast/raw/main/eng.traineddata` | **4,113,088 B (3.9 MB)** | (shared TessBaseAPI) |

**Total Offline Model Pack (Default Quality):** **175.3 MB** (disk)  
**Total Offline Model Pack (Compact Fast Profile):** **15.8 MB** (without formula model)

### Alternatives Evaluated & Rejected
- **`opendatalab/DocLayout-YOLO`**: Rejected — **AGPL-3.0** license violates strict permissive FOSS requirement.
- **`m92/pp-formulanet-plus-s-onnx`**: Verified Apache-2.0, but total size is **233.7 MB** (`encoder.onnx`: 59.7 MB + `decoder.onnx`: 171.8 MB + `tokenizer.json`: 2.2 MB), double `Pix2Text-MFR`'s footprint and higher decoder RAM.
- **`PaddleOCR` / `RapidOCR` for Bengali**: No official `ben` recognition weights in PP-OCRv3/v4/v5.
- **`Surya Layout` / `UniMERNet` full checkpoints**: Exceed 600 MB–1.2 GB disk/RAM before KV-cache overhead.

---

## 3. Sequential Memory Budgeting (< 1.2 GB Peak RSS)

To guarantee zero Android LMK OOM kills on 6 GB RAM phones during 50+ page scans, **at most one heavy neural model is resident in RAM at any instant**:

```text
Phase A (Capture & Dewarp):   OpenCV Mat only                        -> ~210 MB total RSS
Phase B (Layout Analysis):    PP-DocLayout-M ONNX (480x480/640x640)  -> ~340 MB total RSS -> close()
Phase C (Diagram Cropping):   Bitmap region crop -> PNG + recycle()  -> ~240 MB total RSS
Phase D (Text OCR):           Tesseract4Android (eng+ben)            -> ~360 MB total RSS -> recycle()
Phase E (Tables, if present): SLANet_plus ONNX + cell OCR            -> ~390 MB total RSS -> close()
Phase F (Math, if present):   Pix2Text-MFR Enc+Dec ONNX              -> ~590 MB total RSS -> close()
```

Worst-case **peak RSS** (including ART heap, Jetpack Compose UI, CameraX preview buffers, and Room cache): **~590–720 MB**, leaving **> 480 MB safety headroom** below the 1.2 GB ceiling.

---

## 4. Pipeline Architecture

```text
CameraX ImageCapture / Gallery URI
  │
  ▼  (Immediate disk save to filesDir/projects/<id>/raw_pages/page_00X.jpg)
WorkManager Foreground Service (FOREGROUND_SERVICE_TYPE_DATA_SYNC)
  │
  ├─► ImagePreprocessor (OpenCV quad detect → perspective warp → shadow removal → deskew)
  ├─► LayoutDetector (PP-DocLayout-M ONNX → 23-class labeled bounding boxes)
  │      └─ Graceful fallback: full-page single TEXT region on error/empty output
  ├─► RegionRouter:
  │      ├─ image / chart / header_image / footer_image ─► DiagramCropper (saves assets/page_00X_fig_0Y.png)
  │      ├─ table                                        ─► TableExtractor (SLANet_plus ONNX → GFM | col | table)
  │      ├─ formula                                      ─► MathExtractor (Pix2Text-MFR ONNX → $...$ / $$...$$)
  │      └─ text / title / reference / footnote / ...    ─► TextOcrEngine (Tesseract 5 eng+ben)
  ├─► ReadingOrderSorter (multi-column topological sort: column cluster → Y → X)
  ├─► MarkdownFormatter (headings, lists, GFM tables, image links, LaTeX blocks)
  └─► MarkdownCommitter (Mutex + Room transaction + strict serial barrier: waits for page N-1)
         └─ Buffered UTF-8 append + fsync() to document.md with <!-- Page N --> markers
```

---

## 5. Offline Model Bundling Strategy

Because the app **never** declares `android.permission.INTERNET`, models are **never downloaded at runtime**. Two offline strategies are supported:
1. **Build-Time Bundling (via `scripts/setup_models.sh`):** Downloads verified Apache-2.0/MIT artifacts with SHA-256 checks into `app/src/main/assets/models/` before building a release/debug APK or split `arm64-v8a` APK.
2. **User-Imported Offline Model Pack (SAF):** On first launch (if optional large packs like `pix2text-mfr` are omitted for a compact APK), the user can import a `.zip` model pack from local storage via Android's Storage Access Framework (`ACTION_OPEN_DOCUMENT`), copied into `filesDir/models/`.
