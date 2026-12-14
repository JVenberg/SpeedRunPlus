package com.fx.srp.managers.practice;

import com.fx.srp.util.Buttons;
import com.fx.srp.util.Chat;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.ChatColor;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.logging.Logger;
import java.util.stream.Collectors;

/** Layouts buried round the player, shown as examples or asked about as a quiz. */
final class PiedarQuiz {

    private static final List<BlockFace> DIRECTIONS = List.of(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH,
            BlockFace.WEST);
    private static final int CHOICES = 4;
    private static final int MIN_DISTANCE = 16;
    private static final int DISTANCE_SPREAD = 33;
    private static final int JITTER = 4;
    private static final int BOOTH_HALF = 2;
    private static final int BOOTH_HEIGHT = 3;
    private static final int CHEST_WEIGHT = 4;
    private static final int SPAWNER_WEIGHT = 4;
    private static final int PORTAL_WEIGHT = 2;

    private final Logger logger;
    private final Supplier<Location> spots;
    private final Random random = new Random();
    private final Map<UUID, Round> rounds = new HashMap<>();
    private final Map<UUID, Score> scores = new HashMap<>();

    /** One thing buried in one direction from the player. */
    private static final class Item {
        final BlockFace direction;
        final PiedarHide.Placed placed;

        Item(BlockFace direction, PiedarHide.Placed placed) {
            this.direction = direction;
            this.placed = placed;
        }
    }

    /** A quiz waiting for its answer, with the booth that hides the view. */
    private static final class Round {
        final List<Item> items;
        final List<String> choices;
        final String answer;
        final List<Block> booth;

        Round(List<Item> items, List<String> choices, String answer, List<Block> booth) {
            this.items = items;
            this.choices = choices;
            this.answer = answer;
            this.booth = booth;
        }
    }

    private static final class Score {
        int right;
        int asked;
        int streak;
        int best;
    }

    PiedarQuiz(Logger logger, Supplier<Location> spots) {
        this.logger = logger;
        this.spots = spots;
    }

    /** Buries a layout and says what and where it is, lit by pillars. */
    void example(Player player) {
        forget(player.getUniqueId());
        Location spot = spots.get();
        List<Item> items = bury(spot);
        arrive(player, spot);
        items.forEach(item -> PiedarWorld.pillar(item.placed.marker));
        Chat.info(player, "Example: " + describe(items, true) + ". " + ChatColor.GRAY
                + "Turn each way and watch blockentities.");
        player.spigot().sendMessage(buttons("[Another]", "example", "[Quiz]", "quiz"));
    }

    /** Buries a layout round a walled booth and asks which of four it is. */
    void quiz(Player player) {
        forget(player.getUniqueId());
        Location spot = spots.get();
        List<Item> items = bury(spot);
        String answer = describe(items, false);
        List<String> choices = new ArrayList<>(List.of(answer));
        while (choices.size() < CHOICES) {
            String other = describe(randomLayoutEntries().stream()
                    .map(entry -> Map.entry(entry.getKey(), entry.getValue().noun())).collect(Collectors.toList()));
            if (!choices.contains(other)) choices.add(other);
        }
        Collections.shuffle(choices, random);
        List<Block> booth = booth(spot);
        arrive(player, spot);
        rounds.put(player.getUniqueId(), new Round(items, choices, answer, booth));
        logger.info("Piedar quiz: " + answer);
        Chat.info(player, "Quiz: what's buried round this booth, and which way? " + ChatColor.GRAY
                + "Turn with the pie chart open, then pick one.");
        for (int i = 0; i < choices.size(); i++) {
            int number = i + 1;
            player.spigot().sendMessage(Buttons.of("[" + number + "] " + choices.get(i),
                    "/srp practice piedar answer " + number, "Answer " + number));
        }
    }

    /** Marks the answer, then opens the booth and lights what was buried. */
    void answer(Player player, String choice) {
        Round round = rounds.remove(player.getUniqueId());
        if (round == null) {
            Chat.error(player, "No quiz to answer. Click Quiz on the piedar board.");
            return;
        }
        int picked;
        try {
            picked = Integer.parseInt(choice) - 1;
        } catch (NumberFormatException e) {
            picked = -1;
        }
        if (picked < 0 || picked >= round.choices.size()) {
            rounds.put(player.getUniqueId(), round);
            Chat.error(player, "Pick 1 to " + round.choices.size() + ".");
            return;
        }
        round.booth.forEach(block -> block.setType(Material.AIR, false));
        round.items.forEach(item -> PiedarWorld.pillar(item.placed.marker));
        Score score = scores.computeIfAbsent(player.getUniqueId(), uuid -> new Score());
        score.asked++;
        if (round.choices.get(picked).equals(round.answer)) {
            score.right++;
            score.streak++;
            score.best = Math.max(score.best, score.streak);
            Chat.success(player, "Correct! " + describe(round.items, true) + ".");
        } else {
            score.streak = 0;
            Chat.error(player, "Not quite: it was " + describe(round.items, true) + ".");
        }
        Chat.info(player, "Score " + score.right + "/" + score.asked + ", streak " + score.streak + " (best "
                + score.best + ")");
        player.spigot().sendMessage(buttons("[Next]", "quiz", "[Example]", "example"));
    }

