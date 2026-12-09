# Meta Vision Pro agent instructions

- Use https://github.com/KeonyRus/tupo_vision as the foundation. Preserve upstream functionality and the MIT license and attribution.
- Read workspace GLOBAL_RULES.md, SPEC.md, ROADMAP.md, and HANDOFF.md before editing. Follow file locks and record every milestone in HANDOFF.md.
- Complete and verify the original Android baseline on the target hardware before expanding functionality. Record exact commits, tool versions, test procedures, observed results, blockers, and remaining work. Claim verification only for behavior you observed.
- Keep Ray-Ban Meta Wayfarer firmware at 130.0.0.221.460. Do not initiate or accept a firmware update. Verify compatibility with Meta AI Android 300.0.0.34.163 and the installed glasses toolkit before changing SDK dependencies. Record any update-required response as a blocker.
- Preserve all camera privacy indicators. Retain original media alongside enhanced exports. Keep API keys and signing credentials outside source control.
- Work autonomously wherever possible. Ask for physical device interaction or account consent only when needed. Preserve installed app data during updates and reuse the project signing identity.

- Prioritize native originals and verifiable image quality. Keep viewfinder grading display-only, preserve original HLG and audio, and validate color tags on every derivative.

- Commit verified milestones and push the checked-out development branch to its tracked branch on origin. The public fork is https://github.com/pro53989/Meta-Vision-Pro.git and upstream is the original Tupo Vision repository. Audit new commits and metadata before publication. Keep private recordings, device identifiers, secrets, signing material and personal paths local. Preserve main and rollback refs. Keep the shared roadmap and handoff current across active branches.

- Keep AI Workspace media, instructions, job history and CLI credentials local and out of Git. Use official authenticated CLI interfaces, fail closed on unavailable restrictions, and limit automated media execution to approved presets. Keep native editor handoffs inside the designated job folder.
