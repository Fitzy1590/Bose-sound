---
paths:
  - "app/src/main/AndroidManifest.xml"
  - "app/src/main/java/**/*Tile*.kt"
  - "app/src/main/java/**/*Widget*.kt"
---
# Quick Settings tile / widget rules (not built yet)
- `TileService`: on click run one short SOAP call off the main thread, update tile state, done. No wake lock, no socket kept open, no foreground service.
- Tile needs cached Beam IP from `Store`; if missing, open the app.
- Widgets: prefer Jetpack Glance; refresh on user action, not on a timer. Min `updatePeriodMillis` is 30 min; do not poll the Beam from a widget.
- Shield (leanback) has no Quick Settings; tile/widget are phone-only.
- Declare tile `exported="true"` with `BIND_QUICK_SETTINGS_TILE` permission only.
