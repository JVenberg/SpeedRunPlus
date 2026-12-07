package com.fx.srp.util.time;

import java.util.EnumSet;
import java.util.Set;

/** Formats milliseconds as mm:ss.cc, with optional hours, unit suffixes or superscript hundredths. */
public final class TimeFormatter {

    private enum Option { HOURS, SUFFIXES, SUPERSCRIPT }

    private static final String SUPERSCRIPT_DIGITS = "⁰¹²³⁴⁵⁶⁷⁸⁹";

    private final long milliseconds;
    private final Set<Option> options = EnumSet.noneOf(Option.class);

    public TimeFormatter(long milliseconds) {
        this.milliseconds = milliseconds;
    }

    public TimeFormatter withSuperscriptMs() {
        options.add(Option.SUPERSCRIPT);
        return this;
    }

    /** Labels each part with a unit such as {@code min} or {@code sec}. */
    public TimeFormatter withSuffixes() {
        options.add(Option.SUFFIXES);
        return this;
    }

    /** Shows hours when there is at least one; otherwise minutes wrap at an hour. */
    public TimeFormatter withHours() {
        options.add(Option.HOURS);
        return this;
    }

    public String format() {
        long seconds = milliseconds / 1000L;
        long hours = seconds / 3600;
        boolean suffixes = options.contains(Option.SUFFIXES);
        String hourPart = options.contains(Option.HOURS) && hours > 0 ? twoDigits(hours) + (suffixes ? "h " : ":") : "";
        return hourPart + twoDigits(seconds % 3600 / 60) + (suffixes ? "min " : ":")
                + twoDigits(seconds % 60) + (suffixes ? "sec " : "") + hundredths(milliseconds % 1000L / 10L, suffixes);
    }

    private String hundredths(long value, boolean suffixes) {
        if (suffixes) return value + "ms";
        if (!options.contains(Option.SUPERSCRIPT)) return "." + value;
        StringBuilder digits = new StringBuilder();
        for (char digit : twoDigits(value).toCharArray()) digits.append(SUPERSCRIPT_DIGITS.charAt(digit - '0'));
        return digits.toString();
    }

    private static String twoDigits(long value) {
        return String.format("%02d", value);
    }
}
