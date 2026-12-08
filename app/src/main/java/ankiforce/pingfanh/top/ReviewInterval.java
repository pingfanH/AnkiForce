package ankiforce.pingfanh.top;

import android.content.Context;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Expand the scheduler's compact interval labels without changing their magnitude or bounds. */
final class ReviewInterval {
    private static final Pattern INTERVAL = Pattern.compile("([<≤~≈]?)\\s*([0-9]+(?:[.,][0-9]+)?)\\s*(\\S+)");

    static String label(Context context, String raw) {
        String value = raw.replaceAll("\\p{Cf}", "").replace('\u00a0', ' ').trim();
        Matcher match = INTERVAL.matcher(value);
        if (!match.matches()) return value;
        int unit = switch (match.group(3).toLowerCase(Locale.ROOT)) {
            case "s", "sec", "second", "seconds", "秒" -> R.plurals.interval_second;
            case "m", "min", "minute", "minutes", "分", "分钟", "分鐘" -> R.plurals.interval_minute;
            case "h", "hr", "hour", "hours", "时", "時", "小时", "小時", "時間" -> R.plurals.interval_hour;
            case "d", "day", "days", "天", "日" -> R.plurals.interval_day;
            case "w", "wk", "week", "weeks", "周", "週", "週間" -> R.plurals.interval_week;
            case "mo", "month", "months", "月", "个月", "個月", "か月", "ヶ月" -> R.plurals.interval_month;
            case "y", "yr", "year", "years", "年" -> R.plurals.interval_year;
            default -> 0;
        };
        if (unit == 0) return value;
        String number = match.group(2).replace(',', '.');
        int quantity = new BigDecimal(number).compareTo(BigDecimal.ONE) == 0 ? 1 : 2;
        String interval = context.getResources().getQuantityString(unit, quantity, number);
        return switch (match.group(1)) {
            case "<" -> context.getString(R.string.interval_less_than, interval);
            case "≤" -> context.getString(R.string.interval_at_most, interval);
            case "~", "≈" -> context.getString(R.string.interval_approx, interval);
            default -> interval;
        };
    }

    static String delay(Context context, int seconds) {
        int value = seconds >= 60 ? seconds / 60 : seconds;
        int unit = seconds >= 60 ? R.plurals.interval_minute : R.plurals.interval_second;
        return context.getResources().getQuantityString(unit, value, Integer.toString(value));
    }
}
