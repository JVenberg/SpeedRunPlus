package com.fx.srp.managers.practice;

import com.fx.srp.SpeedRunPlus;
import com.fx.srp.managers.GameManager;
import com.fx.srp.managers.util.LobbyKit;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import net.md_5.bungee.api.chat.BaseComponent;
import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.ComponentBuilder;
import net.md_5.bungee.api.chat.HoverEvent;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.boss.DragonBattle;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.EnderDragon;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.world.PortalCreateEvent;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.spigotmc.event.player.PlayerSpawnLocationEvent;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * The practice grounds: shared, naturally generated worlds that friends can practice in together, with
 * teleports to structures, speedrun kits, personal timers and a group reset.
 */
public class PracticeManager {

    private static final long VOTE_TICKS = 20L * 30;
    private static final double PORTAL_CREDIT_RANGE = 12;

    private final SpeedRunPlus plugin;
    private final GameManager gameManager;
    @Getter private final PracticeGrounds grounds;
    private final FeatureLocator locator;
    private final PracticeTimers timers;
    private final NamespacedKey marker;
    private final NamespacedKey advancementsKey;

    private final Map<UUID, Request> requests = new HashMap<>();
    private final List<Runnable> afterBuild = new ArrayList<>();
    private final Set<UUID> diedInGrounds = new HashSet<>();
    private Vote vote;

    private static final class Vote {
        private final UUID requester;
        private final Set<UUID> voters;
        private final Set<UUID> agreed = new HashSet<>();
        private final long endsAt = System.currentTimeMillis() + VOTE_TICKS * 50;
        private final TextComponent ask;
        private BukkitTask timeout;

        private Vote(UUID requester, Set<UUID> voters, TextComponent ask) {
            this.requester = requester;
            this.voters = voters;
            this.ask = ask;
        }
    }

    /** A teleport the player asked for that hasn't happened yet. */
    private static final class Request {
        private FeatureLocator.Job job;
        private boolean cancelled;

        private void cancel() {
            cancelled = true;
            if (job != null) job.cancel();
        }
    }

    public PracticeManager(SpeedRunPlus plugin, GameManager gameManager) {
        this.plugin = plugin;
        this.gameManager = gameManager;
        this.grounds = new PracticeGrounds(plugin);
        this.locator = new FeatureLocator(plugin);
        this.timers = new PracticeTimers(plugin);
        this.marker = new NamespacedKey(plugin, "practice-generation");
        this.advancementsKey = new NamespacedKey(plugin, "practice-advancements");
    }

    /* ==========================================================
     *                      Commands
     * ========================================================== */

    /** Takes a lobby player into the grounds, or shows the menu to someone already there. */
    public void enter(Player player) {
        if (refuses(player)) return;
        if (isInGrounds(player)) {
            sendMenu(player);
            return;
        }
        whenReady(player, () -> grounds.entry(entry -> {
            if (canEnter(player)) player.teleport(entry);
        }));
    }

    /** Sends a player in the grounds back to the lobby. */
    public void leave(Player player) {
        if (!isInGrounds(player)) {
            player.sendMessage(ChatColor.RED + "You're not in the practice grounds.");
            return;
        }
        player.teleport(GameManager.lobbySpawn());
        player.sendMessage(ChatColor.YELLOW + "Back in the lobby.");
    }

