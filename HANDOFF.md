# Meta Vision Pro development log and handoff

## Active objective

Prioritize native originals, verified standalone photos, and measurable low-light improvement. Keep DAT 1.1.1 isolated.

## Git state

- Development branches: ai/codex/baseline, ai/codex/camera, ai/codex/dat-1.1.1
- Pinned upstream baseline: 8e1355459b8dd726c183edd8f681b93d5f2d2eea from https://github.com/KeonyRus/tupo_vision
- Use git rev-parse HEAD and git status -sb for the current checkout. Verify all three branch tips against origin with git ls-remote. The rollback tag is rollback/working-dat-1.0.1.

## File Ownership & Locks

### Currently Locked

- None.

## 2026-12-09 — Codex baseline

- Built upstream assembleDebug with JDK 17.0.20.1, Gradle 8.14.1, Android SDK and Build Tools 36, and Meta DAT 1.0.1. Android tools were already present. The wrapper fetched Gradle. Native library stripping was skipped for some libraries; packaging succeeded.
- lintDebug passed with Gradle deprecation warnings. testDebugUnitTest reported NO-SOURCE.
- ADB 37.0.1 initially saw no device. After USB debugging authorization, ADB identified ASUS test phone on Android 15 / API 35 and verified Meta AI 300.0.0.34.163. Windows detected an NVIDIA GeForce RTX 5070 Ti with driver 617.14.
- Rebuilt using a dedicated project signing key. apksigner verified the APK, adb install succeeded, and am start -W reported a successful cold launch of MainActivity. A second adb install -r succeeded.
- Package com.keonyrus.tupovision, version 0.1.0, versionCode 1. APK SHA-256 4368A461A965CCEA46F53F2AEE02F57FA6BDF5A7DFEDFAF965FD512F6CA6A84C. Certificate SHA-256 70745f60d0c82f2b63a11e0a5e85107c76b697ee11b92b459bf10a70b43d00f4.
- Compatibility remains a hardware test. Meta's version matrix at https://wearables.developer.meta.com/docs/develop/dat/version-dependencies/ required login. Upstream declares DAT 1.0.1. The user supplied firmware 130.0.0.221.460; confirm it in Meta AI. No firmware update was initiated.
- Pending: Meta AI Developer Mode and glasses toolkit status, permissions, registration, stream frames and privacy indicator, audio, ChatGPT and Gemini Live. Account consent and physical observation may require the owner.
- Changed project files: AGENTS.md, ROADMAP.md, SPEC.md, HANDOFF.md, .gitignore. The upstream app source and MIT license remain intact.

## 2026-12-09 — DAT session and installation investigation

- User confirmed Tupo Vision registers and connects. ADB confirmed the existing APK hash and Meta AI logs reported glasses release 130.0.0.221.460. No firmware or baseline APK change.
- Original DAT logs: 13:10:09 registration attestation TOKEN_NOT_CONFIGURED, then at 13:10:16 Android delivered ACTIVITY_RESULT and resumed the same MainActivity instance, a ComponentActivity. DAT registration preferences wrote is_dev_mode=true at 13:10:16. Evidence supports successful result delivery and persistence. The baseline does not log the live Wearables.isDevMode value or DeviceCompatibility. The Meta AI Bluetooth connection state is a separate signal.
- At 13:14:00 the camera permission check timed out. Another activity result returned at 13:14:07, followed approximately 120 ms later by START_ERROR_DAT_APP_ON_THE_GLASSES_UPDATE_REQUIRED. Cold-restarted Tupo Vision without clearing data. No post-restart session result captured yet.
- The glasses row in Meta AI Developer Mode offered DAT Install. Meta AI logcat recorded DevModeAppInstallerService version query failures due to disconnect/RSM lease at 13:17:51 and 13:19:40, and explicit device disconnections during attempted installation at 13:19:21, 13:20:00 and 13:20:47. Companion logs continued to cycle connected/disconnected roughly every 15 seconds even with the hinge open. Force-stopped and relaunched Meta AI without resetting data. This establishes the current toolkit installation blocker. Confirm its role in the original session failure by retrying after successful installation.
- Reviewed Meta issues https://github.com/meta/meta-wearables-dat-android/issues/223 and https://github.com/meta/meta-wearables-dat-android/issues/197. Meta documents separate DAT installation under Developer Mode, delayed registration result, and one developer app slot. Avoid destructive clear-storage or unpairing while registration persists and the current failure is the DAT install.
- Built and installed official CameraAccess from Meta commit f4371bc9f90249d51eb07d7f8a61e8d829294f16 with DAT 1.0.1 and Developer Mode placeholders 0, then installed a logging-only build that records runtime Developer Mode, DeviceCompatibility, link state and session errors. Checkout is under %LOCALAPPDATA%\MetaVisionPro\meta-wearables-dat-android, separate from Tupo Vision. CameraAccess is installed under com.meta.wearable.dat.externalsampleapps.cameraaccess. Its Developer Mode consent and camera test are pending. Finish the Tupo Vision comparison first since sample registration can take over the developer app slot. Restore Tupo Vision registration via normal Disconnect and Link if the sample displaces it.
- Modified project file: HANDOFF.md. Tupo Vision source, signing, app data, SDK version and pairing were preserved.

