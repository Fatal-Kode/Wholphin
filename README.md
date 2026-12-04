# Wholphin for Android TV

A video-focused fork of [Wholphin](https://github.com/damontecres/Wholphin), an open-source Jellyfin client for Android TV.

[Download APK](https://github.com/Fatal-Kode/Wholphin/releases/latest/download/Wholphin-release.apk) · [Release notes and architecture-specific APKs](https://github.com/Fatal-Kode/Wholphin/releases/latest)

## Playback

- **ExoPlayer** is the built-in video player. Supported devices can decode AV1 in hardware.
- **Automatic soft IVTC** recovers the 23.976 fps film cadence from confirmed MPEG-2 soft pulldown during Direct Play.
- **Refresh rate switching** keeps the current display resolution and prefers double-rate modes for interlaced video when supported. The supported pairs are 25 fps → 50 Hz, 29.97 fps → 59.94 Hz and 30 fps → 60 Hz.
- **Playback badges** show video and audio playback modes separately, plus video FPS and display Hz.
- **D-pad seeking** always uses the Trickplay seek bar, with thumbnails when Jellyfin provides them. Press the centre button once to pause or resume when the playback controls are hidden.

### Server deinterlacing

Both options are off by default. Find them under **Settings → Advanced Settings → Playback**.

| Setting | When to use it |
| --- | --- |
| **Auto-transcode mixed-cadence NTSC DVDs** | For devices such as the SHIELD that handle ordinary interlaced video well but struggle with certain DVD remuxes. Wholphin samples eligible 480-line MPEG-2 MKVs and requests server deinterlacing when it detects both soft pulldown and sustained interlaced sections. |
| **Transcode interlaced SD video** | For devices such as the Mi Box where server deinterlacing is preferable for SD sources that Jellyfin reports as interlaced, up to 1024 × 576. |

Jellyfin controls the deinterlacing method and output FPS. For double-rate VAAPI BOB, configure your Jellyfin server accordingly.

## Interface and settings

- Video-focused browsing omits music, trailers, theme music, Seerr Discover, Recommended tabs, the Random button, More Like This rows, and rating displays and filters.
- The app remembers the selected tab, prefers title logos when available, and hides media-management controls. The screensaver follows Jellyfin account restrictions.
- ExoPlayer and HDR options are available directly in **Advanced Settings**. Optional crash reporting is available under **Advanced Settings → More** and asks before sending a report to the last connected Jellyfin server.

## Install and update

1. Download and open the signed APK on your Android TV device. The universal APK works across the supported architectures. Separate ARM64, ARMv7 and x86-64 APKs are also available.
2. If Android prompts you, allow the app opening the APK to install it. Open Wholphin and sign in to Jellyfin.

The app automatically checks this fork’s latest stable release. If Android reports a signing conflict with another Wholphin installation, uninstall that copy before installing this fork. Uninstalling clears its local settings.

[License](LICENSE)
