---
paths:
  - "app/src/main/java/**/SonosClient.kt"
  - "app/src/main/java/**/ShieldApi.kt"
  - "app/src/main/java/**/AutoService.kt"
---
# Sonos network rules
- SSDP: M-SEARCH `urn:schemas-upnp-org:device:ZonePlayer:1` to 239.255.255.250:1900. Hold `MulticastLock` only inside `discover()`; release in `finally`; close socket with `use`.
- Discovery blocks ~3 s: call only from a background executor, never from main.
- SOAP: POST `http://<ip>:1400/MediaRenderer/RenderingControl/Control` (or `/DeviceProperties/Control`), header `SOAPACTION: "urn:schemas-upnp-org:service:<Svc>:1#<Action>"`. Timeouts: connect 3 s, read 4 s.
- Read the error stream and close it on non-2xx. Escape XML if any arg becomes user text (today all args are ints/fixed strings).
- Event sync (built in `SonosEvents.kt`; raw socket because HttpURLConnection rejects SUBSCRIBE): SUBSCRIBE `/MediaRenderer/RenderingControl/Event` with CALLBACK + TIMEOUT, renew before expiry, UNSUBSCRIBE on stop. Parse `LastChange`.
- Cache Beam IP/name in `Store`; try cached IP first, SSDP only on failure.
- Poll loops: single in-flight poll only. No wake locks.
- :8095 Shield server: no auth. Cap body size, bound threads, home LAN only.
