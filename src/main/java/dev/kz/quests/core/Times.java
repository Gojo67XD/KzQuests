package dev.kz.quests.core;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Times {
    private Times() {}

    private static final Pattern FULL = Pattern.compile("(?:\\d{1,6}[dhms])+");
    private static final Pattern PART = Pattern.compile("(\\d{1,6})([dhms])");

    /** Parses values like "90s", "45m", "1d2h30m". Returns -1 if invalid or zero. */
    public static long parse(String text) {
        String s = text.toLowerCase(Locale.ROOT);
        if (s.length() > 40 || !FULL.matcher(s).matches()) return -1;
        long total = 0;
        Matcher m = PART.matcher(s);
        while (m.find()) {
            long unit = switch (m.group(2)) {
                case "d" -> 86_400_000L;
                case "h" -> 3_600_000L;
                case "m" -> 60_000L;
                default -> 1_000L;
            };
            total += Long.parseLong(m.group(1)) * unit;
        }
        return total > 0 ? total : -1;
    }

    public static String format(long millis) {
        long s = (Math.max(0, millis) + 999) / 1000;
        long d = s / 86400, h = s % 86400 / 3600, m = s % 3600 / 60;
        String clock = String.format(Locale.ROOT, "%02d:%02d:%02d", h, m, s % 60);
        return d > 0 ? d + "d " + clock : clock;
    }
}
