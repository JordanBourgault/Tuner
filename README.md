# Tuner

An Android app for tuning a piano, for pianists rather than technicians.

- **Free tuning:** play a note, see which it is and how far off.
- **Learn wizard:** measures nine strings and works out the piano's own tuning curve. Pianos are saved on the phone.
- **Tune wizard:** string by string through the whole piano: where the wedge goes, which way to turn, and when a string has settled. Stops and resumes.
- **Guitar, violin and ukulele:** a plain tuner for each, with its own pitch of A4, and a tone for every string to tune by ear to.

Sound is measured on the phone and never saved or sent. Android 8 or later.

| Folder | What |
|---|---|
| `engine` | The measuring engine of [Clavier Tuner](https://github.com/clavierhaus/clavier-tuner-foss), unchanged, Apache License 2.0. See `engine/NOTICE.md`. |
| `core` | Our own logic, no Android: note following, curve, pitch check, string sampling, saving |
| `app` | The Android app (Jetpack Compose) |
| `docs` | [Specification](docs/SPEC.md) and the checks that led to it |

Build with JDK 21 and the Android SDK (platform 37):

    ./gradlew :engine:test :core:test :app:testDebugUnitTest :app:assembleDebug

A few tests replay a private recording and are skipped without it.

## Debug recording

Debug builds have a "Debug recording" switch on the home screen. While it is on, everything the microphone hears while the
app listens is kept on the phone together with what was shown, and two buttons mark moments that were not right.

- `tools/pull-takes.sh` copies the recordings from a phone connected over adb into `takes/`, which git ignores.
- `./gradlew :core:replay -Ptake=takes/<name>` plays one through the code as it is now and prints, strike by strike, what
  was shown at the piano beside what would be shown today.
- `./gradlew -q :core:track -Ptake=takes/<name>` gives the same as a table, one line for every 21 ms.
