# Beam Presets

An Android app that automatically changes the sound of a **Sonos Beam** soundbar to suit whatever is playing on an **Nvidia Shield** TV, with a phone app as a remote. The repo is named Bose-sound from the original idea; the soundbar turned out to be a Sonos Beam.

One APK does both jobs: it shows the Shield setup screen on Android TV and the remote screen on a phone.

## What it does

- **Smart Auto** scores clues from the Shield and the Beam (title keywords, genre metadata, app category, the Beam's input format such as Atmos or 5.1, and runtime) and picks a preset. With fewer than 3 points it changes nothing, and the status shows its reasons and confidence.
- **App rules** override Smart Auto: pin an app to a preset, to Smart Auto, or to "leave alone". Streaming video apps default to Movie, music apps to Music, and so on.
- **Learns from you.** Pick a preset by hand while something plays and it is remembered for that channel or artist. It can be turned off or cleared in Settings.
- **Late night schedule** (22:00 to 07:00 by default) with a volume cap.
- **On-screen note** on the Shield when the preset changes.
- **Phone remote** with every setting, the Auto switch and live status.

## Presets

Movie, Live sport, Music, Podcast / voice, News / talk TV, Gaming and Late night. Each sets bass, treble, Loudness, Speech Enhancement and Night Sound, and optionally lip-sync delay, Trueplay, a volume cap, and Sub and rear-speaker levels when those are paired. These are all the controls Sonos exposes over the network; the Beam has no multi-band EQ. Presets can be edited and saved in the app.

## How it works

- **Beam control:** local UPnP commands on port 1400 (the same ones the open-source [SoCo](https://github.com/SoCo/SoCo) library uses). No Sonos account, cloud or hub. The Beam is found with an SSDP search.
- **What's playing:** on the Shield the app runs as a notification listener and reads the active media session (app and title). Usage access is an optional fallback.
- **Phone to Shield:** the Shield helper listens on port 8095 on the local network and advertises itself over mDNS. There is no login, so use it only on a home network you trust.
- **Updates:** every push builds the APK with GitHub Actions, and the app can check for and install newer builds.

## Install

Every push builds the APK with GitHub Actions. Download the latest from
`https://github.com/Fitzy1590/Bose-sound/releases/download/latest/BeamPresets.apk`.
Download it on a phone or computer, then copy it to the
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

## Status

Kotlin Android app (`app/`). Work in progress; see open pull requests for current changes.