    void forget(UUID uuid) {
        rounds.remove(uuid);
    }

    void forgetAll(UUID uuid) {
        rounds.remove(uuid);
        scores.remove(uuid);
    }

    private void arrive(Player player, Location spot) {
        player.teleport(spot.clone().setDirection(BlockFace.NORTH.getDirection()));
        player.getInventory().clear();
        player.setGameMode(GameMode.ADVENTURE);
    }

    // One or two things, each its own way and 16 to 48 blocks out
    private List<Item> bury(Location spot) {
        World world = spot.getWorld();
        List<Item> items = new ArrayList<>();
        for (Map.Entry<BlockFace, PiedarHide> entry : randomLayoutEntries()) {
            BlockFace way = entry.getKey();
            int distance = MIN_DISTANCE + random.nextInt(DISTANCE_SPREAD);
            int jitter = random.nextInt(2 * JITTER + 1) - JITTER;
            int x = spot.getBlockX() + way.getModX() * distance + (way.getModX() == 0 ? jitter : 0);
            int z = spot.getBlockZ() + way.getModZ() * distance + (way.getModZ() == 0 ? jitter : 0);
            items.add(new Item(way, entry.getValue().place(world, x, z, random)));
        }
        return items;
    }

    private List<Map.Entry<BlockFace, PiedarHide>> randomLayoutEntries() {
        List<BlockFace> ways = new ArrayList<>(DIRECTIONS);
        Collections.shuffle(ways, random);
        int count = 1 + random.nextInt(2);
        List<Map.Entry<BlockFace, PiedarHide>> layout = new ArrayList<>();
        for (int i = 0; i < count; i++) layout.add(Map.entry(ways.get(i), randomHide()));
        return layout;
    }

    private PiedarHide randomHide() {
        int roll = random.nextInt(CHEST_WEIGHT + SPAWNER_WEIGHT + PORTAL_WEIGHT);
        if (roll < CHEST_WEIGHT) return PiedarHide.CHEST;
        return roll < CHEST_WEIGHT + SPAWNER_WEIGHT ? PiedarHide.SPAWNER : PiedarHide.PORTAL;
    }

    // Exact names tell the spawner's mob; quiz choices only name the kind
    private static String describe(List<Item> items, boolean exact) {
        return describe(items.stream().map(item -> Map.entry(item.direction,
                exact ? item.placed.name : item.placed.hide.noun())).collect(Collectors.toList()));
    }

    private static String describe(List<Map.Entry<BlockFace, String>> layout) {
        return layout.stream().sorted(Comparator.comparingInt(entry -> DIRECTIONS.indexOf(entry.getKey())))
                .map(entry -> entry.getValue() + " " + entry.getKey().name().toLowerCase(Locale.ROOT))
                .collect(Collectors.joining(", "));
    }

    // Walls all round, too high to jump, with the compass written on the inside
    private static List<Block> booth(Location spot) {
        World world = spot.getWorld();
        int cx = spot.getBlockX();
        int cz = spot.getBlockZ();
        List<Block> blocks = new ArrayList<>();
        for (int dx = -BOOTH_HALF; dx <= BOOTH_HALF; dx++) {
            for (int dz = -BOOTH_HALF; dz <= BOOTH_HALF; dz++) {
                if (Math.abs(dx) != BOOTH_HALF && Math.abs(dz) != BOOTH_HALF) continue;
                for (int y = 1; y <= BOOTH_HEIGHT; y++) {
                    Block wall = world.getBlockAt(cx + dx, PiedarWorld.SURFACE + y, cz + dz);
                    wall.setType(Material.POLISHED_BLACKSTONE_BRICKS, false);
                    blocks.add(wall);
                }
            }
        }
        for (BlockFace way : DIRECTIONS) {
            Block sign = world.getBlockAt(cx + way.getModX(), PiedarWorld.SURFACE + 2, cz + way.getModZ());
            PiedarWorld.writeSign(sign, way.getOppositeFace(), "", ChatColor.BOLD + way.name());
            blocks.add(sign);
        }
        return blocks;
    }

    private static TextComponent buttons(String again, String words, String other, String otherWords) {
        TextComponent line = new TextComponent(ChatColor.GRAY + "Piedar: ");
        line.addExtra(Buttons.of(again, "/srp practice piedar " + words, "Another one"));
        line.addExtra(" ");
        line.addExtra(Buttons.of(other, "/srp practice piedar " + otherWords, "Switch to " + otherWords));
        line.addExtra(" ");
        line.addExtra(Buttons.of("[Signs]", "/srp practice piedar", "Back to the sign board"));
        return line;
    }
}
