# Wholphin ExoPlayer IVTC test

The ARM64 and ARMv7 test APKs install alongside regular Wholphin. It automatically tries
soft-pulldown recovery for MPEG-2 and enables hard IVTC for Direct Play of
480-line MPEG-2 under the configured Jellyfin path.

Set the Actions repository variable `JELLYFIN_HARD_IVTC_PATH` to the path as
seen by Jellyfin inside its container. The build defaults to
`/TV-Shows-1`. Put only confirmed NTSC hard 3:2 sources there.

With refresh-rate switching enabled, test a known clip near the beginning,
after several seeks, and near the end. Check for Direct Play, smooth motion,
a 23.976 Hz display mode or a compatible multiple, and audio sync.
