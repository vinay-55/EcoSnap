"""
EcoSnap On-Device TFLite Waste Classifier Training & Export Script
==================================================================
Trains a MobileNetV3-Small or MobileNetV3-Large transfer-learning classifier
for EcoSnap's 12 waste categories and exports:
  - ecosnap_waste_model.tflite
  - labels.txt

Input tensor specification (matches TFLiteWasteClassifier.kt & ImageProcessor.kt):
  - Shape: [1, 224, 224, 3]
  - Dtype: float32
  - Pixel range: [0.0, 1.0] RGB (converted internally to [-1.0, 1.0] for MobileNetV3)

Usage examples:
  1. Train on your categorized dataset folder:
       python train_ecosnap_tflite.py --data-dir ./waste_dataset --epochs 15 --arch small

  2. Quick export (initial MobileNetV3-Small weights for Android pipeline verification):
       python train_ecosnap_tflite.py --demo-export
"""

import argparse
from pathlib import Path
import numpy as np
import tensorflow as tf
from tensorflow import keras
from tensorflow.keras import layers

IMG_SIZE = (224, 224)

# Canonical 12 EcoSnap waste categories (sorted alphabetically to match Keras directory loading)
EXPECTED_CLASSES = [
    "batteries",
    "dry_waste",
    "ewaste",
    "glass",
    "medical",
    "metal",
    "organic",
    "paper_books",
    "plastic",
    "styrofoam",
    "tetrapak",
    "textiles",
]


def build_mobilenetv3_model(num_classes: int, arch: str = "small", dropout_rate: float = 0.25) -> tuple[keras.Model, keras.Model]:
    """Builds a MobileNetV3 transfer-learning model accepting [0.0, 1.0] float32 RGB images."""
    inputs = keras.Input(shape=(IMG_SIZE[0], IMG_SIZE[1], 3), dtype=tf.float32, name="image_rgb_0_1")

    # Data augmentation during training only
    x = layers.RandomFlip("horizontal")(inputs)
    x = layers.RandomRotation(0.08)(x)
    x = layers.RandomZoom(0.1)(x)

    # Convert [0.0, 1.0] -> [-1.0, 1.0] required by MobileNetV3 with include_preprocessing=False
    x = layers.Rescaling(scale=2.0, offset=-1.0, name="mobilenet_rescale")(x)

    if arch.lower() == "large":
        base_model = keras.applications.MobileNetV3Large(
            input_shape=(IMG_SIZE[0], IMG_SIZE[1], 3),
            include_top=False,
            weights="imagenet",
            include_preprocessing=False,
        )
    else:
        base_model = keras.applications.MobileNetV3Small(
            input_shape=(IMG_SIZE[0], IMG_SIZE[1], 3),
            include_top=False,
            weights="imagenet",
            include_preprocessing=False,
        )

    base_model.trainable = False

    x = base_model(x, training=False)
    x = layers.GlobalAveragePooling2D()(x)
    x = layers.Dropout(dropout_rate)(x)
    outputs = layers.Dense(num_classes, activation="softmax", name="waste_probabilities")(x)

    model = keras.Model(inputs=inputs, outputs=outputs, name=f"ecosnap_mobilenetv3_{arch}")
    return model, base_model


def load_datasets(data_dir: Path, batch_size: int, val_split: float, seed: int = 42):
    """Loads training and validation datasets and verifies the 12 waste classes."""
    train_ds = keras.utils.image_dataset_from_directory(
        data_dir,
        validation_split=val_split,
        subset="training",
        seed=seed,
        image_size=IMG_SIZE,
        batch_size=batch_size,
        label_mode="categorical",
    )
    val_ds = keras.utils.image_dataset_from_directory(
        data_dir,
        validation_split=val_split,
        subset="validation",
        seed=seed,
        image_size=IMG_SIZE,
        batch_size=batch_size,
        label_mode="categorical",
    )

    class_names = train_ds.class_names
    print(f"Discovered {len(class_names)} classes: {class_names}")
    missing = set(EXPECTED_CLASSES) - set(class_names)
    if missing:
        print(f"WARNING: Dataset is missing expected EcoSnap classes: {sorted(missing)}")

    # Normalize loaded [0, 255] uint8 images to [0.0, 1.0] float32 to match Android ImageProcessor.kt
    normalizer = layers.Rescaling(1.0 / 255.0)
    autotune = tf.data.AUTOTUNE
    train_ds = train_ds.map(lambda img, lbl: (normalizer(img), lbl), num_parallel_calls=autotune).prefetch(autotune)
    val_ds = val_ds.map(lambda img, lbl: (normalizer(img), lbl), num_parallel_calls=autotune).prefetch(autotune)

    return train_ds, val_ds, class_names