## Repeatable local APK signing

The PKCS#12 key and its Windows DPAPI-protected password are under %LOCALAPPDATA%\MetaVisionPro\signing. The password is bound to the current Windows user and machine. Preserve the key and retain protected recovery access before moving builds to another machine. Use the upstream application ID and reuse the signing certificate for each update. For future releases use a version code at least as high as the installed build via the upstream GITHUB_RUN_NUMBER input.

```powershell
$signingDir = Join-Path $env:LOCALAPPDATA 'MetaVisionPro\signing'
$env:SIGNING_KEYSTORE_FILE = Join-Path $signingDir 'tupovision.p12'
$password = Get-Content (Join-Path $signingDir 'password.dpapi') | ConvertTo-SecureString
$env:SIGNING_KEYSTORE_PASSWORD = [pscredential]::new('tupovision', $password).GetNetworkCredential().Password
$env:SIGNING_KEY_ALIAS = 'tupovision'
try {
    .\gradlew.bat assembleDebug --console=plain
    if ($LASTEXITCODE -ne 0) { throw 'APK build failed' }
} finally {
    Remove-Item Env:SIGNING_KEYSTORE_FILE, Env:SIGNING_KEYSTORE_PASSWORD, Env:SIGNING_KEY_ALIAS
}
$apk = 'app\build\outputs\apk\debug\app-debug.apk'
& "$env:LOCALAPPDATA\Android\Sdk\build-tools\36.0.0\apksigner.bat" verify --print-certs $apk
```

Compare the certificate SHA-256 above before using adb install -r. The upstream published APK uses a different certificate. Preserve user data if an installed package has a signing conflict.

## 2026-12-09 — Working hardware, camera, and SDK comparison

- Owner reported Developer Mode verification, DAT install, and Tupo Vision working. ADB reconfirmed ASUS test phone on Android 15, Meta AI 300.0.0.34.163, firmware 130.0.0.221.460, persisted Developer Mode true, REGISTERED with one device, and runtime Wearables.isDevMode=true at standalone session start. Exact glasses-side DAT package version and physical indicator observation remain unrecorded.
- Backed up the original signed APK both from disk and directly from the phone under %LOCALAPPDATA%\MetaVisionPro\backups. The two copies match the baseline SHA-256 above. Keep tupovision signing identity and use adb install -r with tupo-vision-phone-verified.apk for rollback. Baseline Git tag: rollback/working-dat-1.0.1.
- Main camera branch keeps DAT 1.0.1. Added standalone camera screen and same-app registration/consent, surface preview, SDK resolution and FPS requests, observed resolution/FPS and session payload bitrate, original SDK HEIC or lossless PNG fallback, and video-only HEVC-to-MP4 remux. DAT sessions stop when the camera leaves the foreground. Camera and assistant sessions are mutually exclusive. No privacy settings or firmware changed.
- Hardware capture on 1.0.1: HIGH / 15 requested gave 720 x 1280, approximately 15 fps. Captured a 120105-byte HEIC and a 34-frame HEVC clip. ffprobe video metadata: 472474 b/s, 2.2664 s, Main 8-bit/BT.709. FFmpeg decoded it without errors.
- Separate DAT 1.1.1 branch and worktree: Meta release ac96bd4 documents the 500 kbps cap fix. Signed build and lint passed. Installed in-place, initial session hit SERVICE_LOST and timed out; retry streamed and recorded 82 frames, 720 x 1280, ~15 fps, 751005 b/s, 5.466 s, Main 8-bit/BT.709. FFmpeg decoded without errors. Test firmware remained 130.0.0.221.460. Restored the signed DAT 1.0.1 camera build with adb install -r. Final framing/staging revision built, passed lint, installed, and cold-launched. A follow-up MEDIUM / 30 request reached the permission flow but was declined, so capture at that setting remains unverified.
- Compared to an existing Meta AI-exported phone clip: 1392 x 1856, ~30 fps, 14440142 b/s, HEVC Main 10, BT.2020/HLG, AAC. This is a metadata comparison from a different scene/date, not a controlled image-quality benchmark. Wait for matched native export to tighten comparison.
- Ring input: binds a key from an Android external HID device, persists its device descriptor and single/double/hold mappings, defaults to Photo/Record/Gemini. Foreground only. Physical ring behavior, proprietary BLE GATT profiles, lock-screen input, and Gemini hot handoff are untested.
- PC: tools/media_benchmark.py imports finished originals over ADB, compares FFprobe metadata, and writes a separate Pro 10-bit derivative with denoise/deband and NVENC when available. USB import and RTX 5070 Ti HEVC Main 10 export passed. Wireless transport, server, processing queue and return-to-phone workflow remain pending.
- Modified project paths: SPEC.md, HANDOFF.md, app/src/main/java/com/keonyrus/tupovision/{MainActivity,Engine,CameraMode,HevcOutput,RingControls}.kt, tools/media_benchmark.py. No active file locks.

