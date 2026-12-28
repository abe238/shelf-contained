package io.github.abe238.reader;

import android.content.Context;
import android.speech.tts.TextToSpeech;

/** The voice of the device as Android speaks it, for a device that cannot make sound files. This folder is in release builds only, and this is the one place in the app that speaks. */
final class DeviceVoice extends SpeechEngine {
    DeviceVoice(Context context, Speaker.Events events) { super(context, events); }

    @Override int utter(String id, String text) { return tts.speak(text, TextToSpeech.QUEUE_ADD, null, id); }
}
