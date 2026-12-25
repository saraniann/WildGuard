
from pathlib import Path
from collections import Counter
from PIL import Image
import yaml

ROOT = Path(__file__).resolve().parents[1]
DATASET = ROOT / "dataset"

CLASSES = [
    "cow", "monkey", "tapir",
    "dog", "person", "deer",
    "elephant", "monitor_lizard", "cat"
]

SPLITS = ["train", "valid", "test"]
IMAGE_EXTENSIONS = {".jpg", ".jpeg", ".png", ".webp"}

def main():
    yaml_path = DATASET / "data.yaml"

    with open(yaml_path, encoding="utf-8") as f:
        config = yaml.safe_load(f)

    names = config["names"]

    if isinstance(names, dict):
        actual = [
            names.get(i, names.get(str(i)))
            for i in range(9)
        ]
    else:
        actual = names

    if actual != CLASSES:
        raise ValueError(
            f"Class mapping mismatch!\n"
            f"Found: {actual}\nExpected: {CLASSES}"
        )

    if config.get("nc") != 9:
        raise ValueError("Expected 9 classes.")

    print("\nWILDGUARD DATASET VALIDATION")
    print("=" * 55)

    total_images = 0
    total_objects = Counter()
    errors = []
    warnings = []

    for split in SPLITS:
        print(f"\n--- {split.upper()} ---")

        image_dir = DATASET / split / "images"
        label_dir = DATASET / split / "labels"

        if not image_dir.is_dir() or not label_dir.is_dir():
            errors.append(f"Missing folders in {split}")
            continue

        images = [
            p for p in image_dir.rglob("*")
            if p.suffix.lower() in IMAGE_EXTENSIONS
        ]

        split_objects = Counter()
        class_images = Counter()
        total_images += len(images)

        for image_path in images:
            label_path = (
                label_dir /
                image_path.relative_to(image_dir).with_suffix(".txt")
            )

            try:
                with Image.open(image_path) as img:
                    img.verify()
            except Exception:
                errors.append(f"Corrupt image: {image_path}")
                continue

            if not label_path.exists():
                warnings.append(f"Missing label: {label_path}")
                continue

            try:
                lines = label_path.read_text(
                    encoding="utf-8"
                ).splitlines()

                for line_no, line in enumerate(lines, 1):
                    if not line.strip():
                        continue

                    parts = line.split()

                    if len(parts) != 5:
                        errors.append(
                            f"Invalid annotation format: {label_path}"
                        )
                        continue

                    try:
                        class_id = int(parts[0])
                        x, y, w, h = map(float, parts[1:])
                    except ValueError:
                        errors.append(
                            f"Non-numeric annotation: {label_path}"
                        )
                        continue

                    if not 0 <= class_id < 9:
                        errors.append(
                            f"Invalid class ID {class_id}: {label_path}"
                        )
                        continue

                    if not all(
                        0 <= v <= 1 for v in [x, y, w, h]
                    ) or w <= 0 or h <= 0:
                        errors.append(
                            f"Invalid bounding box: {label_path}"
                        )
                        continue

                    if (
                        x - w / 2 < -0.001 or
                        x + w / 2 > 1.001 or
                        y - h / 2 < -0.001 or
                        y + h / 2 > 1.001
                    ):
                        warnings.append(
                            f"Bounding box exceeds image: {label_path}"
                        )

                    split_objects[class_id] += 1
                    class_images[class_id] += 1

            except OSError:
                errors.append(f"Cannot read label: {label_path}")

        # Check for orphan labels
        for label_path in label_dir.rglob("*.txt"):
            matching_image = (
                image_dir /
                label_path.relative_to(label_dir)
            )

            matching_image = any(
                matching_image.with_suffix(ext).exists()
                for ext in IMAGE_EXTENSIONS
            )

            if not matching_image:
                errors.append(f"Label without image: {label_path}")

        print("Images:", len(images))

        for class_id, class_name in enumerate(CLASSES):
            print(
                f"{class_name:16} "
                f"Objects: {split_objects[class_id]:6}"
            )
            total_objects[class_id] += split_objects[class_id]

    print("\n" + "=" * 55)
    print("TOTAL IMAGES:", total_images)
    print("\nTOTAL OBJECTS PER CLASS:")

    for i, name in enumerate(CLASSES):
        print(f"{name:16} {total_objects[i]:6}")

    print("\nERRORS:", len(errors))
    for error in errors[:30]:
        print("[ERROR]", error)

    print("\nWARNINGS:", len(warnings))
    for warning in warnings[:30]:
        print("[WARNING]", warning)

    if errors:
        print("\nVALIDATION FAILED. Fix errors before training.")
    else:
        print("\nSTRUCTURAL VALIDATION PASSED.")

if __name__ == "__main__":
    main()
