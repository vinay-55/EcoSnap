from __future__ import annotations

import json
from dataclasses import dataclass
from pathlib import Path
from typing import List, Tuple


AI_ENGINE_DIR = Path(__file__).resolve().parent.parent
CONFIG_PATH = AI_ENGINE_DIR / "config" / "categories.json"
DATASETS_DIR = AI_ENGINE_DIR / "datasets"
RAW_DIR = DATASETS_DIR / "raw"
PROCESSED_DIR = DATASETS_DIR / "processed"
PREPARED_DIR = DATASETS_DIR / "prepared"
DATASET_REPORTS_DIR = DATASETS_DIR / "reports"
MODELS_DIR = AI_ENGINE_DIR / "models"
REPORTS_DIR = AI_ENGINE_DIR / "reports"


@dataclass(frozen=True)
class EcoSnapConfig:
    categories: List[str]
    image_size: Tuple[int, int]
    input_range: Tuple[float, float]
    train_ratio: float
    val_ratio: float
    test_ratio: float
    random_seed: int


def load_config(config_path: Path = CONFIG_PATH) -> EcoSnapConfig:
    data = json.loads(config_path.read_text(encoding="utf-8"))
    splits = data["splits"]
    return EcoSnapConfig(
        categories=list(data["categories"]),
        image_size=(int(data["image_size"][0]), int(data["image_size"][1])),
        input_range=(float(data["input_range"][0]), float(data["input_range"][1])),
        train_ratio=float(splits["train"]),
        val_ratio=float(splits["val"]),
        test_ratio=float(splits["test"]),
        random_seed=int(data["random_seed"]),
    )