## 2026-12-09 — Native capture strategy and color pipeline

- Meta's official DAT documentation describes stream recording and experimental standalone Photo FULL/HIGH. It documents HIGH as 720 x 1280 and 30 as the largest listed FPS request. No public API to trigger the native video recorder was found. See https://github.com/meta/meta-wearables-dat-android/discussions/63 and https://github.com/meta/meta-wearables-dat-android/blob/main/.cursor/rules/camera-streaming.mdc.
- Developer Mode standalone Photo succeeded on DAT 1.0.1 at 3024 x 4032 HEIC, 1303127 bytes, about 26 s from request to delivery on the successful attempt. Initial capture reached transfer but lost the device. Full-photo action requires an idle camera and is available as a foreground ring assignment. Physical ring remains untested.
- Replaced automatic permission-prompt fallback with error reporting. Camera SDK check failures surface their description. A non-granted result offers separate explicit consent. After a successful check both HIGH/30 tests ran without a repeat consent prompt.
- Verified HIGH/30 clips at 720 x 1280 on the existing firmware: DAT 1.0.1 averaged 29.90 fps and 500882 b/s over 12.94 s; DAT 1.1.1 averaged 30.00 fps and 747134 b/s over 8.17 s. FFmpeg decoded both. Native Meta session exports were 1552 x 2080 / 30.00 fps / 10300053 b/s and 1280 x 1712 / 30.01 fps / 10284728 b/s. The earlier native reference was 1392 x 1856 / ~30 fps / 14440142 b/s. Native exports carry Main 10 Rec.2020/HLG and AAC. Same framing and lighting were not independently verified. Do not treat these as a controlled quality ranking.
- Android document picker imported the 1552 x 2080 Meta export, USB ingest returned SHA-256 dfc88944dcac822f6de4cbf9186cce697b619717052a67fb4368a74cf83a7fe6, equal to the source. Originals library lists recent files with document-provider export. Gallery playback, wireless transport and physical ring validation remain pending.
- TextureView preview offers brightness, gamma, shadows, highlights, contrast, saturation and white balance using an Android 13+ display shader. Adjusting brightness during a live stream caused no app crash. Visual calibration remains pending. The encoder receives DAT HEVC independently of this shader.
- tools/media_benchmark.py offers import-native and render presets original, low-light-pro, cinema-hdr, pro-log and cinema-4k. Use render PRESET SOURCE DIRECTORY --preview for an up-to-eight-second derivative. PC tests on native HLG verified SHA-preserved Original, Vulkan libplacebo and NVENC Main 10, matching AAC payload on the short full-length source, explicit Rec.709 SDR for Low Light Pro, and Rec.2100 HLG for Cinema HDR and aspect-preserving 4K (2866 x 3840 for the benchmark clip). Low Light Pro uses temporal denoise, deband, dynamic peak mapping, local contrast recovery, and bounded clip-level shadow lift and chroma adjustment. Shot-by-shot exposure tuning and quality evaluation on controlled low-light material remain pending. Pro LOG creates a byte-identical source and Resolve color management recipe, not rendered LOG. See https://documents.blackmagicdesign.com/UserManuals/DaVinci-Resolve-20-Colorist-Guide.pdf.
- Restored the signed DAT 1.0.1 development APK after testing the SDK branch. Original rollback tag and APK unchanged. Additional pre-strategy camera APK backed up under %LOCALAPPDATA%\MetaVisionPro\backups\tupo-vision-camera-ef8bbe1.apk. PC artifacts under %LOCALAPPDATA%\MetaVisionPro\bench.
- Modified project files: AGENTS.md, SPEC.md, ROADMAP.md, HANDOFF.md, tools/media_benchmark.py, app/src/main/java/com/keonyrus/tupovision/{CameraMode,MainActivity,NativeMedia,PreviewGrade,RingControls}.kt. assembleDebug and lintDebug passed.

## 2026-12-09 — Permissions and GitHub audit

