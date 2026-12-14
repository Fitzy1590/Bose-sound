---
paths:
  - "app/src/main/java/**/Model.kt"
  - "app/src/main/java/**/Classifier.kt"
  - "app/src/main/java/**/SonosClient.kt"
---
# Audio preset rules
- Real controls only (SoCo API): Bass/Treble -10..+10, Loudness, DialogLevel (Speech Enhancement), NightMode, SubGain/SubEnable, SurroundLevel/MusicSurroundLevel/SurroundMode, AudioDelay 0..5, Trueplay, Volume cap.
- The Beam has NO parametric or 5-band EQ over the network. A "2.5 kHz +4 dB" band, high-pass filter, de-esser, multi-band DRC or peak limiter cannot be set. Approximate dialogue lift with Speech Enhancement + Treble; approximate compression with Night Sound; document the approximation.
- Optional settings (sub, rears, lip sync, Trueplay, cap) must fail soft: skip and report, never abort the core five.
- Presets live in `Store` (JSON). Defaults in `Model.kt`; keep README table in sync.
- Apply order: core five first (Bass, Treble, Loudness, Speech, Night), then optional.
