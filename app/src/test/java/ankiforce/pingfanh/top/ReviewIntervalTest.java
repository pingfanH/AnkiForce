package ankiforce.pingfanh.top;

import android.content.Context;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class ReviewIntervalTest {
    @Test @Config(qualifiers = "zh-rCN")
    public void expandsAnkiIntervalsWithoutChangingTheirMagnitude() {
        Context app = RuntimeEnvironment.getApplication();
        assertEquals("少于 1 分钟", ReviewInterval.label(app, "<1m"));
        assertEquals("10 分钟", ReviewInterval.label(app, "\u206810\u2069 分"));
        assertEquals("3 小时", ReviewInterval.label(app, "3h"));
        assertEquals("4 天", ReviewInterval.label(app, "4 天"));
        assertEquals("约 1.5 个月", ReviewInterval.label(app, "≈1,5mo"));
        assertEquals("custom", ReviewInterval.label(app, "custom"));
    }

    @Test @Config(qualifiers = "en")
    public void showsEnglishRatingIntervals() {
        Context app = RuntimeEnvironment.getApplication();
        assertEquals("Under 1 minute", ReviewInterval.label(app, "<1m"));
        assertEquals("2 hours", ReviewInterval.label(app, "2時間"));
        assertEquals("About 1.5 months", ReviewInterval.label(app, "≈1,5mo"));
    }

    @Test @Config(qualifiers = "ja")
    public void showsJapaneseRatingIntervals() {
        Context app = RuntimeEnvironment.getApplication();
        assertEquals("1分未満", ReviewInterval.label(app, "<1m"));
        assertEquals("2時間", ReviewInterval.label(app, "2h"));
        assertEquals("約1.5か月", ReviewInterval.label(app, "≈1,5mo"));
    }
}
