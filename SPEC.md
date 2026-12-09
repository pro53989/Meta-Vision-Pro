# Meta Vision Pro specification

Build an Android companion for Ray-Ban Meta Wayfarer on the MIT-licensed Tupo Vision foundation. Preserve the upstream ChatGPT and Gemini Live paths, Android consent flows, and glasses camera indicators. The active milestone is a standalone DAT camera alongside the original assistant. Use the foreground camera session only after Meta AI grants camera access. Store original HEIC photos and remux DAT HEVC into MP4 without video re-encoding. Keep SDK upgrades on an evaluation branch until hardware tests pass.

## Target environment

- Ray-Ban Meta Wayfarer, firmware 130.0.0.221.460
- Meta AI Android app 300.0.0.34.163
- Android phone connected to Windows over USB
- Bluetooth finger ring controller
- NVIDIA GPU for local processing

Keep original media and store enhanced outputs separately. Verify the SDK and real device capabilities before changing dependencies or exposing controls. Keep credentials outside the repository. See AGENTS.md for mandatory development rules and HANDOFF.md for evidence and resumption.

Native Meta video and experimental standalone DAT full-resolution stills are the priority acquisition paths. Treat DAT stream recording as convenience capture and display measured properties. Grade the viewfinder independently of recording and preserve imported native bytes and audio. HLG stays Rec.2100 HLG for HDR delivery; convert explicitly for SDR. Resolve grading uses a DaVinci Wide Gamut / Intermediate timeline with an explicit source assignment.

AI Workspace uses an authorized USB bridge to stage selected gallery media in a dedicated local job folder. A provider receives only task instructions, technical metadata and prior plan summaries. The PC executes an enumerated preset after phone approval and sends a separately hashed result. Agent automation must fail closed when the required tool or filesystem restrictions cannot be verified.
