package ankiforce.pingfanh.top;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class OverlayFields {
    private final SharedPreferences prefs;

    OverlayFields(Context context) {
        prefs = context.getSharedPreferences("overlay_fields", Context.MODE_PRIVATE);
    }

    private static String key(long deck, long model, boolean answer) {
        return deck + "/" + model + (answer ? "/back" : "/front");
    }

    Set<String> selected(long deck, long model, boolean answer) {
        return prefs.getStringSet(key(deck, model, answer), Collections.emptySet());
    }

    void save(long deck, long model, boolean answer, Set<String> names) {
        String key = key(deck, model, answer);
        SharedPreferences.Editor edit = prefs.edit();
        if (names.isEmpty()) edit.remove(key);
        else edit.putStringSet(key, new HashSet<>(names));
        edit.apply();
    }

    boolean showVoice(List<Long> decks, long model, boolean answer) {
        return faceOption(decks, model, answer, "/show_voice", true);
    }

    private boolean faceOption(List<Long> decks, long model, boolean answer, String option, boolean fallback) {
        for (long deck : decks) {
            String key = key(deck, model, answer) + option;
            if (prefs.contains(key)) return prefs.getBoolean(key, fallback);
        }
        return fallback;
    }

    void setShowVoice(List<Long> decks, long model, boolean answer, boolean enabled) {
        String key = key(decks.get(0), model, answer) + "/show_voice";
        if (showVoice(decks.subList(1, decks.size()), model, answer) == enabled) prefs.edit().remove(key).apply();
        else prefs.edit().putBoolean(key, enabled).apply();
    }

    boolean autoplay(List<Long> decks, long model, boolean answer, boolean planDefault) {
        return faceOption(decks, model, answer, "/autoplay", planDefault);
    }

    void setAutoplay(long deck, long model, boolean answer, boolean enabled) {
        prefs.edit().putBoolean(key(deck, model, answer) + "/autoplay", enabled).apply();
    }

    String voiceName(long deck, long model) {
        return prefs.getString(deck + "/" + model + "/voice", null);
    }

    void saveVoice(long deck, long model, String field) {
        prefs.edit().putString(deck + "/" + model + "/voice", field).apply();
    }

    String voice(AnkiDroid.Card card, boolean answer) {
        for (long deck : card.deckLineage()) {
            String name = voiceName(deck, card.modelId());
            if (name != null) {
                String html = card.fields().getOrDefault(name, "");
                return card.cloze() ? SpeechTags.clozeText(html, card.key().ord(), answer, false) : html;
            }
        }
        return null;
    }

    static String preview(Context context, String html) {
        String value = VocabularyText.text(html.replaceAll("(?i)\\[sound:([^\\]]+)\\]", "$1")
                .replaceAll("(?i)<img\\b[^>]*>", context.getString(R.string.field_image)));
        if (value.isEmpty()) return context.getString(R.string.field_empty);
        return value.codePointCount(0, value.length()) <= 96 ? value : value.substring(0, value.offsetByCodePoints(0, 96)) + "…";
    }

    // null selects the automatic renderer. An empty string is an explicitly configured but empty face.
    String face(AnkiDroid.Card card, boolean answer) {
        for (long deck : card.deckLineage()) {
            Set<String> names = selected(deck, card.modelId(), answer);
            if (names.isEmpty()) continue;
            List<String> values = new ArrayList<>();
            card.fields().forEach((name, html) -> {
                if (names.contains(name) && !html.trim().isEmpty()) {
                    values.add(card.cloze() ? SpeechTags.clozeText(html, card.key().ord(), answer, false) : html);
                }
            });
            return String.join("　", values);
        }
        return null;
    }

    static String shortLabels(String text, AnkiDroid.Card card) {
        for (String name : new String[]{card.deckName(), card.modelName(), card.templateName()}) {
            if (name == null || !name.contains("::") || !text.contains(name)) continue;
            String label = "(?<![\\p{L}\\p{N}_:])" + Pattern.quote(name) + "(?![\\p{L}\\p{N}_:])";
            text = text.replaceAll(label, Matcher.quoteReplacement(AnkiDroid.shortName(name)));
        }
        return text;
    }
}
