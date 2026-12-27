# FEATURE_PROGRESS

Legend: `[x]` done and present in code, `[ ]` pending. Details and evidence: SPEC.md.

## Shipped (v0.1.x)
- [x] SSDP discovery of Sonos speakers off main thread (`SonosClient.discover`)
- [x] Beam IP/name and capabilities stored locally (`Store`)
- [x] SOAP client: Bass, Treble, Loudness, Speech, Night, Sub, Rears, Lip sync, Trueplay, Volume cap, input format
- [x] 7 presets + custom "Save the sound as..." (not unlimited-named; overwrites one of 7) 
- [x] Smart Auto classifier, app rules, learning from manual choices
- [x] Shield helper (:8095 HTTP + NSD) and phone remote
- [x] In-app updater, CI APK build, `latest` release
- [x] No wake locks / foreground service

## Audit (this PR)
- [x] Audit discovery, SOAP, events, battery, security (SPEC.md section 3)
- [x] Fix: poll in-flight guard so ticks cannot queue (`AutoService.kt`)
- [x] Fix: cap phone-remote request body at 256 KiB (`AutoService.kt`)
- [x] Governance: CLAUDE.md, SPEC.md, FEATURE_PROGRESS.md, `.claude/settings.json`, `.claude/rules/*`
- [ ] `./gradlew check --offline` green: NOT run successfully here (AGP unresolved offline, `dl.google.com` blocked, no SDK). Rely on CI build of this PR.

## Pending: network engine
- [ ] Early-exit SSDP once a soundbar answers; parallel `describe()` (A1, A2)
- [ ] Reuse HTTP connections / measure per-call latency on device; batch preset apply (A4)
- [ ] Re-discover when cached IP fails (A3)
- [ ] `NetworkCallback` reconnect ping (A15)
- [x] RenderingControl event subscription + NOTIFY receiver in AutoService (A6; unverified on a real Beam)
- [ ] Live UI sync: apply `live` from /status to phone controls; re-subscribe on IP change; unit tests for `SonosEvents.parse`
- [ ] Idle back-off for Shield poll (A9)
- [ ] Authenticate or restrict :8095; bound client threads (A8)
- [ ] Release signing key from CI secret instead of committed debug key (A13)
- [ ] Unit tests: Classifier, describeFormat, tag parsing (A16)

## Pending: audio
- [ ] Sonos cannot do parametric 5-band EQ, HPF, de-esser, multi-band DRC, limiter (SPEC.md section 2). Do NOT build these.
- [ ] Add preset variants mapped to real controls: Balanced Cinema & Voice, Action Blast, Acoustic Music (Late Night exists)
- [ ] Unlimited named custom presets (add/delete, today fixed 7)

## Pending: surfaces
- [ ] Quick Settings `TileService` (phone)
- [ ] Home-screen widget(s): preset buttons, volume
- [ ] TV: 1.05x focus scale, obsidian/cyan/emerald theme (current accent amber)
- [ ] Optional Room cache (only if multi-speaker/household support is added)
