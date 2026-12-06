package com.fx.srp.hub;

import cloud.commandframework.CommandManager;
import cloud.commandframework.keys.SimpleCloudKey;
import cloud.commandframework.permission.PredicatePermission;
import com.fx.srp.hub.HubLayout.HubSign;
import com.fx.srp.hub.HubLayout.Label;
import com.fx.srp.hub.HubLayout.Mount;
import com.fx.srp.hub.HubLayout.Pos;
import com.fx.srp.managers.GameManager;
import com.fx.srp.managers.practice.PracticeFeature;
import com.fx.srp.managers.practice.PracticeTimers;
import com.onarandombox.MultiverseCore.api.MVWorldManager;
import com.onarandombox.MultiverseCore.api.MultiverseWorld;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Chunk;
import org.bukkit.GameRule;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Banner;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Sign;
import org.bukkit.block.data.BlockData;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Level;
import java.util.stream.Collectors;

/**
 * Builds the lobby hub around the lobby spawn a few thousand blocks per tick, and keeps its signs, labels and boards.
 * The build is versioned in {@code hub.yml}: a new {@link #VERSION} rebuilds it on the next start.
 */
public final class LobbyHub {

    /** Bump when the layout changes, so servers rebuild on their next start. */
    static final int VERSION = 1;

    private static final long BUDGET_NANOS = 8_000_000L;
    private static final int FOUNDATION_DEPTH = 8;
    private static final long REFRESH_TICKS = 20L * 60;

    private final JavaPlugin plugin;
    private final GameManager gameManager;
    private final MVWorldManager worlds;
    private final HubLayout layout = HubLayout.create();
    private final Map<Pos, HubSign> stations = new HashMap<>();
    private final Map<String, BlockData> blockData = new HashMap<>();
    private final NamespacedKey stationKey;
    private final NamespacedKey labelKey;
    private final File file;
    private final YamlConfiguration saved;
    private final HubListener listener;
    private final List<ArmorStand> labels = new ArrayList<>();
    private Optional<Location> origin = Optional.empty();
    private Optional<Build> build = Optional.empty();
    private Optional<BukkitTask> refresher = Optional.empty();

    public LobbyHub(JavaPlugin plugin, GameManager gameManager, MVWorldManager worlds) {
        this.plugin = plugin;
        this.gameManager = gameManager;
        this.worlds = worlds;
        this.stationKey = new NamespacedKey(plugin, "hub_station");
        this.labelKey = new NamespacedKey(plugin, "hub_label");
        this.file = new File(plugin.getDataFolder(), "hub.yml");
        this.saved = YamlConfiguration.loadConfiguration(file);
        for (HubSign sign : HubSign.values()) {
            if (sign.action != HubLayout.Action.NONE) sign.mounts.forEach(mount -> stations.put(mount.pos, sign));
        }
        this.listener = new HubListener(plugin, gameManager, this, layout);
    }

    public HubListener getListener() {
        return listener;
    }

