package ankiforce.pingfanh.top;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class OverlayFieldsTest {
    private AnkiDroid.Card card(long model, boolean cloze, List<Long> decks, Map<String, String> fields) {
        return new AnkiDroid.Card(new AnkiDroid.CardKey(1, 0, 2, 0), 1, "语言::日语", "模板::词汇", "正面",
                "", "", "", new String[0], false, Map.of(), fields, model, cloze, decks);
    }

    @Test public void inheritanceAndResetAreScopedToSideDeckAndModel() {
        var store = new OverlayFields(RuntimeEnvironment.getApplication());
        var fields = Map.of("Word", "彼", "Meaning", "他");
        var current = card(7L, false, List.of(3L, 2L, 1L), fields);
        store.save(1L, 7L, true, Set.of("Meaning"));
        assertEquals("他", store.face(current, true));
        assertNull(store.face(current, false));
        assertNull(store.face(card(8L, false, List.of(3L, 2L, 1L), fields), true));
        assertNull(store.face(card(7L, false, List.of(4L), fields), true));
        store.save(2L, 7L, true, Set.of("Word"));
        assertEquals("彼", store.face(current, true));
        store.save(2L, 7L, true, Set.of());
        assertEquals("他", store.face(current, true));
    }

    @Test public void clozeFieldUsesCurrentSideAndPlainTemplatesPreserveLiteralBraces() {
        var store = new OverlayFields(RuntimeEnvironment.getApplication());
        var fields = Map.of("Text", "{{c1::visible {{c2::inside}} tail::hint}}");
        var cloze = card(7L, true, List.of(1L), fields);
        store.save(1L, 7L, false, Set.of("Text"));
        store.save(1L, 7L, true, Set.of("Text"));
        assertEquals("hint", store.face(cloze, false));
        assertEquals("visible inside tail", store.face(cloze, true));
        assertEquals(fields.get("Text"), store.face(card(7L, false, List.of(1L), fields), false));
    }

    @Test public void autoplayOverridesOnlyTheSelectedFaceAndNoteTypeAndDescendantsInheritIt() {
        var store = new OverlayFields(RuntimeEnvironment.getApplication());
        var decks = List.of(3L, 2L, 1L);
        store.setAutoplay(1, 7, true, true);
        assertTrue(store.autoplay(decks, 7, true, false));
        assertFalse(store.autoplay(decks, 7, false, false));
        assertFalse(store.autoplay(decks, 8, true, false));
        assertFalse(store.autoplay(List.of(9L), 7, true, false));
        store.setAutoplay(3, 7, true, false);
        assertFalse(store.autoplay(decks, 7, true, true));
        assertTrue(store.autoplay(List.of(2L, 1L), 7, true, false));
    }

    @Test public void templateLabelsUseTheLeafWithoutChangingOtherQualifiedWords() {
        var current = card(7L, false, List.of(1L), Map.of());
        assertEquals("日语 词汇 std::vector 语言::日语::初级",
                OverlayFields.shortLabels("语言::日语 模板::词汇 std::vector 语言::日语::初级", current));
    }
}
