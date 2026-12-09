# Meta Vision Pro development log and handoff

## Active objective

Finish phase 1 by recovering glasses-side DAT installation and verifying a session at the pinned SDK and firmware.

## Git state

- Branch: ai/codex/baseline
- Pinned upstream baseline: 8e1355459b8dd726c183edd8f681b93d5f2d2eea from https://github.com/KeonyRus/tupo_vision
- Current checkpoint: run git rev-parse HEAD to obtain the SHA of the commit containing this entry. Expected working tree after checkpoint: clean. One checkout; no additional worktrees.

## File Ownership & Locks

### Currently Locked

- None. Codex released the HANDOFF.md diagnostics lock.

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

## Next Prompt Queue

> Resume phase 1 at the DAT install blocker. Keep firmware 130.0.0.221.460 and the signed Tupo Vision APK. Stabilize the connected glasses and retry the Developer Mode DAT-only Install. Record the installed version, then retry the original conversation and compare its session result. Run the installed official CameraAccess control with user consent, capture MvpDatDiag and Android activity-result logs, test Start Session and Preview, and restore Tupo Vision's developer registration as needed. Stop at firmware prompts. Keep phase 2 gated on verified baseline behavior.

## SDK 1.1.1 evaluation

- Meta release ac96bd4 documents a 500 kbps stream-limiting fix. Maven Central resolved both SDK dependencies and assembleDebug and lintDebug passed. Hardware approval is pending session testing on firmware 130.0.0.221.460. No change to the baseline branch.


- Hardware 2026-12-09: signed camera evaluation installed in-place. Developer Mode true. First preview paused with DAT SERVICE_LOST on the Bluetooth connection and timed out. Retry streamed 720 x 1280 at about 15 fps, and a 5.47 s 82-frame HEVC clip decoded without FFmpeg errors at 751005 b/s. No firmware update. Evaluation is separate from the camera development branch.

## HIGH/30 native-strategy evaluation

- Updated the camera code to match camera branch checkpoint 6906d4a for comparison. Signed DAT 1.1.1 build installed and streamed on firmware 130.0.0.221.460. HIGH/30 recording saved 720 x 1280 at 30.00 fps, 747134 b/s, 8.17 seconds. FFmpeg decoded the full clip successfully. Restored the DAT 1.0.1 development APK after the comparison.
- No active file locks.
