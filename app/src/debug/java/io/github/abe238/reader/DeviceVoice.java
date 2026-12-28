package io.github.abe238.reader;

import android.content.Context;
import android.speech.tts.TextToSpeech;

/** The voice of the device without sound files, for a device that cannot make them. This folder is in debug builds only, and here it says nothing: every piece fails. Its twin in src/release speaks. */
final class DeviceVoice extends SpeechEngine {
    DeviceVoice(Context context, Speaker.Events events) { super(context, events); }

    @Override int utter(String id, String text) { return TextToSpeech.ERROR; }
}
