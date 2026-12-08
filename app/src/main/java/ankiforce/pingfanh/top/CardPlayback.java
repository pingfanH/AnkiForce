package ankiforce.pingfanh.top;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class CardPlayback {
    private static final Pattern SOUND = Pattern.compile("\\[sound:([^\\]]+)]|\\[anki:play:[qa]:\\d+]", Pattern.CASE_INSENSITIVE);
    private final Context context;
    private final MediaFiles media;
    private final CardSpeech speech;
    private final BiConsumer<String, Boolean> hint;
    private final Handler main = new Handler(Looper.getMainLooper());
    private record Clip(String file, SpeechTags.Line line) {}
    private final List<Clip> sounds = new ArrayList<>();
    private boolean closed;
    private MediaPlayer player;
    private int playback;
    private int missingIndex = -1;

    CardPlayback(Context context, MediaFiles media, BiConsumer<String, Boolean> hint) {
        this.context = context;
        this.media = media;
        this.hint = hint;
        speech = new CardSpeech(context);
    }

    // Renderers use the same order for replay links and the current side's playlist.
    String prepare(AnkiDroid.Card card, String face, boolean links) {
        stop();
        missingIndex = -1;
        sounds.clear();
        Matcher tags = SOUND.matcher(face);
        StringBuffer body = new StringBuffer();
        String playLabel = links ? android.text.TextUtils.htmlEncode(context.getString(R.string.play_recording)) : "";
        while (tags.find()) {
            String file = tags.group(1);
            String link = "ankiforce://replay/" + sounds.size();
            SpeechTags.Line line = file == null ? card.speech().get(tags.group()) : null;
            if (links || file != null || line != null) sounds.add(new Clip(file, line));
            tags.appendReplacement(body, links ? "<a class='replay-button soundLink' aria-label='" + playLabel + "' href='" + link
                    + "'><span><svg viewBox='0 0 32 32' aria-hidden='true'><path d='M8 4v24l20-12z'/></svg></span></a>" : "");
        }
        tags.appendTail(body);
        return body.toString();
    }

    boolean hasRecording() {
        for (Clip clip : sounds) if (clip.file() != null) return true;
        return false;
    }

    String speechHtml() {
        StringBuilder html = new StringBuilder();
        for (Clip clip : sounds) if (clip.line() != null) html.append(clip.line().html()).append("<br>");
        return html.toString();
    }

    int size() { return sounds.size(); }
    int missingIndex() { return missingIndex; }

    void useSpeech(SpeechTags.Line line) {
        sounds.add(new Clip(null, line));
    }

    void play(int index, boolean sequence) {
        stop();
        int request = playback;
        Clip clip = sounds.get(index);
        if (clip.file() == null) {
            speech.play(clip.line(), () -> finished(request, index, sequence), message -> {
                if (!closed && request == playback) hint.accept(message, false);
            });
            return;
        }
        String file = clip.file();
        AnkiDroid.IO.execute(() -> {
            try {
                AssetFileDescriptor source = media.asset(file);
                main.post(() -> {
                    try (source) {
                        if (closed || request != playback) return;
                        player = new MediaPlayer();
                        player.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
                        if (source.getDeclaredLength() < 0) player.setDataSource(source.getFileDescriptor());
                        else player.setDataSource(source.getFileDescriptor(), source.getStartOffset(), source.getDeclaredLength());
                        player.setOnPreparedListener(p -> {
                            if (!closed && request == playback && player == p) p.start();
                        });
                        player.setOnCompletionListener(p -> {
                            if (closed || request != playback || player != p) return;
                            finished(request, index, sequence);
                        });
                        player.setOnErrorListener((p, what, extra) -> { audioMissing(request, index); return true; });
                        player.prepareAsync();
                    } catch (IOException | RuntimeException e) { audioMissing(request, index); }
                });
            } catch (IOException | RuntimeException e) {
                main.post(() -> audioMissing(request, index));
            }
        });
    }

    private void finished(int request, int index, boolean sequence) {
        if (closed || request != playback) return;
        if (sequence && index + 1 < sounds.size()) play(index + 1, true);
        else stop();
    }

    private void audioMissing(int request, int index) {
        if (closed || request != playback) return;
        stop();
        missingIndex = index;
        hint.accept(context.getString(R.string.recording_missing, sounds.get(index).file()), true);
    }

    void stop() {
        playback++;
        speech.stop();
        if (player != null) {
            player.release();
            player = null;
        }
    }

    void close() {
        closed = true;
        stop();
        speech.close();
    }
}
