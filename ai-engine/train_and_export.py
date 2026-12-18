"""
EcoSnap Fast MobileNetV3-Small Training, Evaluation & Float32 TFLite Export
===========================================================================
Trains on the prepared 8-class dataset (224x224 JPEGs in train/val/test):
  Battery, Cardboard, E-waste, Glass, Metal, Organic, Paper, Plastic

Input tensor contract (matches Android ImageProcessor.kt & TFLiteWasteClassifier.kt):
  - Input : [1, 224, 224, 3] Float32 normalized to [0.0f, 1.0f]
  - Output: [1, 8] Float32 Softmax probabilities
"""

from __future__ import annotations

import json
import time
from pathlib import Path

import matplotlib
matplotlib.use("Agg")
import matplotlib.pyplot as plt
import numpy as np
import tensorflow as tf
from sklearn.metrics import classification_report, confusion_matrix
from tensorflow import keras
from tensorflow.keras import layers

AI_ENGINE_DIR = Path(__file__).resolve().parent
PROJECT_ROOT = AI_ENGINE_DIR.parent
PREPARED_DIR = AI_ENGINE_DIR / "datasets" / "prepared"
MODELS_DIR = AI_ENGINE_DIR / "models"
REPORTS_DIR = AI_ENGINE_DIR / "reports"
ANDROID_ASSETS_DIR = PROJECT_ROOT / "app" / "src" / "main" / "assets"

EXPECTED_CATEGORIES = [
    "Battery",
    "Cardboard",
    "E-waste",
    "Glass",
    "Metal",
    "Organic",
    "Paper",
    "Plastic",
]

IMG_SIZE = (224, 224)
BATCH_SIZE = 32
SEED = 42


def load_splits():
    train_dir = PREPARED_DIR / "train"
    val_dir = PREPARED_DIR / "val"
    test_dir = PREPARED_DIR / "test"

    if not train_dir.exists() or not val_dir.exists() or not test_dir.exists():
        raise FileNotFoundError(
            f"Prepared dataset splits not found under {PREPARED_DIR}. Run build_dataset.py first."
        )

    train_raw = keras.utils.image_dataset_from_directory(
        train_dir,
        image_size=IMG_SIZE,
        batch_size=BATCH_SIZE,
        label_mode="categorical",
        shuffle=True,
        seed=SEED,
    )
    val_raw = keras.utils.image_dataset_from_directory(
        val_dir,
        image_size=IMG_SIZE,
        batch_size=BATCH_SIZE,
        label_mode="categorical",
        shuffle=False,
    )
    test_raw = keras.utils.image_dataset_from_directory(
        test_dir,
        image_size=IMG_SIZE,
        batch_size=BATCH_SIZE,
        label_mode="categorical",
        shuffle=False,
    )

    class_names = list(train_raw.class_names)
    if class_names != EXPECTED_CATEGORIES:
        raise ValueError(f"Expected classes {EXPECTED_CATEGORIES}, got {class_names}")

    # Rescale uint8 [0, 255] -> Float32 [0.0, 1.0] outside the exported model
    # to mirror Android ImageProcessor.bitmapToNormalizedFloatBuffer()
    rescale_0_1 = layers.Rescaling(1.0 / 255.0)
    augment = keras.Sequential(
        [
            layers.RandomFlip("horizontal"),
            layers.RandomRotation(0.08),
            layers.RandomZoom(0.10),
        ],
        name="train_augmentation",
    )

    autotune = tf.data.AUTOTUNE
    train_ds = train_raw.map(
        lambda img, lbl: (augment(rescale_0_1(img), training=True), lbl),
        num_parallel_calls=autotune,
    ).prefetch(autotune)
    val_ds = val_raw.map(
        lambda img, lbl: (rescale_0_1(img), lbl),
        num_parallel_calls=autotune,
    ).prefetch(autotune)
    test_ds = test_raw.map(
        lambda img, lbl: (rescale_0_1(img), lbl),
        num_parallel_calls=autotune,
    ).prefetch(autotune)

    return train_ds, val_ds, test_ds, class_names


def compute_class_weights(train_dir: Path, class_names: list[str]) -> dict[int, float]:
    counts = []
    for name in class_names:
        c_dir = train_dir / name
        n = sum(1 for p in c_dir.iterdir() if p.is_file())
        counts.append(max(1, n))
    total = sum(counts)
    num_classes = len(class_names)
    return {idx: total / (num_classes * cnt) for idx, cnt in enumerate(counts)}


