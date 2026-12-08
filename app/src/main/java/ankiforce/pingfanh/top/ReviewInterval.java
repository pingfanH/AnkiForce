package ankiforce.pingfanh.top;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Expand the scheduler's compact interval labels without changing their magnitude or bounds. */
final class ReviewInterval {
    private static final Pattern INTERVAL = Pattern.compile("([<≤~≈]?)\\s*([0-9]+(?:[.,][0-9]+)?)\\s*(\\S+)");

    static String label(String raw) {
        String value = raw.replaceAll("\\p{Cf}", "").replace('\u00a0', ' ').trim();
        Matcher match = INTERVAL.matcher(value);
        if (!match.matches()) return value;
        String unit = switch (match.group(3).toLowerCase(Locale.ROOT)) {
            case "s", "sec", "second", "seconds", "秒" -> "秒";
            case "m", "min", "minute", "minutes", "分", "分钟", "分鐘" -> "分钟";
            case "h", "hr", "hour", "hours", "时", "時", "小时", "小時", "時間" -> "小时";
            case "d", "day", "days", "天", "日" -> "天";
            case "w", "wk", "week", "weeks", "周", "週", "週間" -> "周";
            case "mo", "month", "months", "月", "个月", "個月", "か月", "ヶ月" -> "个月";
            case "y", "yr", "year", "years", "年" -> "年";
            default -> "";
        };
        if (unit.isEmpty()) return value;
        String prefix = switch (match.group(1)) {
            case "<" -> "少于 ";
            case "≤" -> "不超过 ";
            case "~", "≈" -> "约 ";
            default -> "";
        };
        return prefix + match.group(2).replace(',', '.') + " " + unit;
    }
}
