package dev.notune.transcribe;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.widget.TextView;

/**
 * Listens through Android's SpeechRecognizer and shows what it gets.
 * Started with "panel", it asks for the panel instead, as keyboards do.
 */
public class OtherApp extends Activity implements RecognitionListener {
    private TextView log;
    private SpeechRecognizer recognizer;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        log = new TextView(this);
        log.setPadding(40, 300, 40, 40);
        setContentView(log);
        String app = getPackageName().replaceAll("\\.test$", "");
        if (getIntent().hasExtra("panel")) {
            if (state == null) startActivityForResult(new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).setPackage(app), 1);
            return;
        }
        recognizer = SpeechRecognizer.createSpeechRecognizer(this, new ComponentName(app, "dev.notune.transcribe.VoiceRecognitionService"));
        recognizer.setRecognitionListener(this);
        recognizer.startListening(new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US"));
    }

    @Override
    protected void onDestroy() {
        if (recognizer != null) recognizer.destroy();
        super.onDestroy();
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        log.append("answer " + result + " " + (data == null ? null : data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)));
    }

    /** Never used; it makes this app one that has a keyboard. */
    public static class Keyboard extends android.inputmethodservice.InputMethodService { }

    @Override public void onReadyForSpeech(Bundle params) { log.append("ready "); }
    @Override public void onBeginningOfSpeech() { log.append("begin "); }
    @Override public void onRmsChanged(float level) { }
    @Override public void onBufferReceived(byte[] buffer) { }
    @Override public void onEndOfSpeech() { log.append("end "); }
    @Override public void onError(int error) { log.append("error " + error); }
    @Override public void onResults(Bundle results) {
        log.append("results " + results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).get(0));
    }
    @Override public void onPartialResults(Bundle results) { }
    @Override public void onEvent(int type, Bundle params) { }
}
