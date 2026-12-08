package com.fx.srp.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fx.srp.model.seed.SeedCategory.SeedType;
import java.util.logging.Logger;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class SettingsTest {

    private static final Logger LOGGER = Logger.getAnonymousLogger();

    @Test
    void anEmptyConfigGivesTheDefaults() {
        Settings settings = new Settings(new YamlConfiguration(), LOGGER);
        assertEquals("srp-overworld-", settings.overworldPrefix);
        assertEquals(10, settings.countdownSeconds);
        assertEquals(5 * 60_000L, settings.afkTimeoutMs);
        assertEquals(60 * 20L, settings.afkCheckIntervalTicks);
        assertEquals("world", settings.podiumWorld);
        assertTrue(settings.podiumPositions.isEmpty());
        assertEquals(30 * 60_000L, settings.maxRunTimeMs);
        assertEquals(4, settings.maxPlayers);
        assertEquals("DETERMINISTIC", settings.triangulationStrategy);
        assertEquals(0, settings.seedWeight(SeedType.VILLAGE));
        assertTrue(settings.filteredSeedsApi.isEmpty());
    }

    @Test
    void valuesAreReadInTheirUnits() {
        YamlConfiguration config = new YamlConfiguration();
        config.set("main-overworld", "lobby");
        config.set("afk.timeout-minutes", 2);
        config.set("game-rules.max-request-seconds", 10);
        config.set("game-rules.max-players", 6);
        config.set("game-rules.filtered-seeds.weights.VILLAGE", 7);
        config.set("game-rules.filtered-seeds.filtered-seeds-api", "https://seeds.example/api");
        Settings settings = new Settings(config, LOGGER);
        assertEquals("lobby", settings.podiumWorld);
        assertEquals(120_000L, settings.afkTimeoutMs);
        assertEquals(10_000L, settings.maxRequestTimeMs);
        assertEquals(6, settings.maxPlayers);
        assertEquals(7, settings.seedWeight(SeedType.VILLAGE));
        assertEquals(0, settings.seedWeight(SeedType.TEMPLE));
        assertEquals("seeds.example", settings.filteredSeedsApi.orElseThrow().getHost());
    }

    @Test
    void aBadApiUrlIsIgnored() {
        YamlConfiguration config = new YamlConfiguration();
        config.set("game-rules.filtered-seeds.filtered-seeds-api", "not a url");
        assertTrue(new Settings(config, LOGGER).filteredSeedsApi.isEmpty());
    }
}
