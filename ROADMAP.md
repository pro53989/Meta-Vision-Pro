# Meta Vision Pro roadmap

## Current priority — native originals and image quality

1. Use the documented DAT standalone Photo API in Developer Mode for high-quality stills. Validate FULL/HIGH image dimensions and transfer reliability at the pinned firmware. Keep stream photo as a quick-capture option.
2. Record video natively using the glasses and import the original through Meta AI and the Android document picker. The documented DAT video path is a live stream. Use it for the assistant, viewfinder, ring actions and convenience clips.
3. Preserve native filenames on PC ingestion and verify copies with SHA-256. Preserve HLG, Rec.2020 and audio payloads. Use separate derivatives and short preview renders.
4. Prioritize temporal denoising, adaptive shadow lift, highlight protection, local contrast, color recovery and debanding over visual polish. Verify same-scene quality with fixed lighting and framing.
5. Compare repeat captures on native Meta, DAT 1.0.1 and the separate DAT 1.1.1 worktree. Request HIGH/30 on DAT and record actual dimensions, FPS, bitrate, dropped frames, audio and color metadata. Keep firmware and rollback checkpoints fixed.
6. Add and validate foreground ring full-photo capture, gallery playback and secure wireless transfer. Retain standard consent and camera indicators.

## Studio camera status and remaining priorities

Camera checkpoint 1c3f7ee includes opt-in phone audio, whistle triggers, thermal and storage guards, limited clip recovery, selected-folder import, paired HTTPS transfers, screen-off recording service, bounded pre-record, phone battery and storage estimates, bookmarks, sequential photos, three profiles, monitor aids, Steady Color and Auto Low Light. See HANDOFF.md for restrictions and measured evidence.

1. Verify real glasses audio offset and drift, long sessions, notification stop, screen lock, heat and recovery after storage or connection interruptions.
2. Test whistle thresholds against ambient noise, ring timing and false triggers. Check Photo sequences at different link speeds.
3. Verify imports from actual Meta exports, direct Wi-Fi transfers on large clips, pairing renewal, retries, progress and cancellation.
4. Benchmark steady color, low-light, stabilization and HLG processing with repeatable scenes. Explore highlight extraction, LUTs, motion-aware correction and manual software grading for stills.
5. Add opt-in AI memory, model fallback, usage and budget controls. Preserve local-only workflows.

## Hands-free and app controls

The camera branch now supports explicitly armed camera and microphone standby, offline one-whistle video and two-whistle camera-off commands, a mic-only test, Android input selection, notification controls, haptics and a time limit. Test sustained locked-screen behavior, noise rejection, interruptions and Bluetooth recovery. Camera consent, notification and glasses indicators remain mandatory. An armed session can wait for the glasses to return and rebuild the pre-record cache from the new stream. It requires a visible app to arm again after the session ends. An active DAT stream pause is respected until the glasses resume it. Compatible Android HID remotes can open preview from the camera screen.

Hands-free also offers opt-in mic-only standby. It opens the camera on a single whistle or Record, saves a silent clip, and turns the camera off after stop. Two quick whistles finalize the current clip and switch the session to mic-only standby. A subsequent single whistle starts a fresh clip. The pre-record buffer begins only in continuous preview modes. Measure startup and LED timing across repeated cold captures and screen lock. Automatic mic-only standby can arm on app launch and listen in the background until stopped. Check task removal, prolonged screen-off use and Bluetooth recovery.

Settings includes app-wide themes, density, accents, type scale, shortcut visibility, library order, assistant controls and diagnostics. Manage storage reports local media usage and protects workspace files and unfinished captures. Test Trash, restoration and permanent deletion with disposable fixtures only.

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

### Local finishing presets

Studio Finish retains resolution and source color. Studio 4K extends the long edge to 3840 pixels while preserving aspect ratio. Studio SDR delivers Rec.709 and tone-maps HLG input. The two HDR-aware Studio presets preserve HLG when the source declares it. Sharpening and denoising should be evaluated against the original before release. The output preserves source audio and stores a separate video.

### Local neural restoration

For heavily compressed SDR video, the camera branch offers Topaz Proteus, SeedVR2, and a two-pass Topaz to SeedVR2 preset. The two-pass workflow uses a 2× ProRes intermediate, temporal SeedVR2 refinement at the intermediate resolution, and a separate 4K export. SeedVR2 uses the official ComfyUI core model and bounded frame groups with overlapping context. Compare facial texture, moving edges and flicker before choosing a restoration preset. Verify pass progress and ETA through AI Workspace.

## 7. Polish

- Originals offers direct gallery import, rotation-aware video details and original/processed playback at a shared position. The PC finishing shortcut considers source color tags and available tools. Topaz Proteus is suggested for tagged Rec.709 SDR, and Studio 4K for HLG.
- Pre-record keeps up to five minutes within 32 MiB. Eligible phones can opt into up to ten minutes within 64 MiB. Display the actual available time. The buffer requires an active DAT stream, starts at a keyframe and excludes audio.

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
