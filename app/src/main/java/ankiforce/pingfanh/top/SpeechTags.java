package ankiforce.pingfanh.top;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reconnects rendered AV references with the language, voice, speed and fields of their Anki template. */
final class SpeechTags {
    record Line(String html, String language, List<String> voices, float speed) {}
    private static final Pattern REF = Pattern.compile("\\[anki:play:([qa]):\\d+\\]");
    private static final Pattern SECTION = Pattern.compile("\\{\\{\\s*([#^/])([^{}]+?)\\s*\\}\\}");
    private static final Pattern TTS = Pattern.compile(
            "(?is)\\{\\{\\s*tts\\s+([^:{}]+):([^{}]+)\\}\\}|\\[anki:tts\\s+([^\\]]+)\\](.*?)\\[/anki:tts\\]");
    private static final Pattern FIELD = Pattern.compile("\\{\\{([^{}]+)\\}\\}");
    private static final Pattern CLOZE = Pattern.compile("(?i)\\{\\{c(\\d+)::((?:[^{}]++|\\{(?!\\{)|\\}(?!\\}))*+)\\}\\}");

    static Map<String, Line> resolve(String qfmt, String afmt, String front, String back,
                                     Map<String, String> fields, int ord) {
        Map<String, Line> lines = new HashMap<>();
        bind(lines, "q", qfmt, front, fields, ord);
        bind(lines, "a", afmt, back, fields, ord);
        return lines;
    }

    private static void bind(Map<String, Line> result, String side, String format, String rendered,
                             Map<String, String> fields, int ord) {
        Matcher definitions = TTS.matcher(visibleSections(format, fields));
        Matcher refs = REF.matcher(rendered);
        while (refs.find()) {
            if (!refs.group(1).equals(side) || result.containsKey(refs.group())) continue;
            if (!definitions.find()) break;
            String options = definitions.group(1);
            String value;
            if (options != null) {
                value = field(definitions.group(2), fields, ord, side.equals("a"));
            } else {
                options = definitions.group(3);
                Matcher names = FIELD.matcher(definitions.group(4));
                StringBuffer out = new StringBuffer();
                while (names.find()) names.appendReplacement(out,
                        Matcher.quoteReplacement(field(names.group(1), fields, ord, side.equals("a"))));
                names.appendTail(out);
                value = out.toString();
            }
            String language = "";
            float speed = 1;
            List<String> voices = Collections.emptyList();
            for (String option : options.trim().split("\\s+")) {
                if (option.startsWith("lang=")) language = option.substring(5);
                else if (option.startsWith("voices=")) voices = Arrays.asList(option.substring(7).split(","));
                else if (option.startsWith("speed=")) {
                    try { speed = Float.parseFloat(option.substring(6)); }
                    catch (NumberFormatException ignored) { }
                } else if (!option.contains("=") && language.isEmpty()) language = option;
            }
            result.put(refs.group(), new Line(value, language, voices, Float.isFinite(speed) && speed > 0 ? speed : 1));
        }
    }

    private static String visibleSections(String format, Map<String, String> fields) {
        StringBuilder visible = new StringBuilder();
        ArrayDeque<Boolean> parents = new ArrayDeque<>();
        boolean show = true;
        int start = 0;
        Matcher sections = SECTION.matcher(format);
        while (sections.find()) {
            if (show) visible.append(format, start, sections.start());
            String op = sections.group(1);
            if (op.equals("/")) show = parents.isEmpty() || parents.pop();
            else {
                parents.push(show);
                boolean filled = !fields.getOrDefault(sections.group(2).trim(), "").trim().isEmpty();
                show = show && (op.equals("#") == filled);
            }
            start = sections.end();
        }
        if (show) visible.append(format, start, format.length());
        return visible.toString();
    }

    private static String field(String expression, Map<String, String> fields, int ord, boolean answer) {
        String[] parts = expression.trim().split(":");
        String value = fields.getOrDefault(parts[parts.length - 1].trim(), "");
        List<String> filters = Arrays.asList(parts);
        if (!filters.contains("cloze") && !filters.contains("cloze-only")) return value;
        return clozeText(value, ord, answer, filters.contains("cloze-only"));
    }

    static String clozeText(String value, int ord, boolean answer, boolean only) {
        if (!value.contains("{{")) return only ? "" : value;
        List<String> hidden = new ArrayList<>();
        while (true) {
            Matcher clozes = CLOZE.matcher(value);
            if (!clozes.find()) break;
            StringBuffer text = new StringBuffer();
            do {
                boolean current = Integer.toString(ord + 1).equals(clozes.group(1));
                String body = clozes.group(2);
                int split = body.indexOf("::");
                String content = split < 0 ? body : body.substring(0, split);
                String hint = split < 0 ? "…" : body.substring(split + 2);
                if (current && only) hidden.add(content);
                String replacement = current && !answer ? hint : content;
                clozes.appendReplacement(text, Matcher.quoteReplacement(replacement));
            } while (clozes.find());
            value = clozes.appendTail(text).toString();
        }
        return only ? String.join(", ", hidden) : value;
    }
}