def export_tflite_and_labels(
    model: keras.Model,
    class_names: list[str],
    output_dir: Path,
    quantize_fp16: bool = True,
) -> None:
    """Exports the trained Keras model to TFLite and writes labels.txt."""
    output_dir.mkdir(parents=True, exist_ok=True)
    tflite_path = output_dir / "ecosnap_waste_model.tflite"
    labels_path = output_dir / "labels.txt"

    converter = tf.lite.TFLiteConverter.from_keras_model(model)
    converter.optimizations = [tf.lite.Optimize.DEFAULT]
    if quantize_fp16:
        converter.target_spec.supported_types = [tf.float16]

    tflite_model = converter.convert()
    tflite_path.write_bytes(tflite_model)
    labels_path.write_text("\n".join(class_names) + "\n", encoding="utf-8")

    print(f"\nExported TFLite model: {tflite_path} ({len(tflite_model) / 1024:.1f} KB)")
    print(f"Exported labels file : {labels_path} ({len(class_names)} classes)")

    # Verify exported TFLite model runs a [1, 224, 224, 3] float32 inference cleanly
    interpreter = tf.lite.Interpreter(model_path=str(tflite_path))
    interpreter.allocate_tensors()
    in_details = interpreter.get_input_details()[0]
    out_details = interpreter.get_output_details()[0]
    dummy_input = np.zeros((1, 224, 224, 3), dtype=np.float32)
    interpreter.set_tensor(in_details["index"], dummy_input)
    interpreter.invoke()
    probs = interpreter.get_tensor(out_details["index"])
    print(f"TFLite verification OK -> input={in_details['shape']} {in_details['dtype']}, output={probs.shape}")


def main():
    parser = argparse.ArgumentParser(description="Train & export EcoSnap MobileNetV3 TFLite model.")
    parser.add_argument("--data-dir", type=Path, default=None, help="Root folder containing 12 waste class subfolders.")
    parser.add_argument("--output-dir", type=Path, default=Path("app/src/main/assets"), help="Output directory for .tflite and labels.txt.")
    parser.add_argument("--arch", choices=["small", "large"], default="small", help="MobileNetV3 variant.")
    parser.add_argument("--epochs", type=int, default=12, help="Initial transfer-learning epochs.")
    parser.add_argument("--fine-tune-epochs", type=int, default=5, help="Optional fine-tuning epochs.")
    parser.add_argument("--batch-size", type=int, default=32, help="Batch size.")
    parser.add_argument("--val-split", type=float, default=0.2, help="Validation split fraction.")
    parser.add_argument("--demo-export", action="store_true", help="Export an ImageNet-initialized 12-class model without a dataset for pipeline testing.")
    args = parser.parse_args()

    if args.demo_export:
        print("Running --demo-export: exporting MobileNetV3 initialized for 12 EcoSnap classes...")
        model, _ = build_mobilenetv3_model(num_classes=len(EXPECTED_CLASSES), arch=args.arch)
        export_tflite_and_labels(model, EXPECTED_CLASSES, args.output_dir)
        return

    if args.data_dir is None or not args.data_dir.exists():
        raise FileNotFoundError(
            "Please pass --data-dir pointing to your 12-class waste dataset folder, "
            "or pass --demo-export to test the Android TFLite pipeline immediately."
        )

    train_ds, val_ds, class_names = load_datasets(args.data_dir, args.batch_size, args.val_split)
    model, base_model = build_mobilenetv3_model(num_classes=len(class_names), arch=args.arch)

    model.compile(
        optimizer=keras.optimizers.Adam(learning_rate=1e-3),
        loss="categorical_crossentropy",
        metrics=["accuracy"],
    )

    print("\nStage 1: Training classification head...")
    model.fit(train_ds, validation_data=val_ds, epochs=args.epochs)

    if args.fine_tune_epochs > 0:
        print("\nStage 2: Fine-tuning top MobileNetV3 layers...")
        base_model.trainable = True
        fine_tune_at = int(len(base_model.layers) * 0.7)
        for layer in base_model.layers[:fine_tune_at]:
            layer.trainable = False

        model.compile(
            optimizer=keras.optimizers.Adam(learning_rate=1e-4),
            loss="categorical_crossentropy",
            metrics=["accuracy"],
        )
        model.fit(train_ds, validation_data=val_ds, epochs=args.fine_tune_epochs)

    val_loss, val_acc = model.evaluate(val_ds)
    print(f"\nFinal Validation Accuracy: {val_acc * 100:.2f}% (loss={val_loss:.4f})")

    export_tflite_and_labels(model, class_names, args.output_dir)


if __name__ == "__main__":
    main()
