# Offline Voice Input

Turns speech into text on Android, entirely on the phone. The app has no internet permission, no account and no tracking, and it never stores recordings.

[<img src="https://f-droid.org/badge/get-it-on.png"
alt="Get it on F-Droid"
height="80">](https://f-droid.org/packages/dev.notune.transcribe/)
[<img src="https://play.google.com/intl/en_us/badges/images/generic/en-play-badge.png"
alt="Get it on Google Play"
height="80">](https://play.google.com/store/apps/details?id=dev.notune.transcribe)
[<img src=".github/badges/get-it-on-obtainium.png"
alt="Get it on Obtainium"
height="80">](https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22dev.notune.transcribe%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2Fnotune%2Fandroid_transcribe_app%22%2C%22author%22%3A%22notune%22%2C%22name%22%3A%22Offline%20Voice%20Input%22%2C%22additionalSettings%22%3A%22%7B%5C%22apkFilterRegEx%5C%22%3A%5C%22fdroid%5C%22%2C%5C%22invertAPKFilter%5C%22%3Atrue%7D%22%7D)

<p>
  <img src="docs/screenshots/panel.png" width="32%" alt="The voice panel over a chat">
  <img src="docs/screenshots/keyboard.png" width="32%" alt="The voice keyboard while recording">
  <img src="docs/screenshots/subtitles.png" width="32%" alt="Live subtitles over a video">
</p>
<p>
  <img src="docs/screenshots/file.png" width="32%" alt="The text of an audio file">
  <img src="docs/screenshots/models.png" width="32%" alt="The list of speech models">
  <img src="docs/screenshots/home.png" width="32%" alt="The home screen: voice input is ready">
</p>

## What it does

- **Voice input in any app**: a small panel for the microphone button of keyboards, apps and websites
- **Voice keyboard** with a large record button, space, enter, backspace and a key back to the previous keyboard. Slide along the space bar to move the cursor, and from backspace to the left to delete words.
- **Speech recognition service** for apps that use Android's `SpeechRecognizer`
- **Live subtitles** for videos, podcasts and other sound (Android 10 and newer)
- **Text from audio and video files**, also from recordings that last for hours
- **Models**: open a `.gguf` file for [transcribe.cpp](https://github.com/handy-computer/transcribe.cpp) with the app, switch between models, measure their speed. Some translate into English.

The included model understands 25 languages: Bulgarian, Croatian, Czech, Danish, Dutch, English, Estonian, Finnish, French, German, Greek, Hungarian, Italian, Latvian, Lithuanian, Maltese, Polish, Portuguese, Romanian, Russian, Slovak, Slovenian, Spanish, Swedish and Ukrainian. Models for more languages can be added.

The app itself is available in English, German, Spanish, Catalan, French, Italian, Portuguese and Russian. It needs Android 8 or newer and a 64-bit processor.

## Which keyboards work with it?

| Keyboard | |
|---|---|
| HeliBoard, FlorisBoard, AnySoftKeyboard, Unexpected Keyboard | Turn on the voice keyboard of this app. Their microphone key then opens it. |
| SwiftKey | Turn off *Multi-modal voice typing* in its settings under *Rich input*. Its microphone key then opens the voice panel. |
| Gboard, Samsung Keyboard | Their microphone key only works with the voice input of Google or Samsung. Switch to the voice keyboard of this app instead. |

The help page in the app explains the steps.

On Android 17, SwiftKey can lose the text that the voice panel returns. In the app settings, turn on **Direct text insertion** and enable the accessibility service if SwiftKey does not insert the result itself. The text is also copied to the clipboard; the service only writes it into a safe editable field and never reads the field's contents. If Android refuses to turn on the service with a “Restricted setting” message, allow restricted settings for Offline Voice Input in the app's Android settings and try again.

## Editions

| Edition | Gradle flavor | Speech model |
|---|---|---|
| Google Play | `play` | included, as an asset pack |
| Complete APK | `complete` | included |
| Without a model (F-Droid) | `fdroid` | downloaded in the browser and imported on first start |

The included model is [Parakeet Ultra](https://huggingface.co/moondream/parakeet-ultra) (25 European languages, CC-BY-4.0) in the 4-bit version from [handy-computer](https://huggingface.co/handy-computer/parakeet-ultra-gguf). `tools/repack_model.py` stores some of its tensors in another format, so that the app can use the file straight from the APK and needs much less memory.

## Building

You need JDK 17 or newer and the Android SDK with NDK 28.2.13676358 and CMake 3.22.1.

```sh
git clone --recurse-submodules https://github.com/notune/android_transcribe_app.git
cd android_transcribe_app
./gradlew :app:assembleFdroidDebug      # without a model

tools/fetch_model.sh                    # downloads and prepares the model, 486 MB
./gradlew :app:assembleCompleteDebug
```

transcribe.cpp is a submodule. The build works on a copy of it with `third_party/patches/transcribe.cpp.patch` applied, which adds loading a model from a part of a file (needed to use it inside the APK), limits the CPU variants that are built, and contains the fix from [pull request 218](https://github.com/handy-computer/transcribe.cpp/pull/218), without which live text stops after the end of a sentence.

## Tests

```sh
./gradlew :app:testFdroidDebugUnitTest

# On a device or emulator. The import test needs a small model, the live text test the recommended Nemotron:
adb push whisper-tiny-Q8_0.gguf nemotron-3.5-asr-streaming-0.6b-Q4_K_M.gguf /data/local/tmp/
./gradlew :app:connectedCompleteDebugAndroidTest
```

The tests on the device play the part of other apps and replace the microphone with a recording, so they need no sound.

## Code

Everything is in `app/src/main/kotlin/dev/notune/transcribe`:

| Package | |
|---|---|
| `engine` | the one loaded model that all features share, voice activity detection, joining of text |
| `dictation` | a recording and how it becomes text; text that could not be inserted |
| `audio` | microphone, resampling, audio focus |
| `panel`, `keyboard`, `recognizer`, `subtitles`, `files` | one package for each feature |
| `models` | recommended models, import, speed test |
| `ui`, `settings` | the screens of the app |

`app/src/main/cpp/native.cpp` connects Kotlin with transcribe.cpp. Releases are described in [docs/releasing.md](docs/releasing.md).

## License

Apache License 2.0, see [LICENSE](LICENSE). The licenses of the parts it uses are listed in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
