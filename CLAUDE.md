# Beam Presets (com.fitzy.beampresets)
Android app (Kotlin, no Compose, no Room, no OkHttp). One APK: Shield (leanback) helper + phone remote for a Sonos Beam Gen 2 over LAN UPnP (port 1400). State: FEATURE_PROGRESS.md. Design: SPEC.md.

## Commands
- Verify: `./gradlew check --offline 2>&1 | head -50`
- Build: `./gradlew assembleDebug --offline 2>&1 | head -50` (CI: `.github/workflows/build.yml`)
- Needs JDK 17 + Android SDK 35. Unit tests: `./gradlew testDebugUnitTest`. See ARCHITECTURE.md.

## Layout (app/src/main/java/com/fitzy/beampresets)
- `SonosClient.kt` SOAP + SSDP. `AutoService.kt` NotificationListener, 4 s poll, :8095 HTTP server, NSD.
- `ShieldApi.kt` phone->Shield. `Classifier.kt` Smart Auto scoring. `Model.kt` Preset/Sound/Store. `Updater.kt` self-update.

## Rules (details in .claude/rules/)
- Network I/O never on main thread. Use `io`/`worker` executors.
- Every socket/connection closed in `use {}` or `finally`. Multicast lock only during discovery.
- Sonos exposes only Bass, Treble, Loudness, Night, Speech(DialogLevel), Sub, Surround, AudioDelay, Trueplay, Volume. No parametric/5-band EQ. Never claim otherwise in UI or docs.
- Polling must not queue: skip a tick if previous poll still runs.
- No wake locks, no foreground service for tiles/widgets. One short call per tap.
- :8095 server is unauthenticated: cap request sizes, never add secrets to its responses.

## Surgical guardrails
- Read file before editing. Minimal diffs (<10 lines where possible). No unasked abstractions.
- No reformatting untouched code. No preamble. Pipe logs: `2>&1 | head -50`.
- Never read or commit secrets, `.env*`, `*.jks`, `*.p12`. Do not edit `.github/workflows/**` unasked.
- Tag research claims ESTABLISHED / PLAUSIBLE / UNCERTAIN / UNKNOWN. Cite file:line.
