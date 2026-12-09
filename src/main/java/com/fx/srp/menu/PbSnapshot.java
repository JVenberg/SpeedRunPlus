package com.fx.srp.menu;

import com.fx.srp.Game;
import com.fx.srp.commands.Action;
import com.fx.srp.managers.practice.Drill;
import com.fx.srp.managers.practice.PracticeTimers;
import com.fx.srp.managers.util.SplitManager;
import com.fx.srp.managers.util.SplitManager.GroupRecord;
import com.fx.srp.model.splits.Split;
import com.fx.srp.run.Run;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.bukkit.entity.Player;

import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** Run groups and practice times for the client's PB screen. */
final class PbSnapshot {

    private static final String NAME = "name";
    private static final String TIME = "time";

    private PbSnapshot() {
    }

    // The run's group is the one the run menu's PB button opens
    static JsonObject build(Game game, Player viewer, boolean practice) {
        UUID uuid = viewer.getUniqueId();
        Optional<Run> run = game.runs().active(viewer).or(() -> game.runs().stopped(uuid));
        String solo = SplitManager.groupKey(List.of(uuid));
        String party = game.parties().partyOf(viewer).map(SplitManager::groupKey).orElse("");
        String current = run.filter(found -> Action.PB.supports(found.getMode()))
                .map(found -> Action.pbGroup(game, viewer, found.getMode())).orElse("");
        JsonArray runs = new JsonArray();
        game.splits().recordsOf(uuid).stream()
                .sorted(Comparator.comparing((GroupRecord group) -> !group.getKey().equals(solo))
                        .thenComparing(GroupRecord::getAttempts, Comparator.reverseOrder()))
                .forEach(group -> {
                    JsonObject json = group(group, viewer, group.getKey().equals(solo));
                    flag(json, "party", group.getKey().equals(party));
                    flag(json, "current", group.getKey().equals(current));
                    runs.add(json);
                });
        JsonObject json = new JsonObject();
        json.add("runs", runs);
        if (practice) json.add("practice", drills(game.practice().getTimers().bestsOf(uuid)));
        return json;
    }

    private static JsonObject group(GroupRecord group, Player viewer, boolean solo) {
        JsonObject json = new JsonObject();
        List<String> others = group.getPlayers().stream().filter(name -> !name.equals(viewer.getName()))
                .collect(Collectors.toList());
        String names = String.join(", ", others.isEmpty() ? group.getPlayers() : others);
        json.addProperty(NAME, solo ? "Solo" : "With " + names);
        flag(json, "solo", solo);
        json.addProperty("attempts", group.getAttempts());
        json.addProperty("completions", group.getCompletions());
        group.time(Split.FINISH).ifPresent(ms -> json.addProperty(TIME, SplitManager.format(ms)));
        group.sumOfBest().ifPresent(ms -> json.addProperty("sumOfBest", SplitManager.format(ms)));
        JsonArray splits = new JsonArray();
        for (Split split : Split.values()) {
            JsonObject entry = new JsonObject();
            entry.addProperty(NAME, split.getLabel());
            group.time(split).ifPresent(ms -> entry.addProperty(TIME, SplitManager.format(ms)));
            group.bestSegment(split).ifPresent(ms -> entry.addProperty("best", SplitManager.format(ms)));
            splits.add(entry);
        }
        json.add("splits", splits);
        return json;
    }

    // Every drill is listed so the screen shows the ones still without a time
    private static JsonArray drills(Map<Drill, Long> bests) {
        Set<Drill> drills = new LinkedHashSet<>(Drill.all());
        drills.addAll(bests.keySet());
        JsonArray entries = new JsonArray();
        drills.forEach(drill -> {
            JsonObject entry = new JsonObject();
            entry.addProperty(NAME, drill.label());
            Optional.ofNullable(bests.get(drill)).ifPresent(ms -> entry.addProperty(TIME, PracticeTimers.format(ms)));
            entries.add(entry);
        });
        return entries;
    }

    private static void flag(JsonObject json, String key, boolean on) {
        if (on) json.addProperty(key, true);
    }
}
