"""Merge the original WildGuard dataset with the deer dataset.

This prepares data only. It does not train a model and it does not
change Android code.

Reads:
  dataset/                 cow, monkey, tapir, dog, person (ids 0-4)
  datasets/deer-raw/       deer, stored as class 0

Writes:
  datasets/wildguard-v2/   six classes, deer remapped to class 5

Both sources are read only. Images and labels are copied even when a
check fails, and every problem is written to dataset_summary.txt.
"""

import hashlib
import math
import shutil
import sys
from collections import Counter, defaultdict
from dataclasses import dataclass, field
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
OUTPUT = ROOT / "datasets" / "wildguard-v2"

# Folder names are the filename prefixes, so a deer photo can never
# overwrite an original photo that happens to share its name.
SOURCES = (
    {
        "key": "dataset",
        "path": ROOT / "dataset",
        "description": "Original WildGuard classes, ids kept",
    },
    {
        "key": "deer-raw",
        "path": ROOT / "datasets" / "deer-raw",
        "description": "Deer class 0 remapped to class 5",
    },
)

SPLITS = ("train", "valid", "test")
CLASS_NAMES = ("cow", "monkey", "tapir", "dog", "person", "deer")
IMAGE_SUFFIXES = {".jpg", ".jpeg", ".png", ".bmp", ".webp", ".tif", ".tiff"}

# Combined totals for both sources, before any validation filter.
EXPECTED_IMAGES = {"train": 875, "valid": 223, "test": 111}
EXPECTED_TOTAL = 1209

# Float formatting can sit a hair outside 0..1. Larger gaps are real.
COORD_TOLERANCE = 1e-6

# A balanced six-class set would put about 16.7% of boxes in each class.
UNDERREPRESENTED_SHARE = 0.10
OVERREPRESENTED_SHARE = 0.40
IMBALANCE_RATIO = 3.0


@dataclass
class ImageRecord:
    source: str
    split: str
    source_image: Path
    output_image: Path
    sha256: str
    identity: str
    source_label: Path | None
    output_label: Path | None
    class_ids: list[int]
    empty_label: bool


@dataclass
class OrphanLabel:
    source: str
    split: str
    source_label: Path
    output_label: Path
    class_ids: list[int]


@dataclass
class AnnotationIssue:
    source: str
    split: str
    source_file: str
    output_file: str
    line_number: int
    detail: str
    content: str


@dataclass
class Finding:
    kind: str
    message: str


@dataclass
class MergeState:
    images: list[ImageRecord] = field(default_factory=list)
    orphans: list[OrphanLabel] = field(default_factory=list)
    issues: list[AnnotationIssue] = field(default_factory=list)
    findings: list[Finding] = field(default_factory=list)
    unexpected: list[Path] = field(default_factory=list)
    used_stems: dict[str, set[str]] = field(
        default_factory=lambda: {split: set() for split in SPLITS}
    )


def file_sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def snapshot_sources() -> tuple:
    """Record size and mtime for every source file.

    Compared again after the merge to prove the originals were not written.
    """
    rows = []
    for source in SOURCES:
        root = source["path"]
        for path in sorted(root.rglob("*")):
            if path.is_file():
                stat = path.stat()
                rows.append(
                    (path.resolve().as_posix(), stat.st_size, stat.st_mtime_ns)
                )
    return tuple(rows)


def display_path(path: Path) -> str:
    resolved = path.resolve()
    try:
        return resolved.relative_to(ROOT).as_posix()
    except ValueError:
        return resolved.as_posix()


def source_identity(filename: str) -> str:
    """Return the Roboflow id shared by exports of one photo.

    Names look like ``cow-10-_jpg.rf.<hash>``. The text before ``.rf.``
    is the source photo. The hash changes when that photo is resized
    or augmented. Matching ids in different splits are possible leakage.
    Matching ids inside one split are repeated exports, not leakage.
    """
    stem = Path(filename).stem
    head, marker, _tail = stem.partition(".rf.")
    return head if marker else stem


def overlaps(left: Path, right: Path) -> bool:
    left = left.resolve()
    right = right.resolve()
    return left == right or left in right.parents or right in left.parents


def ensure_sources_ready() -> None:
    missing = []
    for source in SOURCES:
        root = source["path"]
        if not root.is_dir():
            missing.append(str(root))
            continue
        for split in SPLITS:
            for folder in ("images", "labels"):
                path = root / split / folder
                if not path.is_dir():
                    missing.append(str(path))
    if missing:
        joined = "\n".join(f"  {path}" for path in missing)
        raise SystemExit(f"Missing dataset folders:\n{joined}")

    if OUTPUT.name != "wildguard-v2":
        raise SystemExit(f"Refusing to write outside wildguard-v2: {OUTPUT}")
    for source in SOURCES:
        if overlaps(OUTPUT, source["path"]):
            raise SystemExit(
                f"Refusing to write {OUTPUT} because it overlaps {source['path']}"
            )


