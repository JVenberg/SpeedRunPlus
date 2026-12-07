package com.fx.srp;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** The legacy lint findings in config/legacy only ever shrink: lower CEILING when you fix some. */
class LegacySuppressionsTest {

    private static final int CEILING = 394;
    private static final Path LEGACY = Path.of("config", "legacy");
    private static final Pattern CHECKS = Pattern.compile("checks=\"[^\"]*\\(([^)]+)\\)|id=\"([^\"]+)\"");

    @Test
    void legacyFindingsNeverGrow() throws IOException {
        int total = checkstyle() + pmd() + listed("cpd.txt") + listed("nullaway.properties");
        assertTrue(total <= CEILING, "legacy findings grew to " + total + " (ceiling " + CEILING + "); fix the new code instead");
    }

    @Test
    void nullAwayListIsNeverBlank() throws IOException {
        String list = Files.readString(LEGACY.resolve("nullaway.properties")).replaceAll("(?m)^#.*$|nullaway\\.legacy=|\\s", "");
        assertFalse(list.isEmpty(), "an empty ExcludedClasses excludes every class; drop the flag from pom.xml instead");
    }

    private static int checkstyle() throws IOException {
        Matcher matcher = CHECKS.matcher(Files.readString(LEGACY.resolve("checkstyle-suppressions.xml")));
        int count = 0;
        while (matcher.find()) count += matcher.group(1) == null ? 1 : matcher.group(1).split("\\|").length;
        return count;
    }

    private static int pmd() throws IOException {
        return Files.readAllLines(LEGACY.resolve("pmd.properties")).stream()
                .filter(line -> line.contains("=") && !line.startsWith("#"))
                .mapToInt(line -> line.substring(line.indexOf('=') + 1).split(",").length)
                .sum();
    }

    private static int listed(String file) throws IOException {
        return Files.readAllLines(LEGACY.resolve(file)).stream()
                .filter(line -> !line.startsWith("#"))
                .map(line -> line.substring(line.indexOf('=') + 1))
                .mapToInt(line -> (int) Arrays.stream(line.split(",")).filter(item -> !item.isBlank()).count())
                .sum();
    }
}