def build_model(num_classes: int) -> tuple[keras.Model, keras.Model]:
    inputs = keras.Input(shape=(224, 224, 3), dtype=tf.float32, name="input_rgb_0_1")
    # Convert [0.0, 1.0] -> [-1.0, 1.0] expected by MobileNetV3Small(include_preprocessing=False)
    x = layers.Rescaling(scale=2.0, offset=-1.0, name="scale_to_mobilenet_range")(inputs)

    base_model = keras.applications.MobileNetV3Small(
        input_shape=(224, 224, 3),
        alpha=1.0,
        include_top=False,
        weights="imagenet",
        pooling="avg",
        include_preprocessing=False,
    )
    base_model.trainable = False

    x = base_model(x, training=False)
    x = layers.Dropout(0.2)(x)
    outputs = layers.Dense(num_classes, activation="softmax", name="waste_probabilities")(x)
    model = keras.Model(inputs=inputs, outputs=outputs, name="ecosnap_mobilenetv3_small")
    return model, base_model


def save_confusion_matrix_plot(cm: np.ndarray, class_names: list[str], out_path: Path) -> None:
    fig, ax = plt.subplots(figsize=(8.5, 7))
    im = ax.imshow(cm, interpolation="nearest", cmap="Greens")
    fig.colorbar(im, ax=ax)
    ax.set(
        xticks=np.arange(len(class_names)),
        yticks=np.arange(len(class_names)),
        xticklabels=class_names,
        yticklabels=class_names,
        title="EcoSnap 8-Class Test Confusion Matrix",
        ylabel="True Category",
        xlabel="Predicted Category",
    )
    plt.setp(ax.get_xticklabels(), rotation=35, ha="right", rotation_mode="anchor")

    thresh = cm.max() / 2.0 if cm.size else 0
    for i in range(cm.shape[0]):
        for j in range(cm.shape[1]):
            ax.text(
                j,
                i,
                format(cm[i, j], "d"),
                ha="center",
                va="center",
                color="white" if cm[i, j] > thresh else "black",
                fontsize=9,
            )
    fig.tight_layout()
    fig.savefig(out_path, dpi=150)
    plt.close(fig)


def export_float32_tflite(
    model: keras.Model,
    class_names: list[str],
    test_ds,
) -> dict:
    MODELS_DIR.mkdir(parents=True, exist_ok=True)
    ANDROID_ASSETS_DIR.mkdir(parents=True, exist_ok=True)

    keras_path = MODELS_DIR / "ecosnap_waste_model.keras"
    tflite_path = MODELS_DIR / "ecosnap_waste_model.tflite"
    labels_path = MODELS_DIR / "labels.txt"

    model.save(keras_path)

    converter = tf.lite.TFLiteConverter.from_keras_model(model)
    tflite_bytes = converter.convert()
    tflite_path.write_bytes(tflite_bytes)
    labels_text = "\n".join(class_names) + "\n"
    labels_path.write_text(labels_text, encoding="utf-8")

    # Deploy directly into app/src/main/assets/
    android_tflite = ANDROID_ASSETS_DIR / "ecosnap_waste_model.tflite"
    android_labels = ANDROID_ASSETS_DIR / "labels.txt"
    android_tflite.write_bytes(tflite_bytes)
    android_labels.write_text(labels_text, encoding="utf-8")

    # Verify Float32 input/output tensors and Keras vs TFLite parity
    interpreter = tf.lite.Interpreter(model_path=str(tflite_path))
    interpreter.allocate_tensors()
    in_det = interpreter.get_input_details()[0]
    out_det = interpreter.get_output_details()[0]

    assert tuple(in_det["shape"]) == (1, 224, 224, 3), f"Unexpected input shape: {in_det['shape']}"
    assert in_det["dtype"] == np.float32, f"Unexpected input dtype: {in_det['dtype']}"
    assert tuple(out_det["shape"]) == (1, len(class_names)), f"Unexpected output shape: {out_det['shape']}"
    assert out_det["dtype"] == np.float32, f"Unexpected output dtype: {out_det['dtype']}"

    # Compare Keras vs TFLite on 8 representative test samples and measure latency
    latencies_ms = []
    max_abs_diff = 0.0
    parity_matches = 0
    tested = 0

    for batch_imgs, _ in test_ds.take(1):
        sample_count = min(8, batch_imgs.shape[0])
        for i in range(sample_count):
            sample = batch_imgs[i : i + 1].numpy().astype(np.float32)
            keras_probs = model.predict(sample, verbose=0)[0]

            t0 = time.perf_counter()
            interpreter.set_tensor(in_det["index"], sample)
            interpreter.invoke()
            tflite_probs = interpreter.get_tensor(out_det["index"])[0]
            latencies_ms.append((time.perf_counter() - t0) * 1000.0)

            diff = float(np.max(np.abs(keras_probs - tflite_probs)))
            max_abs_diff = max(max_abs_diff, diff)
            if int(np.argmax(keras_probs)) == int(np.argmax(tflite_probs)):
                parity_matches += 1
            tested += 1

    size_mb = len(tflite_bytes) / (1024 * 1024)
    avg_latency_ms = float(np.mean(latencies_ms)) if latencies_ms else 0.0
    print(
        f"Exported Float32 TFLite: {tflite_path} ({size_mb:.2f} MB) | "
        f"Android assets synced | parity={parity_matches}/{tested} (max_diff={max_abs_diff:.6f}) | "
        f"avg_latency={avg_latency_ms:.2f} ms"
    )
    return {
        "tflite_size_mb": round(size_mb, 3),
        "input_shape": [int(x) for x in in_det["shape"]],
        "input_dtype": "float32",
        "output_shape": [int(x) for x in out_det["shape"]],
        "output_dtype": "float32",
        "keras_tflite_parity": f"{parity_matches}/{tested}",
        "max_abs_diff": max_abs_diff,
        "avg_latency_ms": round(avg_latency_ms, 2),
    }


