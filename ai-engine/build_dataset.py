"""
EcoSnap Fast Under-150MB 8-Class Dataset Builder
================================================
Acquires up to 200 deduplicated 224x224 RGB JPEGs per category across:
  Battery, Cardboard, E-waste, Glass, Metal, Organic, Paper, Plastic

Sources (100% programmatic, lightweight HTTP image streaming — no multi-GB archives):
  1. garythung/trashnet (dataset-resized.zip, MIT, ~40.8 MB) -> Cardboard, Glass, Metal, Paper, Plastic
  2. NeoAivara/Waste_Classification_data (HuggingFace datasets-server /filter API, Apache-2.0) -> Battery, Organic
  3. GIZ/E-Waste-Database (HuggingFace CC-BY-4.0, direct JPG streaming) -> E-waste

All images are EXIF-transposed, converted to RGB, center-cropped & resized to 224x224 JPEG (q=85),
MD5-deduplicated to prevent train/val/test leakage, and split 70/15/15 with seed 42.
"""

from __future__ import annotations

import hashlib
import io
import json
import random
import shutil
import time
import zipfile
from concurrent.futures import ThreadPoolExecutor, as_completed
from pathlib import Path
from typing import Dict, List, Tuple
from urllib.parse import quote

import requests
from PIL import Image, ImageOps

AI_ENGINE_DIR = Path(__file__).resolve().parent
PREPARED_DIR = AI_ENGINE_DIR / "datasets" / "prepared"
REPORTS_DIR = AI_ENGINE_DIR / "datasets" / "reports"

CATEGORIES = [
    "Battery",
    "Cardboard",
    "E-waste",
    "Glass",
    "Metal",
    "Organic",
    "Paper",
    "Plastic",
]

TARGET_PER_CLASS = 200
IMG_SIZE = (224, 224)
JPEG_QUALITY = 85
SEED = 42
MAX_BUDGET_MB = 150.0


def normalize_to_224_jpeg(pil_img: Image.Image) -> Tuple[bytes, str] | None:
    """EXIF-corrects, converts to RGB, center-crops & resizes to 224x224 JPEG."""
    try:
        img = ImageOps.exif_transpose(pil_img)
        if img.mode != "RGB":
            img = img.convert("RGB")
        w, h = img.size
        if w < 32 or h < 32:
            return None
        edge = min(w, h)
        left = (w - edge) // 2
        top = (h - edge) // 2
        img = img.crop((left, top, left + edge, top + edge))
        img = img.resize(IMG_SIZE, Image.Resampling.LANCZOS)

        pixel_hash = hashlib.md5(img.tobytes()).hexdigest()
        buf = io.BytesIO()
        img.save(buf, format="JPEG", quality=JPEG_QUALITY, optimize=True)
        return buf.getvalue(), pixel_hash
    except Exception:
        return None


def _download_single_image(url: str) -> Tuple[bytes, str] | None:
    try:
        r = requests.get(url, timeout=25)
        r.raise_for_status()
        with Image.open(io.BytesIO(r.content)) as im:
            return normalize_to_224_jpeg(im)
    except Exception:
        return None


def collect_from_trashnet(
    buckets: Dict[str, List[Tuple[bytes, str]]],
    seen_hashes: set[str],
) -> Dict[str, int]:
    """Downloads TrashNet resized zip (40.8 MB) into memory and extracts matching classes."""
    url = "https://huggingface.co/datasets/garythung/trashnet/resolve/main/dataset-resized.zip"
    print(f"[1/3] Downloading TrashNet compact archive: {url}")
    resp = requests.get(url, timeout=180)
    resp.raise_for_status()

    folder_to_cat = {
        "cardboard": "Cardboard",
        "glass": "Glass",
        "metal": "Metal",
        "paper": "Paper",
        "plastic": "Plastic",
    }
    added = {cat: 0 for cat in CATEGORIES}

    with zipfile.ZipFile(io.BytesIO(resp.content)) as zf:
        entries = [n for n in zf.namelist() if n.lower().endswith((".jpg", ".jpeg", ".png"))]
        rng = random.Random(SEED)
        rng.shuffle(entries)

        for name in entries:
            parts = Path(name).parts
            matched_cat = None
            for part in parts:
                low = part.lower()
                if low in folder_to_cat:
                    matched_cat = folder_to_cat[low]
                    break
            if matched_cat is None or len(buckets[matched_cat]) >= TARGET_PER_CLASS:
                continue

            raw_bytes = zf.read(name)
            try:
                with Image.open(io.BytesIO(raw_bytes)) as im:
                    norm = normalize_to_224_jpeg(im)
            except Exception:
                norm = None

            if norm is None:
                continue
            jpeg_bytes, md5_hash = norm
            if md5_hash in seen_hashes:
                continue
            seen_hashes.add(md5_hash)
            buckets[matched_cat].append((jpeg_bytes, md5_hash))
            added[matched_cat] += 1

    print(f"    TrashNet collected: { {k: v for k, v in added.items() if v > 0} }")
    return added


