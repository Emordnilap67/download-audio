# Download Audio

An Android app that saves the sound from a link - a YouTube video, a clip, whatever - as an MP3, right where you want it: your ringtones, alarms, notification sounds, or just a folder of audio.

So basically I wanted my own ringtones and alarm sounds without some sketchy website. Share a link to the app (or paste it), pick where it goes, done. You can even save just a part of it, like the 20 seconds you actually want as a ringtone.

## What it does

- **Share or paste a link** - from YouTube or pretty much anything yt-dlp can read
- **Pick the folder** - inside **RingBox** (Ringtones, Alarms, Notifications - Android lists sounds by those folder names) or **AudioGrab** for everything else. Make new folders inside them right in the app
- **Just a part** - set From and To and it saves only that bit ("<title> - part.mp3"). No colon on your number keyboard? Just type a dot - 1.05 turns into 1:05 by itself
- **Set as** - make any saved sound your ringtone, notification sound or alarm in one tap (Android asks once for permission)
- **It never deletes anything** - it only adds new files and folders inside RingBox and AudioGrab
- **Refresh** - top right, reloads the list

## Install

Grab the APK from the **Releases** page and open it. It asks once for file access so it can save into RingBox and AudioGrab on your phone's storage. The app is big (around 30 MB) because the downloader - Python, ffmpeg and yt-dlp - is built right into it, so it works on its own, no other apps needed.

## Building it yourself

`bash tools/build-ci.sh` with the Android SDK and Java 17 - it fetches the downloader parts (from the youtubedl-android project, pinned, and the newest yt-dlp) and makes `out/DownloadAudio-<version>.apk`. GitHub builds it the same way every time a version tag is pushed.

## Licence

GPL-3.0. Python and ffmpeg come from youtubedl-android (GPL-3.0); yt-dlp is under the Unlicense. Inter fonts: SIL Open Font License, in `assets/fonts`.