def prepare_output() -> None:
    if OUTPUT.exists():
        print(f"Rebuilding {display_path(OUTPUT)}")
        shutil.rmtree(OUTPUT)
    else:
        print(f"Creating {display_path(OUTPUT)}")
    for split in SPLITS:
        (OUTPUT / split / "images").mkdir(parents=True)
        (OUTPUT / split / "labels").mkdir(parents=True)


def parse_class_token(token: str) -> tuple[int | None, str | None]:
    if token.isdigit():
        return int(token), None
    try:
        value = float(token)
    except ValueError:
        return None, None
    if not math.isfinite(value) or not value.is_integer():
        return None, None
    return int(value), "class id was written as a float and was parsed as an integer"


def coordinate_problems(coords: tuple[float, float, float, float]) -> list[str]:
    x_center, y_center, width, height = coords
    named = {
        "x_center": x_center,
        "y_center": y_center,
        "width": width,
        "height": height,
    }
    problems = []
    for name, value in named.items():
        if not math.isfinite(value):
            problems.append(f"{name} is not a finite number")
    if problems:
        return problems
    if width <= 0:
        problems.append("width must be greater than 0")
    if height <= 0:
        problems.append("height must be greater than 0")
    for name, value in named.items():
        if value < -COORD_TOLERANCE or value > 1 + COORD_TOLERANCE:
            problems.append(f"{name} {value:.6f} is outside 0..1")
    # Edge checks only add information when the four values are in range.
    if problems:
        return problems
    edges = {
        "left edge": x_center - width / 2,
        "right edge": x_center + width / 2,
        "top edge": y_center - height / 2,
        "bottom edge": y_center + height / 2,
    }
    for name, value in edges.items():
        if value < -COORD_TOLERANCE or value > 1 + COORD_TOLERANCE:
            problems.append(f"{name} {value:.6f} leaves the image")
    return problems


def remap_class(source_key: str, class_id: int, problems: list[str]) -> int:
    """Keep original ids. Move deer from 0 to 5 so it does not become cow."""
    if source_key == "deer-raw":
        if class_id == 0:
            return 5
        problems.append(
            f"deer class id {class_id} is not 0, so it was copied unchanged"
        )
        return class_id
    if class_id not in range(5):
        problems.append(
            f"original class id {class_id} is outside 0..4 and was copied unchanged"
        )
    return class_id


def transform_label(
    text: str,
    source_key: str,
    split: str,
    source_name: str,
    output_name: str,
    issues: list[AnnotationIssue],
) -> tuple[str, list[int]]:
    """Rewrite class ids and keep every non-empty line, valid or not."""
    output_lines = []
    class_ids = []
    for line_number, raw_line in enumerate(text.splitlines(), start=1):
        stripped = raw_line.strip()
        if not stripped:
            continue
        parts = stripped.split()
        parsed_class = None
        class_note = None
        coords = None
        if len(parts) == 5:
            parsed_class, class_note = parse_class_token(parts[0])
            if parsed_class is not None:
                try:
                    coords = tuple(float(token) for token in parts[1:])
                except ValueError:
                    coords = None
        if parsed_class is None or coords is None:
            output_lines.append(stripped)
            issues.append(
                AnnotationIssue(
                    source=source_key,
                    split=split,
                    source_file=source_name,
                    output_file=output_name,
                    line_number=line_number,
                    detail="annotation is not 'class x_center y_center width height'",
                    content=stripped,
                )
            )
            continue
        problems = coordinate_problems(coords)
        if class_note:
            problems.append(class_note)
        output_id = remap_class(source_key, parsed_class, problems)
        for problem in problems:
            issues.append(
                AnnotationIssue(
                    source=source_key,
                    split=split,
                    source_file=source_name,
                    output_file=output_name,
                    line_number=line_number,
                    detail=problem,
                    content=stripped,
                )
            )
        parts[0] = str(output_id)
        output_lines.append(" ".join(parts))
        class_ids.append(output_id)
    if not output_lines:
        return "", class_ids
    return "\n".join(output_lines) + "\n", class_ids


def allocate_stem(state: MergeState, split: str, source_key: str, stem: str) -> str:
    candidate = f"{source_key}__{stem}"
    if candidate not in state.used_stems[split]:
        state.used_stems[split].add(candidate)
        return candidate
    number = 2
    while True:
        alt = f"{candidate}__dup{number}"
        if alt not in state.used_stems[split]:
            state.used_stems[split].add(alt)
            state.findings.append(
                Finding(
                    "filename_collision",
                    f"{split}: {candidate} was already used, so the file was saved as {alt}",
                )
            )
            return alt
        number += 1


