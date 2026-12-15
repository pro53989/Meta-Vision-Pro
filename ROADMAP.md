# Meta Vision Pro roadmap

## Current priority — native originals and image quality

1. Use the documented DAT standalone Photo API in Developer Mode for high-quality stills. Validate FULL/HIGH image dimensions and transfer reliability at the pinned firmware. Keep stream photo as a quick-capture option.
2. Record video natively using the glasses and import the original through Meta AI and the Android document picker. The documented DAT video path is a live stream. Use it for the assistant, viewfinder, ring actions and convenience clips.
3. Preserve native filenames on PC ingestion and verify copies with SHA-256. Preserve HLG, Rec.2020 and audio payloads. Use separate derivatives and short preview renders.
4. Prioritize temporal denoising, adaptive shadow lift, highlight protection, local contrast, color recovery and debanding over visual polish. Verify same-scene quality with fixed lighting and framing.
5. Compare repeat captures on native Meta, DAT 1.0.1 and the separate DAT 1.1.1 worktree. Request HIGH/30 on DAT and record actual dimensions, FPS, bitrate, dropped frames, audio and color metadata. Keep firmware and rollback checkpoints fixed.
6. Add and validate foreground ring full-photo capture, gallery playback and secure wireless transfer. Retain standard consent and camera indicators.

## Highest-impact follow-up work

The camera branch includes Originals browsing, favorites, batch import, gallery copy, share, direct Workspace selection, an in-app recording exit guard and verified PC return transfers. See HANDOFF.md for checks still needed. Remaining priorities in order:

1. Verify sustained capture on hardware. Test segment playback, dropped frames, thermal load, storage stops, interrupted-file recovery and remote latency.
2. Offer optional synchronized audio with explicit microphone permission, an input meter, mute, drift checks and fallback to video-only. Keep HEVC video unchanged.
3. Simplify native HLG acquisition with Android share-to-import, duplicate detection, batch queues and original metadata checks. Use the physical shutter unless an official API exposes native recording.
4. Add resumable transfers, progress, cancellation, retry and verified backup status. Investigate an authenticated local Wi-Fi bridge that needs no developer debugging.
5. Add recording bookmarks, highlight extraction, burst and interval photos, custom capture profiles and ring feedback. Explore a bounded pre-record buffer only during an explicitly active, indicated preview.
6. Add a battery and storage time estimate, connection diagnostics and a clear indication when the stream stalls. Explore user-controlled preview recovery after short interruptions.
7. Improve monitoring with histogram, focus peaking, preview zoom and LUT comparison. Benchmark memory and power for each overlay.
8. Validate matched low-light, motion and HDR processing with synchronized comparisons. Verify color tags and audio after every export.
9. Add opt-in AI memory, model fallback, usage and budget controls. Preserve local-only workflows.
10. Evaluate background recording, locked-screen remote access and proprietary BLE devices only where Android and the glasses SDK permit them. Preserve privacy indicators.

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
| Original | Verify and preserve byte-identical footage and all audio. |
| Low Light Pro | Temporal denoise, deband, clip-adaptive shadow lift and protected Rec.709 SDR rendering. Evaluate shot-adaptive exposure and color recovery. |
| Cinema HDR | Preserve a Rec.2100 HLG delivery transform for HLG sources and retain audio. |
| Pro LOG | Supply original and explicit input, DaVinci Wide Gamut/Intermediate timeline, and output settings for grading in Resolve. Label any future baked transform as derived. |
| Pro 10-bit | Deband, denoise, reduce compression artifacts, and export 10-bit HEVC or ProRes. |
| AI LOG | Reconstruct HDR, convert color spaces, and support a DaVinci Resolve grading workflow. Label outputs as reconstructed footage and distinguish them from native sensor LOG. |
| Cinema 4K | Aspect-preserving 3840-pixel long-edge derivative. Evaluate detail enhancement and stabilization with same-scene originals. |

Evaluate FFmpeg, NVIDIA acceleration, Topaz integration where installed, and suitable open-source AI models. Validate outputs while retaining source media.

## 7. Polish

- Camera branch implements foreground timed HEVC clips, manual splitting, storage and session limits, a photo timer, persistent monitor controls, preview decoder suspension and six programmable HID button slots. See HANDOFF.md for test boundaries.
- Verify long recording sessions, clip playback continuity, low-memory behavior and paired hardware before release. Evaluate vendor-specific BLE remotes individually.

- Refine the professional UI and before/after comparison.
- Verify automatic reconnection, battery optimization, reliable background operation, error recovery, and repeatable APK builds.

Record implementation and device verification in HANDOFF.md as each milestone progresses.

## Cross-agent checkpoints

Commit and synchronize verified milestones on tracked development branches. Read HANDOFF.md after switching and keep the SDK evaluation isolated. Review public history before pushing and compare the remote SHA to the verified local checkpoint.

## AI Workspace handoff

- Use the Android gallery picker and typed or dictated task instructions. The authorized USB or paired wireless debugging bridge stages an original, manifest, probe metadata, agent proposals, and history in a local job folder.
- Validate authenticated Codex and Antigravity per host. Approve enumerated presets on the phone and return hashed results. Use manual PC handoffs for Topaz Video AI and DaVinci Resolve until their supported scoped integration is verified.
- Test gallery and speech UI, job restart/recovery, constrained Codex on a supported host, and reconnect behavior. Validate full wireless job round trips and address changes with the remembered phone before adding interactive conversations.
