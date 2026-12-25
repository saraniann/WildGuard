
from pathlib import Path
import argparse
import yaml
import torch
from ultralytics import YOLO

# Project paths
ROOT = Path(__file__).resolve().parents[1]
DATASET = ROOT / "dataset"
SOURCE_YAML = DATASET / "data.yaml"
LOCAL_YAML = DATASET / "data_local.yaml"

# Expected class order
EXPECTED_CLASSES = [
    "cow",
    "monkey",
    "tapir",
    "dog",
    "person",
    "deer",
    "elephant",
    "monitor_lizard",
    "cat"
]


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--epochs", type=int, default=2)
    args = parser.parse_args()

    # Verify dataset YAML
    if not SOURCE_YAML.exists():
        raise FileNotFoundError(
            f"Missing dataset YAML: {SOURCE_YAML}"
        )

    # Read dataset configuration
    with open(SOURCE_YAML, "r", encoding="utf-8") as f:
        data = yaml.safe_load(f)

    names = data["names"]

    actual_classes = (
        names if isinstance(names, list)
        else [names.get(i, names.get(str(i))) for i in range(9)]
    )

    if actual_classes != EXPECTED_CLASSES:
        raise ValueError(
            f"Incorrect class mapping: {actual_classes}\n"
            f"Expected: {EXPECTED_CLASSES}"
        )

    if data.get("nc") != 9:
        raise ValueError("Dataset must contain exactly 9 classes.")

    # Standardise dataset paths
    data["path"] = DATASET.resolve().as_posix()
    data["train"] = "train/images"
    data["val"] = "valid/images"
    data["test"] = "test/images"

    # Verify image and label directories
    for split in ["train", "valid", "test"]:
        for folder in ["images", "labels"]:
            path = DATASET / split / folder

            if not path.is_dir():
                raise FileNotFoundError(
                    f"Missing dataset folder: {path}"
                )

            if folder == "images" and not any(path.iterdir()):
                raise ValueError(
                    f"No images found in: {path}"
                )

    # Save corrected YAML
    with open(LOCAL_YAML, "w", encoding="utf-8") as f:
        yaml.safe_dump(data, f, sort_keys=False)

    print("Dataset:", DATASET)
    print("Classes:", actual_classes)
    print("CUDA GPU available:", torch.cuda.is_available())

    if not torch.cuda.is_available():
        raise RuntimeError(
            "CUDA GPU unavailable. Training cancelled."
        )

    # Load pretrained YOLO11 Nano
    model = YOLO("yolo11n.pt")

    run_name = (
        "smoke_test"
        if args.epochs <= 2
        else "first_training"
    )

    print(f"Starting training for {args.epochs} epochs...")
    print(f"Run name: {run_name}")

    model.train(
        data=str(LOCAL_YAML),
        epochs=args.epochs,
        imgsz=640,
        batch=8,
        device=0,
        workers=0,
        patience=50,
        amp=True,
        project=str(ROOT / "runs" / "wildguard"),
        name=run_name,
        exist_ok=False,
    )

    print("Training finished.")
    print("Run:", run_name)


if __name__ == "__main__":
    main()
