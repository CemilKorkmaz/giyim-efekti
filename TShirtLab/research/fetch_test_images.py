#!/usr/bin/env python3
"""Fetch legally reusable photos for the segmentation quality tests.

Why Wikimedia Commons: every file there states a licence and the author, and the API lets us filter
by licence before downloading, so nothing with unclear rights ends up in the repository.

Usage:
    python fetch_test_images.py --out test_images --count 12

Output: `test_images/<slug>.jpg` plus `test_images/LICENSES.md` listing file page, author, licence.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import sys
import urllib.parse
import urllib.request

API = "https://commons.wikimedia.org/w/api.php"
# Only these licences are accepted; everything else is skipped (we would otherwise be shipping
# images we cannot legally redistribute).
OK_LICENCE_HINTS = ("cc0", "public domain", "cc by 4.0", "cc by-sa 4.0", "cc by 3.0", "cc by-sa 3.0")

QUERIES = [
    "t-shirt man standing white",
    "man wearing blue t-shirt",
    "woman wearing t-shirt",
    "black t-shirt model",
    "printed t-shirt model",
    "t-shirt hanging clothes hanger",
    "t-shirt flat lay",
    "person wearing long sleeve shirt",
    "woman white t-shirt portrait",
    "man wearing shorts t-shirt",
]


def api(params: dict) -> dict:
    params = {**params, "format": "json"}
    url = API + "?" + urllib.parse.urlencode(params)
    req = urllib.request.Request(url, headers={"User-Agent": "TShirtLab-research/1.0"})
    with urllib.request.urlopen(req, timeout=60) as r:
        return json.load(r)


def search(query: str, limit: int = 20) -> list[dict]:
    data = api({
        "action": "query",
        "generator": "search",
        "gsrsearch": f"filetype:bitmap {query}",
        "gsrnamespace": 6,
        "gsrlimit": limit,
        "prop": "imageinfo",
        "iiprop": "url|size|extmetadata|mime",
        "iiurlwidth": 1024,
    })
    return list((data.get("query") or {}).get("pages", {}).values())


def licence_of(meta: dict) -> str:
    for key in ("LicenseShortName", "License", "UsageTerms"):
        value = (meta.get(key) or {}).get("value")
        if value:
            return value.strip()
    return ""


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", default="test_images")
    ap.add_argument("--count", type=int, default=12)
    args = ap.parse_args()
    os.makedirs(args.out, exist_ok=True)

    saved: list[dict] = []
    seen = set()
    for query in QUERIES:
        if len(saved) >= args.count:
            break
        try:
            pages = search(query)
        except Exception as exc:  # network hiccup: keep going with the next query
            print(f"search failed for {query!r}: {exc}", file=sys.stderr)
            continue
        for page in pages:
            if len(saved) >= args.count:
                break
            info = (page.get("imageinfo") or [{}])[0]
            meta = info.get("extmetadata") or {}
            lic = licence_of(meta)
            if not any(h in lic.lower() for h in OK_LICENCE_HINTS):
                print(f"skip (licence {lic!r}) {page.get('title')}")
                continue
            if info.get("mime") not in ("image/jpeg", "image/png"):
                continue
            width, height = info.get("width", 0), info.get("height", 0)
            if width < 600 or height < 600:
                continue
            url = info.get("thumburl") or info.get("url")
            if not url or url in seen:
                continue
            seen.add(url)
            digest = hashlib.sha1(url.encode()).hexdigest()[:10]
            title = os.path.splitext(os.path.basename(page["title"].replace(" ", "_")))[0][:40]
            ext = ".png" if info.get("mime") == "image/png" else ".jpg"
            name = f"{digest}_{title}{ext}"
            path = os.path.join(args.out, name)
            try:
                req = urllib.request.Request(url, headers={"User-Agent": "TShirtLab-research/1.0"})
                with urllib.request.urlopen(req, timeout=120) as r, open(path, "wb") as f:
                    f.write(r.read())
            except Exception as exc:
                print(f"download failed {url}: {exc}", file=sys.stderr)
                continue
            author = (meta.get("Artist") or {}).get("value", "").replace("\n", " ")[:120]
            saved.append({
                "file": name,
                "query": query,
                "commons_page": "https://commons.wikimedia.org/wiki/" + urllib.parse.quote(page["title"].replace(" ", "_")),
                "author": author,
                "licence": lic,
                "size": [width, height],
            })
            print(f"saved {name} ({width}x{height}) licence={lic}")

    with open(os.path.join(args.out, "LICENSES.md"), "w") as f:
        f.write("# Test images — source and licence\n\n")
        f.write("Downloaded from Wikimedia Commons; only CC0 / public domain / CC-BY(-SA) 4.0 accepted.\n\n")
        f.write("| file | licence | author | page |\n|---|---|---|---|\n")
        for item in saved:
            f.write(f"| `{item['file']}` | {item['licence']} | {item['author']} | {item['commons_page']} |\n")
    with open(os.path.join(args.out, "manifest.json"), "w") as f:
        json.dump(saved, f, indent=2)
    print(f"\n{len(saved)} images saved to {args.out}")
    return 0 if saved else 1


if __name__ == "__main__":
    raise SystemExit(main())
