package com.fx.srp.managers.practice;

import com.fx.srp.managers.util.LobbyKit;
import com.fx.srp.run.Runs;
import com.fx.srp.util.Buttons;
import com.fx.srp.util.Chat;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.logging.Level;

/** Piedar attempts: each sign click hides a chest or spawner near a fresh, far-off start. */
public final class PiedarRange {

    // Buried treasure always sits at 9, 9 inside its chunk in 1.16
    private static final int TREASURE_OFFSET = 9;
    // Attempts sit 64 chunks apart, past any render distance, so none sees another's targets
    private static final int SPACING = 1024;
    private static final int FIRST_ATTEMPT_X = 2048;

    private final Plugin plugin;
    private final PracticeTimers timers;
    private final Runs runs;
    private final Random random = new Random();
    private final Map<UUID, Attempt> attempts = new HashMap<>();
    private final PiedarQuiz quiz;
    private int nextAttempt;

    /** One hidden target and its decoys. */
    private static final class Attempt {
        final PiedarScenario scenario;
        final Location start;
        final PiedarHide.Placed target;
        final List<Block> decoys;

        Attempt(PiedarScenario scenario, Location start, PiedarHide.Placed target, List<Block> decoys) {
            this.scenario = scenario;
            this.start = start;
            this.target = target;
            this.decoys = decoys;
        }
    }

    PiedarRange(Plugin plugin, PracticeTimers timers, Runs runs) {
        this.plugin = plugin;
        this.timers = timers;
        this.runs = runs;
        this.quiz = new PiedarQuiz(plugin.getLogger(), this::freshSpot);
    }

    void start() {
        try {
            PiedarWorld.deleteOld();
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Could not delete the old piedar range", e);
        }
    }

    void shutdown() {
        World world = Bukkit.getWorld(PiedarWorld.NAME);
        if (world == null) return;
        world.getPlayers().forEach(player -> player.teleport(LobbyKit.spawn()));
        attempts.clear();
        Bukkit.unloadWorld(world, false);
    }

    /** Takes the player to the sign board. */
    public void enter(Player player) {
        if (refuses(player)) return;
        cancelAttempt(player);
        World world = PiedarWorld.load();
        player.teleport(PiedarWorld.arrival(world));
        PiedarWorld.equip(player);
        Chat.info(player, "Piedar range: click a sign to hide something nearby, then find it with the pie chart.");
        Chat.hint(player, "Pie chart: Shift + F3, then root > gameRenderer > level > entities > blockentities.");
    }

    /** Hides a fresh target and starts the player on untouched sand near it. */
    public void begin(Player player, PiedarScenario scenario) {
        if (refuses(player)) return;
        cancelAttempt(player);
        Location start = freshSpot().add(random.nextInt(16) - 8, 0, random.nextInt(16) - 8);
        start.setYaw(random.nextFloat() * 360 - 180);
        World world = start.getWorld();
        int startChunkX = start.getBlockX() >> 4;
        int startChunkZ = start.getBlockZ() >> 4;
        int[] chunk = chunkAway(startChunkX, startChunkZ, scenario.getMinChunks(), scenario.getMaxChunks());
        boolean treasure = scenario.getHide() == PiedarHide.CHEST;
        int inX = treasure ? TREASURE_OFFSET : random.nextInt(16);
        int inZ = treasure ? TREASURE_OFFSET : random.nextInt(16);
        PiedarHide.Placed target =
                scenario.getHide().place(world, (chunk[0] << 4) + inX, (chunk[1] << 4) + inZ, random);
        List<Block> decoys = new ArrayList<>();
        for (int i = 0; i < scenario.getDecoys(); i++) {
            int[] other = chunkAway(startChunkX, startChunkZ, scenario.getMinChunks(), scenario.getMaxChunks());
            // Anywhere in the chunk but 9, 9, so the F3 chunk line tells it apart
            int decoyX = (other[0] << 4) + (TREASURE_OFFSET + 1 + random.nextInt(15)) % 16;
            int decoyZ = (other[1] << 4) + random.nextInt(16);
            if (target.contains(world.getBlockAt(decoyX, target.marker.getY(), decoyZ))) continue;
            decoys.add(PiedarHide.CHEST.place(world, decoyX, decoyZ, random).marker);
        }
        player.teleport(start);
        PiedarWorld.equip(player);
        attempts.put(player.getUniqueId(), new Attempt(scenario, start, target, decoys));
        Block marker = target.marker;
        plugin.getLogger().info(String.format("Piedar %s: target %d %d %d, start %d %d", scenario.getId(),
                marker.getX(), marker.getY(), marker.getZ(), start.getBlockX(), start.getBlockZ()));
        timers.arm(player, PracticeGoal.FIND, scenario.drill().key(), "Piedar " + scenario.getId(),
                marker.getLocation());
        Chat.info(player, "A " + scenario.getHide().noun() + " is buried " + scenario.getMinChunks() + " to "
                + scenario.getMaxChunks() + " chunks away. " + ChatColor.GRAY + "Dig it out to stop the timer.");
        player.spigot().sendMessage(controls(scenario));
    }

