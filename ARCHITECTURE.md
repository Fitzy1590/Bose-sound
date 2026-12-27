# ARCHITECTURE

Single-module Android app (`app/`, package `com.fitzy.beampresets`), Kotlin, no third-party runtime deps. Contracts and audit findings: `SPEC.md`.

## Modules
| File | Role |
|---|---|
| `SonosClient.kt` | UPnP SOAP to the Beam (port 1400), SSDP discovery. Stateless; new connection per call. |
| `SonosEvents.kt` | RenderingControl SUBSCRIBE/NOTIFY so outside changes are noticed. |
| `Classifier.kt` | Pure scoring: `Playing` + `AutoSettings` + hour -> `Decision`. Unit tested. |
| `Model.kt` | `Sound`, `Preset`, `Rule`, `Capabilities`, `Store` (SharedPreferences JSON). |
| `AutoService.kt` | Shield `NotificationListenerService`: 4 s poll (guarded against overlap), applies presets, serves `:8095`, NSD advert. |
| `ShieldApi.kt` | Phone -> Shield HTTP client. |
| `MainActivity.kt` | Phone remote and Shield leanback UI. |
| `Updater.kt` | Self-update from the GitHub `latest` release. |

## State
Persistent: `Store` only. Runtime: `AutoService` fields (last decision, in-flight poll flag). No DB.

## Threading
Network I/O only on `io`/`worker` executors, never main.

## Contracts
- Shield `:8095` JSON server: unauthenticated, body capped at 256 KiB, no secrets in responses.
- Sonos UPnP only: no parametric EQ exists. UI must not claim otherwise.

## Verification
`./gradlew testDebugUnitTest` (pure JVM: `ClassifierTest`, `SonosClientTest`). Compile/APK: GitHub Actions `build.yml`.
