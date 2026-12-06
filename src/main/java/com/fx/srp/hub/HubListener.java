package com.fx.srp.hub;

import com.fx.srp.commands.GameMode;
import com.fx.srp.hub.HubLayout.HubSign;
import com.fx.srp.hub.HubLayout.Pos;
import com.fx.srp.managers.GameManager;
import com.fx.srp.managers.gamemodes.MultiplayerGameModeManager;
import com.fx.srp.managers.practice.PracticeFeature;
import com.fx.srp.managers.practice.PracticeManager;
import com.fx.srp.managers.practice.PracticeTimers;
import com.fx.srp.managers.util.LobbyKit;
import net.md_5.bungee.api.chat.BaseComponent;
import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.ComponentBuilder;
import net.md_5.bungee.api.chat.HoverEvent;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Level;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * What players do in the lobby hub: right-click the station signs, run the parkour, and leave the build alone.
 */
public final class HubListener implements Listener {

    private static final long CLICK_COOLDOWN_MS = 400;
    private static final long PARKOUR_LIMIT_MS = 10 * 60 * 1000L;
    private static final int MAX_INVITES = 12;
    private static final List<String> SEED_TYPES = List.of("village", "temple", "shipwreck", "ruined_portal", "mapless", "random");

    private final JavaPlugin plugin;
    private final GameManager gameManager;
    private final LobbyHub hub;
    private final HubLayout layout;
    private final Map<UUID, Long> lastClick = new HashMap<>();
    private final Map<UUID, Attempt> attempts = new HashMap<>();
    private final File parkourFile;
    private final YamlConfiguration parkourTimes;
    private final BukkitTask ticker;

    /** A parkour run in progress: when it started, and the index of the last plate reached. */
    private static final class Attempt {
        final long startedAt;
        final int reached;

        Attempt(long startedAt, int reached) {
            this.startedAt = startedAt;
            this.reached = reached;
        }

        long elapsed() {
            return System.currentTimeMillis() - startedAt;
        }
    }