    /** Ends the player's attempt and shows where the target was. */
    public void reveal(Player player) {
        Attempt attempt = attempts.remove(player.getUniqueId());
        if (attempt == null) {
            Chat.error(player, "Nothing hidden right now. Click a sign on the piedar range first.");
            return;
        }
        timers.cancel(player, "revealed");
        Block target = attempt.target.marker;
        PiedarWorld.pillar(target);
        double dx = target.getX() + 0.5 - attempt.start.getX();
        double dz = target.getZ() + 0.5 - attempt.start.getZ();
        Chat.info(player, "It was a " + attempt.target.name + ", " + Math.round(Math.hypot(dx, dz)) + " blocks "
                + direction(dx, dz) + " of your start, under the light pillar.");
        player.spigot().sendMessage(controls(attempt.scenario));
    }

    /** Buries a known layout round the player to show what it looks like. */
    public void example(Player player) {
        if (refuses(player)) return;
        cancelAttempt(player);
        quiz.example(player);
    }

    /** Puts the player in a booth and asks what is buried round it. */
    public void quiz(Player player) {
        if (refuses(player)) return;
        cancelAttempt(player);
        quiz.quiz(player);
    }

    public void answer(Player player, String choice) {
        quiz.answer(player, choice);
    }

    /** Runs a board sign's command when the player clicks it. */
    public boolean handleSignClick(Player player, Block block) {
        Optional<String> words = PiedarWorld.commandAt(block);
        words.ifPresent(command -> player.performCommand("srp practice piedar " + command));
        return words.isPresent();
    }

    /** Opening or breaking the target finishes the attempt; a decoy only says so. */
    public void handleFound(Player player, Block block) {
        Attempt attempt = attempts.get(player.getUniqueId());
        if (attempt == null || !PiedarWorld.isRange(block.getWorld())) return;
        if (attempt.decoys.contains(block)) {
            Chat.hint(player, "A decoy: it isn't at 9, 9 in its chunk. Check the Chunk line on F3.");
            return;
        }
        if (!attempt.target.contains(block)) return;
        timers.reachAt(player, PracticeGoal.FIND, attempt.target.marker);
        attempts.remove(player.getUniqueId());
        player.spigot().sendMessage(controls(attempt.scenario));
    }

    /** Leaving the range by any way ends the attempt and gives back the lobby kit. */
    public void handleWorldChange(Player player, World from) {
        if (!PiedarWorld.isRange(from) || PiedarWorld.isRange(player.getWorld())) return;
        cancelAttempt(player);
        quiz.forget(player.getUniqueId());
        if (player.getWorld().equals(Bukkit.getWorlds().get(0)) && !runs.isActive(player)) LobbyKit.apply(player);
    }

    public void handleQuit(Player player) {
        attempts.remove(player.getUniqueId());
        quiz.forgetAll(player.getUniqueId());
        if (PiedarWorld.isRange(player.getWorld())) timers.forget(player.getUniqueId());
    }

    private boolean refuses(Player player) {
        if (runs.isActive(player)) {
            Chat.error(player, "Finish or leave your run first.");
            return true;
        }
        boolean inLobby = player.getWorld().equals(Bukkit.getWorlds().get(0));
        if (!inLobby && !PiedarWorld.isRange(player.getWorld())) {
            Chat.error(player, "The piedar range opens from the lobby: /srp practice leave first.");
            return true;
        }
        return false;
    }

    // Ends any attempt or quiz round, since each sign click starts somewhere new
    private void cancelAttempt(Player player) {
        quiz.forget(player.getUniqueId());
        if (attempts.remove(player.getUniqueId()) != null) timers.cancel(player);
    }

    // Each attempt gets untouched ground far from every earlier one
    private Location freshSpot() {
        return new Location(PiedarWorld.load(), FIRST_ATTEMPT_X + SPACING * nextAttempt++ + 8.5,
                PiedarWorld.SURFACE + 1, 8.5);
    }

    private int[] chunkAway(int chunkX, int chunkZ, int min, int max) {
        double angle = random.nextDouble() * Math.PI * 2;
        double distance = min + random.nextDouble() * (max - min);
        return new int[]{chunkX + (int) Math.round(Math.cos(angle) * distance),
            chunkZ + (int) Math.round(Math.sin(angle) * distance)};
    }

    private static TextComponent controls(PiedarScenario scenario) {
        TextComponent line = new TextComponent(ChatColor.GRAY + "Piedar: ");
        line.addExtra(Buttons.of("[Again]", "/srp practice piedar " + scenario.getId(), "A new " + scenario.getId()));
        line.addExtra(" ");
        line.addExtra(Buttons.of("[Reveal]", "/srp practice piedar reveal", "Give up and show where it was"));
        line.addExtra(" ");
        line.addExtra(Buttons.of("[Signs]", "/srp practice piedar", "Back to the sign board"));
        return line;
    }

    private static String direction(double dx, double dz) {
        String[] names = {"south", "south-west", "west", "north-west", "north", "north-east", "east", "south-east"};
        double degrees = Math.toDegrees(Math.atan2(-dx, dz));
        return names[Math.floorMod((int) Math.round(degrees / 45), 8)];
    }
}
