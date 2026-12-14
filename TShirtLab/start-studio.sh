#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
PYTHON="${PYTHON:-python3.11}"
if ! command -v "$PYTHON" >/dev/null; then
  echo "Python 3.11 gerekli. macOS: brew install python@3.11"; exit 1
fi
if [ ! -x studio/.venv/bin/python ]; then "$PYTHON" -m venv studio/.venv; fi
V=studio/.venv/bin/python
"$V" -m pip install -r studio/requirements.txt
mkdir -p studio/models
echo "Studio: http://127.0.0.1:8765"
exec "$V" -m uvicorn studio.server:app --host 127.0.0.1 --port 8765