def collect_from_neoaivara_filter_api(
    buckets: Dict[str, List[Tuple[bytes, str]]],
    seen_hashes: set[str],
) -> Dict[str, int]:
    """Fetches Battery (label=0) and Organic/biological (label=1) directly via HF datasets-server /filter."""
    print("[2/3] Fetching Battery & Organic images via HuggingFace datasets-server /filter API...")
    # Label IDs from NeoAivara/Waste_Classification_data schema:
    # 0=battery, 1=biological, 2=brown-glass, 3=cardboard, 5=green-glass, 6=metal, 7=paper, 8=plastic, 11=white-glass
    label_targets = [
        (0, "Battery"),
        (1, "Organic"),
    ]
    added = {cat: 0 for cat in CATEGORIES}

    for label_idx, target_cat in label_targets:
        urls: List[str] = []
        for offset in (0, 100, 200):
            if len(urls) >= TARGET_PER_CLASS + 30:
                break
            where_clause = quote(f'"label"={label_idx}')
            api_url = (
                f"https://datasets-server.huggingface.co/filter"
                f"?dataset=NeoAivara/Waste_Classification_data&config=default&split=train"
                f"&where={where_clause}&offset={offset}&length=100"
            )
            resp = requests.get(api_url, timeout=45)
            resp.raise_for_status()
            rows = resp.json().get("rows", [])
            if not rows:
                break
            for row in rows:
                src = row.get("row", {}).get("image", {}).get("src")
                if src:
                    urls.append(src)

        with ThreadPoolExecutor(max_workers=8) as pool:
            futures = [pool.submit(_download_single_image, u) for u in urls[: TARGET_PER_CLASS + 30]]
            for fut in as_completed(futures):
                if len(buckets[target_cat]) >= TARGET_PER_CLASS:
                    break
                res = fut.result()
                if res is None:
                    continue
                jpeg_bytes, md5_hash = res
                if md5_hash in seen_hashes:
                    continue
                seen_hashes.add(md5_hash)
                buckets[target_cat].append((jpeg_bytes, md5_hash))
                added[target_cat] += 1

    print(f"    NeoAivara /filter collected: { {k: v for k, v in added.items() if v > 0} }")
    return added


def collect_ewaste_from_giz(
    buckets: Dict[str, List[Tuple[bytes, str]]],
    seen_hashes: set[str],
) -> int:
    """Streams up to 200 E-waste JPGs directly from GIZ/E-Waste-Database (CC-BY-4.0)."""
    print("[3/3] Fetching E-waste image list from GIZ/E-Waste-Database (CC-BY-4.0)...")
    tree_url = "https://huggingface.co/api/datasets/GIZ/E-Waste-Database/tree/main"
    resp = requests.get(tree_url, timeout=30)
    resp.raise_for_status()
    files = [
        item["path"]
        for item in resp.json()
        if item.get("type") == "file" and item.get("path", "").lower().endswith((".jpg", ".jpeg", ".png"))
    ]

    rng = random.Random(SEED)
    rng.shuffle(files)
    candidate_urls = [
        f"https://huggingface.co/datasets/GIZ/E-Waste-Database/resolve/main/{path}"
        for path in files[: TARGET_PER_CLASS + 30]
    ]

    added = 0
    with ThreadPoolExecutor(max_workers=8) as pool:
        futures = [pool.submit(_download_single_image, url) for url in candidate_urls]
        for fut in as_completed(futures):
            if len(buckets["E-waste"]) >= TARGET_PER_CLASS:
                break
            res = fut.result()
            if res is None:
                continue
            jpeg_bytes, md5_hash = res
            if md5_hash in seen_hashes:
                continue
            seen_hashes.add(md5_hash)
            buckets["E-waste"].append((jpeg_bytes, md5_hash))
            added += 1

    print(f"    GIZ E-Waste collected: {added}")
    return added


