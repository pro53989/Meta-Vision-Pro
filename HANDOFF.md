# Meta Vision Pro development log and handoff

## Active objective

Finish phase 1 on the target glasses before changing application behavior or dependencies.

## Git state

- Branch: ai/codex/baseline
- Pinned upstream baseline: 8e1355459b8dd726c183edd8f681b93d5f2d2eea from https://github.com/KeonyRus/tupo_vision
- Current checkpoint: run git rev-parse HEAD to obtain the SHA of the commit containing this entry. Expected working tree after checkpoint: clean. One checkout; no additional worktrees.

## File Ownership & Locks

### Currently Locked

- None. Codex released the documentation and .gitignore locks from the baseline milestone.

## 2026-12-09 — Codex baseline

- Built upstream assembleDebug with JDK 17.0.20.1, Gradle 8.14.1, Android SDK and Build Tools 36, and Meta DAT 1.0.1. Android tools were already present. The wrapper fetched Gradle. Native library stripping was skipped for some libraries; packaging succeeded.
- lintDebug passed with Gradle deprecation warnings. testDebugUnitTest reported NO-SOURCE.
- ADB 37.0.1 initially saw no device. After USB debugging authorization, ADB identified ASUS test phone on Android 15 / API 35 and verified Meta AI 300.0.0.34.163. Windows detected an NVIDIA GeForce RTX 5070 Ti with driver 617.14.
- Rebuilt using a dedicated project signing key. apksigner verified the APK, adb install succeeded, and am start -W reported a successful cold launch of MainActivity. A second adb install -r succeeded.
- Package com.keonyrus.tupovision, version 0.1.0, versionCode 1. APK SHA-256 4368A461A965CCEA46F53F2AEE02F57FA6BDF5A7DFEDFAF965FD512F6CA6A84C. Certificate SHA-256 70745f60d0c82f2b63a11e0a5e85107c76b697ee11b92b459bf10a70b43d00f4.
- Compatibility remains a hardware test. Meta's version matrix at https://wearables.developer.meta.com/docs/develop/dat/version-dependencies/ required login. Upstream declares DAT 1.0.1. The user supplied firmware 130.0.0.221.460; confirm it in Meta AI. No firmware update was initiated.
- Pending: Meta AI Developer Mode and glasses toolkit status, permissions, registration, stream frames and privacy indicator, audio, ChatGPT and Gemini Live. Account consent and physical observation may require the owner.
- Changed project files: AGENTS.md, ROADMAP.md, SPEC.md, HANDOFF.md, .gitignore. The upstream app source and MIT license remain intact.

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

> Resume Meta Vision Pro phase 1 from HANDOFF.md. Verify ADB and the installed signed APK. Finish Meta AI registration, camera stream and privacy indicator, audio, and assistant smoke tests with the existing glasses firmware. Record exact results and stop at any firmware update prompt. Keep phase 2 gated on baseline verification.
