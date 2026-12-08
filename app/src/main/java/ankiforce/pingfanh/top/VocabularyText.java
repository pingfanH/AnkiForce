package ankiforce.pingfanh.top;

import android.text.Html;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class VocabularyText {
    private static final Pattern ANSWER_DIVIDER = Pattern.compile(
            "(?i)<hr\\b[^>]*?\\s+id\\s*=\\s*(?:'answer'|\"answer\"|answer(?=[\\s/>]))[^>]*>");
    private static final Pattern CLOZE = Pattern.compile("(?i)\\bclass\\s*=\\s*(?:['\"][^'\"]*\\bcloze\\b|cloze\\b)");
    private static final Pattern JAPANESE_WORD = Pattern.compile("[\\p{sc=Han}ぁ-ヿ々ー]+");
    private static final Pattern PART_OF_SPEECH = Pattern.compile(
            "[【\\[（(]\\s*(?:(?:代名[词詞]?|代|名[词詞]?|自他|自|他|五段?|一[段类類]|動詞|动词|形容[词詞動动]?|形|副[词詞]?|連体|接続|感動|助[词詞]?|サ変|する|专|專)[\\s・/、]*)+[】\\]）)]");
    private static final Pattern RUBY = Pattern.compile("(?is)<ruby\\b[^>]*>(.*?)</ruby>");
    private static final Pattern RT = Pattern.compile("(?is)<rt\\b[^>]*>(.*?)</rt>");
    private static final Pattern FURIGANA = Pattern.compile("([\\p{sc=Han}々]+)\\[([ぁ-ヿ]+)]");
    private static final Pattern READING_PREFIX = Pattern.compile(
            "^([ぁ-ヿー]+|[A-Za-zāīūēōĀĪŪĒŌ'’-]+)(?:\\s+|(?=[【（(\\[]))(.+)$");
    private static final Pattern READING_LINE = Pattern.compile(
            "(?im)^[ \\t]*(?:假名|片假名|仮名|かな|读音|讀音|読み方?|reading|kana)[ \\t]*[:：][ \\t]*([^\\n]+)");
    private static final Pattern MEANING_LINE = Pattern.compile(
            "(?im)^[ \\t]*(?:中文释义|中文釋義|释义|釋義|含义|翻译|翻譯|意味|meaning|definition)[ \\t]*[:：][ \\t]*");
    private static final Pattern EXAMPLE_HEADING = Pattern.compile(
            "(?i)(?:例句|例文|例子|用例|examples?|备注|備考)\\s*\\d*\\s*(?:[:：].*)?");
    private static final Pattern KANA = Pattern.compile("[\\p{sc=Hiragana}\\p{sc=Katakana}]");
    private static final Pattern HAN = Pattern.compile("\\p{sc=Han}");
    private static final Pattern TAG_OR_NEWLINE = Pattern.compile("<[a-zA-Z/!?](?:[^>\"']++|\"[^\"]*\"|'[^']*')*+>|\\r\\n|[\\r\\n]");
    final String front, back, pronunciation;

    VocabularyText(AnkiDroid.Card card) {
        Map<String, String> fields = new HashMap<>();
        card.fields().forEach((name, value) -> fields.put(name.toLowerCase(Locale.ROOT)
                .replaceAll("[\\s_-]+", ""), value));
        String headword = field(fields, "word", "vocabulary", "expression", "vocab", "vocabkanji", "wordkanji", "vocabexpression",
                "单词", "單詞", "日语单词", "词条", "词汇", "単語", "見出し語", "日文", "日语", "漢字", "汉字", "表記", "japanese", "kanji");
        String word = baseLines(headword).replaceAll("\\s+", " ").trim();
        String frontLines = baseLines(card.front());
        String renderedFront = frontLines.replaceAll("\\s+", " ").trim();
        boolean wordOnFront = JAPANESE_WORD.matcher(word).matches() && containsWord(renderedFront, word);
        boolean cloze = CLOZE.matcher(card.front()).find();
        Matcher divider = ANSWER_DIVIDER.matcher(card.back());
        String html = divider.find() ? card.back().substring(divider.end()) : card.back();
        String prompt = renderedFront;
        if (wordOnFront && !cloze) prompt = word;
        else if (word.isEmpty() && !cloze) {
            String[] rows = frontLines.split("\\s*\\n\\s*", 3);
            String first = rows[0].trim();
            boolean repeatedKanaWord = rows.length > 1 && first.equals(rows[1]) && KANA.matcher(first).find();
            if (JAPANESE_WORD.matcher(first).matches() && (repeatedKanaWord || PART_OF_SPEECH.matcher(html).find())) prompt = first;
        }
        front = prompt;
        boolean japanesePrompt = JAPANESE_WORD.matcher(front).matches();
        if (cloze || !japanesePrompt || (!word.isEmpty() && !wordOnFront) || text(html).isEmpty()) {
            // Reverse, cloze and general-purpose cards keep the question and answer supplied by the template.
            back = text(html);
            pronunciation = "";
            return;
        }

        String rawMeaning = field(fields, "中文释义", "中文釋義", "中文翻译", "中文翻譯", "中文意思", "中文含义", "中文含義", "中文解释", "中文",
                "简明释义", "单词释义", "单词解释", "释义", "釋義", "翻译", "翻譯", "含义", "解释", "意思", "词义", "訳", "意味", "translation", "chinesemeaning",
                "meaning", "wordmeaning", "vocabmeaning", "definition", "worddefinition", "gloss");
        Set<String> examples = exampleFieldLines(fields);
        String namedMeaning = meaningLines(lines(rawMeaning), front, examples);
        if (!wordOnFront && stripPartOfSpeech(namedMeaning).equals(front)) {
            back = text(html);
            pronunciation = "";
            return;
        }
        String readingField = field(fields, "katakana", "kana", "reading", "wordreading", "vocabreading", "vocabkana", "furigana",
                "片假名", "片仮名", "单词假名", "日语假名", "日語假名", "假名", "仮名", "平假名", "读音", "讀音", "読み方", "読み", "よみ", "かな", "カナ");
        String reading = rubyReading(readingField);
        if (reading.isEmpty()) reading = text(readingField);
        if (reading.isEmpty()) reading = rubyReading(headword);
        if (reading.isEmpty()) reading = rubyReading(card.front());
        if (reading.isEmpty()) reading = text(field(fields, "romaji", "roumaji", "罗马音", "羅馬音", "罗马字", "ローマ字"));

        if (reading.isEmpty() && front.matches("[ぁ-ヿー]+")) reading = KanaReading.original(front);

        String answerLines = lines(html);
        Matcher readingLine = READING_LINE.matcher(answerLines);
        if (reading.isEmpty() && readingLine.find()) reading = readingLine.group(1).trim();
        Matcher meaningLine = MEANING_LINE.matcher(answerLines);
        boolean labeledMeaning = meaningLine.find();
        String source = labeledMeaning ? READING_LINE.matcher(answerLines.substring(meaningLine.end())).replaceAll("") : answerLines;
        String detail = meaningLines(source, front, examples);
        boolean examplesRemoved = !detail.equals(source.replaceAll("\\s+", " ").trim());
        if (detail.startsWith(front + " ")) detail = detail.substring(front.length()).trim();
        Definition rendered = definition(detail, reading);
        if (reading.isEmpty()) reading = rendered.reading();
        Definition named = definition(namedMeaning, reading);
        if (reading.isEmpty()) reading = named.reading();
        // Multiple templates may ask different questions about the same headword.
        // Use a note's meaning only when this particular answer actually displays it.
        String renderedMeaning = rendered.meaning();
        boolean usesMeaning = !named.meaning().isEmpty() && renderedMeaning.replaceAll("\\s+", "")
                .contains(named.meaning().replaceAll("\\s+", ""));
        if (!usesMeaning && !named.meaning().isEmpty()) {
            String fieldText = text(rawMeaning);
            usesMeaning = !fieldText.isEmpty() && answerLines.replaceAll("\\s+", "").contains(fieldText.replaceAll("\\s+", ""));
        }
        if (!named.meaning().isEmpty() && !usesMeaning && rendered.reading().isEmpty() && !labeledMeaning) {
            boolean readingOnly = !reading.isEmpty() && KanaReading.equivalent(reading, detail);
            back = readingOnly ? detail : text(html);
            pronunciation = readingOnly ? reading : "";
            return;
        }
        String translation = usesMeaning ? named.meaning() : renderedMeaning;
        pronunciation = reading;
        if (reading.isEmpty()) back = usesMeaning || labeledMeaning || examplesRemoved ? translation : text(html);
        else if (translation.isEmpty() || KanaReading.equivalent(reading, translation)) back = reading;
        else back = reading + "　" + translation;
    }

    private record Definition(String reading, String meaning) {}

    private static Definition definition(String detail, String knownReading) {
        Matcher prefix = READING_PREFIX.matcher(detail);
        if (prefix.matches()) {
            String candidate = prefix.group(1), rest = prefix.group(2);
            // A POS tag or a matching reading field distinguishes romaji from the start of a translation.
            if (!KanaReading.original(candidate).isEmpty() && (candidate.matches("[ぁ-ヿー]+") || PART_OF_SPEECH.matcher(rest).lookingAt()
                    || KanaReading.equivalent(candidate, knownReading))) return new Definition(candidate, stripPartOfSpeech(rest));
        }
        return new Definition("", stripPartOfSpeech(detail));
    }

    private static boolean containsWord(String front, String word) {
        if (front.equals(word)) return true;
        // Match a complete display segment, so a hidden answer that is merely a substring stays hidden.
        return Pattern.compile("(?<![\\p{L}\\p{N}])" + Pattern.quote(word) + "(?![\\p{L}\\p{N}])").matcher(front).find();
    }

    private static String field(Map<String, String> fields, String... names) {
        for (String name : names) {
            String value = fields.get(name);
            if (value != null && !value.trim().isEmpty()) return value;
        }
        return "";
    }

    private static String stripPartOfSpeech(String value) {
        return PART_OF_SPEECH.matcher(value).replaceAll(" ").replaceAll("\\s+", " ").trim();
    }

    private static Set<String> exampleFieldLines(Map<String, String> fields) {
        Set<String> starts = new HashSet<>();
        fields.forEach((name, html) -> {
            if (name.contains("例句") || name.contains("例文") || name.contains("用例")
                    || name.contains("example") || name.contains("sentence")) {
                String value = lines(html);
                if (!value.isEmpty()) starts.add(value.split("\\n", 2)[0].trim());
            }
        });
        return starts;
    }

    private static String meaningLines(String value, String word, Set<String> examples) {
        String[] rows = value.trim().split("\\s*\\n\\s*");
        StringBuilder result = new StringBuilder();
        boolean hasChineseSense = false;
        for (int i = 0; i < rows.length; i++) {
            String row = rows[i].trim();
            if (EXAMPLE_HEADING.matcher(row).matches()) break;
            if (result.length() > 0 && !row.equals(word) && examples.contains(row)
                    && (hasChineseSense || !isChineseText(row))) break;
            if (hasChineseSense && i + 1 < rows.length && bilingualExample(row, rows[i + 1], word)) break;
            if (result.length() > 0) result.append(' ');
            result.append(row);
            if (!row.equals(word) && isChineseText(stripPartOfSpeech(row))) hasChineseSense = true;
        }
        return result.toString().replaceAll("\\s+", " ").trim();
    }

    private static boolean isChineseText(String row) {
        return HAN.matcher(row).find() && !KANA.matcher(row).find();
    }

    private static boolean bilingualExample(String row, String next, String word) {
        // For decks without example fields or headings, require a Japanese sentence and its Chinese translation.
        if (!isChineseText(next) || !KANA.matcher(row).find() || row.equals(word)) return false;
        return (row.startsWith(word) && KANA.matcher(row.substring(word.length())).find())
                || row.matches(".*(?:です|ます|でした|ました|だった|った|ですか)[。？！!?]?");
    }

    private static String baseLines(String html) {
        return lines(FURIGANA.matcher(RT.matcher(html).replaceAll("")).replaceAll("$1"));
    }

    private static String rubyReading(String html) {
        String annotated = FURIGANA.matcher(html).replaceAll("$2");
        if (!annotated.equals(html)) return KanaReading.original(text(annotated));
        Matcher ruby = RUBY.matcher(html);
        if (!ruby.find()) return "";
        StringBuffer out = new StringBuffer();
        do {
            Matcher rt = RT.matcher(ruby.group(1));
            StringBuilder reading = new StringBuilder();
            while (rt.find()) reading.append(text(rt.group(1)));
            ruby.appendReplacement(out, Matcher.quoteReplacement(reading.toString()));
        } while (ruby.find());
        return KanaReading.original(text(ruby.appendTail(out).toString()));
    }

    static String text(String html) {
        return lines(html).replaceAll("\\s+", " ").trim();
    }

    private static String lines(String html) {
        if (html.isEmpty()) return "";
        String body = html.replaceAll("(?is)<(script|style|head|rp)\\b[^>]*>.*?</\\1\\s*>", "")
                .replaceAll("(?i)<hr\\b[^>]*>", "<br>").replaceAll("(?i)\\[(?:sound:|anki:play:)[^\\]]*]", "");
        // Note fields may use literal newlines even when a template wraps them in HTML.
        if (body.indexOf('\n') >= 0 || body.indexOf('\r') >= 0) {
            Matcher tokens = TAG_OR_NEWLINE.matcher(body);
            StringBuffer withBreaks = new StringBuffer();
            while (tokens.find()) {
                if (body.charAt(tokens.start()) != '<') tokens.appendReplacement(withBreaks, "<br>");
            }
            body = tokens.appendTail(withBreaks).toString();
        }
        return Html.fromHtml(body, Html.FROM_HTML_MODE_COMPACT).toString().replace("\uFFFC", "").replace('\u00A0', ' ').trim();
    }
}