- Effective policy in this desktop chat was approval_policy=never with unrestricted filesystem and network access. The user-level Codex config separately declares danger-full-access and on-request. Another session can use different effective settings. No project-level escalation requests were found and this audit used routine, non-elevated commands. Reuse authorized access for ADB, builds, device tests, Git, FFmpeg, Topaz and Resolve where available. Preserve independent device and app consent.
- Prior prompts observed in this project included Android USB debugging authorization, physical unlock steps, and Meta AI camera consent. The standalone camera's repeated consent fallback was corrected in 8b8a504. No Codex approval dialog appeared during this audit.
- Read-only GitHub check found only main at 8e13554 on the user's fork. The local development branches and rollback tag were absent there. The local origin points to KeonyRus/tupo_vision. Use the user's fork as the explicit destination if publication is requested. No remote refs were changed in this audit.

## 2026-12-09 — Public synchronization preparation

- origin is the Meta Vision Pro fork; upstream is KeonyRus/tupo_vision. Shared documents apply across baseline, camera and isolated DAT 1.1.1 checkouts.
- Audited unpublished history. Replaced personal commit email with the account's GitHub noreply address and generalized local paths and the phone model in historical handoffs. Kept a verified local bundle and private refs containing the pre-public checkpoints. The public rollback tag points to the equivalent sanitized baseline. The verified rollback APK was preserved and its SHA-256 still matches the baseline.
- The upstream debug keystore appeared in old commits already reachable from the public fork's main. No signing artifact, media, API key, authentication token or new private device identifier was found in the outgoing changes. Firmware and camera safeguards remain unchanged.
- Resume with a clean checkout of the intended development branch and git pull --ff-only. A verified milestone ends with an audit and explicit push to origin followed by remote SHA verification. Keep the rollback APK, private bundle, test media and signing credentials local.

## 2026-12-09 — Published checkpoints and benchmark workflow

- Published the three audited development branches and rollback tag to origin. Configured branch tracking. Remote refs matched local refs after push; main remained at upstream commit 8e13554.
- Camera branch now supports python tools/media_benchmark.py benchmark NATIVE.mp4 DAT_1_0_1.mp4 DAT_1_1_1.mp4. It reports each clip's dimensions, rate, color tags, bitrate, audio and SHA-256 and rejects duplicate inputs. Verified with the existing three hardware recordings. The next capture milestone is a controlled matched low-light scene. No new recording was made during synchronization.

## 2026-12-09 — AI Workspace USB handoff

- Android: AI Workspace on the home screen opens the system photo/video picker, accepts typed or platform-dictated instructions, queues the gallery original, lists retained jobs, displays phase and agent availability, and accepts explicit processing approval. Returned files are verified by SHA-256 before document-picker export.
- PC: from the camera checkout run python tools/agent_workspace.py doctor and python tools/agent_workspace.py watch. Run a single bridge with an authorized USB phone. Default local job root is %LOCALAPPDATA%\MetaVisionPro\jobs. For multiple devices pass --serial locally. The bridge stores TASK.md, task.json, metadata.json, history.jsonl, status.json, proposals, processed request markers and separate results. An interrupted operation is recorded so a new request can retry.
- Agent adapters use Codex CLI and Antigravity CLI with installed authentication. On this Windows host both logins were detected, but the restrictive Codex profile was rejected by the Windows sandbox and dispatch remains disabled. Antigravity successfully planned a synthetic job with file, command, MCP and web actions denied. Only typed/dictated task text, metadata and prior handoff summaries go to the selected provider. Run approved presets through the local Python/FFmpeg broker.
- Topaz Video AI and Resolve were detected. For a manual handoff use python tools/agent_workspace.py open-tool --job ID --tool "DaVinci Resolve" or "Topaz Video AI", export a result into that job folder, then use python tools/agent_workspace.py return-media --job ID --media PATH. These are owner-operated UI workflows, not agent-controlled editor integrations.
- Verified synthetic USB round trip through the real phone app-private storage: original import, authenticated Antigravity plan, explicit approval request, result returned to phone with an identical SHA-256, and repeated polling did not rerun the request. Deleted only the synthetic phone job afterward. Gallery, speech and Save result UI still need hands-on verification. Background-launch policy blocked leaving a hidden watcher running. Use the foreground watch command when processing jobs.
- Modified: .gitignore, AGENTS.md, SPEC.md, ROADMAP.md, HANDOFF.md, app/src/main/java/com/keonyrus/tupovision/{MainActivity,AgentWorkspace}.kt, tools/{agent_workspace,media_benchmark}.py. Firmware, privacy settings, original media and rollback tag/APK preserved.

## 2026-12-15 — Local media review and processing