def image_header_problem(path: Path) -> str | None:
    header = path.read_bytes()[:16]
    if not header:
        return "image file is empty"
    suffix = path.suffix.lower()
    if suffix in {".jpg", ".jpeg"} and not header.startswith(b"\xff\xd8\xff"):
        return "file does not start with a JPEG header"
    if suffix == ".png" and not header.startswith(b"\x89PNG\r\n\x1a\n"):
        return "file does not start with a PNG header"
    return None


def quarantine(state: MergeState, source_key: str, split: str, folder: str, path: Path) -> None:
    destination_dir = OUTPUT / "_unclassified" / source_key / split / folder
    destination_dir.mkdir(parents=True, exist_ok=True)
    relative = path.name
    destination = destination_dir / f"{source_key}__{relative}"
    shutil.copy2(path, destination)
    state.unexpected.append(destination)
    state.findings.append(
        Finding(
            "unexpected_file",
            f"{display_path(path)} is not a split image or YOLO label. "
            f"Copied to {display_path(destination)} and left out of the training folders.",
        )
    )


def files_in(folder: Path) -> tuple[list[Path], list[Path]]:
    top = []
    nested = []
    if not folder.is_dir():
        return top, nested
    for path in folder.rglob("*"):
        if not path.is_file():
            continue
        if path.parent == folder:
            top.append(path)
        else:
            nested.append(path)
    top.sort(key=lambda item: item.name.lower())
    nested.sort(key=lambda item: item.as_posix().lower())
    return top, nested


def read_label_text(path: Path) -> str:
    return path.read_text(encoding="utf-8-sig")


def copy_pair(
    state: MergeState,
    source_key: str,
    split: str,
    image_path: Path,
    label_path: Path | None,
    missing_detail: str | None,
) -> None:
    stem = allocate_stem(state, split, source_key, image_path.stem)
    output_image = OUTPUT / split / "images" / f"{stem}{image_path.suffix.lower()}"
    shutil.copy2(image_path, output_image)
    header_problem = image_header_problem(image_path)
    if header_problem:
        state.findings.append(
            Finding(
                "image_header",
                f"{display_path(image_path)}: {header_problem}. The file was still copied.",
            )
        )

    output_label = None
    class_ids: list[int] = []
    empty_label = False
    if label_path is None:
        state.findings.append(
            Finding(
                "missing_label",
                missing_detail
                or f"{split}/{source_key}: {image_path.name} has no label file. The image was still copied.",
            )
        )
    else:
        output_label = OUTPUT / split / "labels" / f"{stem}.txt"
        try:
            rewritten, class_ids = transform_label(
                read_label_text(label_path),
                source_key,
                split,
                label_path.name,
                output_label.name,
                state.issues,
            )
        except UnicodeError:
            shutil.copy2(label_path, output_label)
            state.findings.append(
                Finding(
                    "label_encoding",
                    f"{display_path(label_path)} is not UTF-8. Original bytes were copied unchanged.",
                )
            )
        else:
            output_label.write_text(rewritten, encoding="utf-8", newline="\n")
            empty_label = rewritten == ""

    state.images.append(
        ImageRecord(
            source=source_key,
            split=split,
            source_image=image_path,
            output_image=output_image,
            sha256=file_sha256(image_path),
            identity=source_identity(image_path.name),
            source_label=label_path,
            output_label=output_label,
            class_ids=class_ids,
            empty_label=empty_label,
        )
    )


def copy_orphan(state: MergeState, source_key: str, split: str, label_path: Path) -> None:
    stem = allocate_stem(state, split, source_key, label_path.stem)
    output_label = OUTPUT / split / "labels" / f"{stem}.txt"
    try:
        rewritten, class_ids = transform_label(
            read_label_text(label_path),
            source_key,
            split,
            label_path.name,
            output_label.name,
            state.issues,
        )
    except UnicodeError:
        shutil.copy2(label_path, output_label)
        class_ids = []
        state.findings.append(
            Finding(
                "label_encoding",
                f"{display_path(label_path)} is not UTF-8. Original bytes were copied unchanged.",
            )
        )
    else:
        output_label.write_text(rewritten, encoding="utf-8", newline="\n")
    state.orphans.append(
        OrphanLabel(
            source=source_key,
            split=split,
            source_label=label_path,
            output_label=output_label,
            class_ids=class_ids,
        )
    )
    state.findings.append(
        Finding(
            "orphan_label",
            f"{split}/{source_key}: {label_path.name} has no matching image. The label was still copied.",
        )
    )


