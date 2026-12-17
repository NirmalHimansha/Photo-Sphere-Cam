# Photo Sphere Cam

**Capture immersive 360° photo spheres on Android — tile-based stitching with Voronoi blending, GPano XMP metadata, and sensor-fusion navigation.**

[![Android](https://img.shields.io/badge/Platform-Android-green.svg)](https://android.com)
[![Kotlin](https://img.shields.io/badge/Language-Kotlin-blue.svg)](https://kotlinlang.org)
[![Compose](https://img.shields.io/badge/UI-Jetpack%20Compose%20(Material3)-4285F4.svg)](https://developer.android.com/jetpack/compose)
[![CameraX](https://img.shields.io/badge/Camera-CameraX-0F9D58.svg)](https://developer.android.com/training/camerax)
[![OpenGL ES](https://img.shields.io/badge/Renderer-OpenGL%20ES%202.0-orange.svg)](https://www.khronos.org/opengles/)
[![License](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)
[![Min SDK](https://img.shields.io/badge/Min%20SDK-29%20(Android%2010)-brightgreen.svg)](https://developer.android.com/about/versions/10)
[![Target SDK](https://img.shields.io/badge/Target%20SDK-36%20(Android%2015)-brightgreen.svg)](https://developer.android.com/about/versions/15)

---

## 🎯 Overview

Photo Sphere Cam is an Android app that lets you capture and view full 360° photo spheres. Unlike simple panoramas, it builds an **equirectangular projection (2:1 aspect ratio)** by stitching multiple overlapping tiles captured as you rotate the phone — guided by on-screen AR targets. The result is a true photo sphere compatible with Google Street View, Facebook 360, and any GPano-aware viewer.

---

## ✨ Features

| Feature | Description |
|---------|-------------|
| **Guided AR Capture** | On-screen target reticles show exactly where to point next; auto-capture triggers when aligned |
| **Tile-Based Stitching** | Inverse ray projection maps each frame into equirectangular space with Voronoi seam blending — no ghosting, no blur |
| **Locked AE/AWB/AF** | Exposure, white balance, and focus lock after frame 1 for consistent brightness & color across 360° |
| **Sensor Fusion Orientation** | Accelerometer + gyroscope fused via complementary filter for smooth, drift-resistant pose tracking |
| **Live Lighting Guard** | Real-time scene luminance analysis warns if lighting shifts >1.25 EV under locked exposure |
| **GPano XMP Metadata** | Full Google Photo Sphere XMP injection (pose, FoV, cropping, projection type) for universal compatibility |
| **Interactive OpenGL Viewer** | Touch drag + gyroscope navigation, pinch zoom, fullscreen immersive mode |
| **Gallery & Management** | Built-in gallery with thumbnails, EXIF preview, share/delete, and MediaStore persistence |
| **Configurable Resolution** | Three output presets: 4K (4096×2048), 6K (6144×3072), 8K (8192×4096) |
| **Material3 Theming** | Custom ObservatoryNavy / SphereTeal / SphereCyan / SphereAmber palette with dark-mode support |

---

## 🏗 Architecture

```
┌─────────────────────────────────────────────────────────────────┐
│                         UI Layer (Compose)                      │
│  CameraPreviewScreen • SphereViewerScreen • Settings/Gallery    │
└──────────────────────┬──────────────────────────────────────────┘
                       │ StateFlow / Events
┌──────────────────────▼──────────────────────────────────────────┐
│                      ViewModel (MVI)                            │
│  SphereCamViewModel — capture session, stitching orchestration  │
└──────────────────────┬──────────────────────────────────────────┘
           ┌───────────┴───────────┐
           ▼                       ▼
┌─────────────────────┐   ┌─────────────────────┐
│  Camera Layer       │   │  Stitching Engine   │
│  SphereCameraController                │  EquirectangularStitcher  │
│  • CameraX bind (Preview+Capture+Analysis)  • Bounded LRU tile cache   │
│  • 1× wide lens lock + Camera2 AE/AWB/AF    • Inverse ray projection     │
│  • Live luma monitoring (ImageAnalysis)     • Voronoi weight blending    │
└─────────────────────┘   └─────────────────────┘
           │                       │
           ▼                       ▼
┌─────────────────────┐   ┌─────────────────────┐
│  Sensor Fusion      │   │  GPano XMP Writer   │
│  SensorFusionEngine │   │  GpanorXmpHelper    │
│  • Accel + Gyro     │   │  • Pose (heading,   │
│  • Complementary    │   │     pitch, roll)    │
│  • Low-pass filter  │   │  • FoV, cropping,   │
└─────────────────────┘   │     projection type │
                          └─────────────────────┘
```

**Key Design Decisions**

- **MVI with StateFlow** — Single source of truth, unidirectional data flow, testable
- **Bounded LRU Tile Cache** — Prevents OOM on high-res spheres (max 60 tiles @ 8K)
- **Voronoi Blending** — Weight = `1 / (1 + distance_to_seam)`, eliminates hard edges
- **Camera2 Interop** — Direct `CaptureRequest` control for AE/AWB/AF lock precision
- **OpenGL ES 2.0 Viewer** — Minimal dependency, runs on all Android 10+ devices

---

## 📋 Requirements

| Requirement | Version |
|-------------|---------|
| Android Studio | Koala (2024.1.1) or newer |
| JDK | 17+ |
| Android SDK | API 34+ (compile), API 29+ (min) |
| Gradle | 8.7+ (wrapper included) |
| Device | Rear camera, accelerometer, gyroscope |

---

## 🚀 Quick Start

```bash
# Clone
git clone https://github.com/your-username/Photo-Sphere-Cam.git
cd Photo-Sphere-Cam

# Build debug APK
./gradlew assembleDebug

# Install to connected device
./gradlew installDebug
```

Or open in Android Studio → **Run** ▶️.

---

## 📱 Usage

### Capturing a Photo Sphere

1. **Launch** the app — camera preview opens with AR target overlay
2. **Align** the first target (center crosshair) — tap **Capture** or enable **Auto-Capture**
3. **Follow** the on-screen targets as they appear in a spherical grid (yaw/pitch steps)
4. **Rotate** smoothly — the app locks exposure/WB/focus after frame 1
5. **Complete** all targets — stitching runs automatically with progress indicator
6. **View** the result in the interactive OpenGL viewer (swipe to look, pinch to zoom)
7. **Save/Share** — tap the gallery icon to export to MediaStore or share via intent

### Settings (Bottom Sheet → Gear Icon)

| Setting | Options | Default |
|---------|---------|---------|
| Output Resolution | 4K / 6K / 8K | 6K |
| Yaw Step | 30° / 45° / 60° | 45° |
| Pitch Step | 30° / 45° / 60° | 45° |
| Overlap | 15% / 25% / 35% | 25% |
| Auto-Capture | On / Off | Off |
| Gyro-Assisted Aim | On / Off | On |
| Show Telemetry HUD | On / Off | On |

### Gallery (Bottom Sheet → Gallery Icon)

- Grid of spheres with resolution badges
- Tap to open in viewer
- Long-press → **Share** (GPano JPEG) or **Delete**
- EXIF/XMP preview dialog

---

## ⚙️ Configuration

### Build Variants

```kotlin
// app/build.gradle.kts
android {
    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
}
```

### Resolution Presets (SphereCamViewModel.kt)

```kotlin
enum class SphereResolution(val width: Int, val height: Int, val label: String) {
    RES_4K  (4096,  2048,  "4K"),
    RES_6K  (6144,  3072,  "6K"),
    RES_8K  (8192,  4096,  "8K"),
}
```

### Capture Grid Density

```kotlin
// SphereCamViewModel.kt
data class CaptureGridConfig(
    val yawStepDeg: Float = 45f,
    val pitchStepDeg: Float = 45f,
    val overlapRatio: Float = 0.25f,
)
```

---

## 🧪 Testing

```bash
# Unit tests
./gradlew test

# Instrumented tests (requires device/emulator)
./gradlew connectedAndroidTest

# Lint
./gradlew lint
```

---

## 📦 Dependencies

| Category | Library | Version |
|----------|---------|---------|
| **UI** | Jetpack Compose BOM | 2024.09.00 |
| | Material3 | (via BOM) |
| | Compose ViewBinding | (via BOM) |
| **Camera** | CameraX (core, camera2, view, lifecycle) | 1.4.0 |
| **Async** | Kotlin Coroutines | 1.8.1 |
| | Kotlinx Coroutines Android | 1.8.1 |
| **DI/State** | (Manual — ViewModel + StateFlow) | — |
| **Image** | OkHttp (network) | 4.12.0 |
| **Serialization** | Kotlinx Serialization JSON | 1.6.3 |
| **Build** | KSP | 2.0.20-1.0.14 |
| | AGP | 8.5.0 |

---

## 🗂 Project Structure

```
Photo-Sphere-Cam/
├── app/
│   ├── src/main/
│   │   ├── java/com/example/spherecam/
│   │   │   ├── camera/           # CameraX controller, lens selector
│   │   │   ├── stitching/        # EquirectangularStitcher, tile cache
│   │   │   ├── sensor/           # SensorFusionEngine
│   │   │   ├── metadata/         # GpanorXmpHelper
│   │   │   ├── ui/               # Compose screens, ViewModel, theme
│   │   │   ├── gallery/          # Gallery repository, MediaStore
│   │   │   └── MainActivity.kt
│   │   ├── res/
│   │   │   ├── values/           # strings.xml, colors.xml, themes.xml
│   │   │   ├── drawable/         # Icons, target reticles
│   │   │   └── xml/              # file_paths, backup_rules
│   │   └── AndroidManifest.xml
│   ├── build.gradle.kts
│   └── proguard-rules.pro
├── gradle/
│   └── libs.versions.toml        # Version catalog
├── build.gradle.kts
├── settings.gradle.kts
├── gradle.properties
└── README.md
```

---

## 🔧 Troubleshooting

| Issue | Cause | Fix |
|-------|-------|-----|
| "No compatible rear wide camera" | Device lacks standard wide lens | App requires 1× main rear camera |
| Stitching OOM at 8K | Tile cache exceeds memory | Lower resolution to 6K or 4K |
| Gyro drift in viewer | Sensor calibration | Restart app; calibrate by moving in figure-8 |
| Auto-capture never triggers | Alignment tolerance too tight | Disable auto-capture; use manual button |
| Lighting warning persists | Scene genuinely changed | Re-capture sphere in stable lighting |
| Viewer shows black | OpenGL context lost | Return to gallery and re-open |

---

## 🤝 Contributing

1. Fork the repository
2. Create a feature branch: `git checkout -b feature/amazing-feature`
3. Follow Kotlin/Android style guide (`ktlint` + `detekt` config in repo)
4. Write tests for new logic (ViewModel, stitching, sensor fusion)
5. Ensure `./gradlew lint test` passes
6. Open a Pull Request with a clear description

**Code Style**

- `ktlint` (Android style) + `detekt` for static analysis
- Conventional Commits for messages (`feat:`, `fix:`, `refactor:`, etc.)
- PRs require 1 approval + CI green

---

## 📄 License

```
MIT License

Copyright (c) 2024 Photo Sphere Cam Contributors

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

See [LICENSE](LICENSE) for full text.

---

## 🙏 Acknowledgments

- **CameraX team** — for the modern camera API
- **Google GPano/XMP spec** — for photo sphere metadata standard
- **OpenGL ES** — for cross-platform 3D rendering
- **Kotlin & Jetpack Compose teams** — for delightful Android development
- **Material3** — for the design system

---

## 📸 Screenshots

<!-- Add screenshots here when available -->
| Capture Screen | Viewer | Gallery |
|:---:|:---:|:---:|
| ![Capture](docs/screenshots/capture.png) | ![Viewer](docs/screenshots/viewer.png) | ![Gallery](docs/screenshots/gallery.png) |
| *AR targets + telemetry* | *Gyro + touch navigation* | *Thumbnails + EXIF* |

> **Note:** Replace placeholder images in `docs/screenshots/` with actual device captures before publishing.

---

## 🔗 Links

- [Google Photo Sphere XMP Specification](https://developers.google.com/streetview/spherical-metadata)
- [CameraX Documentation](https://developer.android.com/training/camerax)
- [Jetpack Compose](https://developer.android.com/jetpack/compose)
- [OpenGL ES 2.0 Reference](https://www.khronos.org/registry/OpenGL/specs/es/2.0/es_full_spec_2.0.pdf)

---

**Made with ❤️ for immersive photography on Android**