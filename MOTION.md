# Motion and sensor controls (0.2.0-alpha)

## Independent layers

- Rotation: 0/90/180/270 degrees relative to automatic sensor/display rotation, applied to preview and snapshots.
- Sensor pixel mode: Android 12+ UHR default vs maximum-resolution mode, only when the camera advertises a compatible SurfaceTexture stream. The maximum-resolution mode requests the standard Camera2 sensor pixel mode, not a vendor-specific physical binning override. The GPU processing size is capped separately from the requested sensor stream; the actual stream size and reported pixel mode appear in the status. High-resolution readout can reduce FPS, SNR or fail on a particular HAL. Return to default if needed.
- Camera2 EIS/OIS: mutually exclusive off, video EIS, preview EIS (API 33+) and optical OIS. Uses advertised capabilities and session parameters; reports actual capture result modes. Some combinations with low-light boost or maximum-resolution readout may not be supported. No claim that firmware actually performs a particular algorithm.
- Temporal registration: off, translation, similarity, affine. CPU textured block matching on a downsampled 128-pixel-longest-edge image, normalized cross-correlation, subpixel peak fitting, deterministic RANSAC and least squares. History is warped via inverse-sampling coordinates into the current image. Unreliable registration resets history; out-of-bounds history is excluded. Independent per-pixel motion rejection remains active. No optical-flow mesh, homography, rolling-shutter correction or gyroscope fusion yet.
- Software output EIS: separate optional causal path smoothing from the registration estimate; bounded correction using a fixed adjustable crop. If temporal registration is off, EIS estimates similarity motion without applying a history warp. If tracking fails, EIS resets; scene cuts and insufficient texture may cause jumps. GPU readback synchronizes the pipeline and may reduce throughput. Do not combine hardware and software EIS unless testing the interaction intentionally.
- Named profiles: save, replace, load and delete all capture/display/filter/registration settings locally. Unsupported modes fall back when loading on a different camera.

## Tests

JVM tests cover robust model fitting with outliers, synthetic translation with noise, rejection of flat frames, affine inverse and crop bounds. Android compilation/lint via CI. Physical camera tests must verify timing, HAL support, image quality, GPU shader execution and drift on the actual handset.

## Next steps

Pyramidal Lucas-Kanade/feature matching with more robust spatial coverage and adaptive confidence; GPU asynchronous readback; gyro time synchronization, calibrated intrinsics, rolling-shutter-aware EIS; video encoder; UI capability details.
