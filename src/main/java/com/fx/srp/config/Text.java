package com.fx.srp.config;

import org.bukkit.ChatColor;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/** Player-facing text from text.yml, with its & colour codes turned into section signs. */
public final class Text {

    private static final YamlConfiguration TEXT = load();

    private Text() {
    }

    /** The lines under a key; empty when the key is missing. */
    public static List<String> lines(String path) {
        return TEXT.getStringList(path).stream().map(line -> ChatColor.translateAlternateColorCodes('&', line))
                .collect(Collectors.toUnmodifiableList());
    }

    private static YamlConfiguration load() {
        InputStream stream = Objects.requireNonNull(Text.class.getResourceAsStream("/text.yml"), "text.yml");
        try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            return YamlConfiguration.loadConfiguration(reader);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
