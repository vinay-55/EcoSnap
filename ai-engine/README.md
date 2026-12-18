# EcoSnap AI Engine

End-to-end on-device waste classification ML pipeline for **EcoSnap** (8 canonical categories: `Battery`, `Cardboard`, `E-waste`, `Glass`, `Metal`, `Organic`, `Paper`, `Plastic`).

## Directory Structure
- `datasets/`: Raw downloaded datasets, deduplicated & resized (`224x224`) images, reproducible `70/15/15` splits, and acquisition/distribution reports.
- `training/`: Transfer learning + fine-tuning MobileNetV2/MobileNetV3 training pipeline and TFLite export.
- `evaluation/`: Independent test-set evaluation, classification report, confusion matrix, and error analysis.
- `inference/`: Standalone Keras & TFLite verification and latency benchmarking.
- `models/`: Exported `ecosnap_waste_model.keras`, `ecosnap_waste_model.tflite`, and `labels.txt`.
- `reports/`: Evaluation metrics, confusion matrix, training curves, and error analysis.
- `tests/`: Automated `pytest` verification suite.

## Reproduction (PowerShell)
```powershell
cd ai-engine
uv venv --python 3.11 .venv
.\.venv\Scripts\python.exe -m pip install --upgrade pip
uv pip install --python .\.venv\Scripts\python.exe -r requirements.txt
.\.venv\Scripts\python.exe -m datasets.acquire
.\.venv\Scripts\python.exe -m datasets.prepare
.\.venv\Scripts\python.exe -m training.train
.\.venv\Scripts\python.exe -m evaluation.evaluate
.\.venv\Scripts\python.exe -m inference.verify_tflite
.\.venv\Scripts\python.exe -m pytest tests -v
```
