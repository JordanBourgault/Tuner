# Tuner

An Android app for tuning a piano, for pianists rather than technicians.

- **Free tuning:** play a note, see which it is and how far off.
- **Learn wizard:** measures nine strings and works out the piano's own tuning curve. Pianos are saved on the phone.
- **Tune wizard:** string by string through the whole piano: where the wedge goes, which way to turn, and when a string has settled. Stops and resumes.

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
