package ankiforce.pingfanh.top;

import android.content.Context;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.TypefaceSpan;
import android.widget.Button;

/** Keep the title and supporting text on one focusable, clickable row. */
final class OptionText {
    private OptionText() { }

    static CharSequence describe(Context context, CharSequence title, int description) {
        return describe(context, title, context.getText(description));
    }

    static CharSequence describe(Context context, CharSequence title, CharSequence description) {
        SpannableStringBuilder text = new SpannableStringBuilder(title).append('\n');
        int start = text.length();
        text.append(description);
        int flags = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE;
        text.setSpan(new RelativeSizeSpan(.8125f), start, text.length(), flags);
        text.setSpan(new TypefaceSpan("sans-serif"), start, text.length(), flags);
        text.setSpan(new ForegroundColorSpan(context.getColor(R.color.home_muted)), start, text.length(), flags);
        return text;
    }

    static void describe(Button row, int description) {
        row.setText(describe(row.getContext(), row.getText(), description));
    }
}
