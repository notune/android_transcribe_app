# Releasing

1. Raise `app.versionName` and `app.versionCode` in `gradle.properties`.
2. Describe the changes in `fastlane/metadata/android/<language>/changelogs/<versionCode>.txt` (at most 500 characters).
3. For more than that, write `docs/release-notes/<versionName>.md`. It becomes the text of the GitHub release; without it, the English changelog is used.
4. Push to `main`.

If there is no tag for the new version name yet, the workflow `.github/workflows/build.yml` tests the app, builds and signs it, and creates the tag and a GitHub release with

- `offline-voice-input-<version>.aab` for Google Play,
- `offline-voice-input-<version>.apk` with the speech model,
- `offline-voice-input-<version>-fdroid.apk`, the edition for F-Droid, without a model. Keep `fdroid` in the name: the Obtainium link in the README tells the two APKs apart by it,
- `SHA256SUMS`.

To try the signed files first, push to a branch whose name starts with `release/`. The workflow does the same there, but keeps the files as an artifact of the run (`signed`) and publishes nothing.

It needs these action secrets: `KEYSTORE_BASE64` (the keystore, `base64 -w0`), `STORE_PASS`, `KEY_ALIAS`, `KEY_PASS`.

Before anything is published, the workflow checks that the APKs have the certificate of the earlier releases and no internet permission.

## Google Play

The speech model is an install-time asset pack, because the app itself may have at most 500 MB on Google Play.

Play Console asks for some explanations:

- **Privacy policy**: `PRIVACY.md`. **Data safety**: no data is collected or shared.
- **Foreground services**
  - *Microphone*: the user dictates with the voice keyboard and may hide the keyboard while speaking.
  - *Media projection*: live subtitles for the sound that the phone plays, started by the user.
  - *Media processing* and, before Android 15, *data sync*: turns an audio file that the user picked into text, which can take many minutes.

Titles, short descriptions, changelogs and images are in `fastlane/metadata/android`. The long descriptions for Google Play are in `docs/google-play`, because the edition there always includes the model. `tools/make_store_images.py` makes the images again.

## Names that must stay

Android remembers the keyboard that is turned on, the default for voice input and the icon on the home screen by class names. `RustInputMethodService`, `VoiceRecognitionService`, `RecognizeActivity` and `MainActivity` in the package `dev.notune.transcribe` come from the versions before 1.0 and must not be renamed. `Upgrade.kt` takes over the models and settings of those versions.

## F-Droid

The recipe builds the flavor `fdroid` with `submodules: true` and `gradle: [fdroid]`. The store texts are read from this repository.