    /**
     * Teleports the player near a fresh structure of the given kind.
     *
     * @param featureId which structure
     * @param typeId    for bastions, an optional layout
     */
    public void teleport(Player player, String featureId, String typeId) {
        if (refuses(player)) return;
        Optional<PracticeFeature> feature = PracticeFeature.byId(featureId);
        if (feature.isEmpty()) {
            player.sendMessage(ChatColor.RED + "Unknown place: " + featureId + ". Try " + featureIds() + ".");
            return;
        }
        BastionType wanted = null;
        if (typeId != null) {
            Optional<BastionType> type = BastionType.byId(typeId);
            if (feature.get() != PracticeFeature.BASTION || type.isEmpty()) {
                player.sendMessage(ChatColor.RED + "Only bastions take a type: treasure, bridge, hoglin or housing.");
                return;
            }
            wanted = type.get();
        }
        UUID uuid = player.getUniqueId();
        if (requests.containsKey(uuid)) {
            player.sendMessage(ChatColor.RED + "Still searching for your last teleport.");
            return;
        }
        Request request = new Request();
        requests.put(uuid, request);
        BastionType bastionType = wanted;
        whenReady(player, () -> {
            if (request.cancelled) return;
            if (!canEnter(player) && !isInGrounds(player)) {
                requests.remove(uuid, request);
                return;
            }
            if (feature.get() == PracticeFeature.END) teleportToEnd(player, request);
            else search(player, feature.get(), bastionType, request);
        });
    }

    /** Replaces the player's inventory with a speedrun kit. */
    public void giveKit(Player player, String kitId) {
        if (!isInGrounds(player)) {
            player.sendMessage(ChatColor.RED + "Kits only work in the practice grounds: /srp practice");
            return;
        }
        Optional<PracticeKit> kit = PracticeKit.byId(kitId);
        if (kit.isEmpty()) {
            player.sendMessage(ChatColor.RED + "Unknown kit: " + kitId + ". Try " + Arrays.stream(PracticeKit.values())
                    .map(PracticeKit::id).collect(Collectors.joining(", ")) + ".");
            return;
        }
        kit.get().give(player);
        player.sendMessage(ChatColor.GREEN + "Kit for " + kit.get().getDescription() + ".");
    }

    /** Pulls the player's coop party to where they stand in the grounds. */
    public void bringParty(Player player) {
        if (!isInGrounds(player)) {
            player.sendMessage(ChatColor.RED + "Go to the practice grounds first: /srp practice");
            return;
        }
        List<UUID> party = gameManager.partyOf(player).orElse(List.of());
        if (party.size() <= 1) {
            player.sendMessage(ChatColor.RED + "You're not in a coop party. Invite friends with /srp coop request <name>.");
            return;
        }
        List<String> brought = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        Location here = player.getLocation();
        for (UUID uuid : party) {
            if (uuid.equals(player.getUniqueId())) continue;
            Player member = Bukkit.getPlayer(uuid);
            if (member == null) continue;
            if (gameManager.isInRun(member) || (!isInGrounds(member) && !isInLobby(member))) {
                skipped.add(member.getName());
                continue;
            }
            cancelRequest(uuid);
            member.teleport(here);
            member.sendMessage(ChatColor.GRAY + player.getName() + ChatColor.YELLOW + " brought you to their practice spot.");
            brought.add(member.getName());
        }
        if (!brought.isEmpty()) player.sendMessage(ChatColor.GREEN + "Brought " + String.join(", ", brought) + ".");
        if (!skipped.isEmpty()) player.sendMessage(ChatColor.GRAY + "Busy, so not brought: " + String.join(", ", skipped) + ".");
        if (brought.isEmpty() && skipped.isEmpty()) player.sendMessage(ChatColor.GRAY + "Nobody from your party is online.");
    }

    /** Shows the player's practice personal bests. */
    public void sendRecords(Player player) {
        timers.sendRecords(player);
    }