- Camera Originals library browses the full saved list and previews supported photos and videos before export.
- Completed AI Workspace jobs offer a source/result review with separate playback. Selected presets can run locally through the USB bridge after explicit phone confirmation. The bridge advertises and validates its supported presets.
- Signed debug build and Android lint passed. Exercised direct preset dispatch, unsupported presets, stale agent approvals, original return, and duplicate-request handling using synthetic bridge inputs. In-app playback and complete preset flow still require a device check.
- Modified HANDOFF.md, app/src/main/java/com/keonyrus/tupovision/{AgentWorkspace,CameraMode,MediaReview}.kt and tools/agent_workspace.py. No changes to firmware, capture consent, rollback artifacts or media originals.

## 2026-12-15 — Camera controls and recording continuity

Camera code checkpoint 2ffb791 on ai/codex/camera only. DAT remains 1.0.1. Changes cover CameraMode, CameraOptions, HevcOutput, AnnexBHeaders, CapturePolicy, PreviewGrade, MainActivity, RemoteGesture, RingControls and CaptureTest. JUnit 4.13.2 is test-only.

- Capture saves quality, FPS, clip duration, rollover, session limit, storage reserve, preview photo delay and keep-awake preferences. One file is the default. To segment, choose a duration and enable Continuous clips. Manual Split and automatic rollover wait for an incoming keyframe. Recording stays foreground and video-only. Stop, session loss, low storage and 15 seconds without recordable frames end recording. Never erase older clips. No automatic restart after loss of permission.
- Monitor includes composition guides, stats, optional decoder suspension while recording and Android 13+ highlight stripes, grade presets, manual sliders and comparison. Adjustments are display-only. Frame data uses a reusable session buffer.
- Remote supports six external Android key bindings with single, double and hold actions, test mode and adjustable thresholds. Set Double to Off for instant release. System-reserved keys, touch emulation and proprietary BLE protocols may not deliver usable events. No global input interception.
- Design references include Open Camera https://opencamera.org.uk/help.html for timed clip restarts and Blackmagic Camera https://www.blackmagicdesign.com/products/blackmagiccamera for framing guides and recording status.
- Verified offline assembleDebug testDebugUnitTest lintDebug on JDK 17 / Gradle 8.14.1. Six tests passed, lint reported 0 errors and 36 warnings. Existing signing certificate verified. Synthetic FFmpeg HEVC test used 320 frames at 10 fps, 20-frame closed GOP, no B frames. The production parser matched all 16 FFprobe keyframes. A 15 s policy split the elementary stream at 16 s and both decoded segments together matched the input frames byte for byte. This exercises parsing and timing only.
- No USB device in ADB. Local API 37 emulator exited before connection without hardware acceleration. APK installation, UI layout, shader rendering, Android MP4 rollover, battery/RAM, remote hardware and long-session reliability remain unverified. Firmware, media, consent and rollback unchanged.

## 2026-12-15 — Vanta Lens

- Android display name is Vanta Lens on ai/codex/camera at 1036604. The project and repository remain Meta Vision Pro. Kept the application ID, signing identity, callback scheme, upstream attribution and MIT license. New adaptive launcher and notification icons, graphite/lime dashboard, connection status and standby viewfinder. Updated the Android manifest, resources, LensDesign, MainActivity, CameraMode, KeepAliveService and ChatGptAuth.
- Full offline rebuild, six tests, lint (36 warnings, no errors), package label and signer checks passed. ADB initially showed an authorized phone, then USB writes failed during streamed install and the first chunked retry. The subsequent wireless installation is documented below. No changes to firmware or consent.

## 2026-12-15 — Wireless installation verified

- Used the already authorized Android wireless debugging connection to install the signed 1036604 build in place with adb install -r on the ROG Phone 9. The installed base APK SHA-256 matched the signed artifact. Android reported a successful cold launch and the launcher recognized Vanta Lens. Removed the empty staging directory from the failed USB attempt. No uninstall or data clearing.
- The lock screen prevented visual inspection. Verify home and camera standby when unlocked. Future sessions can discover the paired TLS service with adb mdns services, confirm the target model and use an explicit device selector. Keep network addresses and device IDs local.

## 2026-12-15 — Easier connection, camera checkpoint 00bd63d

