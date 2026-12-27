# SPEC: Beam Presets technical blueprint

Version audited: v0.1.x, commit `0317976` (branch `claude/bose-soundbar-eq-automation-5vo8xm`). Tags: ESTABLISHED = read in code; PLAUSIBLE = inferred; UNKNOWN = needs a device to measure.

## 1. Architecture (ESTABLISHED)
- Single module `app`, Kotlin, plain Android Views, minSdk 26, targetSdk 35, AGP 8.7.3, Kotlin 2.0.21 (`app/build.gradle.kts`, `build.gradle.kts`). No third-party runtime dependencies (no OkHttp, Room, coroutines, Glance).
- Shield: `AutoService` (NotificationListenerService) polls every 4 s (`AutoService.kt:57`), reads MediaSession + UsageStats, scores via `Classifier`, applies a preset through `SonosClient`. Serves JSON on :8095 and advertises `_beampresets._tcp` via NSD.
- Phone: `MainActivity` talks to the Beam directly or through the Shield (`ShieldApi`).
- CI builds a debug APK per push and publishes the `latest` release; `Updater` self-updates from it.

## 2. What Sonos exposes (ESTABLISHED, `SonosClient.kt`; SoCo API)
Bass/Treble (-10..10), Loudness, DialogLevel (Speech Enhancement), NightMode, SubEnable/SubGain, SurroundEnable/SurroundLevel/MusicSurroundLevel/SurroundMode, AudioDelay (0..5), Trueplay on/off, Volume. **No parametric or 5-band EQ, no high-pass, de-esser, multi-band DRC or limiter is reachable over UPnP.** [UNCERTAIN: newer S2 firmware may add controls; none seen in sources reviewed.]

### Mapping of the requested "5-band acoustic balance" to real controls (PLAUSIBLE)
| Requested band | Real control | Note |
|---|---|---|
| Sub-rumble HPF <40-80 Hz | none | Beam does this in firmware; Sub level via SubGain only |
| Bass 20-250 Hz flat/shelf | Bass (-10..10) | coarse shelf, step is not dB-calibrated [UNKNOWN] |
| Chest warmth 120-250 Hz | none | part of Bass shelf |
| Speech 1-4 kHz +3..+6.5 dB | Speech Enhancement (on/off) + Treble | single level only |
| De-esser 5-8 kHz | Treble negative | blunt |
| DRC + limiter | Night Sound (on/off) | one level only |

Requested 4 presets map onto existing ones: Balanced Cinema = Movie + Speech on; Late Night Stealth = existing `Late night`; Action Blast = Movie; Acoustic Music = Music. Custom presets already exist (Save the sound as...). Implementing the requested curves as written is not possible; ship the nearest approximation and say so in UI.

