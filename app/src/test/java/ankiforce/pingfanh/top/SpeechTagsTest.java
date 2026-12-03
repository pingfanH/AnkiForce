package ankiforce.pingfanh.top;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import java.util.List;
import java.util.Map;
import org.junit.Test;

public class SpeechTagsTest {
    @Test public void recordedAudioAndReusedFrontReferencesKeepTheirNativePositions() {
        Map<String, SpeechTags.Line> lines = SpeechTags.resolve(
                "{{Recording}} {{tts en_US voices=Android_First,Android_Second speed=0.85:Word}}",
                "{{FrontSide}} {{tts de_DE:Meaning}}",
                "[sound:word.mp3] [anki:play:q:1]",
                "[sound:word.mp3] [anki:play:q:1] [anki:play:a:0]",
                Map.of("Word", "sea", "Meaning", "Meer"), 0);
        assertEquals(new SpeechTags.Line("sea", "en_US", List.of("Android_First", "Android_Second"), .85f),
                lines.get("[anki:play:q:1]"));
        assertEquals(new SpeechTags.Line("Meer", "de_DE", List.of(), 1), lines.get("[anki:play:a:0]"));
        assertEquals(2, lines.size());
    }

    @Test public void hiddenSectionsDoNotShiftTheSpokenFieldAndBlocksKeepTheirText() {
        String format = "{{#Missing}}{{tts ja_JP:Word}}{{/Missing}}{{^Missing}}{{#Word}}"
                + "[anki:tts lang=en_GB]Say {{Word}} and {{Meaning}}.[/anki:tts]{{/Word}}{{/Missing}}";
        Map<String, SpeechTags.Line> lines = SpeechTags.resolve(format, "", "[anki:play:q:0]", "",
                Map.of("Word", "hello", "Meaning", "hi"), 0);
        assertEquals(new SpeechTags.Line("Say hello and hi.", "en_GB", List.of(), 1), lines.get("[anki:play:q:0]"));
    }

    @Test public void clozeFiltersUseTheCurrentCardOrdinal() {
        String text = "A {{c1::bird}} has {{c2::wings::a hint}}.";
        Map<String, SpeechTags.Line> lines = SpeechTags.resolve("{{tts en_US:cloze:Text}}",
                "{{tts en_US:cloze-only:Text}}", "[anki:play:q:0]", "[anki:play:a:0]", Map.of("Text", text), 1);
        assertEquals("A bird has a hint.", lines.get("[anki:play:q:0]").html());
        assertEquals("wings", lines.get("[anki:play:a:0]").html());
        assertFalse(lines.containsKey("[anki:play:q:1]"));
    }
}