- Engine, MainActivity, LensDesign and CameraMode now separate Bluetooth from microphone setup, show the next setup action, support a deliberate one-tap preview, retry SDK initialization after failure and confirm unlinking. The normal camera setup route stays idle.
- AgentWorkspace displays the PC heartbeat, expiring after 30 seconds. tools/agent_workspace.py and phone_link.py remember a selected phone by local fingerprint and reconnect over an authorized wireless debugging TLS service or USB. The phone was saved on this PC. Double-click the local Vanta Lens Bridge desktop shortcut or run python tools/agent_workspace.py watch from the camera branch. Leave that window open. No persistent service was installed.
- For a new PC, pair Android Wireless debugging first or authorize USB, then run python tools/agent_workspace.py remember with the intended device selected. Use --serial for multiple devices. The connect command verifies the link without starting the worker. Keep the PC and phone on the same Wi-Fi with Wireless debugging enabled for wireless use.
- Verified a deliberate Wi-Fi disconnect and rediscovery on the phone, signed in-place update, matching APK hash, successful cold launch, heartbeat refresh and duplicate watcher protection. Stopped the test watcher. Full offline build and lint passed with 36 warnings, six Android JVM tests passed and four tools/test_phone_link.py tests passed. The phone was locked for this install. Check shortcut and preview UI, real glasses reconnection, wireless jobs and changed-port discovery next.

## 2026-12-15 — Originals and verified transfers, camera checkpoint 6622586

- Home opens Originals. Added lazy thumbnails, favorites, filters, media size, video details, multi-file native import, SHA-256 checked gallery save, read-only sharing and direct selection in AI Workspace. No automatic sharing or processing. Camera asks before in-app back or close during recording. Android backgrounding still stops capture. Photo/import writes are staged. Nonempty failed MP4s remain private as partial files and may be unplayable.
- Fixed Windows ADB send truncation at binary 0x1A. A 53,848-byte synthetic MP4 previously became 810 bytes despite a successful exit. The PC bridge now streams base64, checks the decoded SHA-256 and only then replaces the result. Restart an older bridge to use the new sender. No change to original encodings.
- Signed offline rebuild, lint (38 warnings, no errors), nine Android JVM and six Python tests passed. Wireless installation and installed APK hash verified. Checked home and Originals listing on phone. Verified synthetic wireless job ingest and original return byte for byte, plus 2,097,155-byte binary and JSON round trips. Removed test phone files. No personal media was shared or submitted.
- Remaining device checks include gallery filter behavior, thumbnail appearance, favorites persistence, MediaStore save, share sheet, direct Workspace selection, multi-import, exit guard and physical capture. UI focus changed during testing. The synthetic job used the bridge directly. The end-to-end Android UI workflow is still unverified.

## 2026-12-15 — Studio camera checkpoint 1c3f7ee

On ai/codex/camera, updated Android capture and media screens, muxer, microphone, foreground service, native import, direct Wi-Fi, preview grading and ring actions. Added StudioTest, StudioProbe, tools/probe_fixture.py, tools/lens_wifi.py, tools/test_lens_wifi.py and two presets in tools/media_benchmark.py. No change to the DAT dependency, firmware, privacy indicators, upstream license or rollback.

### Using this build

- Camera opens idle. Preview starts the approved DAT stream. Full photo uses an idle session. Capture opens Video, Photo, Sound and Profiles. Remote can assign Bookmark. Mark records a clip-relative time, listed during review.
- In Sound, test a sharp, short whistle in visible preview. Detection uses local 16 kHz microphone blocks, a narrow tone between roughly 1.1 and 3.9 kHz lasting 100–640 ms, release detection and cooldown. Other high tones can trigger capture. Choose Start / stop video or Photo / stop video. The detector and saved mono AAC are separate opt-ins. Positive audio delay shifts microphone samples later relative to the first received keyframe. Real camera latency varies.
- Silent pre-record caches at most 8 MiB during preview. Actual duration depends on bitrate and keyframe spacing. Screen-off continuation is opt-in for a recording started in the visible app, with a foreground service, active notification and Stop action. No automatic restart after connection loss. Force close, OS limits and Meta policies can end capture. Recovery only promotes abandoned MP4s with an accessible video track and initial sync sample. Incomplete files remain private.
- Native import can watch a single user-selected folder on resume. Choose the folder containing exported Meta media. No access to Meta private storage. New copies are hashed and indexed. No automatic uploads.
- Monitor offers zoom, sampled histogram, peaking, zebra and Steady color & exposure. Reset reference while framed on a stable subject. The preview software approximates a reference using bounded RGB gains. Inspected public DAT 1.0.1 camera, stream and configuration classes. They expose no true ISO, shutter or white balance lock.
- Open the Vanta Lens Wi-Fi desktop shortcut or python tools/lens_wifi.py and keep it open. Select Originals, a file and Direct Wi-Fi. Backup, Steady Color, Auto Low Light and Low Light Pro run without ADB. Steady Color uses 6 Hz analysis, bounded temporal RGB correction and scene reset. It is best for consistent framing. HDR delivery preserves HLG tags for recognized sources. Auto Low Light checks the opening eight seconds and returns bright footage untouched or an SDR low-light derivative. Ambiguous input color tags are rejected for grading. Originals are backed up to the local receiver directory before processing.
- Pairing is already provisioned locally for the test phone. The HTTPS receiver uses a private LAN IP, a locally generated certificate trusted by the paired client and a bearer secret. Keep %LOCALAPPDATA%/MetaVisionPro/wifi private. The certificate lasts one year and includes the configured PC address. If that changes, use a fresh private root and python tools/lens_wifi.py --root ROOT --pair PRIVATE_IP, transfer only pair.json privately, import via Pair with trusted PC file, and start the receiver using the same root. Never commit credentials. No firewall rule, auto-start or permanent listener was added. Vanta Lens Bridge is still the separate ADB agent workflow.

