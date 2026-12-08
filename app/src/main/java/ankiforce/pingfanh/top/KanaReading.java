package ankiforce.pingfanh.top;

import java.text.Normalizer;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Keeps the supplied spelling for display. The comparison key only identifies equivalent readings. */
final class KanaReading {
    private static final Map<String, String> MORA = syllables();

    static String original(String reading) {
        return comparisonKey(reading).isEmpty() ? "" : reading.trim();
    }

    static boolean equivalent(String first, String second) {
        if (first.isEmpty() || second.isEmpty()) return false;
        if (first.equals(second)) return true;
        String key = comparisonKey(first);
        return !key.isEmpty() && key.equals(comparisonKey(second));
    }

    private static String comparisonKey(String reading) {
        String value = Normalizer.normalize(reading.trim(), Normalizer.Form.NFKC);
        // Japanese decks often append a pitch-accent number, e.g. かれ① or かれ[1].
        value = value.replaceFirst("(?<=[ぁ-ヿ])\\s*(?:[0-9]+|\\[[0-9]+]|\\([0-9]+\\))$", "");
        if (value.isEmpty()) return "";
        if (value.matches("[ぁ-ゖゝゞァ-ヺヽヾー・\\s]+")) {
            StringBuilder kana = new StringBuilder();
            for (char c : value.toCharArray()) {
                boolean hiragana = (c >= 'ぁ' && c <= 'ゖ') || c == 'ゝ' || c == 'ゞ';
                kana.append(hiragana ? (char) (c + 0x60) : c);
            }
            return kana.toString();
        }
        String latin = value.toLowerCase(Locale.ROOT).replace('’', '\'')
                .replace("ā", "aー").replace("ī", "iー").replace("ū", "uー")
                .replace("ē", "eー").replace("ō", "oー");
        if (!latin.matches("[a-zー'-]+")) return "";
        StringBuilder kana = new StringBuilder();
        for (int i = 0; i < latin.length();) {
            char c = latin.charAt(i);
            char next = i + 1 < latin.length() ? latin.charAt(i + 1) : 0;
            if (c == 'ー' || c == '-') {
                kana.append('ー');
                i++;
            } else if (c == 'n' && (next == 0 || "aiueoy".indexOf(next) < 0)) {
                kana.append('ン');
                i += next == '\'' ? 2 : 1;
            } else if ((c == next && "kstpchfbjgzdmr".indexOf(c) >= 0) || latin.startsWith("tch", i)) {
                kana.append('ッ');
                i++;
            } else {
                int end = Math.min(i + 3, latin.length());
                while (end > i && !MORA.containsKey(latin.substring(i, end))) end--;
                if (end == i) return "";
                kana.append(MORA.get(latin.substring(i, end)));
                i = end;
            }
        }
        return kana.toString();
    }

    private static Map<String, String> syllables() {
        Map<String, String> map = new HashMap<>();
        String[] rows = {"アイウエオ", "カキクケコ", "サシスセソ", "タチツテト", "ナニヌネノ", "ハヒフヘホ",
                "マミムメモ", "ラリルレロ", "ガギグゲゴ", "ザジズゼゾ", "ダヂヅデド", "バビブベボ", "パピプペポ"};
        String[] stems = {"", "k", "s", "t", "n", "h", "m", "r", "g", "z", "d", "b", "p"};
        for (int i = 0; i < rows.length; i++) {
            for (int j = 0; j < 5; j++) map.put(stems[i] + "aiueo".charAt(j), rows[i].substring(j, j + 1));
            if (i > 0) contracted(map, stems[i] + "y", rows[i].substring(1, 2));
        }
        contracted(map, "sh", "シ");
        contracted(map, "ch", "チ");
        contracted(map, "j", "ジ");
        String[] spellings = "ya yu yo wa wo shi chi tsu fu ji fa fi fe fo vu va vi ve vo".split(" ");
        String[] kana = "ヤ ユ ヨ ワ ヲ シ チ ツ フ ジ ファ フィ フェ フォ ヴ ヴァ ヴィ ヴェ ヴォ".split(" ");
        for (int i = 0; i < spellings.length; i++) map.put(spellings[i], kana[i]);
        return map;
    }

    private static void contracted(Map<String, String> map, String stem, String base) {
        map.put(stem + "a", base + "ャ");
        map.put(stem + "u", base + "ュ");
        map.put(stem + "o", base + "ョ");
    }
}