    /**
     * Rebuilds the grounds with a new seed, or answers a running vote.
     *
     * @param answer {@code yes}, {@code no}, or {@code null} to ask for a reset
     */
    public void reset(Player player, String answer) {
        if (answer != null) {
            answerVote(player, answer);
            return;
        }
        if (refuses(player)) return;
        if (!isInGrounds(player)) {
            player.sendMessage(ChatColor.RED + "Resets are asked for from inside the practice grounds: /srp practice");
            return;
        }
        if (grounds.isBusy()) {
            player.sendMessage(ChatColor.RED + "The practice grounds are already being rebuilt.");
            return;
        }
        if (vote != null) {
            if (vote.voters.contains(player.getUniqueId())) answerVote(player, "yes");
            else player.sendMessage(ChatColor.RED + "A reset vote is already running.");
            return;
        }
        Set<UUID> others = playersInGrounds().stream().map(Player::getUniqueId)
                .filter(uuid -> !uuid.equals(player.getUniqueId())).collect(Collectors.toCollection(LinkedHashSet::new));
        if (others.isEmpty()) {
            rebuild(player.getUniqueId());
            return;
        }
        TextComponent ask = new TextComponent(ChatColor.GRAY + player.getName() + ChatColor.YELLOW
                + " wants to reset the practice grounds with a new seed. Everyone inside goes along. ");
        ask.addExtra(button(ChatColor.GREEN + "[Yes]", "/srp practice reset yes", "Agree to the reset"));
        ask.addExtra(" ");
        ask.addExtra(button(ChatColor.RED + "[No]", "/srp practice reset no", "Keep these worlds"));
        vote = new Vote(player.getUniqueId(), others, ask);
        vote.timeout = Bukkit.getScheduler().runTaskLater(plugin, () -> endVote("not everyone agreed within 30 seconds"), VOTE_TICKS);
        others.forEach(uuid -> Optional.ofNullable(Bukkit.getPlayer(uuid)).ifPresent(p -> p.spigot().sendMessage(ask)));
        player.sendMessage(ChatColor.YELLOW + "Asked " + others.size() + " player" + (others.size() == 1 ? "" : "s")
                + " in the grounds. The reset happens if everyone agrees within 30 seconds.");
    }

    /* ==========================================================
     *                      Hooks from GameManager
     * ========================================================== */

