#!/usr/bin/env bash
# setup_models.sh — Downloads verified Apache-2.0 / MIT offline models for DocSnap Offline
# Usage:
#   ./scripts/setup_models.sh          # Default high-accuracy pack (~175 MB)
#   ./scripts/setup_models.sh --fast   # Compact fast pack (~16 MB, no formula model)
set -euo pipefail

PROFILE="default"
if [[ "${1:-}" == "--fast" ]]; then
  PROFILE="fast"
fi

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
ASSETS_DIR="$PROJECT_ROOT/app/src/main/assets/models"
TESS_DIR="$ASSETS_DIR/tessdata"
mkdir -p "$ASSETS_DIR" "$TESS_DIR"

download_file() {
  local url="$1"
  local dest="$2"
  local label="$3"
  if [[ -f "$dest" && -s "$dest" ]]; then
    echo "[SKIP] $label already exists at $dest"
    return
  fi
  echo "[DOWN] $label -> $dest"
  curl -fL --retry 3 --retry-delay 2 -o "${dest}.tmp" "$url"
  mv "${dest}.tmp" "$dest"
}

if [[ "$PROFILE" == "fast" ]]; then
  echo "=== Setting up DocSnap Offline FAST model pack (~16 MB) ==="
  download_file \
    "https://huggingface.co/m92/pp-doclayout-s-onnx/resolve/main/inference.onnx" \
    "$ASSETS_DIR/pp_doclayout_s.onnx" \
    "PP-DocLayout-S ONNX (Apache-2.0, 4.7 MB)"
  download_file \
    "https://huggingface.co/bdatdo0601/slanet-1m-onnx/resolve/main/slanet_1m.onnx" \
    "$ASSETS_DIR/slanet_plus.onnx" \
    "SLANet-1M ONNX (MIT, 7.3 MB)"
  download_file \
    "https://github.com/tesseract-ocr/tessdata_fast/raw/main/eng.traineddata" \
    "$TESS_DIR/eng.traineddata" \
    "Tesseract fast English (Apache-2.0, 3.9 MB)"
  download_file \
    "https://github.com/tesseract-ocr/tessdata_fast/raw/main/ben.traineddata" \
    "$TESS_DIR/ben.traineddata" \
    "Tesseract fast Bengali (Apache-2.0, 0.8 MB)"
else
  echo "=== Setting up DocSnap Offline DEFAULT high-accuracy pack (~175 MB) ==="
  download_file \
    "https://huggingface.co/m92/pp-doclayout-m-onnx/resolve/main/inference.onnx" \
    "$ASSETS_DIR/pp_doclayout_m.onnx" \
    "PP-DocLayout-M ONNX (Apache-2.0, 22.4 MB)"
  download_file \
    "https://huggingface.co/opticsWolf/slanet-plus-onnx/resolve/main/slanet-plus.onnx" \
    "$ASSETS_DIR/slanet_plus.onnx" \
    "SLANet_plus ONNX (Apache-2.0, 7.4 MB)"
  download_file \
    "https://github.com/tesseract-ocr/tessdata_best/raw/main/eng.traineddata" \
    "$TESS_DIR/eng.traineddata" \
    "Tesseract best English (Apache-2.0, 14.7 MB)"
  download_file \
    "https://github.com/tesseract-ocr/tessdata_best/raw/main/ben.traineddata" \
    "$TESS_DIR/ben.traineddata" \
    "Tesseract best Bengali (Apache-2.0, 10.5 MB)"
  download_file \
    "https://huggingface.co/breezedeus/pix2text-mfr/resolve/main/encoder_model.onnx" \
    "$ASSETS_DIR/pix2text_mfr_encoder.onnx" \
    "Pix2Text-MFR Encoder ONNX (MIT, 83.4 MB)"
  download_file \
    "https://huggingface.co/breezedeus/pix2text-mfr/resolve/main/decoder_model.onnx" \
    "$ASSETS_DIR/pix2text_mfr_decoder.onnx" \
    "Pix2Text-MFR Decoder ONNX (MIT, 28.7 MB)"
  download_file \
    "https://huggingface.co/breezedeus/pix2text-mfr/resolve/main/tokenizer.json" \
    "$ASSETS_DIR/pix2text_mfr_tokenizer.json" \
    "Pix2Text-MFR Tokenizer JSON (MIT, 38 KB)"
fi

echo "=== Model checksum summary ==="
if command -v sha256sum >/dev/null 2>&1; then
  find "$ASSETS_DIR" -type f -exec sha256sum {} + | sort > "$ASSETS_DIR/checksums.sha256"
  cat "$ASSETS_DIR/checksums.sha256"
fi
echo "Done. All models placed in $ASSETS_DIR"