def merge_source_split(state: MergeState, source_key: str, source_root: Path, split: str) -> None:
    image_dir = source_root / split / "images"
    label_dir = source_root / split / "labels"
    image_files, nested_images = files_in(image_dir)
    label_files, nested_labels = files_in(label_dir)

    for path in nested_images:
        quarantine(state, source_key, split, "images", path)
    for path in nested_labels:
        quarantine(state, source_key, split, "labels", path)

    images_by_stem: dict[str, list[Path]] = defaultdict(list)
    for path in image_files:
        if path.suffix.lower() in IMAGE_SUFFIXES:
            images_by_stem[path.stem].append(path)
        else:
            quarantine(state, source_key, split, "images", path)

    labels_by_stem: dict[str, list[Path]] = defaultdict(list)
    for path in label_files:
        if path.suffix.lower() == ".txt":
            labels_by_stem[path.stem].append(path)
        else:
            quarantine(state, source_key, split, "labels", path)

    consumed = set()
    for stem in sorted(images_by_stem):
        image_list = images_by_stem[stem]
        label_list = labels_by_stem.get(stem, [])
        primary_label = label_list[0] if label_list else None
        if primary_label is not None:
            consumed.add(stem)
        for index, image_path in enumerate(image_list):
            if index == 0:
                detail = None
                if len(image_list) > 1:
                    detail = (
                        f"{split}/{source_key}: {len(image_list)} images share the stem '{stem}'. "
                        f"The label was attached to {image_path.name}. The other images were still copied."
                    )
                    state.findings.append(Finding("ambiguous_stem", detail))
                assigned = primary_label
                missing_detail = None if assigned else (
                    f"{split}/{source_key}: {image_path.name} has no label file. The image was still copied."
                )
            else:
                assigned = None
                missing_detail = (
                    f"{split}/{source_key}: {image_path.name} shares stem '{stem}' "
                    f"with {image_list[0].name}, which kept the label. This image was still copied."
                )
            copy_pair(state, source_key, split, image_path, assigned, missing_detail)
        for extra_label in label_list[1:]:
            state.findings.append(
                Finding(
                    "duplicate_label_stem",
                    f"{split}/{source_key}: extra label {extra_label.name} also matches stem '{stem}'. It was still copied.",
                )
            )
            copy_orphan(state, source_key, split, extra_label)

    for stem, label_list in sorted(labels_by_stem.items()):
        if stem in consumed:
            continue
        for label_path in label_list:
            copy_orphan(state, source_key, split, label_path)


def merge_all(state: MergeState) -> None:
    for source in SOURCES:
        for split in SPLITS:
            print(f"Merging {source['key']} / {split}")
            merge_source_split(state, source["key"], source["path"], split)


def count_images(records: list[ImageRecord], source: str | None = None) -> dict[str, int]:
    counts = {split: 0 for split in SPLITS}
    for record in records:
        if source is None or record.source == source:
            counts[record.split] += 1
    return counts


def box_rows(state: MergeState) -> list[tuple[str, str, str, int]]:
    rows = []
    for record in state.images:
        for class_id in record.class_ids:
            rows.append((record.source, record.split, record.output_image.name, class_id))
    for orphan in state.orphans:
        for class_id in orphan.class_ids:
            rows.append((orphan.source, orphan.split, orphan.output_label.name, class_id))
    return rows


def group_exact_duplicates(records: list[ImageRecord]) -> list[list[ImageRecord]]:
    grouped: dict[str, list[ImageRecord]] = defaultdict(list)
    for record in records:
        grouped[record.sha256].append(record)
    duplicates = [group for group in grouped.values() if len(group) > 1]
    duplicates.sort(key=lambda group: group[0].sha256)
    return duplicates


def group_identities(records: list[ImageRecord]) -> dict[tuple[str, str], list[ImageRecord]]:
    grouped: dict[tuple[str, str], list[ImageRecord]] = defaultdict(list)
    for record in records:
        grouped[(record.source, record.identity)].append(record)
    return grouped


def cross_source_identities(records: list[ImageRecord]) -> list[tuple[str, list[ImageRecord]]]:
    grouped: dict[str, list[ImageRecord]] = defaultdict(list)
    for record in records:
        grouped[record.identity].append(record)
    matches = []
    for identity, group in grouped.items():
        sources = {record.source for record in group}
        if len(sources) > 1:
            matches.append((identity, group))
    matches.sort(key=lambda item: item[0])
    return matches


