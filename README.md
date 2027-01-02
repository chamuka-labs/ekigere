# Ekigere

Ekigere (Luganda: footstep) records a real place by walking it. An offline Android app keeps the track, photos with position and direction, voice notes, markers, outlines and measurements, and exports them to open formats. Use it for a farm, a building, a home or any other project where you need to know what is there before you change it. It is a Chamuka Labs project and can feed [Ekifo](https://github.com/chamuka-labs/ekifo).

**Your records stay on the device.** They leave it only through an export you start. The app uses the network for one thing: when you press "Check for updates" it asks GitHub for a newer version, and sends nothing about you, the device or your records. One file does this (`update/GitHub.kt`), and Android is told to trust no other server (`res/xml/network.xml`).

It gives reconnaissance, not a survey and not a legal boundary.

## Check and restore an export
The export is the only second copy of your records, so check it after copying it off the device:
```bash
python3 tools/verify/check_export.py <export folder or .zip>     # --json for the whole report
```
It needs only Python, uses no network and writes nothing. It lists each walk with its markers, photos and voice notes, the area each is in, transcript state, checksums, GPS accuracy and measurements, and says whether anything is damaged or absent. It prints no positions.

To bring records back onto a replacement device: copy the export folder to it, open Export, then **Check or restore an export**. Checking changes nothing and says how the export differs from what the device holds. Restoring works only on a device with no records, so nothing can be overwritten. The restored device takes over the old one's name in Ekifo batches, so stop recording on the old one.

To send a proposal to Ekifo as a proposal, mark its area **Planned**. Its outline and the items linked to it then arrive as plans, which Ekifo keeps out of what exists. An area left as Idea, the starting value, is sent like any other.

An export made with "Include photos and voice notes" off is small enough to send, and marks each file `withheld`, which is not the same as `missing`. It is not a full copy.

## Rules the code keeps
- Records are only ever added. The database refuses UPDATE and DELETE; a correction is a new event (`core/Model.kt`, `data/Store.kt`).
- Each GPS point is on disk before the next one. A killed app picks up the open walk by itself.
- A position older than 5 seconds is never used as "here". A photo or note without a fresh fix is still saved, without a position.
- Walked, drawn and surveyed outlines are labelled and never mixed.
- `AVOID` markers are always drawn on top and cannot be hidden.
- No Google Play services: the build fails if one appears.

## Install
Download `ekigere.apk` from [Releases](https://github.com/chamuka-labs/ekigere/releases) and install it on an arm64 device with Android 10 or later. `gh attestation verify ekigere.apk -R chamuka-labs/ekigere` shows that it was built here from this code. Builds marked pre-release have not been tried in the field yet.

After that the app updates itself: Settings, Check for updates. It checks the file and its signing key, and Android asks you before it installs. Turn on "Also offer test builds" to get pre-releases.

## Build
You need JDK 17 or later and the Android SDK.
```bash
./scripts/install-hooks.sh                # once per clone: blocks private data, see CONTRIBUTING.md
tools/models/fetch_sherpa_aar.sh          # once: the speech library, checked against a pinned sha256
./gradlew :app:testDebugUnitTest :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```
To sign with your own key, set `ekigere.keystore` and `ekigere.keystore.password` in `~/.gradle/gradle.properties`. An app signed with another key cannot update the installed one, and **uninstalling deletes the records**.

## Optional files
The app records without them.
```bash
F=/sdcard/Android/data/io.github.chamukalabs.ekigere/files
uv run tools/landpack/build.py --center LAT,LON --half-km 3 --out landpack-out --outline outline.geojson --points points.geojson
adb push landpack-out/. $F/landpack/      # satellite images, slope, outline
uv run tools/models/prepare.py
adb push models-out/. $F/models/          # photo tags and speech
```
Land packs hold real positions. They are ignored by git and must stay out of it.

## Device settings
Allow location all the time, camera and microphone. Some makers stop apps with the screen off: on a Huawei device search the settings for Launch manager (App launch on some), set Ekigere to manual and turn on all three switches.

## License
MIT, see [LICENSE](LICENSE) and [NOTICE](NOTICE).
