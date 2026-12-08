package ankiforce.pingfanh.top;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class ReviewIntervalTest {
    @Test public void localizedDurationsPreserveAmountAndBounds() {
        assertEquals("少于 1 分钟", ReviewInterval.label("<1m"));
        assertEquals("10 分钟", ReviewInterval.label("\u206810\u2069 分"));
        assertEquals("3 小时", ReviewInterval.label("3h"));
        assertEquals("4 天", ReviewInterval.label("4 天"));
        assertEquals("约 1.5 个月", ReviewInterval.label("≈1,5mo"));
        assertEquals("custom", ReviewInterval.label("custom"));
    }
}