### Verification

- Signed offline build and installed SHA-256 matched. 13 Android JVM tests, seven Python tests and lint passed (48 warnings, no errors). Observed the new camera screen, tabs and whistle Off control on the ROG Phone 9.
- Android StudioProbe consumed generated test video and AAC without using the real mic or camera. It compiled the shader, muxed a 3 s clip (45 HEVC frames and 48 AAC packets), produced a 2 s clip with 1 s pre-roll and a 1 s rollover clip. FFmpeg decoded the muxed test file. Verified a paired HTTPS backup and processed HLG return with audio on the phone. Removed the test package and generated fixtures. ADB remained connected for instrumentation, while the media used HTTPS.
- Synthetic six-second SDR and HLG flat scenes with changing RGB intensity showed about 60% lower mean channel standard deviation after Steady Color. This is a controlled signal test only. Auto Low Light preserved bright test input and rendered dark test input. StudioProbe fixture format is generated by python tools/probe_fixture.py OUTPUT. Stage as cache/studio-probe/synthetic.bin in private app storage. The optional wifi=yes probe also accepts a generated test-hlg.mp4. Run only with generated fixtures and clean the probe cache between runs.

## 2026-12-15 — Hands-free and storage checkpoint 9f4ff00

- The Android camera branch adds an explicitly armed hands-free session, short-whistle recognition and an offline mic-only test. Choose Hands-free on Home, use Test mic, then Finish test and Arm. Wait for Ready. Single whistle toggles recording and a double takes one preview photo without requesting a full-resolution session. Single detection allows a short gap for the second whistle. Soundtrack recording is independent. Recognition uses a general tuned band, timing and level rules. It does not authenticate a person.
- Android audio routing can prefer phone, try the glasses or require Bluetooth. Always check the active route, since some devices only identify themselves as a generic Bluetooth mic. The last live test used Bluetooth required. Arm holds an indicated DAT stream plus a mic foreground service. Background mode releases the preview decoder. Notifications offer video, photo and end session. Time limit defaults to 30 minutes. Stop or disconnection disarms capture. No permanent listener, boot receiver, silent camera restart or privacy changes. A short tone or unrelated whistle can still trigger a command.
- New glasses logo, dashboard, storage and app settings. Appearance includes dark, light, system, OLED black, five accents, text size, layout density and shortcut toggles. Storage reports originals, processed copies, workspace, unfinished media and trash. Workspace and partials are protected. Only explicitly confirmed permanent deletion of trashed local files frees space. Gallery and PC copies are outside its scope. Android app identity, credentials and firmware remain unchanged.
- Full signed build and installed hash verified on the ROG Phone 9. 20 JVM tests passed including gesture timing, rejection, file conflicts and trash restore tests. Lint passed with 51 warnings. Local audio replay found seven singles and four doubles at normal sensitivity. Source audio and device information stayed out of Git. The Bluetooth mic test reported a double. Simultaneous Bluetooth voice input and active glasses preview were observed at 720 × 1280 around 15 fps, with a foreground notification. Four MP4s and one HEIC appeared during the test. Do not attribute every output to a specific gesture without further evidence. Verified the new home and storage categories on device. Storage tests used disposable JVM fixtures only. No existing recordings were removed.
- During two screen-off checks the phone woke again within about two seconds. A sustained locked-screen capture and locked-screen HID access have not been verified. Current ring bindings still require Android to deliver key events to the camera activity. No universal background HID claim.

## 2026-12-15 — Pre-record and armed reconnection, camera checkpoint 9429b6c

