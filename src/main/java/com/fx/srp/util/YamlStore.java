package com.fx.srp.util;

import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.logging.Level;

/** A YAML file, replaced whole on every save so a crash leaves no half-written file. */
public final class YamlStore {

    private final File file;

    public YamlStore(File folder, String name) {
        this.file = new File(folder, name);
    }

    public File file() {
        return file;
    }

    public boolean exists() {
        return file.exists();
    }

    /** The file's contents; empty when it is missing or broken, which Bukkit logs. */
    public YamlConfiguration read() {
        return YamlConfiguration.loadConfiguration(file);
    }

    /** The file's contents, empty when it is missing. */
    public YamlConfiguration parse() throws IOException, InvalidConfigurationException {
        YamlConfiguration yaml = new YamlConfiguration();
        if (file.exists()) yaml.load(file);
        return yaml;
    }

    public boolean save(YamlConfiguration yaml) {
        return write(yaml.saveToString());
    }

    /** Writes the text beside the file, then moves it over; false, after logging, on failure. */
    public boolean write(String text) {
        Path target = file.toPath();
        Path temp = target.resolveSibling(file.getName() + ".tmp");
        try {
            Files.createDirectories(target.getParent());
            Files.write(temp, text.getBytes(StandardCharsets.UTF_8));
            move(temp, target);
            return true;
        } catch (IOException e) {
            Bukkit.getLogger().log(Level.WARNING, "[SRP] Could not save " + file.getName(), e);
            return false;
        }
    }

    public void delete() {
        try {
            Files.deleteIfExists(file.toPath());
        } catch (IOException e) {
            Bukkit.getLogger().log(Level.WARNING, "[SRP] Could not delete " + file.getName(), e);
        }
    }

    /** Removes a key; Bukkit removes keys that are set to null. */
    public static void remove(ConfigurationSection section, String path) {
        section.set(path, null);
    }

    private static void move(Path from, Path to) throws IOException {
        try {
            Files.move(from, to, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
