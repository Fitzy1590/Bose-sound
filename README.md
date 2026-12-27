# Beam Presets

Switches a **Sonos Beam**'s sound to fit what's playing on an **Nvidia Shield**, with an
Android phone app as a remote. (The repo is called Bose-sound from the original idea; the
soundbar turned out to be a Sonos Beam.)

One APK does both jobs: it shows the Shield setup screen on Android TV and the remote screen
on a phone.

## What it does

- **Smart Auto** picks a preset for whatever is playing by scoring every clue the Shield and Beam give:

  | Clue | Points |
  |---|---|
  | You picked a preset by hand for this channel or artist before | always wins |
  | Title keywords (sport, news, music, talk, gaming, film), up to 2 per kind | 4 each |
  | Genre metadata (Plex, Kodi, music apps) | 5 |
  | App category (game, music, news, video) | 1–6 |
  | Beam input format: Atmos favours Movie, 5.1 favours Movie/Sport, stereo favours Music/Voice | 1–3 |
  | Length: under 8 min favours Music, over 75 min favours Movie | 1–2 |
  | Track has artist and album | 2 |

  Fewer than 3 points changes nothing. The status shows the reasons and how sure it is.
- **App rules** still win when set: pin an app to a preset, Smart Auto, or "leave alone". Netflix,
  Disney+ and Prime Video default to Movie, Spotify and YouTube Music to Music, DAZN to Live sport,
  GeForce NOW to Gaming. YouTube, Plex, Kodi and unknown apps use Smart Auto.
- **Learns from you.** Pick a preset by hand while something plays and it's remembered for that
  YouTube channel or artist (up to 400). Turn off or clear under Settings.
- **Late night schedule** (22:00–07:00 by default) with a volume cap.
- **On-screen note** on the Shield when the preset changes.
- **Phone remote** with every setting, the Auto switch and live status.

## Presets

Every setting a Beam Gen 2 accepts over the network (from SoCo's API): bass and treble (−10 to +10),
Loudness, Speech Enhancement, Night Sound, lip-sync delay (0–5), Trueplay on/off (if the Beam has
been tuned), a volume cap, and — only when paired — Sub level and rear-speaker TV and music levels
(−15 to +15) and music rear mode. The Beam has no multi-band graphic EQ; these are all the controls
Sonos exposes.

| Preset | Bass | Treble | Loud | Speech | Night | Sub | Rears | Other |
|---|---|---|---|---|---|---|---|---|
| Movie | +2 | 0 | on | off | off | +2 | +2 | |
| Live sport | +1 | +2 | on | on | off | 0 | +4 | crowd from the rears |
| Music | +3 | +1 | on | off | off | +1 | music 0 | rears full |
| Podcast / voice | −2 | +2 | off | on | off | −4 | −4 | |
| News / talk TV | −3 | +3 | off | on | on | −6 | −6 | Night Sound evens out ads |
| Gaming | +2 | +1 | on | off | off | +2 | +3 | lip sync 0 |
| Late night | −3 | +1 | off | on | on | −8 | −6 | volume cap 30 |

All presets keep Trueplay on. Set the sound in the app, then **Save the sound above as…** to change one.

## How it works

- **Talking to the Beam:** Sonos speakers accept local UPnP commands on port 1400 (the same
  ones the open-source [SoCo](https://github.com/SoCo/SoCo) library uses). No Sonos account,
  cloud or hub is involved. The app finds the Beam with an SSDP search.
- **Input format:** `DeviceProperties#GetZoneInfo` → `HTAudioIn`, decoded with SoCo's table.
- **Knowing what's playing:** on the Shield, the app runs as a *notification listener*. That
  permission lets Android keep it running in the background and lets it read the active
  media session: which app is playing and the title. *Usage access* is an optional fallback
  for apps that don't report what's playing.
- **Phone to Shield:** the Shield helper answers on port 8095 on your home network and
  advertises itself as `_beampresets._tcp`, so the phone can find it. There's no login, so
  only use it on a home network you trust.

## Install

Every push builds the APK with GitHub Actions. Download the latest from
`https://github.com/Fitzy1590/Bose-sound/releases/download/latest/BeamPresets.apk`.
The repo is private, so download it on a signed-in phone or computer, then copy it to the
Shield (for example with the *Send Files to TV* app, or `adb install`).

### Updates

The app checks for a newer build each time it opens (switch this off under **Settings**), and
**Settings → Check for updates now** checks on demand. The first update asks you to allow
Beam Presets to install apps; on a Shield without that screen run
`adb shell appops set com.fitzy.beampresets REQUEST_INSTALL_PACKAGES allow`.
Updates read the public `latest` release, so the repo must be public. Each CI build's
version code is its run number, so every push is newer than the last.

### On the Shield

1. Install the APK and open **Beam Presets**.
2. Press **Notification access** and turn it on for Beam Presets. If the Shield doesn't show
   that screen, run this from a computer with adb:
   ```
   adb shell cmd notification allow_listener com.fitzy.beampresets/com.fitzy.beampresets.AutoService
   ```
3. Optional: press **Usage access** and turn it on, or run
   `adb shell appops set com.fitzy.beampresets GET_USAGE_STATS allow`.
4. Press **Find my Beam** and pick it.
5. Play something in an app with no rule, come back, and choose a preset for it under
   **Rules for apps**.

### On your phone

1. Install the same APK (allow installs from your browser or file manager).
2. Press **Find my Shield**. If it isn't found, type the Shield's IP address
   (Shield Settings → Network) and press **Connect**.

## Building locally

```
./gradlew assembleDebug
```

This needs the Android SDK (compile SDK 35) and JDK 17. The APK is signed with the committed
`app/debug.keystore` so every build installs over the last one.