def imbalance_warnings(state: MergeState) -> list[str]:
    totals = Counter()
    by_split: dict[str, Counter] = {split: Counter() for split in SPLITS}
    for _source, split, _name, class_id in box_rows(state):
        if class_id in range(len(CLASS_NAMES)):
            totals[class_id] += 1
            by_split[split][class_id] += 1
        else:
            totals[class_id] += 1

    warnings = []
    known_total = sum(totals[index] for index in range(len(CLASS_NAMES)))
    if known_total == 0:
        warnings.append("No bounding boxes were found for the six WildGuard classes.")
        return warnings

    counts = [(CLASS_NAMES[index], totals[index]) for index in range(len(CLASS_NAMES))]
    for name, count in counts:
        share = count / known_total
        if count == 0:
            warnings.append(f"{name} has no bounding boxes.")
        elif share < UNDERREPRESENTED_SHARE:
            warnings.append(
                f"{name} is underrepresented: {count} boxes ({share * 100:.1f}% of boxes)."
            )
        elif share > OVERREPRESENTED_SHARE:
            warnings.append(
                f"{name} is overrepresented: {count} boxes ({share * 100:.1f}% of boxes)."
            )

    least_name, least_count = min(counts, key=lambda item: item[1])
    most_name, most_count = max(counts, key=lambda item: item[1])
    if least_count > 0 and most_count >= IMBALANCE_RATIO * least_count:
        ratio = most_count / least_count
        warnings.append(
            f"{most_name} has {most_count} boxes, which is {ratio:.1f} times "
            f"{least_name} ({least_count} boxes)."
        )

    images_with_class = Counter()
    for record in state.images:
        for class_id in set(record.class_ids):
            if class_id in range(len(CLASS_NAMES)):
                images_with_class[class_id] += 1
    image_counts = [
        (CLASS_NAMES[index], images_with_class[index])
        for index in range(len(CLASS_NAMES))
    ]
    least_images = min(image_counts, key=lambda item: item[1])
    most_images = max(image_counts, key=lambda item: item[1])
    if least_images[1] > 0 and most_images[1] >= IMBALANCE_RATIO * least_images[1]:
        ratio = most_images[1] / least_images[1]
        warnings.append(
            f"{most_images[0]} appears in {most_images[1]} images, which is "
            f"{ratio:.1f} times {least_images[0]} ({least_images[1]} images)."
        )

    for split in SPLITS:
        for index, name in enumerate(CLASS_NAMES):
            if by_split[split][index] == 0:
                warnings.append(f"{name} has no boxes in the {split} split.")

    empty_by_source = Counter(
        record.source for record in state.images if record.empty_label
    )
    if empty_by_source["deer-raw"] and not empty_by_source["dataset"]:
        warnings.append(
            f"{empty_by_source['deer-raw']} deer images have labels with no boxes, "
            "while the original dataset has none. Those deer images were kept as background images."
        )
    for class_id, count in sorted(totals.items()):
        if class_id not in range(len(CLASS_NAMES)):
            warnings.append(
                f"Unexpected class id {class_id} has {count} boxes. "
                "Those boxes were kept and were not given a new name."
            )
    return warnings


def build_data_yaml() -> str:
    dataset_path = OUTPUT.resolve().as_posix()
    lines = [
        "# WildGuard v2 detection dataset.",
        "# Generated by ai-model/merge_datasets.py.",
        "# Classes 0-4 match the original WildGuard dataset.",
        "# Class 5 is deer. Deer labels were remapped from class 0.",
        "# The folder is named valid. YOLO's key for that split is val.",
        f'path: "{dataset_path}"',
        "train: train/images",
        "val: valid/images",
        "test: test/images",
        "nc: 6",
        "names:",
    ]
    for index, name in enumerate(CLASS_NAMES):
        lines.append(f"  {index}: {name}")
    lines.append("")
    return "\n".join(lines)


def format_table(headers: list[str], rows: list[list[object]]) -> list[str]:
    rendered = [[str(cell) for cell in row] for row in rows]
    widths = [
        max(len(headers[index]), *(len(row[index]) for row in rendered))
        for index in range(len(headers))
    ]
    def paint(row: list[str]) -> str:
        return "  ".join(cell.ljust(widths[index]) for index, cell in enumerate(row))
    lines = [paint(headers), paint(["-" * width for width in widths])]
    lines.extend(paint(row) for row in rendered)
    return lines


def expected_lines(found: dict[str, int]) -> list[str]:
    found_total = sum(found.values())
    lines = [
        "Raw image totals, before validation",
        (
            "  Expected train / valid / test / total: "
            f"{EXPECTED_IMAGES['train']} / {EXPECTED_IMAGES['valid']} / "
            f"{EXPECTED_IMAGES['test']} / {EXPECTED_TOTAL}"
        ),
        (
            "  Found    train / valid / test / total: "
            f"{found['train']} / {found['valid']} / {found['test']} / {found_total}"
        ),
    ]
    mismatches = []
    for split in SPLITS:
        if found[split] != EXPECTED_IMAGES[split]:
            mismatches.append(
                f"{split}: expected {EXPECTED_IMAGES[split]}, found {found[split]}"
            )
    if found_total != EXPECTED_TOTAL:
        mismatches.append(f"total: expected {EXPECTED_TOTAL}, found {found_total}")
    if mismatches:
        lines.append("  DISCREPANCY: raw image totals do not match the expected counts.")
        lines.extend(f"  {item}" for item in mismatches)
        lines.append("  Every discovered image was still copied.")
    else:
        lines.append("  Match: yes. No images were removed to force these totals.")
    return lines