    /** Builds the hub if this version hasn't been built yet, otherwise brings back its labels and boards. */
    public void start() {
        if (!plugin.getConfig().getBoolean("hub.enabled", true)) return;
        origin = savedOrigin();
        gameManager.getPracticeManager().getTimers().onRecord(this::refreshRecords);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (origin.isPresent() && saved.getInt("version") == VERSION) activate();
            else rebuild(Bukkit.getConsoleSender());
        }, 40L);
    }

    public void shutdown() {
        build.ifPresent(BukkitRunnable::cancel);
        refresher.ifPresent(BukkitTask::cancel);
        removeLabels();
        listener.shutdown();
    }

    /** Clears the hub's volume and builds it again, over the next few seconds. */
    public void rebuild(CommandSender sender) {
        if (build.isPresent()) {
            sender.sendMessage(ChatColor.RED + "The hub is already being built.");
            return;
        }
        World world = lobby();
        Location at = origin.orElseGet(() -> groundAtSpawn(world));
        origin = Optional.of(at);
        Build job = new Build(sender, steps(at));
        build = Optional.of(job);
        job.runTaskTimer(plugin, 1L, 1L);
        sender.sendMessage(ChatColor.YELLOW + "Building the lobby hub at " + at.getBlockX() + ", " + at.getBlockY() + ", " + at.getBlockZ() + "...");
    }

    public void registerCommands(CommandManager<CommandSender> manager) {
        manager.command(manager.commandBuilder("srp").literal("admin").literal("hub").literal("rebuild")
                .permission(PredicatePermission.of(SimpleCloudKey.of("srp-hub-rebuild"),
                        sender -> sender.isOp() || sender.hasPermission("srp.admin")))
                .handler(ctx -> rebuild(ctx.getSender())));
        manager.command(manager.commandBuilder("srp").literal("parkour").literal("quit").permission("srp.use")
                .handler(ctx -> {
                    if (ctx.getSender() instanceof Player) listener.quitParkour((Player) ctx.getSender());
                }));
    }

    /* ==========================================================
     *                      Lookups for the listener
     * ========================================================== */

    /** The block's position relative to the hub, if the hub is built and the block is in its volume. */
    Optional<Pos> relative(Location location) {
        if (origin.isEmpty() || !location.getWorld().equals(lobby())) return Optional.empty();
        Location at = origin.get();
        Pos pos = new Pos(location.getBlockX() - at.getBlockX(), location.getBlockY() - at.getBlockY(),
                location.getBlockZ() - at.getBlockZ());
        boolean inside = pos.x >= HubLayout.MIN.x && pos.x <= HubLayout.MAX.x && pos.z >= HubLayout.MIN.z
                && pos.z <= HubLayout.MAX.z && pos.y >= HubLayout.MIN.y && pos.y <= HubLayout.MAX.y;
        return inside ? Optional.of(pos) : Optional.empty();
    }

    Optional<HubSign> stationAt(Block block) {
        return relative(block.getLocation()).map(stations::get);
    }

    /** A spot given relative to the hub, in the lobby world. */
    Optional<Location> absolute(HubLayout.Spot spot) {
        return origin.map(at -> new Location(lobby(), at.getBlockX() + spot.x, at.getBlockY() + spot.y,
                at.getBlockZ() + spot.z, spot.yaw, 0));
    }

    boolean isLabel(Entity entity) {
        return entity.getPersistentDataContainer().has(labelKey, PersistentDataType.STRING);
    }

    /** Shows the parkour top five, already formatted one per line, on the two board signs. */
    void showParkourTop(List<String> top) {
        List<String> padded = new ArrayList<>(top);
        while (padded.size() < 5) padded.add("§7" + (padded.size() + 1) + " -");
        List<Mount> mounts = HubSign.PARKOUR.mounts;
        writeSign(mounts.get(0).pos, List.of("§e§lTop 5", padded.get(0), padded.get(1), padded.get(2)), HubSign.PARKOUR);
        writeSign(mounts.get(1).pos, List.of(padded.get(3), padded.get(4), "", "§7[ Your best ]"), HubSign.PARKOUR);
    }

    private static World lobby() {
        return Bukkit.getWorlds().get(0);
    }

    /* ==========================================================
     *                      Building
     * ========================================================== */

    /** Applies build steps under a time budget each tick, so the server never stalls. */
    private final class Build extends BukkitRunnable {
        private final CommandSender sender;
        private final Iterator<Runnable> steps;
        private final long startedAt = System.currentTimeMillis();
        private final Map<Material, Integer> cleared = new HashMap<>();
        private int changed;

        private Build(CommandSender sender, List<Runnable> steps) {
            this.sender = sender;
            this.steps = steps.iterator();
        }

        @Override
        public void run() {
            long deadline = System.nanoTime() + BUDGET_NANOS;
            while (steps.hasNext() && System.nanoTime() < deadline) steps.next().run();
            if (steps.hasNext()) return;
            cancel();
            build = Optional.empty();
            finish(this);
        }
    }

    private List<Runnable> steps(Location at) {
        List<Runnable> steps = new ArrayList<>();
        Pos min = HubLayout.MIN;
        Pos max = HubLayout.MAX;
        steps.add(() -> loadChunks(at));
        for (int x = min.x; x <= max.x; x++) {
            for (int z = min.z; z <= max.z; z++) {
                int cx = x;
                int cz = z;
                steps.add(() -> clearColumn(at, cx, cz));
            }
        }
        layout.blocks.forEach((pos, block) -> steps.add(() -> place(at, pos, block)));
        layout.attached.forEach((pos, block) -> steps.add(() -> place(at, pos, block)));
        steps.add(this::writeTiles);
        return steps;
    }

    private void loadChunks(Location at) {
        World world = at.getWorld();
        for (int cx = (at.getBlockX() + HubLayout.MIN.x) >> 4; cx <= (at.getBlockX() + HubLayout.MAX.x) >> 4; cx++) {
            for (int cz = (at.getBlockZ() + HubLayout.MIN.z) >> 4; cz <= (at.getBlockZ() + HubLayout.MAX.z) >> 4; cz++) {
                world.getChunkAt(cx, cz).addPluginChunkTicket(plugin);
            }
        }
    }

    // Fills gaps under the floor, then clears what the layout doesn't place, from the floor up
    private void clearColumn(Location at, int x, int z) {
        Build job = build.orElseThrow();
        for (int y = -1; y >= -FOUNDATION_DEPTH && !isSolid(at, x, y, z); y--) {
            if (!layout.blocks.containsKey(new Pos(x, y, z))) setIfChanged(job, block(at, x, y, z), data("dirt"));
        }
        for (int y = 0; y <= HubLayout.MAX.y; y++) {
            Pos pos = new Pos(x, y, z);
            if (layout.blocks.containsKey(pos) || layout.attached.containsKey(pos)) continue;
            Block block = block(at, x, y, z);
            Material was = block.getType();
            // Grass under a block turns to dirt by itself, which isn't worth undoing
            if (y == 0 && was == Material.DIRT) continue;
            if (setIfChanged(job, block, data(y == 0 ? "grass_block" : "air")) && !was.isAir()) job.cleared.merge(was, 1, Integer::sum);
        }
    }

    private boolean isSolid(Location at, int x, int y, int z) {
        Block block = block(at, x, y, z);
        return block.getType().isSolid() && !block.isLiquid();
    }

    private void place(Location at, Pos pos, String block) {
        setIfChanged(build.orElseThrow(), block(at, pos.x, pos.y, pos.z), data(block));
    }

    private static boolean setIfChanged(Build job, Block block, BlockData data) {
        if (block.getBlockData().equals(data)) return false;
        block.setBlockData(data, false);
        job.changed++;
        return true;
    }

    private BlockData data(String block) {
        return blockData.computeIfAbsent(block, Bukkit::createBlockData);
    }

    private static Block block(Location at, int x, int y, int z) {
        return at.getWorld().getBlockAt(at.getBlockX() + x, at.getBlockY() + y, at.getBlockZ() + z);
    }

    private void writeTiles() {
        for (HubSign sign : HubSign.values()) {
            sign.mounts.forEach(mount -> writeSign(mount.pos, sign.lines, sign));
        }
        layout.banners.forEach((pos, patterns) -> origin.ifPresent(at -> {
            BlockState state = block(at, pos.x, pos.y, pos.z).getState();
            if (!(state instanceof Banner)) return;
            ((Banner) state).setPatterns(patterns);
            state.update(true, false);
        }));
    }

    private void writeSign(Pos pos, List<String> lines, HubSign sign) {
        if (origin.isEmpty()) return;
        BlockState state = block(origin.get(), pos.x, pos.y, pos.z).getState();
        if (!(state instanceof Sign)) return;
        Sign tile = (Sign) state;
        for (int i = 0; i < 4; i++) tile.setLine(i, i < lines.size() ? lines.get(i) : "");
        if (sign.action != HubLayout.Action.NONE) {
            tile.getPersistentDataContainer().set(stationKey, PersistentDataType.STRING, sign.name().toLowerCase(Locale.ROOT));
        }
        tile.update(true, false);
    }

    private void finish(Build job) {
        Location at = origin.orElseThrow();
        World world = at.getWorld();
        Location arrival = absolute(layout.arrival).orElseThrow();
        world.setSpawnLocation(arrival.getBlockX(), arrival.getBlockY(), arrival.getBlockZ());
        moveMultiverseSpawn(arrival);
        world.setGameRule(GameRule.SPAWN_RADIUS, 0);
        save(at);
        world.getPluginChunkTickets().getOrDefault(plugin, List.of()).forEach(chunk -> chunk.removePluginChunkTicket(plugin));
        activate();
        String seconds = String.format(Locale.ROOT, "%.1f", (System.currentTimeMillis() - job.startedAt) / 1000.0);
        plugin.getLogger().info("Hub v" + VERSION + " built at " + at.getBlockX() + "," + at.getBlockY() + "," + at.getBlockZ()
                + " in " + seconds + "s: " + job.changed + " blocks changed, cleared " + describe(job.cleared));
        job.sender.sendMessage(ChatColor.GREEN + "Lobby hub built in " + seconds + "s (" + job.changed + " blocks changed).");
    }

    // Multiverse sends first-time players to its own spawn, not the vanilla one
    private void moveMultiverseSpawn(Location arrival) {
        MultiverseWorld world = worlds.getMVWorld(arrival.getWorld());
        if (world == null) return;
        world.setSpawnLocation(arrival);
        worlds.saveWorldsConfig();
    }

    private static String describe(Map<Material, Integer> cleared) {
        if (cleared.isEmpty()) return "nothing";
        int total = cleared.values().stream().mapToInt(Integer::intValue).sum();
        return total + " (" + cleared.entrySet().stream().sorted(Map.Entry.<Material, Integer>comparingByValue().reversed())
                .limit(8).map(entry -> entry.getKey().name().toLowerCase(Locale.ROOT) + " " + entry.getValue())
                .collect(Collectors.joining(", ")) + ")";
    }

    private static Location groundAtSpawn(World world) {
        Location spawn = world.getSpawnLocation();
        int y = world.getHighestBlockYAt(spawn.getBlockX(), spawn.getBlockZ(), HeightMap.MOTION_BLOCKING_NO_LEAVES);
        return new Location(world, spawn.getBlockX(), y, spawn.getBlockZ());
    }

    private Optional<Location> savedOrigin() {
        if (!saved.isInt("origin.y")) return Optional.empty();
        return Optional.of(new Location(lobby(), saved.getInt("origin.x"), saved.getInt("origin.y"), saved.getInt("origin.z")));
    }

    private void save(Location at) {
        saved.set("version", VERSION);
        saved.set("origin.x", at.getBlockX());
        saved.set("origin.y", at.getBlockY());
        saved.set("origin.z", at.getBlockZ());
        try {
            saved.save(file);
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Could not save hub.yml", e);
        }
    }

    /* ==========================================================
     *                      Labels and boards
     * ========================================================== */

    private void activate() {
        writeTiles();
        respawnLabels();
        refreshRecords();
        listener.refreshParkourTop();
        refresher.ifPresent(BukkitTask::cancel);
        refresher = Optional.of(Bukkit.getScheduler().runTaskTimer(plugin, this::refresh, REFRESH_TICKS, REFRESH_TICKS));
    }

    private void refresh() {
        if (labels.stream().anyMatch(stand -> !stand.isValid())) respawnLabels();
        refreshRecords();
    }

    // Labels are never saved with the chunk, so a restart or rebuild can't leave a duplicate behind
    private void respawnLabels() {
        removeLabels();
        absolute(new HubLayout.Spot(0, 0, 0, 0)).ifPresent(at -> layout.labels.forEach(label -> labels.add(spawnLabel(at, label))));
    }

    private ArmorStand spawnLabel(Location at, Label label) {
        Location spot = at.clone().add(label.at.x, label.at.y, label.at.z);
        return spot.getWorld().spawn(spot, ArmorStand.class, stand -> {
            stand.setMarker(true);
            stand.setVisible(false);
            stand.setGravity(false);
            stand.setInvulnerable(true);
            stand.setSilent(true);
            stand.setPersistent(false);
            stand.setCustomName(label.text);
            stand.setCustomNameVisible(true);
            stand.getPersistentDataContainer().set(labelKey, PersistentDataType.STRING, label.text);
        });
    }

    private void removeLabels() {
        labels.clear();
        origin.ifPresent(at -> hubChunks(at).forEach(chunk -> {
            for (Entity entity : chunk.getEntities()) {
                if (isLabel(entity)) entity.remove();
            }
        }));
    }

    private List<Chunk> hubChunks(Location at) {
        List<Chunk> chunks = new ArrayList<>();
        World world = at.getWorld();
        for (int cx = (at.getBlockX() + HubLayout.MIN.x) >> 4; cx <= (at.getBlockX() + HubLayout.MAX.x) >> 4; cx++) {
            for (int cz = (at.getBlockZ() + HubLayout.MIN.z) >> 4; cz <= (at.getBlockZ() + HubLayout.MAX.z) >> 4; cz++) {
                if (world.isChunkLoaded(cx, cz)) chunks.add(world.getChunkAt(cx, cz));
            }
        }
        return chunks;
    }

    private void refreshRecords() {
        if (origin.isEmpty() || build.isPresent()) return;
        Map<UUID, Map<String, Long>> all = gameManager.getPracticeManager().getTimers().allRecords();
        List<HubSign> drills = HubSign.drills();
        for (int i = 0; i < drills.size(); i++) {
            List<String> lines = recordLines(drills.get(i).drill.orElseThrow(), all);
            writeSign(HubSign.RECORDS.mounts.get(i).pos, lines, HubSign.RECORDS);
        }
    }

    private static List<String> recordLines(PracticeFeature feature, Map<UUID, Map<String, Long>> all) {
        String name = "§e" + Character.toUpperCase(feature.getDisplayName().charAt(0)) + feature.getDisplayName().substring(1);
        Optional<Map.Entry<UUID, Map.Entry<String, Long>>> best = all.entrySet().stream()
                .flatMap(player -> player.getValue().entrySet().stream()
                        .filter(time -> countsFor(feature, time.getKey()))
                        .map(time -> Map.entry(player.getKey(), time)))
                .min(Comparator.comparingLong(entry -> entry.getValue().getValue()));
        if (best.isEmpty()) return List.of(name, "", "§7no time yet", "");
        String player = Optional.ofNullable(Bukkit.getOfflinePlayer(best.get().getKey()).getName()).orElse("?");
        String key = best.get().getValue().getKey();
        String variant = key.length() > feature.key().length() ? "§7" + key.substring(feature.key().length() + 1) : "";
        return List.of(name, "§f" + player, "§a" + PracticeTimers.format(best.get().getValue().getValue()), variant);
    }

    // Bastion times are kept per layout, as bastion-treasure and so on
    private static boolean countsFor(PracticeFeature feature, String key) {
        return key.equals(feature.key()) || feature == PracticeFeature.BASTION && key.startsWith(feature.key() + "-");
    }
}