## 3. Audit findings
| # | Finding | Evidence | Tag | Action |
|---|---|---|---|---|
| A1 | SSDP discovery runs off main thread, closes socket and multicast lock in `finally`; fixed 3 s window even after replies arrive | `SonosClient.kt:172-206`, `MainActivity.kt:651` | ESTABLISHED | Early-exit is a next step |
| A2 | `describe()` runs serially per responder (2 s connect + 3 s read worst case each) | `SonosClient.kt:140-154, 204` | ESTABLISHED | Parallelize later |
| A3 | **Fixed**: `SonosClient.relocate` re-discovers by saved name after a failed call (30 s throttle). Was: No cached-IP-first path on launch beyond stored `beamIp`; no re-discovery when the IP changes (DHCP) | `Model.kt` Store, `MainActivity.kt:123` | PLAUSIBLE | Re-discover on failure (next) |
| A4 | Every SOAP call opens a new connection and calls `disconnect()`, preventing keep-alive reuse; `apply()` is up to 12 sequential calls, `read()` about 13 | `SonosClient.kt:32-48, 98-121, 72-92` | ESTABLISHED (code); latency UNKNOWN; **connection reuse added** | Sub-50 ms per full preset is unlikely; measure on device, then reuse connections and batch |
| A5 | No main-thread network calls found; all `SonosClient`/`ShieldApi` calls are inside `io.execute`/`worker` | grep of `MainActivity.kt`, `AutoService.kt` | ESTABLISHED | none |
| A6 | No UPnP event subscription. UI reads the Beam once at launch/pick; changes made in the Sonos app or on the speaker do not appear | no `SUBSCRIBE`/`Event` in sources; `MainActivity.kt:123` | ESTABLISHED | **Partly fixed**: Shield now subscribes (`SonosEvents.kt`); phone UI re-reads the Beam on resume |
| A7 | Poll queue could grow: tick enqueued every 4 s on a single thread while each poll may block up to 3 s connect + 4 s read per SOAP call (2 calls offline) | `AutoService.kt:84` | ESTABLISHED (code) | **Fixed** in this PR (in-flight guard) |
| A8 | Phone remote HTTP server read `Content-Length` unbounded into a `CharArray`; any LAN host could force a large allocation. Server is unauthenticated and thread-per-connection | `AutoService.kt:355-368, 316-319` | ESTABLISHED | **Body cap 256 KiB added**; thread pool cap (8 + 8 queued) added; auth remains open |
| A9 | Steady battery cost on Shield: SOAP `GetZoneInfo` every 4 s plus UsageStats 6 h query when nothing plays. Shield is mains powered; phone does not poll the Beam in background | `AutoService.kt:189-199, 171` | ESTABLISHED (code); impact UNKNOWN | Back off when idle (next) |
| A10 | Phone refreshes Shield status every 3 s only while the activity is resumed (stopped in `onPause`) | `MainActivity.kt:83-86, 126-135` | ESTABLISHED | none |
| A11 | No wake locks, no foreground service. Multicast lock only during discovery | grep | ESTABLISHED | keep |
| A12 | `worker` executor is never shut down in `shutdown()` | `AutoService.kt:67, 109-116` | ESTABLISHED; leak size small | Leave: service may reconnect on same instance [PLAUSIBLE] |
| A13 | Debug keystore with default password is committed and used for updates; anyone can sign an APK that installs over this app. Updater trusts GitHub `latest` release over HTTPS | `app/debug.keystore`, `app/build.gradle.kts:21-27`, `Updater.kt:19` | ESTABLISHED | Accepted by owner (README); consider a private key in CI secrets |
| A14 | `usesCleartextTraffic=true` is required for Sonos `http://ip:1400`; `QUERY_ALL_PACKAGES` and `REQUEST_INSTALL_PACKAGES` declared for sideload use | `AndroidManifest.xml` | ESTABLISHED | document only |
| A15 | No `NetworkCallback`; no reaction to Wi-Fi change; discovery sockets not bound to the Wi-Fi `Network` | grep `ConnectivityManager` empty | ESTABLISHED / PLAUSIBLE | Next step |
| A16 | Zero tests; added JVM tests for `Classifier` and `SonosClient.describeFormat/isSoundbar` | `app/src/test` | ESTABLISHED | **Fixed** (run by `./gradlew testDebugUnitTest`; not yet wired into CI, workflow edits are denied by settings) |

## 4. Target subsystems (not built; see FEATURE_PROGRESS.md)
1. **Discovery cache:** keep `beamIp`/`beamName` in `Store` (exists). Add household id from `GetHouseholdID` if useful; Room is optional: `Store` prefs JSON is enough for one speaker. Re-discover only after a failed call.
2. **Reconnect:** `ConnectivityManager.registerDefaultNetworkCallback`, on `onAvailable` do one `describe()` ping, then re-run SSDP if it fails.
3. **Events:** SUBSCRIBE to `/MediaRenderer/RenderingControl/Event`, run a small NanoHTTPD-style or `ServerSocket` NOTIFY receiver, parse `LastChange` (Volume, Bass, Treble, Loudness, NightMode, DialogLevel). Renew at 80% of TIMEOUT. Phone only while activity visible; Shield while service runs.
4. **Quick Settings tile:** phone-only `TileService`; click = apply next/selected preset (one short SOAP burst), no wake lock.
5. **Widgets:** Glance or `RemoteViews`, user-action refresh only.
6. **TV UI:** existing leanback screen; add focus scale 1.05 and obsidian theme tokens (`#0B0E14`, `#00F2FE`, `#10B981`). Current accent is amber `#F0A43C` (`MainActivity.kt:38`), so this is a restyle.
7. **Possible better libraries (UNCERTAIN, verify before adopting):** OkHttp for pooled keep-alive connections; Kotlin coroutines for structured cancellation; `NsdManager.registerServiceInfoCallback` (API 34+) to replace deprecated `resolveService`; Jetpack Glance for widgets. Each adds dependency weight to a zero-dependency app.

## 5. Verification
`./gradlew check --offline 2>&1 | head -50`. In the audit sandbox this failed before compiling: AGP 8.7.3 could not be resolved offline and `dl.google.com` was blocked, and no Android SDK is installed. Compile/lint is therefore covered by the GitHub Actions build on the PR, not locally. [ESTABLISHED]