def validation_lines(state: MergeState, duplicates: list[list[ImageRecord]]) -> list[str]:
    identities = group_identities(state.images)
    cross_split = 0
    same_split = 0
    for group in identities.values():
        splits = {record.split for record in group}
        if len(splits) > 1:
            cross_split += 1
        elif len(group) > 1:
            same_split += 1
    kind_counts = Counter(finding.kind for finding in state.findings)
    empty = sum(1 for record in state.images if record.empty_label)
    lines = [
        "Validation",
        f"  Images copied: {len(state.images)}",
        f"  Orphan labels copied: {len(state.orphans)}",
        f"  Missing labels: {kind_counts['missing_label']}",
        f"  Ambiguous image stems: {kind_counts['ambiguous_stem']}",
        f"  Invalid annotation lines: {len(state.issues)}",
        f"  Unreadable image headers: {kind_counts['image_header']}",
        f"  Label encoding problems: {kind_counts['label_encoding']}",
        f"  Unexpected files held aside: {kind_counts['unexpected_file']}",
        f"  Filename collisions: {kind_counts['filename_collision']}",
        f"  Exact duplicate image groups (SHA-256): {len(duplicates)}",
        f"  Possible cross-split leakage groups: {cross_split}",
        f"  Same source id found in both datasets: {len(cross_source_identities(state.images))}",
        f"  Labels with no bounding boxes: {empty}",
        f"  Same-split repeated source ids: {same_split}",
    ]
    return lines


def distribution_tables(state: MergeState) -> list[str]:
    lines = ["Bounding box counts by class"]
    totals = Counter()
    by_split = {split: Counter() for split in SPLITS}
    by_source = {source["key"]: Counter() for source in SOURCES}
    image_hits = {split: Counter() for split in SPLITS}
    for record in state.images:
        seen = set()
        for class_id in record.class_ids:
            totals[class_id] += 1
            by_split[record.split][class_id] += 1
            by_source[record.source][class_id] += 1
            if class_id not in seen:
                image_hits[record.split][class_id] += 1
                seen.add(class_id)
    for orphan in state.orphans:
        for class_id in orphan.class_ids:
            totals[class_id] += 1
            by_split[orphan.split][class_id] += 1
            by_source[orphan.source][class_id] += 1

    known_total = sum(totals[index] for index in range(len(CLASS_NAMES)))
    box_rows_table = []
    for index, name in enumerate(CLASS_NAMES):
        share = (totals[index] / known_total * 100) if known_total else 0
        box_rows_table.append([
            str(index),
            name,
            totals[index],
            by_split["train"][index],
            by_split["valid"][index],
            by_split["test"][index],
            f"{share:.1f}%",
        ])
    box_rows_table.append([
        "",
        "total",
        known_total,
        sum(by_split["train"][index] for index in range(len(CLASS_NAMES))),
        sum(by_split["valid"][index] for index in range(len(CLASS_NAMES))),
        sum(by_split["test"][index] for index in range(len(CLASS_NAMES))),
        "100.0%" if known_total else "0.0%",
    ])
    lines.extend(format_table(
        ["id", "class", "boxes", "train", "valid", "test", "share"],
        box_rows_table,
    ))
    lines.append("")
    lines.append(
        "Class distribution counts each box once. "
        "Share uses the six named classes as the denominator."
    )
    lines.append("")
    lines.append("Images containing each class")
    lines.append(
        "An image with two classes is counted in both rows, so these totals can exceed the image count."
    )
    image_table = []
    image_total = len(state.images) or 1
    for index, name in enumerate(CLASS_NAMES):
        count = sum(image_hits[split][index] for split in SPLITS)
        image_table.append([
            name,
            image_hits["train"][index],
            image_hits["valid"][index],
            image_hits["test"][index],
            count,
            f"{count / image_total * 100:.1f}%",
        ])
    lines.extend(format_table(
        ["class", "train", "valid", "test", "images", "share of images"],
        image_table,
    ))
    lines.append("")
    lines.append("Dataset source attribution")
    image_source_rows = []
    for source in SOURCES:
        counts = count_images(state.images, source["key"])
        image_source_rows.append([
            source["key"],
            counts["train"],
            counts["valid"],
            counts["test"],
            sum(counts.values()),
        ])
    combined = count_images(state.images)
    image_source_rows.append([
        "total",
        combined["train"],
        combined["valid"],
        combined["test"],
        sum(combined.values()),
    ])
    lines.extend(format_table(
        ["source", "train", "valid", "test", "images"],
        image_source_rows,
    ))
    lines.append("")
    box_source_rows = []
    for index, name in enumerate(CLASS_NAMES):
        box_source_rows.append([
            name,
            by_source["dataset"][index],
            by_source["deer-raw"][index],
            by_source["dataset"][index] + by_source["deer-raw"][index],
        ])
    lines.extend(format_table(
        ["class", "dataset boxes", "deer-raw boxes", "total"],
        box_source_rows,
    ))
    return lines


