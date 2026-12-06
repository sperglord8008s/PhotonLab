# PhotonLab — real-time low-light camera

**0.2.0-alpha · Android 10+ · Apache-2.0**

Experimental, fully offline Camera2 / OpenGL ES 3 low-light viewfinder. The goal is to reveal what the sensor actually captured, not to generate scene detail. There are no ads, network permissions, analytics, cloud services, models, or external runtime dependencies. The application does not ask for microphone or location access.

## 0.2 motion and sensor controls

See [MOTION.md](MOTION.md) for rotation, profiles, Camera2 pixel modes, hardware EIS/OIS, motion-compensated history and separate software EIS. The previous alpha compiled; the new implementation requires CI and physical testing.

## Build status

See GitHub Actions for the current build and numerical test results. No physical handset validation has been established. Treat this as an experimental alpha; APKs are CI artifacts.

## Features implemented in source

- Camera selector for all camera IDs exposed by `CameraManager.getCameraIdList()`. Physical cameras hidden behind logical cameras or vendor permissions may be inaccessible.
- Automatic exposure, optional Android 15+ hardware Low Light Boost, and manual sensor exposure/ISO where advertised by the device. Flash/torch is disabled in Camera2 requests; proprietary infrared illuminators remain under vendor control.
- Live readout of exposure, ISO and sensor capture FPS from capture metadata, rather than assuming the requested parameters are honoured. Hardware boost availability does not guarantee that boost is active in the scene.
- GPU pipeline: camera OES texture → ISP RGB copy → four-neighbour edge-aware filter → per-pixel motion-rejected exponential frame accumulation → approximate linear-light exposure curve with a highlight shoulder → live preview.
- Half-float history when renderable; dithered 8-bit history fallback. The incoming RGB copy is still 8-bit ISP output, not RAW sensor data.
- Adjustable digital gain (0–8 EV), temporal retention (0–98%), motion rejection threshold, spatial smoothing and monochrome mode. Original/split/enhanced comparisons, history reset, defaults reset and descriptions for sliders.
- Preview resolution cap of 640/1280/1920 pixels on the longest edge. Actual supported stream size is shown. Preview fit, orientation and front camera mirror handled in the display shader; orientation still needs handset testing.
- PNG snapshot of the displayed viewfinder (including its letterbox and split mode if enabled) stored in Pictures/PhotonLab. No audio or video recording in this candidate.

## Build locally

Requires JDK 17, Gradle 8.9, Android SDK platform 35 and build-tools 35.0.0. `ANDROID_HOME` or `local.properties` should point at the SDK. The project uses Android Gradle Plugin 8.7.3, `compileSdk 35`, `targetSdk 34` (to avoid unhandled mandatory edge-to-edge in this alpha), `minSdk 29`.

```sh
bash tests/run.sh
gradle --no-daemon :app:assembleDebug :app:lintDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

There is no Gradle wrapper binary bundled; install Gradle 8.9 or use Android Studio with that Gradle distribution. The `android.yml` GitHub Actions workflow installs the tools and uploads the debug APK artifact on a successful build/lint. Upload the project including `.github/` to your own repository and run the workflow. The workflow runs on pushes and uploads the APK.

## Suggested first test

Use the main rear camera, a static dark scene, and the same illumination throughout. Set split view, 3 EV, 85% retention, threshold 0.035 and spatial smoothing 35%. Toggle original/enhanced while keeping exposure fixed (manual mode if supported). For motion, walk a subject through the field or pan past a high-contrast edge. Lower temporal retention and/or motion threshold if you see trails. Compare resolution 640 and 1280 for heat and responsiveness. Use a tripod for static scenes. No special illuminator is assumed. Beware that some night-vision camera IDs enable IR LEDs automatically through firmware; this application does not bypass that policy.

## Limits and validation

- The filter uses per-pixel difference rejection, **not** optical flow, true multi-frame super-resolution, or a neural network. Optional global registration is now available. Moving textures can still ghost, particularly in dark areas where noise and motion are hard to distinguish.
- Exposure gain is applied to approximate inverse-gamma ISP RGB; it is not sensor calibration or physically exact radiance. Clipping, compression, black-level crushing and noise can destroy information before the app receives it. The app cannot recover information that never reached the sensor or was discarded by the ISP.
- Sensor FPS is not processed/display FPS. Frame callbacks may coalesce under load. Measure effective rendered FPS, power and latency on hardware before making performance claims.
- JVM tests cover the scalar tone curve and motion weight maths; they do not test the Android lifecycle, camera HAL, GPU shader execution or snapshot correctness. See DESIGN.md for validation checklist.
- No enhanced video encoding, RAW burst pipeline, autofocus lock, explicit vendor controls or AI model in this alpha.

## References

- Android Camera2: https://developer.android.com/reference/android/hardware/camera2/CameraMetadata#CONTROL_AE_MODE_ON_LOW_LIGHT_BOOST_BRIGHTNESS_PRIORITY
- Android low-light camera guide: https://developer.android.com/media/camera/lowlight
- SurfaceTexture transforms: https://developer.android.com/reference/android/graphics/SurfaceTexture
