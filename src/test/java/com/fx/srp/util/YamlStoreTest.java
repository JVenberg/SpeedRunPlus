package com.fx.srp.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Path;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class YamlStoreTest {

    @TempDir
    Path folder;

    @Test
    void aMissingFileReadsEmpty() throws Exception {
        YamlStore store = new YamlStore(folder.toFile(), "none.yml");
        assertFalse(store.exists());
        assertTrue(store.read().getKeys(true).isEmpty());
        assertTrue(store.parse().getKeys(true).isEmpty());
    }

    @Test
    void savesReplaceTheFileAndLeaveNoTemporaryFile() throws Exception {
        File nested = folder.resolve("data").toFile();
        YamlStore store = new YamlStore(nested, "runs.yml");
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("runs.a.time", 12L);
        yaml.set("runs.b.time", 34L);
        assertTrue(store.save(yaml));
        YamlStore.remove(yaml, "runs.a");
        assertTrue(store.save(yaml));

        YamlConfiguration back = store.parse();
        assertEquals(34L, back.getLong("runs.b.time"));
        assertFalse(back.contains("runs.a"));
        assertFalse(new File(nested, "runs.yml.tmp").exists());

        store.delete();
        assertFalse(store.exists());
    }
}
