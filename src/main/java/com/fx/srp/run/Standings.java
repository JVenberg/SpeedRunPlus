package com.fx.srp.run;

import com.fx.srp.model.player.Speedrunner;
import com.fx.srp.util.time.TimeFormatter;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** A battle's race for places: who finished where and when, who is out, who races. */
public final class Standings {

    private final Map<UUID, String> names = new LinkedHashMap<>();
    private final Map<UUID, Long> finishes = new LinkedHashMap<>();
    private final Set<UUID> outs = new LinkedHashSet<>();

    /** Everyone starting the race, in start order. */
    public Standings(List<Speedrunner> runners) {
        runners.forEach(runner -> names.put(runner.getUuid(), runner.getName()));
    }

    public int size() {
        return names.size();
    }

    public boolean isRacing(UUID uuid) {
        return names.containsKey(uuid) && !finishes.containsKey(uuid) && !outs.contains(uuid);
    }

    /** Everyone still racing, in start order. */
    public List<UUID> racing() {
        return names.keySet().stream().filter(this::isRacing).collect(Collectors.toList());
    }

    /** How many still race, to end an announcement; empty once nobody does. */
    public String stillRacing() {
        int racing = racing().size();
        return racing == 0 ? "" : ChatColor.GRAY + " " + racing + " still racing.";
    }

    /** Gives a racer the next place for their time, and returns it. */
    public int place(UUID uuid, long timeMs) {
        finishes.put(uuid, timeMs);
        return finishes.size();
    }

    /** Takes a racer out of the race; false if they were not racing. */
    public boolean out(UUID uuid) {
        return isRacing(uuid) && outs.add(uuid);
    }

    /** The one racer left while nobody has finished, who wins without finishing. */
    public Optional<UUID> lastStanding() {
        List<UUID> racing = racing();
        return finishes.isEmpty() && racing.size() == 1 ? Optional.of(racing.get(0)) : Optional.empty();
    }

    /** Finishers by place, then those still racing, then those who are out. */
    public List<Entry> entries() {
        List<Entry> entries = new ArrayList<>();
        finishes.forEach((uuid, timeMs) -> entries.add(new Entry(uuid, nameOf(uuid), entries.size() + 1, timeMs)));
        racing().forEach(uuid -> entries.add(new Entry(uuid, nameOf(uuid), Entry.RACING, 0L)));
        outs.forEach(uuid -> entries.add(new Entry(uuid, nameOf(uuid), Entry.OUT, 0L)));
        return entries;
    }

    private String nameOf(UUID uuid) {
        return Optional.ofNullable(names.get(uuid)).orElse("");
    }

    /** The final standings: places with times, then everyone else as DNF. */
    public List<String> lines() {
        List<String> lines = new ArrayList<>(List.of(ChatColor.YELLOW + "" + ChatColor.BOLD + "Final standings"));
        entries().forEach(entry -> lines.add(entry.isPlaced()
                ? ChatColor.GOLD + ordinal(entry.place) + " " + ChatColor.WHITE + entry.name + " " + ChatColor.GRAY
                        + entry.time()
                : ChatColor.RED + "DNF " + ChatColor.GRAY + entry.name));
        return lines;
    }

    /** Sends a message to everyone who started the race and is online, wherever they are. */
    public void tell(String message) {
        names.keySet().stream().map(Bukkit::getPlayer).filter(Objects::nonNull)
                .forEach(player -> player.sendMessage(message));
    }

    /** 1st, 2nd, 3rd, 4th, ... 11th, 12th, 13th, ... 21st. */
    public static String ordinal(int place) {
        int lastTwo = place % 100;
        int last = place % 10;
        boolean teen = lastTwo >= 11 && lastTwo <= 13;
        String suffix = teen || last == 0 || last > 3 ? "th" : List.of("st", "nd", "rd").get(last - 1);
        return place + suffix;
    }

    /** One racer's standing: a place and time once they finish, else racing or out. */
    public static final class Entry {

        static final int RACING = 0;
        static final int OUT = -1;

        public final UUID uuid;
        public final String name;
        public final int place;
        public final long timeMs;

        Entry(UUID uuid, String name, int place, long timeMs) {
            this.uuid = uuid;
            this.name = name;
            this.place = place;
            this.timeMs = timeMs;
        }

        public boolean isPlaced() {
            return place > 0;
        }

        public boolean isOut() {
            return place == OUT;
        }

        public String time() {
            return new TimeFormatter(timeMs).withHours().format();
        }
    }
}