def main():
    tf.keras.utils.set_random_seed(SEED)
    REPORTS_DIR.mkdir(parents=True, exist_ok=True)
    MODELS_DIR.mkdir(parents=True, exist_ok=True)

    t_start = time.perf_counter()
    train_ds, val_ds, test_ds, class_names = load_splits()
    class_weights = compute_class_weights(PREPARED_DIR / "train", class_names)
    print(f"Class weights: {class_weights}")

    model, base_model = build_model(len(class_names))
    model.compile(
        optimizer=keras.optimizers.Adam(learning_rate=1e-3),
        loss="categorical_crossentropy",
        metrics=["accuracy"],
    )

    callbacks_stage1 = [
        keras.callbacks.EarlyStopping(
            monitor="val_accuracy",
            patience=3,
            restore_best_weights=True,
        ),
        keras.callbacks.ModelCheckpoint(
            filepath=str(MODELS_DIR / "best_stage1.keras"),
            monitor="val_accuracy",
            save_best_only=True,
        ),
    ]

    print("\n--- Stage 1: Frozen MobileNetV3Small Head (6 epochs) ---")
    hist1 = model.fit(
        train_ds,
        validation_data=val_ds,
        epochs=6,
        class_weight=class_weights,
        callbacks=callbacks_stage1,
        verbose=2,
    )

    print("\n--- Stage 2: Fine-Tuning Top 20 Layers (3 epochs) ---")
    base_model.trainable = True
    for layer in base_model.layers[:-20]:
        layer.trainable = False

    model.compile(
        optimizer=keras.optimizers.Adam(learning_rate=1e-4),
        loss="categorical_crossentropy",
        metrics=["accuracy"],
    )
    callbacks_stage2 = [
        keras.callbacks.EarlyStopping(
            monitor="val_accuracy",
            patience=2,
            restore_best_weights=True,
        ),
        keras.callbacks.ModelCheckpoint(
            filepath=str(MODELS_DIR / "ecosnap_waste_model.keras"),
            monitor="val_accuracy",
            save_best_only=True,
        ),
    ]
    hist2 = model.fit(
        train_ds,
        validation_data=val_ds,
        epochs=3,
        class_weight=class_weights,
        callbacks=callbacks_stage2,
        verbose=2,
    )

    # Evaluate on independent 15% test split
    print("\n--- Evaluating on Independent Test Split ---")
    test_loss, test_acc = model.evaluate(test_ds, verbose=0)

    y_true = []
    y_pred = []
    for batch_imgs, batch_lbls in test_ds:
        preds = model.predict(batch_imgs, verbose=0)
        y_true.extend(np.argmax(batch_lbls.numpy(), axis=1).tolist())
        y_pred.extend(np.argmax(preds, axis=1).tolist())

    report_dict = classification_report(
        y_true,
        y_pred,
        target_names=class_names,
        output_dict=True,
        zero_division=0,
    )
    report_text = classification_report(
        y_true,
        y_pred,
        target_names=class_names,
        digits=4,
        zero_division=0,
    )
    print(f"Test Loss: {test_loss:.4f} | Test Accuracy: {test_acc * 100:.2f}%")
    print(report_text)

    cm = confusion_matrix(y_true, y_pred, labels=list(range(len(class_names))))
    save_confusion_matrix_plot(cm, class_names, REPORTS_DIR / "confusion_matrix.png")

    tflite_info = export_float32_tflite(model, class_names, test_ds)

    elapsed_sec = round(time.perf_counter() - t_start, 2)
    summary = {
        "architecture": "MobileNetV3Small (alpha=1.0, 224x224, Float32)",
        "elapsed_seconds": elapsed_sec,
        "test_loss": round(float(test_loss), 4),
        "test_accuracy": round(float(test_acc), 4),
        "classification_report": report_dict,
        "confusion_matrix": cm.tolist(),
        "tflite": tflite_info,
        "stage1_val_acc": [round(float(x), 4) for x in hist1.history.get("val_accuracy", [])],
        "stage2_val_acc": [round(float(x), 4) for x in hist2.history.get("val_accuracy", [])],
    }
    (REPORTS_DIR / "evaluation_summary.json").write_text(
        json.dumps(summary, indent=2),
        encoding="utf-8",
    )
    print(f"\nTraining, evaluation & TFLite export finished in {elapsed_sec}s.")


if __name__ == "__main__":
    main()
