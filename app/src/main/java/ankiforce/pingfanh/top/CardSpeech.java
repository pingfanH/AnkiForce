package ankiforce.pingfanh.top;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import android.text.Html;

import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

final class CardSpeech {
    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private TextToSpeech engine;
    private boolean ready, closed;
    private int generation;
    private Runnable pending, completed;
    private Consumer<String> error;
    private String lastId;

    CardSpeech(Context context) { this.context = context.getApplicationContext(); }

    void play(SpeechTags.Line line, Runnable done, Consumer<String> failed) {
        stop();
        completed = done;
        error = failed;
        if (line == null) { failed.accept(context.getString(R.string.speech_unreadable)); return; }
        pending = () -> speak(line);
        if (ready) { pending.run(); return; }
        if (engine != null) return;
        engine = new TextToSpeech(context, status -> main.post(() -> {
            if (closed) return;
            if (status != TextToSpeech.SUCCESS) {
                engine.shutdown();
                engine = null;
                if (error != null) error.accept(context.getString(R.string.speech_engine_failed));
                return;
            }
            ready = true;
            engine.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String id) {}
                @Override public void onDone(String id) {
                    main.post(() -> { if (id.equals(lastId) && completed != null) completed.run(); });
                }
                @Override public void onError(String id) {
                    main.post(() -> {
                        if (id.startsWith(generation + "/") && error != null) error.accept(context.getString(R.string.speech_play_failed));
                    });
                }
            });
            if (pending != null) pending.run();
        }));
    }

    private void speak(SpeechTags.Line line) {
        pending = null;
        Locale locale = Locale.forLanguageTag(line.language().replace('_', '-'));
        if (engine.setLanguage(locale) < TextToSpeech.LANG_AVAILABLE) {
            error.accept(context.getString(R.string.speech_voice_missing, line.language()));
            return;
        }
        Set<Voice> voices = engine.getVoices();
        if (voices != null) {
            outer: for (String wanted : line.voices()) {
                String name = wanted.replaceFirst("(?i)^Android_", "");
                for (Voice voice : voices) {
                    if (voice.getName().replace(' ', '_').equalsIgnoreCase(name)) {
                        engine.setVoice(voice);
                        break outer;
                    }
                }
            }
        }
        engine.setSpeechRate(line.speed());
        String html = line.html().replaceAll("(?is)\\[(?:sound|anki:play):[^\\]]*]", "");
        String text = Html.fromHtml(html, Html.FROM_HTML_MODE_COMPACT).toString().trim();
        if (text.isEmpty()) { error.accept(context.getString(R.string.speech_empty)); return; }
        int limit = TextToSpeech.getMaxSpeechInputLength();
        int start = 0;
        while (start < text.length()) {
            int end = Math.min(text.length(), start + limit);
            if (end < text.length() && Character.isHighSurrogate(text.charAt(end - 1))) end--;
            lastId = generation + "/" + end;
            if (engine.speak(text.substring(start, end), TextToSpeech.QUEUE_ADD, null, lastId) == TextToSpeech.ERROR) {
                error.accept(context.getString(R.string.speech_play_failed));
                return;
            }
            start = end;
        }
    }

    void stop() {
        generation++;
        lastId = null;
        pending = null;
        completed = null;
        error = null;
        if (ready) engine.stop();
    }

    void close() {
        stop();
        closed = true;
        if (engine != null) engine.shutdown();
    }
}
