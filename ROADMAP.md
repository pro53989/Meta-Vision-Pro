# Meta Vision Pro roadmap

## 1. Foundation

- Inspect the connected phone with ADB and provision missing Android tools.
- Build and install the original Tupo Vision APK. Establish a repeatable signing identity and record the verified certificate and package.
- Check Meta AI version, current glasses firmware, toolkit availability, registration, camera permission, camera stream and privacy indicator, audio, and both upstream assistant paths. Reuse existing pairing and stop if a firmware update is required. Document hardware observations before moving to phase 2.

## 2. Bluetooth ring controller

- Detect Bluetooth HID and compatible BLE input. Provide customizable assignments with single press for photograph, double press for video start/stop, and long press for Gemini.
- Verify locked-screen operation within Android's limits. Measure capture latency and optimize reconnection.

## 3. Professional camera

- Build a distinct professional interface inspired by Blackmagic Camera.
- Probe maximum available photo resolution and video bitrate on the device. Preserve original HEVC where available.
- Add live viewfinder, histogram, clipping warnings, software exposure and white balance adjustment, digital zoom, custom LUT import, cinematic presets, and photo/video gallery.
- Investigate sensor controls. Expose native ISO, shutter, aperture, or LOG only if verified. Identify software adjustments as software.

## 4. AI assistant

- Retain Gemini Live and ChatGPT. Add intelligent model switching, custom instructions, conversation memory, offline standby, and usage tracking.
- Add spending controls for the user's $10 monthly Google Cloud credits.

## 5. PC integration

- Transfer original media automatically over wireless to a secure local PC processing server.
- Detect the GPU automatically, show queue and job progress, and return enhanced media to the phone alongside originals.

## 6. AI camera enhancement

| Preset | Processing and export |
| --- | --- |
| Original | Preserve untouched footage. |
| Pro 10-bit | Deband, denoise, reduce compression artifacts, and export 10-bit HEVC or ProRes. |
| AI LOG | Reconstruct HDR, convert color spaces, and support a DaVinci Resolve grading workflow. Label outputs as reconstructed footage and distinguish them from native sensor LOG. |
| Cinema 4K | Restore across frames, enhance detail, upscale, stabilize, and apply cinematic color grading. |

Evaluate FFmpeg, NVIDIA acceleration, Topaz integration where installed, and suitable open-source AI models. Validate outputs while retaining source media.

## 7. Polish

- Refine the professional UI and before/after comparison.
- Verify automatic reconnection, battery optimization, reliable background operation, error recovery, and repeatable APK builds.

Record implementation and device verification in HANDOFF.md as each milestone progresses.