def appendix_lines(state: MergeState, duplicates: list[list[ImageRecord]]) -> list[str]:
    lines = ["Details"]
    lines.append("")
    lines.append("Invalid annotations")
    if not state.issues:
        lines.append("  None.")
    else:
        for issue in state.issues:
            lines.append(
                f"  {issue.split}/{issue.source} {issue.output_file}:{issue.line_number} "
                f"{issue.detail}"
            )
            lines.append(f"    source file: {issue.source_file}")
            lines.append(f"    line: {issue.content}")
    lines.append("")
    lines.append("Missing labels, orphan labels, and other file findings")
    interesting = [
        finding for finding in state.findings
        if finding.kind != "image_header"
    ]
    if not interesting:
        lines.append("  None.")
    else:
        for finding in interesting:
            lines.append(f"  [{finding.kind}] {finding.message}")
    header_findings = [finding for finding in state.findings if finding.kind == "image_header"]
    lines.append("")
    lines.append("Image header problems")
    if not header_findings:
        lines.append("  None.")
    else:
        for finding in header_findings:
            lines.append(f"  {finding.message}")

    lines.append("")
    lines.append("Exact duplicate images")
    if not duplicates:
        lines.append("  None. Every copied image has a distinct SHA-256 hash.")
    else:
        for group in duplicates:
            lines.append(f"  sha256 {group[0].sha256}")
            for record in group:
                lines.append(
                    f"    {record.split:5}  {record.source:8}  {record.output_image.name}"
                )

    identities = group_identities(state.images)
    cross_groups = []
    same_groups = []
    for (source, identity), group in sorted(identities.items()):
        splits = {record.split for record in group}
        if len(splits) > 1:
            cross_groups.append((source, identity, group))
        elif len(group) > 1:
            same_groups.append((source, identity, group))

    lines.append("")
    lines.append("Possible cross-split leakage")
    lines.append(
        "  A group is listed when exports that share the Roboflow id before '.rf.' "
        "land in more than one split. Exact hash matches are also listed above."
    )
    if not cross_groups:
        lines.append("  None.")
    else:
        for source, identity, group in cross_groups:
            hashes = {record.sha256 for record in group}
            kind = "same bytes" if len(hashes) == 1 else "different bytes"
            lines.append(f"  {source} identity={identity} ({kind})")
            for record in sorted(group, key=lambda item: (item.split, item.output_image.name)):
                lines.append(f"    {record.split:5}  {record.output_image.name}")

    cross_dataset = cross_source_identities(state.images)
    lines.append("")
    lines.append("Same source id in both datasets")
    if not cross_dataset:
        lines.append("  None.")
    else:
        for identity, group in cross_dataset:
            lines.append(f"  identity={identity}")
            for record in group:
                lines.append(
                    f"    {record.split:5}  {record.source:8}  {record.output_image.name}"
                )

    lines.append("")
    lines.append("Same-split repeated source ids")
    lines.append(
        "  These share a Roboflow source id inside one split. That is usually "
        "an augmentation or a second export of the same photo. They are not "
        "cross-split leakage, and none were removed."
    )
    if not same_groups:
        lines.append("  None.")
    else:
        for source, identity, group in same_groups:
            names = ", ".join(record.output_image.name for record in group)
            lines.append(f"  {group[0].split:5}  {source}  {identity}")
            lines.append(f"    {names}")

    lines.append("")
    lines.append("Labels with no bounding boxes")
    empty_records = [record for record in state.images if record.empty_label]
    if not empty_records:
        lines.append("  None.")
    else:
        for record in empty_records:
            lines.append(
                f"  {record.split:5}  {record.source:8}  {record.output_image.name}"
            )
    return lines


def build_summary(
    state: MergeState,
    verification: list[str],
    sources_unchanged: bool,
) -> str:
    found = count_images(state.images)
    duplicates = group_exact_duplicates(state.images)
    warnings = imbalance_warnings(state)
    lines = [
        "WildGuard v2 dataset summary",
        "Generated by ai-model/merge_datasets.py",
        "",
        f"Output: {display_path(OUTPUT)}",
        f"data.yaml: {display_path(OUTPUT / 'data.yaml')}",
        "",
        "Filename prefixes",
        "  dataset__    original WildGuard image or label",
        "  deer-raw__   deer image or label",
        "",
        "Class map",
        "  0 cow, 1 monkey, 2 tapir, 3 dog, 4 person, 5 deer",
        "  Original class ids were not changed.",
        "  Deer annotations used class 0 in the source and class 5 after the merge.",
        "",
        *expected_lines(found),
        "",
        *validation_lines(state, duplicates),
        "",
        "Image counts by split",
    ]
    lines.extend(format_table(
        ["split", "images"],
        [[split, found[split]] for split in SPLITS] + [["total", sum(found.values())]],
    ))
    lines.append("")
    lines.extend(distribution_tables(state))
    lines.append("")
    lines.append("Dataset imbalance warnings")
    if warnings:
        for warning in warnings:
            lines.append(f"  - {warning}")
    else:
        lines.append("  None. No class is empty, below 10%, above 40%, or 3x another class.")
    lines.append("")
    lines.append("Output verification")
    if verification:
        lines.append("  FAILED")
        for problem in verification:
            lines.append(f"  - {problem}")
    else:
        lines.append("  Passed. Output files match the copied sources, prefixes, and class remap.")
    lines.append("")
    lines.append("Source datasets")
    if sources_unchanged:
        lines.append("  Unchanged. dataset/ and datasets/deer-raw/ were not modified.")
    else:
        lines.append("  DISCREPANCY: a source file size or modification time changed during the merge.")
    lines.append("")
    lines.extend(appendix_lines(state, duplicates))
    lines.append("")
    return "\n".join(lines)


