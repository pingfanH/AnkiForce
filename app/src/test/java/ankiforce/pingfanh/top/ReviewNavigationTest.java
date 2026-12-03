package ankiforce.pingfanh.top;

import static org.junit.Assert.*;
import org.junit.Test;

public class ReviewNavigationTest {
    @Test public void previousCardCanFlipWithoutRevealingOrGradingCurrentCard() {
        ReviewNavigation view = new ReviewNavigation(100);
        view.toggleHistory(200);
        assertTrue(view.previous());
        assertFalse(view.answer());
        view.reveal();
        assertTrue(view.answer());
        assertFalse(view.canGrade());
        view.reveal();
        assertFalse(view.answer());
        view.toggleHistory(400);
        assertFalse(view.previous());
        assertFalse(view.answer());
        assertFalse(view.canGrade());
    }

    @Test public void returningRestoresCurrentAnswerAndExcludesTimeSpentInHistory() {
        ReviewNavigation view = new ReviewNavigation(100);
        view.reveal();
        view.toggleHistory(200);
        view.reveal();
        assertEquals(100, view.answerMillis(500));
        view.toggleHistory(600);
        assertTrue(view.answer());
        assertTrue(view.canGrade());
        view.toggleHistory(650);
        assertFalse(view.answer());
        assertFalse(view.canGrade());
        view.toggleHistory(950);
        assertEquals(200, view.answerMillis(1000));
    }
}
