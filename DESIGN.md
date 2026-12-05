# Design goals and engineering roadmap

## Objective

Build a transparent, responsive, non-generative low-light Android video camera. Use device-specific sensor controls where accessible and separate capture gain from display gain. Prioritise reproducible visual evidence and useful signal-to-noise improvement over cosmetic brightness. The initial implementation uses ISP RGB because it is widely accessible and fast; investigate RAW/YUV paths only when they improve measured results.

## Processing architecture

Camera2 delivers a SurfaceTexture. The GL renderer copies the current camera frame, honours its transform matrix, filters in two ping-pong history textures and tone maps for the viewfinder. A frame is only accumulated when a new camera buffer is consumed, except when history is explicitly reset to the current frame. Motion rejection reduces history weight when the current pixel differs from the previous estimate. With independent samples and static content, the steady-state exponential average of retention `a` has effective sample count `(1+a)/(1-a)` and ideal SNR gain `10 log10(N_eff)` dB. At 0.85 this is approximately 12.3 effective samples / 10.9 dB, not a measured real-world gain. ISP processing, correlated noise, drift and motion reduce that gain. A larger retention also lengthens lag.

## Priorities for subsequent engineering

1. **Device bring-up.** Build and lint, verify rear and front camera, permission denial, screen rotation, background/foreground cycles, resolution switch, manual/automatic capture metadata, snapshot saving, unsupported hardware boost, and dropped frames. Record OS/build, camera characteristics and GPU capabilities. Check landscape and portrait fit on the handset. Verify IR status externally if using night-vision hardware.
2. **Measurement.** Add processed frame rate, frame-time percentiles, dropped-frame estimates and temperature. Measure temporal variance, contrast-to-noise ratio and retained edge contrast using a static grey card, step chart and moving edges. Compare original and processed streams at matched exposure/gain and display scaling. Record controlled lux levels if instrumentation is available.
3. **Enhanced video.** Add MediaCodec surface encoder with GL/EGL output, monotonic camera timestamps, resolution independent of viewfinder, muxer, pause/resume if feasible, optional microphone permission only when requested, storage checks and crash-safe finalization. Preserve original stream or metadata optionally. This is not implemented yet.
4. **Motion compensation.** Estimate global translation on a reduced luminance image (phase correlation or block matching), reject unreliable registration, then add local flow where hardware budget permits. Warp *history*, not the incoming evidence frame. Handle occlusion and scene cuts. Avoid trusting misregistered history. Provide static tripod and handheld profiles.
5. **Noise model.** Estimate luminance-dependent shot/read noise; improve temporal confidence via robust residuals, variance tracking, and chroma/luma separation. Consider black-level and RAW access where compatible. Avoid fixed thresholds being treated as calibrated.
6. **Non-generative ML.** Benchmark compact illumination estimation (e.g. Zero-DCE-family), lightweight temporally consistent low-light video restoration, and motion-aware denoising on the intended device. Require offline inference, compatible licence/weights and a bypass mode. Compare against the classical baseline for detail retention, flicker, hallucination, latency and thermal throttling. Do not call the current filter AI.
7. **User controls.** Save profiles, allow full parameter exposure, descriptions, diagnostic report export, reliable reset and explicit vendor capability flags. Make safe automatic defaults useful without tuning. Add camera2 physical camera selection only where publicly exposed.

## Acceptance gates

- No crash during repeated camera switching, permission changes and lifecycle cycling.
- No persistent trails in moving-edge tests at the default profile; document limits if they cannot be met.
- Original mode does not use software enhancement, but may still contain vendor ISP processing or hardware boost.
- No claims of improvement without matched-exposure, matched-display comparison. No generated texture presented as sensor detail.
- No network permission in the offline build. No third-party telemetry. Apache-2.0 project licensing; review licences before importing models and other code.
