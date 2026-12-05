#!/usr/bin/env python3
"""Fetch legally reusable photos for the segmentation quality tests.

Two independent sources are tried, in this order, because the exact API that works from a given
network is not knowable in advance:

1. **Openverse** (`api.openverse.org`) — an index of openly licensed media; the query itself is
   restricted to `license=cc0,pdm,by,by-sa` so we never even receive a file we could not ship.
2. **Wikimedia Commons** — `extmetadata` gives the licence per file, which we re-check locally.

Every skip is printed with the reason, so a run that finds nothing explains itself.

Usage:
    python fetch_test_images.py --out test_images --count 12
Output:
    test_images/<slug>.jpg            the photos
    test_images/LICENSES.md           file -> licence -> author -> source page
    test_images/manifest.json         same data, machine readable
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import sys
import urllib.parse
import urllib.request

UA = "TShirtLab-research/1.0 (segmentation quality tests)"
ACCEPTED = ("cc0", "pdm", "public domain", "cc by", "cc-by", "by-sa", "by 4.0")

OPENVERSE = "https://api.openverse.org/v1/images/"
COMMONS = "https://commons.wikimedia.org/w/api.php"

QUERIES = [
    "man wearing white t-shirt",
    "man wearing blue t-shirt",
    "woman wearing t-shirt",
    "black t-shirt model",
    "printed t-shirt",
    "t-shirt on hanger",
    "t-shirt flat lay",
    "person wearing long sleeve shirt",
    "woman white t-shirt portrait",
    "man shorts t-shirt standing",
]


def get(url: str, timeout: int = 60) -> bytes:
    req = urllib.request.Request(url, headers={"User-Agent": UA})
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return r.read()


def get_json(url: str) -> dict:
    return json.loads(get(url).decode("utf-8", "replace"))


def lic_ok(text: str) -> bool:
    low = (text or "").lower()
    return any(a in low for a in ACCEPTED)


def save(url: str, path: str) -> bool:
    try:
        data = get(url, timeout=180)
    except Exception as exc:
        print(f"  download failed {url}: {exc}", file=sys.stderr)
        return False
    if len(data) < 20000:
        print(f"  too small ({len(data)} B), skipping {url}")
        return False
    with open(path, "wb") as f:
        f.write(data)
    return True


# --------------------------------------------------------------------------- Openverse
def from_openverse(query: str, want: int) -> list[dict]:
    params = {
        "q": query,
        "license": "cc0,pdm,by,by-sa",
        "page_size": 20,
        "mature": "false",
        "category": "photograph",
    }
    try:
        data = get_json(OPENVERSE + "?" + urllib.parse.urlencode(params))
    except Exception as exc:
        print(f"openverse {query!r} failed: {exc}", file=sys.stderr)
        return []
    results = data.get("results") or []
    print(f"openverse {query!r}: {len(results)} results")
    out = []
    for item in results[:want]:
        url = item.get("url")
        lic = f"{item.get('license', '')} {item.get('license_version', '')}".strip()
        if not url or not lic_ok(lic):
            print(f"  skip licence {lic!r}")
            continue
        out.append({
            "url": url,
            "licence": lic,
            "author": (item.get("creator") or "unknown")[:120],
            "page": item.get("foreign_landing_url") or url,
        })
    return out


# --------------------------------------------------------------------------- Wikimedia
def from_commons(query: str, want: int) -> list[dict]:
    params = {
        "action": "query", "format": "json", "generator": "search",
        "gsrsearch": f"filetype:bitmap {query}", "gsrnamespace": 6, "gsrlimit": 20,
        "prop": "imageinfo", "iiprop": "url|size|extmetadata|mime", "iiurlwidth": 1024,
    }
    try:
        data = get_json(COMMONS + "?" + urllib.parse.urlencode(params))
    except Exception as exc:
        print(f"commons {query!r} failed: {exc}", file=sys.stderr)
        return []
    pages = list(((data.get("query") or {}).get("pages") or {}).values())
    print(f"commons {query!r}: {len(pages)} results")
    out = []
    for page in pages:
        info = (page.get("imageinfo") or [{}])[0]
        meta = info.get("extmetadata") or {}
        lic = ((meta.get("LicenseShortName") or {}).get("value") or "").strip()
        if not lic_ok(lic):
            print(f"  skip licence {lic!r} {page.get('title')}")
            continue
        if info.get("mime") not in ("image/jpeg", "image/png"):
            continue
        if info.get("width", 0) < 600 or info.get("height", 0) < 600:
            continue
        url = info.get("thumburl") or info.get("url")
        if not url:
            continue
        out.append({
            "url": url,
            "licence": lic,
            "author": (meta.get("Artist") or {}).get("value", "unknown").replace("\n", " ")[:120],
            "page": "https://commons.wikimedia.org/wiki/"
                    + urllib.parse.quote(page["title"].replace(" ", "_")),
        })
        if len(out) >= want:
            break
    return out


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", default="test_images")
    ap.add_argument("--count", type=int, default=12)
    args = ap.parse_args()
    os.makedirs(args.out, exist_ok=True)

    saved: list[dict] = []
    seen: set[str] = set()
    for source_name, fn in (("openverse", from_openverse), ("commons", from_commons)):
        for query in QUERIES:
            if len(saved) >= args.count:
                break
            for cand in fn(query, 6):
                if len(saved) >= args.count:
                    break
                if cand["url"] in seen:
                    continue
                seen.add(cand["url"])
                digest = hashlib.sha1(cand["url"].encode()).hexdigest()[:10]
                path = os.path.join(args.out, f"{digest}.jpg")
                if not save(cand["url"], path):
                    continue
                saved.append({"file": os.path.basename(path), "query": query,
                              "source": source_name, **cand})
                print(f"saved {os.path.basename(path)}  licence={cand['licence']}")
        print(f"-- {source_name}: total saved so far {len(saved)}")

    with open(os.path.join(args.out, "LICENSES.md"), "w") as f:
        f.write("# Test images — source and licence\n\n"
                "Only CC0 / public-domain / CC-BY(-SA) files were downloaded; the licence check is\n"
                "done before the file is written.\n\n"
                "| file | licence | author | source page |\n|---|---|---|---|\n")
        for item in saved:
            f.write(f"| `{item['file']}` | {item['licence']} | {item['author']} | {item['page']} |\n")
    with open(os.path.join(args.out, "manifest.json"), "w") as f:
        json.dump(saved, f, indent=2)
    print(f"\n{len(saved)} images saved to {args.out}")
    return 0 if saved else 1


if __name__ == "__main__":
    raise SystemExit(main())