- Pre-record now offers up to five minutes of silent DAT HEVC within 32 MiB of compressed payload. It runs during an active DAT preview or armed session and starts output at a keyframe. The viewfinder shows actual available time. REC includes the cache before continuing with live frames. Recording a microphone soundtrack disables pre-record. Device instrumentation used generated HEVC, measured 29.933 seconds in the cache, then wrote a 33-second, 495-frame MP4. FFmpeg decoded it cleanly. The five-minute cap was exercised by a JVM test at an equivalent of roughly 0.5 Mb/s, with up to one keyframe interval of trimming.
- An explicit Hands-free arm starts the foreground service while the activity is visible. The mode continues on app Home and with the activity in the Android background. With reconnect enabled, it waits for the linked glasses, finalizes the clip on disconnect and attempts a new stream without starting a recording. The microphone is released while waiting. Consent, explicit stop, service loss, timeout and thermal limits can end the session. Reopen and arm after process exit. No boot auto-start.
- Verified live Bluetooth mic and DAT video together, and service plus frames on Android Home. The service stopped on the first case test. Updated error recovery for camera and mic failures after a successful link and installed the signed fix. The complete close/reopen case cycle and long locked-screen use with the fix remain unverified.
- Storage shows phone volume available and total capacity alongside Vanta Lens file usage. Camera defaults to DAT High / 30 fps when no FPS has been set. Existing selections are preserved and the Video panel offers a one-tap max preset. The camera keeps the received compressed HEVC. Prior device tests measured 720 × 1280 around 0.50 Mb/s on DAT 1.0.1 and 0.75 Mb/s on the isolated DAT 1.1.1 branch. Native exports had higher resolution and bitrate plus 10-bit HLG and AAC. Native capture via the glasses button and untouched import remain the max-quality path. The live app keeps its verified DAT dependency.
- Signed build, 21 JVM tests, Android probe, lint and in-place phone install verified. No firmware or privacy indicator changes.

## 2026-12-15 — Native capture handoff and Studio finishing, camera checkpoint 5b53b3a

- Armed Hands-free offers Pause for Meta in the camera and notification. This saves any active Vanta take, releases the DAT stream and microphone and discards the transient pre-record buffer. Resume Vanta reopens the stream inside the same armed session. The app does not intercept the physical glasses button. On the ROG Phone 9, 720 × 1280 DAT frames continued during the first button-check window. The owner reported a short press, and no new clip had reached Vanta or the Android gallery. Media on the glasses requires Meta import, so this did not establish coexistence or a lack of native capture. Verified that Pause for Meta stopped incoming DAT frames while the foreground service stayed active.
- Finish on PC · 4K is available from a selected video in Originals with the local HTTPS Vanta Lens Wi-Fi receiver running, and from AI Workspace with the updated Vanta Lens Bridge. Workspace queues a preset-only job with no AI service request. Direct Wi-Fi returns a verified copy and opens review when processing finishes. Options include same-resolution Studio Finish, Studio SDR, Cinema HDR, Steady Color and low light. No original is overwritten.
- The two recent clips were processed privately. DAT source was 720 × 1280, 119 frames, BT.709 SDR, 0.504 Mb/s with no audio. Native was 1360 × 1808, 184 frames, Main 10 HLG, 17.4 Mb/s with AAC. Studio 4K produced 2160 × 3840 SDR and 2888 × 3840 HLG respectively. The native same-size HLG finish and Rec.709 SDR delivery also decoded cleanly. The render retained the source frame counts, and AAC packet hashes matched. Verified the real native clip through a temporary authenticated HTTPS receiver including matching source and response hashes. The titles describe export resolution. An upscale does not restore absent sensor detail.
- Installed signed APK and verified its hash on the ROG Phone 9. Lint and Android JVM tests passed and seven Python tests passed. No firmware changes. Clips, processing outputs and local test metadata remain outside tracked source files.

## 2026-12-15 — Local Topaz Proteus, camera checkpoint 64e8410

- Added Topaz Proteus · 4K SDR to the PC bridge and Direct Wi-Fi. It uses the installed Topaz Video AI FFmpeg and cached Proteus v4 model, with model downloads disabled for the render. The Workspace lists the option when the local installation and model cache are present. This preset accepts tagged limited-range Rec.709 SDR. Use Studio 4K for native HLG. Both workflows keep the source and make a separate derivative.
- Ran the actual Vanta stream clip through the installed Topaz model. Output was 2160 × 3840, Main 10 Rec.709, 119 frames and 4 seconds. FFmpeg decoded it cleanly. Verified the shared render entry point, the authenticated HTTPS return checksum and the signed install on the ROG Phone 9. Topaz improved some edges slightly at the inspected timestamp. Highlight clipping and fine texture loss remained. The original comparison uses FFmpeg smoothing and resampling. ComfyUI was installed but idle, and its default upscaler directory had no weights.
- Output and private comparison frames remain local and untracked. Use the Vanta Lens Wi-Fi shortcut or the updated Vanta Lens Bridge to run the preset.

## Next Prompt Queue

> Verify native-button coexistence if the owner can start a recording and confirm its indicator. Use Pause for Meta and resume after capture if the native button is unavailable during streaming. Test finishing longer HLG footage through both workflows and assess noise, texture and motion on a calibrated display.
