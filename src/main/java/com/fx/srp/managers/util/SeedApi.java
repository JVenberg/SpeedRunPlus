package com.fx.srp.managers.util;

import com.fx.srp.config.Settings;
import com.fx.srp.model.seed.SeedCategory.SeedType;
import org.bukkit.Bukkit;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;

/** The filtered seeds API, which hands out one seed of a type per request. */
final class SeedApi {

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final Optional<URL> base;

    SeedApi(Settings settings) {
        this.base = settings.filteredSeedsApi;
    }

    /** A fresh seed, or empty when the API is unset, unreachable or answers badly. Blocks. */
    Optional<Long> fetch(SeedType type) {
        if (base.isEmpty()) return Optional.empty();
        try {
            HttpRequest request = HttpRequest.newBuilder(new URI(base.get() + type.getFsgName()))
                    .timeout(Duration.ofSeconds(8))
                    .header("Accept", "application/json")
                    .GET()
                    .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            return response.statusCode() == 200 ? parse(response.body()) : Optional.empty();
        } catch (URISyntaxException | IOException e) {
            Bukkit.getLogger().warning("[SRP] Failed to fetch seed: " + e.getMessage());
            return Optional.empty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    static Optional<Long> parse(String body) {
        int start = body.indexOf("\"seed\":\"") + 8;
        int end = body.indexOf('"', start);
        if (start < 8 || end < 0) return Optional.empty();
        try {
            return Optional.of(Long.parseLong(body.substring(start, end)));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }
}
