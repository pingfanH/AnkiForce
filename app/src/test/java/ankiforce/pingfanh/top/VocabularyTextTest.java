package ankiforce.pingfanh.top;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Map;

import static org.junit.Assert.assertEquals;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class VocabularyTextTest {
    private static final String ARE_MEANING = "（表示离双方都有距离的）那个；（指之前发生过的，你和对方都熟悉的事情）那时";
    private static final String ARE_CARD = String.join("\n", "あれ", "あれ", ARE_MEANING,
            "あれは何ですか", "那是什么？", "あれから十年経った", "从那以后已经过了十年了 。");

    private VocabularyText card(String front, String back, Map<String, String> fields) {
        return new VocabularyText(new AnkiDroid.Card(new AnkiDroid.CardKey(1, 0, 1, 0), 1, "Deck", "Basic", "Card",
                "", front, back, new String[0], false, Map.of(), fields, 1L, false, java.util.List.of(1L)));
    }

    @Test public void rubyAndOkuriganaProvideTheReadingWithoutReadingField() {
        var card = card("<ruby>食<rp>(</rp><rt>た</rt><rp>)</rp></ruby>べる", "吃", Map.of());
        assertEquals("食べる", card.front);
        assertEquals("たべる　吃", card.back);
    }

    @Test public void keepsAllDefinitionsButDropsLabeledExampleSection() {
        var card = card("彼<br>听发音", "kare 【代 名】 他<br>男朋友<br>例句：彼が来た。", Map.of());
        assertEquals("彼", card.front);
        assertEquals("kare　他 男朋友", card.back);
    }

    @Test public void duplicateKanaAndUnlabeledBilingualExamplesOnBothSides() {
        for (String separator : new String[]{"\n", "<br>", "</div><div>"}) {
            String face = ARE_CARD.replace("\n", separator);
            if (separator.contains("div")) face = "<div>" + face + "</div>";
            var word = card(face, face, Map.of("Front", face, "Back", face));
            assertEquals("あれ", word.front);
            assertEquals("あれ　" + ARE_MEANING, word.back);
        }
    }

    @Test public void mixedMeaningFieldKeepsEverySenseBeforeTheFirstExample() {
        String senses = "那个<br>（指熟悉的事情）那时";
        String meaning = senses + "<br>あれは何ですか<br>那是什么？";
        var word = card("あれ", "あれ<br>あれ<br>" + meaning,
                Map.of("Word", "あれ", "Reading", "あれ", "Meaning", meaning));
        assertEquals("あれ　那个 （指熟悉的事情）那时", word.back);
    }

    @Test public void identifiedExampleFieldsCanContainKanjiOnly() {
        String html = "あれ<br>那个<br>十年<br>十年了。";
        assertEquals("あれ　那个", card("あれ", html,
                Map.of("例句1", "十年", "例句1翻译", "十年了。")).back);
    }

    @Test public void definitionCanMentionTheWordAndOverlapAnExampleTranslation() {
        String html = "あれ<br>那个<br>あれ也用于指过去的事<br>那时<br>あれです<br>那个";
        assertEquals("あれ　那个 あれ也用于指过去的事 那时", card("あれ", html,
                Map.of("例文", "あれです", "例句翻译", "那个")).back);
    }

    @Test public void kanaPromptSuppliesTheReadingAndMissingKanjiReadingIsNotGuessed() {
        assertEquals("かれ　他", card("かれ", "他", Map.of()).back);
        assertEquals("今天", card("今日", "今天", Map.of()).back);
    }

    @Test public void nonJapaneseReadingAndClozeArePreserved() {
        var english = card("name", "名字", Map.of("Word", "name", "Meaning", "名字", "Reading", "name"));
        assertEquals("", english.pronunciation);
        assertEquals("名字", english.back);
        var cloze = card("彼は<span class='cloze'>[…]</span>です", "正确答案", Map.of("Word", "彼", "Reading", "かれ"));
        assertEquals("彼は[…]です", cloze.front);
        assertEquals("正确答案", cloze.back);
    }

    @Test public void explicitReadingsPreserveTheSpellingAndScriptInTheNote() {
        for (String reading : new String[]{"かれ", "カレ", "kare", "Kare", "かれ①", "か＼れ", "ｶﾚ", "Tōkyō", "ka·re"}) {
            var word = card("彼", "他", Map.of("Reading", reading, "Meaning", "他"));
            assertEquals(reading + "　他", word.back);
            assertEquals(reading, word.pronunciation);
        }
    }

    @Test public void mixedScriptsDoNotRepeatTheReading() {
        var fields = Map.of("単語", "彼", "読み", "かれ", "意味", "他");
        assertEquals("かれ　他", card("彼", "kare 他", fields).back);
        assertEquals("kare", card("彼", "kare", fields).back);
        assertEquals("kare　他", card("彼", "他", Map.of("Romaji", "kare")).back);
    }

    @Test public void customFieldsWithLabeledTemplateCanPutReadingBeforeOrAfterMeaning() {
        var fields = Map.of("custom_01", "彼", "custom_02", "かれ", "custom_03", "他");
        assertEquals("かれ　他", card("彼", "读音：かれ<br>释义：他<br>例句：彼が来た。", fields).back);
        assertEquals("かれ　他", card("彼", "释义：他<br>读音：かれ", fields).back);
    }

    @Test public void genericTemplatesAndMediaAnswersKeepTheirRenderedContent() {
        var fields = Map.of("Word", "lead", "Meaning", "金属铅");
        var english = card("What does <b>lead</b> mean here?", "引领", fields);
        assertEquals("What does lead mean here?", english.front);
        assertEquals("引领", english.back);
        var japanese = Map.of("単語", "彼", "読み", "かれ", "意味", "他");
        assertEquals("", card("彼", "<img src='answer.png'>", japanese).back);
        assertEquals("かれ", card("彼", "かれ", japanese).back);
        assertEquals("代名词", card("彼", "代名词", japanese).back);
        assertEquals("原题答案", card("<span class=cloze>彼</span>", "原题答案", japanese).back);
        assertEquals("原题答案", card("今日", "原题答案", Map.of("Meaning", "隐藏字段")).back);
    }
}