    HubListener(JavaPlugin plugin, GameManager gameManager, LobbyHub hub, HubLayout layout) {
        this.plugin = plugin;
        this.gameManager = gameManager;
        this.hub = hub;
        this.layout = layout;
        this.parkourFile = new File(plugin.getDataFolder(), "parkour.yml");
        this.parkourTimes = YamlConfiguration.loadConfiguration(parkourFile);
        this.ticker = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 2L, 2L);
    }

    void shutdown() {
        ticker.cancel();
        attempts.clear();
    }

    /* ==========================================================
     *                      Stations
     * ========================================================== */

    @EventHandler(priority = EventPriority.LOW)
    public void onInteract(PlayerInteractEvent event) {
        Optional<Block> clicked = Optional.ofNullable(event.getClickedBlock());
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || clicked.isEmpty()) return;
        if (hub.relative(clicked.get().getLocation()).isEmpty() || isBuilder(event.getPlayer())) return;
        event.setUseInteractedBlock(Event.Result.DENY);
        if (event.getHand() != EquipmentSlot.HAND) return;
        hub.stationAt(clicked.get()).filter(sign -> debounced(event.getPlayer())).ifPresent(sign -> use(event.getPlayer(), sign));
    }

    private boolean debounced(Player player) {
        long now = System.currentTimeMillis();
        return Optional.ofNullable(lastClick.put(player.getUniqueId(), now)).map(last -> now - last > CLICK_COOLDOWN_MS).orElse(true);
    }

    private void use(Player player, HubSign sign) {
        player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.6f, 1.2f);
        switch (sign.action) {
            case SOLO: soloMenu(player); break;
            case COOP: coopMenu(player); break;
            case BATTLE: battleMenu(player); break;
            case GUIDE: giveGuide(player); break;
            case HELP: player.performCommand("srp help"); break;
            case PRACTICE: practice().enter(player, player.isSneaking()); break;
            case DRILL: drill(player, sign.drill.orElseThrow()); break;
            case RECORDS: practice().sendRecords(player); break;
            case PARKOUR: sendParkourTimes(player); break;
            default: break;
        }
    }

    private void soloMenu(Player player) {
        player.sendMessage(ChatColor.GREEN + "" + ChatColor.BOLD + "Solo run" + ChatColor.GRAY + ": you against the dragon. Pick a seed:");
        List<BaseComponent> buttons = new ArrayList<>();
        buttons.add(button("Default", "/srp solo start", ChatColor.GREEN));
        SEED_TYPES.forEach(type -> buttons.add(button(title(type), "/srp solo start " + type, ChatColor.GREEN)));
        sendRow(player, buttons);
    }

    private void coopMenu(Player player) {
        player.sendMessage(ChatColor.AQUA + "" + ChatColor.BOLD + "Coop" + ChatColor.GRAY + ": a team against one dragon, in one world.");
        sendIncoming(player, GameMode.COOP);
        Optional<List<UUID>> party = gameManager.partyOf(player);
        party.ifPresentOrElse(members -> sendParty(player, members),
                () -> player.sendMessage(ChatColor.GRAY + "You're not in a party. Invite someone:"));
        sendInvites(player, GameMode.COOP, party.orElse(List.of()));
    }

    private void battleMenu(Player player) {
        player.sendMessage(ChatColor.RED + "" + ChatColor.BOLD + "Battle" + ChatColor.GRAY
                + ": race one player on the same seed, each in your own world. First to kill the dragon wins.");
        sendIncoming(player, GameMode.BATTLE);
        player.sendMessage(ChatColor.GRAY + "Challenge someone:");
        sendInvites(player, GameMode.BATTLE, List.of());
    }

    private void sendParty(Player player, List<UUID> members) {
        String names = members.stream().map(HubListener::name).collect(Collectors.joining(", "));
        player.sendMessage(ChatColor.AQUA + "Your party: " + ChatColor.WHITE + names + ChatColor.GRAY + " (leader first)");
        List<BaseComponent> buttons = new ArrayList<>();
        if (members.get(0).equals(player.getUniqueId())) buttons.add(button("Start the run", "/srp coop start", ChatColor.GREEN));
        buttons.add(button("Leave the party", "/srp coop leave", ChatColor.RED));
        sendRow(player, buttons);
        player.sendMessage(ChatColor.GRAY + "Invite more:");
    }

    private void sendIncoming(Player player, GameMode mode) {
        String id = mode.name().toLowerCase(Locale.ROOT);
        manager(mode).incomingRequest(player.getUniqueId()).ifPresent(request -> {
            player.sendMessage(ChatColor.YELLOW + name(request.getPlayerUUID()) + " invited you to " + id + ":");
            sendRow(player, List.of(button("Accept", "/srp " + id + " accept", ChatColor.GREEN),
                    button("Decline", "/srp " + id + " decline", ChatColor.RED)));
        });
    }

    private void sendInvites(Player player, GameMode mode, List<UUID> party) {
        String id = mode.name().toLowerCase(Locale.ROOT);
        List<BaseComponent> buttons = Bukkit.getOnlinePlayers().stream()
                .filter(other -> !other.equals(player) && !party.contains(other.getUniqueId()) && !gameManager.isInRun(other))
                .sorted(Comparator.comparing(Player::getName, String.CASE_INSENSITIVE_ORDER))
                .limit(MAX_INVITES)
                .map(other -> button(other.getName(), "/srp " + id + " request " + other.getName(), ChatColor.AQUA))
                .collect(Collectors.toList());
        if (buttons.isEmpty()) player.sendMessage(ChatColor.GRAY + "  No one else is free right now.");
        else sendRow(player, buttons);
    }

    private void giveGuide(Player player) {
        player.getInventory().setItem(0, LobbyKit.guide());
        player.openBook(LobbyKit.guide());
    }

    // Drill ids are the words after /srp practice tp, as in "stronghold hunt"
    private void drill(Player player, PracticeFeature feature) {
        List<String> words = new ArrayList<>(Arrays.asList(feature.getId().split(" ")));
        String first = words.remove(0);
        if (player.isSneaking()) words.add(PracticeManager.SOLO);
        practice().teleport(player, first, words);
    }

    private PracticeManager practice() {
        return gameManager.getPracticeManager();
    }

    private static MultiplayerGameModeManager<?> manager(GameMode mode) {
        return mode.getManager().asMultiplayerManager().orElseThrow();
    }

    private static TextComponent button(String label, String command, ChatColor color) {
        TextComponent button = new TextComponent("[" + label + "]");
        button.setColor(color.asBungee());
        button.setClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command));
        button.setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, new ComponentBuilder(command).create()));
        return button;
    }

    private static void sendRow(Player player, List<BaseComponent> buttons) {
        TextComponent row = new TextComponent("  ");
        buttons.forEach(button -> {
            row.addExtra(button);
            row.addExtra(" ");
        });
        player.spigot().sendMessage(row);
    }

    private static String title(String id) {
        String spaced = id.replace('_', ' ');
        return Character.toUpperCase(spaced.charAt(0)) + spaced.substring(1);
    }

    private static String name(UUID uuid) {
        return Optional.ofNullable(Bukkit.getOfflinePlayer(uuid).getName()).orElse("?");
    }

    /* ==========================================================
     *                      Protection
     * ========================================================== */

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        if (protects(event.getPlayer(), event.getBlock().getLocation())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        if (protects(event.getPlayer(), event.getBlock().getLocation())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent event) {
        if (protects(event.getPlayer(), event.getBlock().getLocation())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent event) {
        if (protects(event.getPlayer(), event.getBlock().getLocation())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onLabelTouch(PlayerArmorStandManipulateEvent event) {
        if (hub.isLabel(event.getRightClicked())) event.setCancelled(true);
    }

    // The void still kills, so a player who falls out of the world respawns
    @EventHandler(ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player) || event.getCause() == EntityDamageEvent.DamageCause.VOID) return;
        if (hub.relative(event.getEntity().getLocation()).isPresent()) event.setCancelled(true);
    }

    private boolean protects(Player player, Location location) {
        return hub.relative(location).isPresent() && !isBuilder(player);
    }

    private static boolean isBuilder(Player player) {
        return player.isOp() && player.getGameMode() == org.bukkit.GameMode.CREATIVE;
    }

    /* ==========================================================
     *                      Parkour
     * ========================================================== */

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Location to = event.getTo();
        if (to.getBlockX() == event.getFrom().getBlockX() && to.getBlockY() == event.getFrom().getBlockY()
                && to.getBlockZ() == event.getFrom().getBlockZ()) return;
        Player player = event.getPlayer();
        Optional<Pos> pos = hub.relative(to).filter(this::inParkour);
        if (pos.isEmpty()) {
            if (attempts.containsKey(player.getUniqueId())) cancel(player, "You left the parkour.");
            return;
        }
        int plate = layout.plates.indexOf(pos.get());
        if (plate >= 0) stepOn(player, plate);
        else if (pos.get().y <= 0) fall(player);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        if (!attempts.containsKey(event.getPlayer().getUniqueId())) return;
        if (hub.relative(event.getTo()).filter(this::inParkour).isEmpty()) cancel(event.getPlayer(), "Parkour cancelled.");
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        attempts.remove(event.getPlayer().getUniqueId());
        lastClick.remove(event.getPlayer().getUniqueId());
    }

    void quitParkour(Player player) {
        if (attempts.containsKey(player.getUniqueId())) cancel(player, "Parkour cancelled.");
        else player.sendMessage(ChatColor.GRAY + "You're not on the parkour.");
    }

    private boolean inParkour(Pos pos) {
        return pos.x >= layout.parkourMin.x && pos.x <= layout.parkourMax.x
                && pos.z >= layout.parkourMin.z && pos.z <= layout.parkourMax.z;
    }

    private void stepOn(Player player, int plate) {
        int finish = layout.plates.size() - 1;
        Optional<Attempt> attempt = Optional.ofNullable(attempts.get(player.getUniqueId()));
        if (plate == 0) start(player);
        else if (attempt.isEmpty()) return;
        else if (plate == finish) finish(player, attempt.get());
        else if (plate == attempt.get().reached + 1) checkpoint(player, attempt.get(), plate);
    }

    private void start(Player player) {
        if (gameManager.isInRun(player) || player.isFlying() || player.getGameMode() == org.bukkit.GameMode.CREATIVE) {
            player.sendMessage(ChatColor.RED + "Parkour needs you on foot, out of creative.");
            return;
        }
        attempts.put(player.getUniqueId(), new Attempt(System.currentTimeMillis(), 0));
        player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.8f, 1.6f);
        player.sendMessage(ChatColor.AQUA + "Parkour started. " + ChatColor.GRAY + "Fall and you go back to your last checkpoint.");
    }

    private void checkpoint(Player player, Attempt attempt, int plate) {
        attempts.put(player.getUniqueId(), new Attempt(attempt.startedAt, plate));
        player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, 0.8f, 1.4f);
        player.sendMessage(ChatColor.AQUA + "Checkpoint " + plate + ChatColor.GRAY + " at " + PracticeTimers.format(attempt.elapsed()));
    }

    private void finish(Player player, Attempt attempt) {
        int checkpoints = layout.plates.size() - 2;
        if (attempt.reached < checkpoints) {
            player.sendMessage(ChatColor.RED + "Reach every checkpoint first (" + attempt.reached + "/" + checkpoints + ").");
            return;
        }
        attempts.remove(player.getUniqueId());
        long time = attempt.elapsed();
        boolean best = saveTime(player, time);
        player.playSound(player.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.7f, 1.2f);
        player.sendTitle(ChatColor.AQUA + PracticeTimers.format(time), best ? ChatColor.GOLD + "New best!" : "", 5, 40, 10);
        player.sendMessage(ChatColor.AQUA + "Parkour done in " + ChatColor.WHITE + PracticeTimers.format(time)
                + (best ? ChatColor.GOLD + " New best!" : ""));
        if (best) refreshParkourTop();
    }

    private void fall(Player player) {
        int reached = Optional.ofNullable(attempts.get(player.getUniqueId())).map(attempt -> attempt.reached).orElse(0);
        hub.absolute(layout.respawns.get(reached)).ifPresent(spot -> {
            player.setFallDistance(0);
            player.teleport(spot);
        });
    }

    private void cancel(Player player, String why) {
        attempts.remove(player.getUniqueId());
        player.sendActionBar(" ");
        player.sendMessage(ChatColor.GRAY + why);
    }

    private void tick() {
        for (UUID uuid : new ArrayList<>(attempts.keySet())) {
            Optional<Player> player = Optional.ofNullable(Bukkit.getPlayer(uuid));
            Attempt attempt = attempts.get(uuid);
            if (player.isEmpty()) attempts.remove(uuid);
            else if (player.get().isFlying()) cancel(player.get(), "Parkour cancelled: no flying.");
            else if (attempt.elapsed() > PARKOUR_LIMIT_MS) cancel(player.get(), "Parkour timed out.");
            else player.get().sendActionBar(ChatColor.AQUA + "Parkour " + ChatColor.WHITE + PracticeTimers.format(attempt.elapsed())
                        + ChatColor.GRAY + "  checkpoint " + attempt.reached + "/" + (layout.plates.size() - 2));
        }
    }

    /** Saves the time if it's the player's best, and says whether it was. */
    private boolean saveTime(Player player, long time) {
        String path = "players." + player.getUniqueId();
        long best = parkourTimes.getLong(path + ".best", Long.MAX_VALUE);
        if (time >= best) return false;
        parkourTimes.set(path + ".name", player.getName());
        parkourTimes.set(path + ".best", time);
        try {
            parkourTimes.save(parkourFile);
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Could not save parkour.yml", e);
        }
        return true;
    }

    private void sendParkourTimes(Player player) {
        long best = parkourTimes.getLong("players." + player.getUniqueId() + ".best", 0);
        player.sendMessage(ChatColor.AQUA + "Your parkour best: " + ChatColor.WHITE + (best > 0 ? PracticeTimers.format(best) : "none yet"));
        List<Map.Entry<String, Long>> top = topTimes();
        for (int i = 0; i < top.size(); i++) {
            player.sendMessage(ChatColor.GRAY + "  " + (i + 1) + ". " + ChatColor.WHITE + top.get(i).getKey() + " "
                    + ChatColor.GREEN + PracticeTimers.format(top.get(i).getValue()));
        }
    }

    void refreshParkourTop() {
        List<Map.Entry<String, Long>> top = topTimes();
        hub.showParkourTop(IntStream.range(0, top.size())
                .mapToObj(i -> "§e" + (i + 1) + " §f" + shortName(top.get(i).getKey()) + " §a" + shortTime(top.get(i).getValue()))
                .collect(Collectors.toList()));
    }

    private List<Map.Entry<String, Long>> topTimes() {
        Optional<ConfigurationSection> players = Optional.ofNullable(parkourTimes.getConfigurationSection("players"));
        return players.map(section -> section.getKeys(false).stream()
                        .map(uuid -> Map.entry(section.getString(uuid + ".name", "?"), section.getLong(uuid + ".best")))
                        .sorted(Map.Entry.comparingByValue())
                        .limit(5)
                        .collect(Collectors.toList()))
                .orElse(List.of());
    }

    // Sign lines are narrow, so names are cut and times lose their last two digits
    private static String shortName(String name) {
        return name.length() > 7 ? name.substring(0, 7) : name;
    }

    private static String shortTime(long millis) {
        String full = PracticeTimers.format(millis);
        return full.substring(0, full.length() - 2);
    }
}