def verify(state: MergeState) -> list[str]:
    problems = []
    images_on_disk = []
    labels_on_disk = []
    for split in SPLITS:
        images_on_disk.extend((OUTPUT / split / "images").glob("*"))
        labels_on_disk.extend((OUTPUT / split / "labels").glob("*"))

    expected_images = {record.output_image.resolve() for record in state.images}
    actual_images = {path.resolve() for path in images_on_disk if path.is_file()}
    if actual_images != expected_images:
        problems.append(
            f"image folder contents differ from the copy list "
            f"(disk {len(actual_images)}, copied {len(expected_images)})"
        )

    expected_labels = {
        record.output_label.resolve()
        for record in state.images
        if record.output_label is not None
    }
    expected_labels.update(orphan.output_label.resolve() for orphan in state.orphans)
    actual_labels = {path.resolve() for path in labels_on_disk if path.is_file()}
    if actual_labels != expected_labels:
        problems.append(
            f"label folder contents differ from the copy list "
            f"(disk {len(actual_labels)}, copied {len(expected_labels)})"
        )

    for record in state.images:
        if not record.output_image.is_file():
            problems.append(f"missing copied image {record.output_image.name}")
            continue
        if file_sha256(record.output_image) != record.sha256:
            problems.append(f"copied image hash differs for {record.output_image.name}")
        prefix = f"{record.source}__"
        if not record.output_image.name.startswith(prefix):
            problems.append(f"image is missing its source prefix: {record.output_image.name}")
        if record.source_label is None:
            continue
        if record.output_label is None or not record.output_label.is_file():
            problems.append(f"missing copied label for {record.output_image.name}")
            continue
        fresh_issues: list[AnnotationIssue] = []
        expected_text, expected_ids = transform_label(
            read_label_text(record.source_label),
            record.source,
            record.split,
            record.source_label.name,
            record.output_label.name,
            fresh_issues,
        )
        actual_text = record.output_label.read_text(encoding="utf-8")
        if actual_text != expected_text:
            problems.append(f"label text differs from the remap of {record.source_label.name}")
        if expected_ids != record.class_ids:
            problems.append(f"class ids differ for {record.output_label.name}")
        allowed = {5} if record.source == "deer-raw" else set(range(5))
        # Unexpected source ids are reported, not rewritten, so allow them here
        # only when this label already has an invalid-class finding.
        invalid_for_file = [
            issue for issue in state.issues
            if issue.output_file == record.output_label.name and "class id" in issue.detail
        ]
        if not invalid_for_file and any(class_id not in allowed for class_id in expected_ids):
            problems.append(
                f"{record.output_label.name} has a class id outside the expected map"
            )

    yaml_path = OUTPUT / "data.yaml"
    yaml_text = yaml_path.read_text(encoding="utf-8") if yaml_path.is_file() else ""
    expected_path_line = f'path: "{OUTPUT.resolve().as_posix()}"'
    if expected_path_line not in yaml_text:
        problems.append("data.yaml does not contain the local wildguard-v2 path")
    for index, name in enumerate(CLASS_NAMES):
        if f"  {index}: {name}" not in yaml_text:
            problems.append(f"data.yaml is missing class {index}: {name}")
    if "nc: 6" not in yaml_text or "val: valid/images" not in yaml_text:
        problems.append("data.yaml is missing nc: 6 or the valid split path")
    return problems


def main() -> int:
    ensure_sources_ready()
    before = snapshot_sources()
    prepare_output()
    state = MergeState()
    merge_all(state)
    yaml_text = build_data_yaml()
    (OUTPUT / "data.yaml").write_text(yaml_text, encoding="utf-8", newline="\n")
    verification = verify(state)
    sources_unchanged = snapshot_sources() == before
    if not sources_unchanged:
        verification.append("source dataset files changed during the merge")
    summary = build_summary(state, verification, sources_unchanged)
    summary_path = OUTPUT / "dataset_summary.txt"
    summary_path.write_text(summary, encoding="utf-8", newline="\n")
    print("")
    print(summary)
    print(f"Wrote {display_path(summary_path)}")
    if verification:
        print("Merge finished with verification failures.", file=sys.stderr)
        return 1
    print("Merge finished and verified.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
