#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
source_root=../app/src/main
staging=modules/garment-preview/android/src/staged
java="$staging/java/com/cemil/tshirtlab"
assets="$staging/assets"
rm -rf "$staging"
mkdir -p "$java" "$assets/models" "$assets/sample"
for package in ai core engine image mannequin; do
  cp -R "$source_root/java/com/cemil/tshirtlab/$package" "$java/"
done
(cd "$source_root/assets/models" && sha256sum -c SHA256SUMS.txt)
cp "$source_root/assets/models/"{mobilesam_encoder.onnx,mobilesam_decoder.onnx,NOTICE.txt} "$assets/models/"
cp "$source_root/assets/sample/tee_sample.jpg" "$assets/sample/"