    /** Moves players who are about to join a run out of the grounds first. */
    public void releaseForRun(Collection<UUID> players) {
        players.forEach(uuid -> {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null || !isInGrounds(player)) return;
            player.teleport(GameManager.lobbySpawn());
            player.sendMessage(ChatColor.YELLOW + "You left the practice grounds for your run.");
        });
    }

    /** Sends a joining player to the lobby if the grounds they logged off in were rebuilt since. */
    public void handleSpawnLocation(PlayerSpawnLocationEvent event) {
        Player player = event.getPlayer();
        Integer generation = player.getPersistentDataContainer().get(marker, PersistentDataType.INTEGER);
        boolean inGrounds = PracticeGrounds.isGroundsWorld(event.getSpawnLocation().getWorld());
        if (!inGrounds && generation == null) return;
        boolean current = generation == null || generation == grounds.getGeneration();
        if (inGrounds && current && grounds.exists() && !grounds.isBusy()) return;
        event.setSpawnLocation(GameManager.lobbySpawn());
    }

    /**
     * Welcomes back a player who logged off in the grounds.
     *
     * @return {@code true} if the player is in the grounds and keeps their practice state
     */
    public boolean handleJoin(Player player) {
        if (isInGrounds(player)) {
            player.sendMessage(ChatColor.YELLOW + "You're in the practice grounds. " + ChatColor.GRAY
                    + "/srp practice for the menu, /srp practice leave for the lobby.");
            return true;
        }
        player.getPersistentDataContainer().remove(marker);
        PracticeAdvancements.restore(player, advancementsKey);
        return false;
    }

    /**
     * Keeps a player who died in the grounds inside them.
     *
     * @return {@code true} if the respawn was handled here
     */
    public boolean handleRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        boolean died = diedInGrounds.remove(player.getUniqueId());
        if (!died && !isInGrounds(player)) return false;
        if (!grounds.exists() || grounds.isBusy()) return false;
        Location spawn = event.getRespawnLocation();
        boolean ownSpawn = (event.isBedSpawn() || event.isAnchorSpawn()) && PracticeGrounds.isGroundsWorld(spawn.getWorld());
        if (!ownSpawn) event.setRespawnLocation(grounds.entry());
        return true;
    }

    /* ==========================================================
     *                      Events
     * ========================================================== */

    public void handleWorldChange(Player player, World from) {
        boolean wasInside = PracticeGrounds.isGroundsWorld(from);
        boolean inside = isInGrounds(player);
        if (!wasInside && inside) onEnter(player);
        if (wasInside && !inside) onLeave(player);
        if (inside && player.getWorld().equals(grounds.end())) timers.reach(player, PracticeGoal.END);
    }

    public void handleDeath(Player player) {
        if (!isInGrounds(player)) return;
        diedInGrounds.add(player.getUniqueId());
        timers.cancel(player, "you died");
    }

    public void handleQuit(Player player) {
        UUID uuid = player.getUniqueId();
        cancelRequest(uuid);
        timers.forget(uuid);
        diedInGrounds.remove(uuid);
        dropFromVote(uuid);
    }

    public void handleMove(Player player, Location to) {
        if (timers.isEmpty() || !isInGrounds(player)) return;
        timers.onMove(player, to);
    }

    public void handlePortalCreate(PortalCreateEvent event) {
        if (event.getReason() != PortalCreateEvent.CreateReason.FIRE || !event.getWorld().equals(grounds.overworld())) return;
        List<Location> blocks = event.getBlocks().stream().map(BlockState::getLocation).collect(Collectors.toList());
        event.getWorld().getPlayers().forEach(player -> {
            if (timers.runningGoal(player).filter(PracticeGoal.PORTAL::equals).isEmpty()) return;
            boolean near = blocks.stream().anyMatch(block -> block.distanceSquared(player.getLocation())
                    <= PORTAL_CREDIT_RANGE * PORTAL_CREDIT_RANGE);
            if (near) timers.reach(player, PracticeGoal.PORTAL);
        });
    }

    public void handleBlazeRod(Player player, Material item) {
        if (item == Material.BLAZE_ROD && isInGrounds(player)) timers.reach(player, PracticeGoal.BLAZE_ROD);
    }

    public void handleDragonDeath(World world) {
        if (!world.equals(grounds.end())) return;
        world.getPlayers().forEach(player -> timers.reach(player, PracticeGoal.DRAGON));
    }

    /** Keeps portal travel inside the grounds and their borders. */
    public void handlePortal(PlayerPortalEvent event) {
        if (!PracticeGrounds.isGroundsWorld(event.getFrom().getWorld())) return;
        Location to = event.getTo();
        if (to != null && PracticeGrounds.isGroundsWorld(to.getWorld())) {
            event.setTo(PracticeGrounds.clampToBorder(to, 16));
            return;
        }
        if (event.getFrom().getWorld().equals(grounds.end()) && grounds.exists()) {
            event.setTo(grounds.entry());
            return;
        }
        event.setCancelled(true);
        event.getPlayer().sendMessage(ChatColor.RED + "That portal doesn't lead anywhere in the practice grounds.");
    }

    /** Sends the end exit back into the grounds, and stops pearls and gateways from passing the border. */
    public void handleTeleport(PlayerTeleportEvent event) {
        Location to = event.getTo();
        World from = event.getFrom().getWorld();
        if (from != null && from.equals(grounds.end()) && event.getFrom().getBlock().getType() == Material.END_PORTAL) {
            timers.reach(event.getPlayer(), PracticeGoal.DRAGON);
            if ((to == null || !PracticeGrounds.isGroundsWorld(to.getWorld())) && grounds.exists()) event.setTo(grounds.entry());
            return;
        }
        if (to == null || !PracticeGrounds.isGroundsWorld(to.getWorld())) return;
        PlayerTeleportEvent.TeleportCause cause = event.getCause();
        boolean natural = cause == PlayerTeleportEvent.TeleportCause.ENDER_PEARL
                || cause == PlayerTeleportEvent.TeleportCause.END_GATEWAY
                || cause == PlayerTeleportEvent.TeleportCause.CHORUS_FRUIT;
        if (natural && !PracticeGrounds.insideBorder(to, 1)) event.setCancelled(true);
    }

    /* ==========================================================
     *                      Internals
     * ========================================================== */

    public boolean isInGrounds(Player player) {
        return PracticeGrounds.isGroundsWorld(player.getWorld());
    }

    private static boolean isInLobby(Player player) {
        return player.getWorld().equals(Bukkit.getWorlds().get(0));
    }

    private boolean canEnter(Player player) {
        return player.isOnline() && !gameManager.isInRun(player) && isInLobby(player);
    }

    private boolean refuses(Player player) {
        if (gameManager.isInRun(player)) {
            player.sendMessage(ChatColor.RED + "You're in a run. Stop or finish it before practicing.");
            return true;
        }
        if (!isInGrounds(player) && !isInLobby(player)) {
            player.sendMessage(ChatColor.RED + "Practice starts from the lobby.");
            return true;
        }
        return false;
    }

    private void whenReady(Player player, Runnable action) {
        if (grounds.exists() && !grounds.isBusy()) {
            action.run();
            return;
        }
        afterBuild.add(action);
        player.sendMessage(ChatColor.YELLOW + (grounds.isBusy()
                ? "The practice grounds are being built. You'll go in when they're ready."
                : "Building the practice grounds. This takes a few seconds..."));
        if (!grounds.isBusy()) build();
    }

    private void build() {
        grounds.create(ok -> {
            List<Runnable> waiting = new ArrayList<>(afterBuild);
            afterBuild.clear();
            if (!ok) {
                requests.values().forEach(Request::cancel);
                requests.clear();
                Bukkit.getOnlinePlayers().stream().filter(PracticeManager::isInLobby).forEach(p ->
                        p.sendMessage(ChatColor.RED + "The practice grounds couldn't be built. See the server log."));
                return;
            }
            waiting.forEach(Runnable::run);
        });
    }

    private void rebuild(UUID requester) {
        requests.values().forEach(Request::cancel);
        requests.clear();
        locator.clear();
        Set<UUID> returning = new LinkedHashSet<>();
        playersInGrounds().forEach(player -> {
            returning.add(player.getUniqueId());
            moveAlive(player, GameManager.lobbySpawn());
        });
        returning.add(requester);
        returning.forEach(uuid -> Optional.ofNullable(Bukkit.getPlayer(uuid)).ifPresent(p ->
                p.sendMessage(ChatColor.YELLOW + "Rebuilding the practice grounds with a new seed...")));
        afterBuild.add(() -> grounds.entry(entry -> returning.forEach(uuid -> {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null || !canEnter(player)) return;
            moveAlive(player, entry);
            player.sendMessage(ChatColor.GREEN + "New practice grounds are ready.");
        })));
        build();
    }

    // A player on the death screen can't be teleported, and would keep a world from unloading
    private static void moveAlive(Player player, Location to) {
        if (player.isDead()) player.spigot().respawn();
        player.teleport(to);
    }

    private void answerVote(Player player, String answer) {
        if (vote == null || !vote.voters.contains(player.getUniqueId())) {
            player.sendMessage(ChatColor.RED + "There's no reset vote for you to answer.");
            return;
        }
        if ("no".equalsIgnoreCase(answer)) {
            endVote(player.getName() + " said no");
            return;
        }
        if (!"yes".equalsIgnoreCase(answer)) {
            player.sendMessage(ChatColor.RED + "Answer yes or no.");
            return;
        }
        vote.agreed.add(player.getUniqueId());
        voteAudience().forEach(p -> p.sendMessage(ChatColor.GRAY + player.getName() + " agreed to the reset ("
                + vote.agreed.size() + "/" + vote.voters.size() + ")."));
        checkVote();
    }

    private void checkVote() {
        if (vote == null) return;
        vote.voters.removeIf(uuid -> {
            Player voter = Bukkit.getPlayer(uuid);
            return voter == null || !isInGrounds(voter);
        });
        if (!vote.agreed.containsAll(vote.voters)) return;
        Vote done = vote;
        done.timeout.cancel();
        vote = null;
        rebuild(done.requester);
    }

    private void endVote(String reason) {
        if (vote == null) return;
        List<Player> audience = voteAudience();
        vote.timeout.cancel();
        vote = null;
        audience.forEach(p -> p.sendMessage(ChatColor.YELLOW + "Reset cancelled: " + reason + "."));
    }

    private void dropFromVote(UUID uuid) {
        if (vote == null) return;
        if (vote.requester.equals(uuid)) {
            endVote("the player who asked left");
            return;
        }
        if (vote.voters.remove(uuid)) checkVote();
    }

    private List<Player> voteAudience() {
        Set<UUID> everyone = new LinkedHashSet<>(vote.voters);
        everyone.add(vote.requester);
        return everyone.stream().map(Bukkit::getPlayer).filter(p -> p != null).collect(Collectors.toList());
    }

    private void onEnter(Player player) {
        PlayerInventory inventory = player.getInventory();
        inventory.clear();
        inventory.setArmorContents(null);
        inventory.setItemInOffHand(null);
        player.getActivePotionEffects().forEach(effect -> player.removePotionEffect(effect.getType()));
        AttributeInstance maxHealth = player.getAttribute(Attribute.GENERIC_MAX_HEALTH);
        player.setHealth(maxHealth != null ? maxHealth.getValue() : 20.0);
        player.setFoodLevel(20);
        player.setSaturation(5f);
        player.setLevel(0);
        player.setExp(0f);
        player.setFireTicks(0);
        player.setFallDistance(0f);
        player.setGameMode(GameMode.SURVIVAL);
        player.setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard());
        player.getPersistentDataContainer().set(marker, PersistentDataType.INTEGER, grounds.getGeneration());
        PracticeAdvancements.remember(player, advancementsKey);
        // Multiverse applies the world's game mode a tick after a world change
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (player.isOnline() && isInGrounds(player)) player.setGameMode(GameMode.SURVIVAL);
        }, 5L);
        sendMenu(player);
        if (vote != null && !vote.requester.equals(player.getUniqueId()) && vote.voters.add(player.getUniqueId())) {
            player.spigot().sendMessage(vote.ask);
        }
    }

    private void onLeave(Player player) {
        UUID uuid = player.getUniqueId();
        cancelRequest(uuid);
        timers.cancel(player, null);
        dropFromVote(uuid);
        player.getPersistentDataContainer().remove(marker);
        PracticeAdvancements.restore(player, advancementsKey);
        if (isInLobby(player) && !gameManager.isInRun(player)) LobbyKit.apply(player);
    }

    private void search(Player player, PracticeFeature feature, BastionType wanted, Request request) {
        World world = feature.isNether() ? grounds.nether() : grounds.overworld();
        String what = wanted != null ? wanted.id() + " bastion" : feature.getDisplayName();
        player.sendMessage(ChatColor.GRAY + "Looking for a " + what + "...");
        UUID uuid = player.getUniqueId();
        request.job = locator.locate(world, feature, wanted, (result, error) -> {
            if (request.cancelled || !requests.remove(uuid, request) || !grounds.isCurrent(world)) return;
            if (!player.isOnline() || gameManager.isInRun(player) || !(isInGrounds(player) || canEnter(player))) return;
            if (error != null) {
                player.sendMessage(ChatColor.RED + error);
                return;
            }
            timers.cancel(player, null);
            player.leaveVehicle();
            player.setFallDistance(0f);
            player.teleport(result.getLanding());
            BastionType type = result.getBastionType();
            String label = capitalize(feature.getDisplayName()) + (type != null ? " (" + type.id() + ")" : "");
            String key = feature.id() + (type != null ? "-" + type.id() : "");
            int distance = (int) Math.round(Math.hypot(result.getTarget().getX() - result.getLanding().getX(),
                    result.getTarget().getZ() - result.getLanding().getZ()));
            String again = result.isVisitedBefore() ? ChatColor.GRAY + " Every fresh one is taken, so this one was visited before." : "";
            TextComponent message = new TextComponent(ChatColor.GREEN + label + ChatColor.WHITE + ", about " + distance
                    + " blocks ahead." + again + " ");
            message.addExtra(button(ChatColor.AQUA + "[" + capitalize(feature.getKit().id()) + " kit]",
                    "/srp practice kit " + feature.getKit().id(), "Swap your inventory for the " + feature.getKit().id() + " kit"));
            player.spigot().sendMessage(message);
            timers.arm(player, feature.getGoal(), key, label, result.getTarget());
        });
    }

    private void teleportToEnd(Player player, Request request) {
        World end = grounds.end();
        UUID uuid = player.getUniqueId();
        PracticeGrounds.loadAround(end, 6, 0, 1).whenComplete((ignored, error) -> {
            if (!plugin.isEnabled()) return;
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (request.cancelled || !requests.remove(uuid, request) || !grounds.isCurrent(end)) return;
                if (error != null) {
                    player.sendMessage(ChatColor.RED + "The End took too long to load. Try again.");
                    return;
                }
                if (player.isOnline() && !gameManager.isInRun(player) && (isInGrounds(player) || canEnter(player))) arriveInEnd(player, end);
            });
        });
    }

    private void arriveInEnd(Player player, World end) {
        for (int x = 98; x <= 102; x++) {
            for (int z = -2; z <= 2; z++) {
                end.getBlockAt(x, 48, z).setType(Material.OBSIDIAN, false);
                for (int y = 49; y <= 51; y++) end.getBlockAt(x, y, z).setType(Material.AIR, false);
            }
        }
        timers.cancel(player, null);
        player.setFallDistance(0f);
        player.teleport(new Location(end, 100.5, 49, 0.5, 90f, 0f));
        // The fight only knows whether the dragon is dead once a player has been nearby for a moment
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            DragonBattle battle = end.getEnderDragonBattle();
            if (battle == null || !end.equals(grounds.end()) || end.getPlayers().isEmpty()) return;
            if (battle.hasBeenPreviouslyKilled() && battle.getEnderDragon() == null
                    && end.getEntitiesByClass(EnderDragon.class).isEmpty()
                    && battle.getRespawnPhase() == DragonBattle.RespawnPhase.NONE && respawnDragon(end, battle)) {
                end.getPlayers().forEach(p -> p.sendMessage(ChatColor.YELLOW + "The dragon is coming back."));
            }
        }, 100L);
        TextComponent message = new TextComponent(ChatColor.GREEN + "The End. ");
        message.addExtra(button(ChatColor.AQUA + "[End kit]", "/srp practice kit end", "Swap your inventory for the end kit"));
        player.spigot().sendMessage(message);
        timers.arm(player, PracticeGoal.DRAGON, "end", "Dragon", null);
    }

    // Same as a player placing four crystals around the exit portal
    private static boolean respawnDragon(World end, DragonBattle battle) {
        Location portal = battle.getEndPortalLocation();
        if (portal == null) return false;
        for (BlockFace face : new BlockFace[]{BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST}) {
            Location spot = portal.clone().add(face.getModX() * 3 + 0.5, 1, face.getModZ() * 3 + 0.5);
            end.spawn(spot, EnderCrystal.class, crystal -> crystal.setShowingBottom(false));
        }
        battle.initiateRespawn();
        return battle.getRespawnPhase() != DragonBattle.RespawnPhase.NONE;
    }

    private List<Player> playersInGrounds() {
        return Bukkit.getOnlinePlayers().stream().filter(this::isInGrounds).collect(Collectors.toList());
    }

    private void cancelRequest(UUID uuid) {
        Request request = requests.remove(uuid);
        if (request != null) request.cancel();
    }

    private void sendMenu(Player player) {
        player.sendMessage(ChatColor.GREEN + "Practice grounds" + ChatColor.WHITE
                + ": natural worlds shared by everyone practicing, walled in by the world border.");
        TextComponent places = new TextComponent(ChatColor.YELLOW + "Go to: ");
        Arrays.stream(PracticeFeature.values()).forEach(feature -> {
            places.addExtra(button(ChatColor.AQUA + "[" + capitalize(feature.getDisplayName()) + "]",
                    "/srp practice tp " + feature.id(), "Teleport near a " + feature.getDisplayName()));
            places.addExtra(" ");
        });
        player.spigot().sendMessage(places);
        TextComponent bastions = new TextComponent(ChatColor.YELLOW + "Bastion type: ");
        Arrays.stream(BastionType.values()).forEach(type -> {
            bastions.addExtra(button(ChatColor.AQUA + "[" + capitalize(type.id()) + "]",
                    "/srp practice tp bastion " + type.id(), "Teleport near a " + type.id() + " bastion"));
            bastions.addExtra(" ");
        });
        player.spigot().sendMessage(bastions);
        TextComponent kits = new TextComponent(ChatColor.YELLOW + "Kits: ");
        Arrays.stream(PracticeKit.values()).forEach(kit -> {
            kits.addExtra(button(ChatColor.AQUA + "[" + capitalize(kit.id()) + "]", "/srp practice kit " + kit.id(),
                    capitalize(kit.getDescription())));
            kits.addExtra(" ");
        });
        player.spigot().sendMessage(kits);
        TextComponent more = new TextComponent("");
        more.addExtra(button(ChatColor.GREEN + "[Bring my party]", "/srp practice bring", "Pull your coop party to you"));
        more.addExtra(" ");
        more.addExtra(button(ChatColor.GREEN + "[PBs]", "/srp practice pb", "Your practice personal bests"));
        more.addExtra(" ");
        more.addExtra(button(ChatColor.GOLD + "[Reset]", "/srp practice reset", "New seed; everyone inside must agree"));
        more.addExtra(" ");
        more.addExtra(button(ChatColor.RED + "[Leave]", "/srp practice leave", "Back to the lobby"));
        player.spigot().sendMessage(more);
    }

    private static BaseComponent button(String label, String command, String hover) {
        TextComponent button = new TextComponent(label);
        button.setClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command));
        button.setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                new ComponentBuilder(hover + "\n" + ChatColor.GRAY + command).create()));
        return button;
    }

    private static String capitalize(String text) {
        return text.isEmpty() ? text : Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }

    private static String featureIds() {
        return Arrays.stream(PracticeFeature.values()).map(PracticeFeature::id).collect(Collectors.joining(", "));
    }

    public static List<String> featureSuggestions() {
        return Arrays.stream(PracticeFeature.values()).map(PracticeFeature::id).collect(Collectors.toList());
    }

    public static List<String> bastionSuggestions() {
        return Arrays.stream(BastionType.values()).map(BastionType::id).collect(Collectors.toList());
    }

    public static List<String> kitSuggestions() {
        return Arrays.stream(PracticeKit.values()).map(PracticeKit::id).collect(Collectors.toList());
    }

    /* ==========================================================
     *                      Client menu
     * ========================================================== */

    /** A read-only view of the running reset vote. */
    @Getter
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static final class VoteStatus {
        private final UUID requester;
        private final Set<UUID> voters;
        private final Set<UUID> agreed;
        private final int secondsLeft;
    }

    public Optional<VoteStatus> voteStatus() {
        if (vote == null) return Optional.empty();
        Set<UUID> agreed = new HashSet<>(vote.agreed);
        agreed.retainAll(vote.voters);
        int secondsLeft = (int) Math.max(0, (vote.endsAt - System.currentTimeMillis() + 999) / 1000);
        return Optional.of(new VoteStatus(vote.requester, Set.copyOf(vote.voters), agreed, secondsLeft));
    }

    public Optional<PracticeTimers.Status> timerStatus(Player player) {
        return timers.status(player.getUniqueId());
    }

    public boolean isSearching(Player player) {
        return requests.containsKey(player.getUniqueId());
    }
}
