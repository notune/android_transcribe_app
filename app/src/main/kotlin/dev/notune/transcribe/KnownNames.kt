package dev.notune.transcribe

import dev.notune.transcribe.keyboard.VoiceKeyboard
import dev.notune.transcribe.recognizer.RecognizerService

// Android remembers by these names which keyboard is turned on and which app recognizes speech.
// They come from the versions before 1.0. With other names, an update would turn both off.

class RustInputMethodService : VoiceKeyboard()

class VoiceRecognitionService : RecognizerService()
