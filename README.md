# Beam Presets

Switches a **Sonos Beam**'s sound to fit what's playing on an **Nvidia Shield**, with an
Android phone app as a remote. (The repo is called Bose-sound from the original idea; the
soundbar turned out to be a Sonos Beam.)

One APK does both jobs: it shows the Shield setup screen on Android TV and the remote screen
on a phone.

## What it does

- **Picks a preset from the app that's playing.** YouTube Music and Spotify get *Music*;
  Netflix, Plex, Disney+, Prime Video and Kodi get *Movie*; DAZN gets *Live sport*. You can
  assign any other app from the Shield screen.
- **Reads YouTube video titles.** Words like *vs*, *highlights* or *NRL* mean *Live sport*;
  *official video* or *lyrics* mean *Music*; *podcast* or *interview* mean *Podcast / voice*.
  Titles with no keyword get *Podcast / voice*.
- **Turns on Speech Enhancement for talk** and turns it off for music.
- **Uses the Late night preset on a schedule** (22:00 to 07:00 by default). It turns on Night
  Sound and Speech Enhancement.
- **Phone remote.** Preset buttons, bass and treble sliders, Loudness, Speech Enhancement and
  Night Sound switches, and an Auto on/off switch. A preset you pick by hand stays until
  something different starts playing.

The Beam only offers bass and treble (−10 to +10), Loudness, Speech Enhancement and Night
Sound over the network, so every preset is a mix of those. Edit them in the app by setting
the sound, then tapping **Save the sound above as…**.

| Preset | Bass | Treble | Loudness | Speech | Night |
|---|---|---|---|---|---|
| Movie | +2 | 0 | on | off | off |
| Live sport | +1 | +1 | on | on | off |
| Music | +3 | +1 | on | off | off |
| Podcast / voice | −2 | +2 | off | on | off |
| Late night | −3 | +1 | off | on | on |

## How it works

- **Talking to the Beam:** Sonos speakers accept local UPnP commands on port 1400 (the same
  ones the open-source [SoCo](https://github.com/SoCo/SoCo) library uses). No Sonos account,
  cloud or hub is involved. The app finds the Beam with an SSDP search.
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
