import argparse
from pathlib import Path

import cv2
from ultralytics import YOLO


ROOT = Path(__file__).resolve().parents[1]
DEFAULT_MODEL = ROOT / "runs" / "wildguard" / "first_training-2" / "weights" / "best.pt"


def main() -> None:
    parser = argparse.ArgumentParser(
        description="Detect objects from a live camera feed."
    )
    parser.add_argument(
        "--camera",
        type=int,
        default=0,
        help="Camera device index (default: 0).",
    )
    parser.add_argument(
        "--model",
        type=Path,
        default=DEFAULT_MODEL,
        help=f"YOLO weights file (default: {DEFAULT_MODEL}).",
    )
    parser.add_argument(
        "--confidence",
        type=float,
        default=0.25,
        help="Minimum detection confidence from 0 to 1 (default: 0.25).",
    )
    args = parser.parse_args()

    if not args.model.is_file():
        raise FileNotFoundError(f"Model weights not found: {args.model}")
    if not 0 <= args.confidence <= 1:
        parser.error("--confidence must be between 0 and 1.")

    model = YOLO(str(args.model))
    camera = cv2.VideoCapture(args.camera)
    if not camera.isOpened():
        camera.release()
        raise RuntimeError(
            f"Could not open camera {args.camera}. "
            "Check that it is connected and not in use by another application."
        )

    print("Live detection started. Press Q or Esc in the video window to stop.")
    try:
        while True:
            success, frame = camera.read()
            if not success:
                raise RuntimeError("Could not read a frame from the camera.")

            result = model.predict(
                source=frame,
                conf=args.confidence,
                verbose=False,
            )[0]
            cv2.imshow("WildGuard live detection", result.plot())

            key = cv2.waitKey(1) & 0xFF
            if key == ord("q") or key == 27:
                break
    finally:
        camera.release()
        cv2.destroyAllWindows()


if __name__ == "__main__":
    main()