def write_prepared_splits(buckets: Dict[str, List[Tuple[bytes, str]]]) -> Dict[str, Dict[str, int]]:
    if PREPARED_DIR.exists():
        shutil.rmtree(PREPARED_DIR)

    rng = random.Random(SEED)
    split_counts: Dict[str, Dict[str, int]] = {}

    for cat in CATEGORIES:
        items = list(buckets[cat])
        rng.shuffle(items)
        n = len(items)
        n_train = int(n * 0.70)
        n_val = int(n * 0.15)
        splits = {
            "train": items[:n_train],
            "val": items[n_train : n_train + n_val],
            "test": items[n_train + n_val :],
        }
        split_counts[cat] = {}
        for split_name, split_items in splits.items():
            out_dir = PREPARED_DIR / split_name / cat
            out_dir.mkdir(parents=True, exist_ok=True)
            for idx, (jpeg_bytes, md5_hash) in enumerate(split_items):
                out_file = out_dir / f"{cat.lower().replace('-', '_')}_{idx:04d}_{md5_hash[:8]}.jpg"
                out_file.write_bytes(jpeg_bytes)
            split_counts[cat][split_name] = len(split_items)

    return split_counts


def compute_folder_size_mb(root: Path) -> float:
    total_bytes = sum(p.stat().st_size for p in root.rglob("*") if p.is_file())
    return total_bytes / (1024.0 * 1024.0)


def main():
    t0 = time.perf_counter()
    REPORTS_DIR.mkdir(parents=True, exist_ok=True)

    buckets: Dict[str, List[Tuple[bytes, str]]] = {cat: [] for cat in CATEGORIES}
    seen_hashes: set[str] = set()

    trashnet_counts = collect_from_trashnet(buckets, seen_hashes)
    neoaivara_counts = collect_from_neoaivara_filter_api(buckets, seen_hashes)
    ewaste_count = collect_ewaste_from_giz(buckets, seen_hashes)

    split_counts = write_prepared_splits(buckets)
    total_size_mb = compute_folder_size_mb(PREPARED_DIR)
    total_images = sum(len(buckets[c]) for c in CATEGORIES)

    assert total_size_mb < MAX_BUDGET_MB, (
        f"Dataset size {total_size_mb:.2f} MB exceeded {MAX_BUDGET_MB} MB budget!"
    )

    elapsed_sec = round(time.perf_counter() - t0, 2)

    summary = {
        "total_images": total_images,
        "total_size_mb": round(total_size_mb, 2),
        "elapsed_seconds": elapsed_sec,
        "image_size": list(IMG_SIZE),
        "random_seed": SEED,
        "sources": {
            "garythung/trashnet": trashnet_counts,
            "NeoAivara/Waste_Classification_data": neoaivara_counts,
            "GIZ/E-Waste-Database": ewaste_count,
        },
        "splits": split_counts,
    }
    (REPORTS_DIR / "dataset_summary.json").write_text(
        json.dumps(summary, indent=2),
        encoding="utf-8",
    )

    md_lines = [
        "# EcoSnap Dataset Acquisition & Split Report",
        "",
        f"- **Total Images:** {total_images}",
        f"- **Prepared Folder Size:** {total_size_mb:.2f} MB (Budget: < {MAX_BUDGET_MB:.0f} MB)",
        f"- **Image Format:** 224x224 RGB JPEG (quality {JPEG_QUALITY}, EXIF-stripped, MD5-deduplicated)",
        f"- **Random Seed:** {SEED}",
        f"- **Build Time:** {elapsed_sec}s",
        "",
        "## Sources & Licenses",
        "1. `garythung/trashnet` (`dataset-resized.zip`, MIT License) — Cardboard, Glass, Metal, Paper, Plastic",
        "2. `NeoAivara/Waste_Classification_data` (Hugging Face `datasets-server` `/filter`, Apache-2.0) — Battery, Organic",
        "3. `GIZ/E-Waste-Database` (Hugging Face CC-BY-4.0, direct JPG streaming) — E-waste",
        "",
        "## Exact Real Image Counts per Category",
        "",
        "| Category | Train (70%) | Val (15%) | Test (15%) | Total |",
        "|---|---:|---:|---:|---:|",
    ]
    for cat in CATEGORIES:
        sc = split_counts[cat]
        tot = sc["train"] + sc["val"] + sc["test"]
        md_lines.append(f"| {cat} | {sc['train']} | {sc['val']} | {sc['test']} | {tot} |")

    (REPORTS_DIR / "dataset_acquisition_report.md").write_text(
        "\n".join(md_lines) + "\n",
        encoding="utf-8",
    )

    print("\n=== DATASET BUILD COMPLETE ===")
    print(f"Total images : {total_images}")
    print(f"Folder size  : {total_size_mb:.2f} MB (strictly < {MAX_BUDGET_MB:.0f} MB)")
    for cat in CATEGORIES:
        sc = split_counts[cat]
        print(f"  {cat:<10} -> train={sc['train']:3d}, val={sc['val']:2d}, test={sc['test']:2d}")


if __name__ == "__main__":
    main()
