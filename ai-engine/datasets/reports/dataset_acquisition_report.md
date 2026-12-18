# EcoSnap Dataset Acquisition & Split Report

- **Total Images:** 1600
- **Prepared Folder Size:** 14.79 MB (Budget: < 150 MB)
- **Image Format:** 224x224 RGB JPEG (quality 85, EXIF-stripped, MD5-deduplicated)
- **Random Seed:** 42
- **Build Time:** 184.79s

## Sources & Licenses
1. `garythung/trashnet` (`dataset-resized.zip`, MIT License) — Cardboard, Glass, Metal, Paper, Plastic
2. `NeoAivara/Waste_Classification_data` (Hugging Face `datasets-server` `/filter`, Apache-2.0) — Battery, Organic
3. `GIZ/E-Waste-Database` (Hugging Face CC-BY-4.0, direct JPG streaming) — E-waste

## Exact Real Image Counts per Category

| Category | Train (70%) | Val (15%) | Test (15%) | Total |
|---|---:|---:|---:|---:|
| Battery | 140 | 30 | 30 | 200 |
| Cardboard | 140 | 30 | 30 | 200 |
| E-waste | 140 | 30 | 30 | 200 |
| Glass | 140 | 30 | 30 | 200 |
| Metal | 140 | 30 | 30 | 200 |
| Organic | 140 | 30 | 30 | 200 |
| Paper | 140 | 30 | 30 | 200 |
| Plastic | 140 | 30 | 30 | 200 |
