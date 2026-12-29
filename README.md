<div align="center">

# WildGuard

### AI-Powered Wildlife Detection and Highway Alert System

An Android application that uses on-device artificial intelligence to detect wildlife and pedestrians, assess potential roadside hazards and deliver intelligent voice alerts.

![Android](https://img.shields.io/badge/Android-3DDC84?style=for-the-badge&logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)
![Python](https://img.shields.io/badge/Python-3776AB?style=for-the-badge&logo=python&logoColor=white)
![PyTorch](https://img.shields.io/badge/PyTorch-EE4C2C?style=for-the-badge&logo=pytorch&logoColor=white)
![YOLO11](https://img.shields.io/badge/YOLO11-111827?style=for-the-badge)
![ONNX Runtime](https://img.shields.io/badge/ONNX_Runtime-005CED?style=for-the-badge&logo=onnx&logoColor=white)
![Supabase](https://img.shields.io/badge/Supabase-181818?style=for-the-badge&logo=supabase)

**Universiti Sains Malaysia · School of Computer Sciences**

CAT304 — Group Innovation Project and Study for Sustainability

</div>

---

## Overview

Wildlife–vehicle collisions pose a significant threat to both road users and wildlife conservation, particularly along roads passing through forested habitats.

WildGuard explores how an ordinary smartphone can provide supplementary roadside awareness without requiring dedicated vehicle hardware.

Using a custom-trained YOLO11n object detection model, WildGuard processes camera frames locally, tracks detected objects across consecutive frames and generates voice warnings when predefined alert conditions are satisfied.

Unlike conventional object detection applications, WildGuard incorporates temporal tracking, monitored-region filtering, hazard assessment and alert suppression to determine when a detection warrants a warning.

## Key Features

### Real-Time Wildlife Detection

- Live smartphone camera analysis.
- Nine supported detection categories.
- Bounding boxes, classification labels and confidence scores.
- Multiple-object detection and tracking.
- On-device inference without cloud-based image processing.

### Intelligent Hazard Assessment

- Confidence-based detection filtering.
- Repeated-frame confirmation.
- Monitored road-area filtering.
- Visual hazard scoring and prioritisation.
- Alert cooldown and duplicate suppression.
- Generic warnings for uncertain classifications.

### Driving Mode

- Background camera monitoring through an Android foreground service.
- Monitoring alongside navigation applications.
- Persistent monitoring notification.
- Offline voice alerts.
- Mute, unmute and stop-monitoring controls.

### Image and Video Analysis

- Analyse images from the device gallery.
- Process recorded videos.
- Quick Preview and Standard analysis modes.
- Review detected encounters.
- Export annotated images.

### Detection History

- Local storage of detection encounters.
- Detection timestamps and confidence scores.
- Hazard levels and encounter information.
- Optional location information.
- Persistent history across application sessions.

### User Experience

- Interactive dashboard.
- User onboarding.
- Optional account authentication.
- Profile management.
- Customisable voice alert preferences.

---

## System Architecture

```mermaid
flowchart TD
    A[Smartphone Camera] --> C[Image Preprocessing]
    B[Selected Image or Video] --> C

    C --> D[YOLO11n - ONNX Runtime]
    D --> E[Confidence Filtering and NMS]
    E --> F[Object Tracking]
    F --> G[Repeated Frame Confirmation]
    G --> H[Monitored Region Filtering]
    H --> I[Hazard Assessment]

    I --> J{Alert Eligible?}

    J -->|Yes| K[Alert Priority and Cooldown]
    J -->|No| L[Continue Monitoring]

    K --> M[Voice Alerts]
    K --> N[Visual Notifications]

    I --> O[Local Detection History]
    O --> P[Dashboard and Encounter Review]

    Q[Supabase Authentication] --> R[Optional User Account]
```

## Supported Detection Classes

WildGuard uses a custom nine-class object detection model covering wildlife, domestic animals and pedestrians.

| Class ID | Category | Type |
|:--------:|----------|------|
| 0 | Cow | Domestic animal |
| 1 | Monkey | Wildlife |
| 2 | Tapir | Wildlife |
| 3 | Dog | Domestic animal |
| 4 | Person | Pedestrian |
| 5 | Deer | Wildlife |
| 6 | Elephant | Wildlife |
| 7 | Monitor Lizard | Wildlife |
| 8 | Cat | Domestic animal |

---

## AI Model

| Configuration | Specification |
|---|---|
| Architecture | YOLO11n |
| Training framework | Ultralytics / PyTorch |
| Task | Object detection |
| Input resolution | 640 × 640 |
| Detection classes | 9 |
| Deployment format | ONNX |
| Inference engine | ONNX Runtime |
| Deployment platform | Android |
| Inference location | On-device |

### Dataset Distribution

The expanded dataset contains **10,221 images** across nine detection categories.

| Dataset | Images | Percentage |
|---------|-------:|-----------:|
| Training | 7,152 | 70% |
| Validation | 2,048 | 20% |
| Testing | 1,021 | 10% |
| **Total** | **10,221** | **100%** |

### Dataset Sources

- [Roboflow Universe](https://universe.roboflow.com/)
- [Google Open Images Dataset](https://storage.googleapis.com/openimages/web/index.html)

Individual datasets remain subject to their respective licences and attribution requirements.

---

## Intelligent Alert System

WildGuard separates object recognition from alert generation. A detected object does not automatically trigger a warning.

### Confidence Classification

| Confidence Score | System Behaviour |
|------------------|------------------|
| Below 40% | Detection discarded |
| 40% to below 70% | Unidentified object |
| 70% and above | Predicted category displayed |

### Alert Decision Pipeline

1. Detect candidate objects using YOLO11n.
2. Remove weak and duplicate predictions.
3. Associate detections across consecutive frames.
4. Confirm persistent encounters.
5. Evaluate relevance to the monitored road region.
6. Assess visual hazard priority.
7. Apply alert cooldown and suppression rules.
8. Generate eligible voice and visual warnings.
9. Store encounter information for later review.

The monitored region and hazard assessment use image-based heuristics rather than calibrated physical distance measurements.

---

## Technology Stack

| Component | Technology |
|-----------|------------|
| Mobile development | Kotlin |
| User interface | Jetpack Compose |
| Camera processing | CameraX |
| Machine learning | Python |
| Deep learning | PyTorch |
| Object detection | Ultralytics YOLO11n |
| Model deployment | ONNX Runtime |
| Authentication | Supabase |
| Local storage | SharedPreferences and JSON |
| Background monitoring | Android Foreground Service |
| Development tools | Android Studio, Gradle |
| Version control | Git and GitHub |

---

## Repository Structure

```text
WildGuard/
├── ai-model/               # AI model development
├── android-app/            # Native Android application
│   └── app/
│       └── src/
│           └── main/
│               ├── assets/ # Deployed model assets
│               ├── java/   # Kotlin application source
│               └── res/    # Application and audio resources
├── docs/                   # Project documentation
├── best.pt                 # Trained PyTorch checkpoint
├── requirement.txt         # Python dependencies
├── requirements-lock.txt   # Pinned Python dependencies
├── .gitignore
└── README.md
```

## Getting Started

### Prerequisites

- Android Studio
- Android SDK
- Compatible Android smartphone with a rear camera
- Python environment for optional model development
- Git

### 1. Clone the Repository

```bash
git clone https://github.com/saraniann/WildGuard.git
cd WildGuard
```

### 2. Run the Android Application

1. Open Android Studio.
2. Select **Open** and choose the `android-app` directory.
3. Allow Gradle to synchronise project dependencies.
4. Grant the required camera and notification permissions when prompted.
5. Run the application on a connected Android device.

A physical Android device is recommended for camera and background-monitoring evaluation.

### 3. Build a Debug APK

From the Android project directory:

```powershell
cd android-app
.\gradlew.bat assembleDebug
```

The generated APK is located at:

```text
app/build/outputs/apk/debug/app-debug.apk
```

### 4. Python Development Environment

For model development and experimentation on Windows:

```powershell
python -m venv .venv
.\.venv\Scripts\Activate.ps1
pip install -r requirement.txt
```

Training datasets must be obtained and configured separately.

The Python environment is not required for normal Android application inference.

---

## Testing and Evaluation

WildGuard's testing strategy covers three levels:

| Testing Level | Coverage |
|---------------|----------|
| Unit Testing | Confidence classification, tracking, hazard assessment, cooldown and history storage |
| Integration Testing | Model loading, camera processing, detection pipeline and alert integration |
| System Testing | Live detection, media analysis, offline operation, background monitoring and encounter review |

Model performance is evaluated separately from application functionality using:

- Precision
- Recall
- mAP@0.5
- mAP@0.5:0.95
- Confusion matrix

Additional performance considerations include inference latency, processing speed, false-alert frequency and mobile resource consumption.

---

## Innovation

WildGuard's contribution extends beyond standalone object detection through the integration of:

- **Wildlife-focused recognition:** A custom model targeting selected animal categories relevant to Malaysian road environments.
- **Edge AI:** Local inference without continuous internet connectivity.
- **Temporal awareness:** Confirmation of recurring observations instead of relying solely on individual frames.
- **Context-aware alerts:** Monitored-region filtering and visual hazard prioritisation.
- **Background monitoring:** Continued operation alongside other mobile applications.
- **Encounter-based recording:** Consolidation of repeated observations into reviewable events.

## Sustainability

WildGuard aligns with two United Nations Sustainable Development Goals.

| Sustainable Development Goal | Project Contribution |
|---|---|
| [SDG 3 — Good Health and Well-being](https://sdgs.un.org/goals/goal3) | Supports road-user awareness through supplementary hazard notifications. |
| [SDG 15 — Life on Land](https://sdgs.un.org/goals/goal15) | Promotes awareness of wildlife–vehicle encounters and wildlife conservation. |

## Limitations

- Detection performance depends on lighting, weather, visibility and camera quality.
- Only the trained detection categories are supported.
- Images of animals on posters and digital screens may produce false detections.
- Monitored-region filtering does not provide precise road or lane segmentation.
- Continuous camera processing may increase battery consumption and device temperature.
- Visual hazard scores do not represent physical distance or collision probability.

WildGuard is an academic prototype intended to supplement driver awareness. It does not replace attentive driving or certified vehicle safety systems and does not control steering, acceleration or braking.

---

## Future Development

- Improved low-light and adverse-weather detection.
- Expanded wildlife recognition.
- Road segmentation and scene understanding.
- Mobile inference optimisation and model quantisation.
- Automatic encounter snapshots.
- User feedback for incorrect detections.
- Location-based wildlife awareness.
- Broader independent road-scene evaluation.

---

## Development Team

**Group 39 — Universiti Sains Malaysia**

| Team Member | Primary Responsibility |
|-------------|------------------------|
| Saranian A/L Saravanan | AI Model and Dataset Development |
| Salman Ariffin Bin Mohamed Rafi | Android Application Development |
| Faadhil Mohiadeen | Detection Logic and Alert System |
| Ilanthtaamil A/L Ananthan | Detection History and System Evaluation |

**Supervisor:** Assoc. Prof. Dr. Wan Mohd Nazmee Wan Zainon

**Course:** CAT304 — Group Innovation Project and Study for Sustainability

**Academic Session:** 2026/2027

**Institution:** School of Computer Sciences, Universiti Sains Malaysia

---

<div align="center">

**WildGuard**

AI-powered wildlife awareness through accessible mobile technology.

</div>
