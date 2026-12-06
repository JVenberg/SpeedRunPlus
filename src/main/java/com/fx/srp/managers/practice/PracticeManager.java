package com.fx.srp.managers.practice;

import com.fx.srp.SpeedRunPlus;
import com.fx.srp.managers.GameManager;
import com.fx.srp.managers.util.LobbyKit;
import com.fx.srp.managers.util.TriangulationManager;
import com.fx.srp.model.EyeThrow;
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
import org.bukkit.entity.EnderSignal;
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
import java.util.Locale;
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
    private static final long MORNING = 1000;
    private static final int CLEAR_TICKS = 20 * 60 * 10;
    public static final String NO_KIT = "no-kit";
    public static final String SOLO = "solo";

    private final SpeedRunPlus plugin;
    private final GameManager gameManager;
    @Getter private final PracticeGrounds grounds;
    private final FeatureLocator locator;
    private final PracticeTimers timers;
    private final NamespacedKey marker;
    private final NamespacedKey advancementsKey;

    private final TriangulationManager triangulation = new TriangulationManager();

    private final Map<UUID, Search> searches = new HashMap<>();
    private final Map<UUID, Start> lastStarts = new HashMap<>();
    private final Map<UUID, List<EyeThrow>> eyeThrows = new HashMap<>();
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

    /** A teleport that hasn't happened yet, and the players waiting on it. */
    private static final class Search {
        private final UUID initiator;
        private final Set<UUID> members = new LinkedHashSet<>();
        private FeatureLocator.Job job;
        private boolean cancelled;

        private Search(UUID initiator) {
            this.initiator = initiator;
        }

        private void cancel() {
            cancelled = true;
            if (job != null) job.cancel();
        }
    }

    /** Where an attempt starts and how, kept so it can be retried. */
    private static final class Start {
        private final PracticeFeature feature;
        private final Location landing;
        private final Location target;
        private final boolean noKit;
        private final String label;
        private final String key;

        private Start(PracticeFeature feature, Location landing, Location target, BastionType type, boolean noKit) {
            this.feature = feature;
            this.landing = landing;
            this.target = target;
            this.noKit = noKit;
            this.label = feature == PracticeFeature.END ? "Dragon"
                    : capitalize(feature.getDisplayName()) + (type != null ? " (" + type.id() + ")" : "");
            this.key = feature.key() + (type != null ? "-" + type.id() : "");
        }
    }

    /** What a {@code /srp practice tp} asked for. */
    private static final class Choice {
        private PracticeFeature feature;
        private BastionType type;
        private boolean noKit;
        private boolean solo;

        private Choice(PracticeFeature feature) {
            this.feature = feature;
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

    /** Takes a lobby player, and their party unless {@code solo}, into the grounds. */
    public void enter(Player player, boolean solo) {
        if (refuses(player)) return;
        if (isInGrounds(player)) {
            sendMenu(player);
            return;
        }
        List<Player> group = new ArrayList<>();
        group.add(player);
        if (!solo) partyMembers(player).stream().filter(this::canEnter).forEach(group::add);
        whenReady(player, () -> grounds.entry(entry -> {
            List<Player> movers = group.stream().filter(this::canEnter).collect(Collectors.toList());
            if (!movers.contains(player)) return;
            morning(movers);
            movers.forEach(member -> member.teleport(entry));
            tellParty(player, movers, " took the party to the practice grounds.");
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

    /** Sends the player, and their party unless {@code solo}, near a fresh structure. */
    public void teleport(Player player, String first, List<String> options) {
        if (refuses(player)) return;
        Optional<Choice> parsed = parse(player, first, options);
        if (parsed.isEmpty()) return;
        Choice choice = parsed.get();
        Search search = startSearch(player, choice.solo);
        whenReady(player, () -> {
            if (search.cancelled) return;
            if (choice.feature == PracticeFeature.END) teleportToEnd(search, choice.noKit);
            else search(search, choice);
        });
    }

    /** Sends the player, and their party unless {@code solo}, back to their last start. */
    public void retry(Player player, boolean solo) {
        if (refuses(player)) return;
        Start start = lastStarts.get(player.getUniqueId());
        World world = start == null ? null : start.landing.getWorld();
        if (start == null || !grounds.isCurrent(world)) {
            player.sendMessage(ChatColor.YELLOW + "Nothing to retry yet. " + ChatColor.GRAY
                    + "Retry takes you back to where your last /srp practice tp put you.");
            return;
        }
        Search search = startSearch(player, solo);
        Location landing = start.landing;
        PracticeGrounds.loadAround(world, landing.getBlockX() >> 4, landing.getBlockZ() >> 4, 1).whenComplete((ignored, error) -> {
            if (!plugin.isEnabled()) return;
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (search.cancelled || !grounds.isCurrent(world)) return;
                List<Player> movers = claim(search);
                if (movers.isEmpty()) return;
                if (error != null) {
                    movers.forEach(member -> member.sendMessage(ChatColor.RED + "The start took too long to load. Try again."));
                    return;
                }
                begin(movers, start, search.initiator, ChatColor.GREEN + "Retry: " + ChatColor.WHITE + start.label + ".");
            });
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

    /** Pulls the party here; with a timer going, they join the attempt. */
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
        Start start = lastStarts.get(player.getUniqueId());
        Optional<PracticeTimers.Team> team = start == null ? Optional.empty() : timers.joinable(player);
        for (UUID uuid : party) {
            if (uuid.equals(player.getUniqueId())) continue;
            Player member = Bukkit.getPlayer(uuid);
            if (member == null) continue;
            if (!eligible(member)) {
                skipped.add(member.getName());
                continue;
            }
            leaveSearch(uuid);
            timers.cancel(member, null);
            member.leaveVehicle();
            member.setFallDistance(0f);
            member.teleport(here);
            brought.add(member.getName());
            if (team.isEmpty()) {
                member.sendMessage(ChatColor.GRAY + player.getName() + ChatColor.YELLOW + " brought you to their practice spot.");
                continue;
            }
            String kit = equip(member, start);
            lastStarts.put(uuid, start);
            eyeThrows.remove(uuid);
            member.sendMessage(ChatColor.GRAY + player.getName() + ChatColor.YELLOW + " brought you into their "
                    + start.label + " attempt. " + kit);
            timers.arm(member, start.feature.getGoal(), start.key, start.label, start.target, team.get());
        }
        String joined = team.isPresent() ? " into your " + start.label + " attempt" : "";
        if (!brought.isEmpty()) player.sendMessage(ChatColor.GREEN + "Brought " + String.join(", ", brought) + joined + ".");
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
        if (inside && player.getWorld().equals(grounds.end())) timers.enteredEnd(player);
    }

    public void handleDeath(Player player) {
        if (!isInGrounds(player)) return;
        diedInGrounds.add(player.getUniqueId());
        timers.cancel(player, "you died");
    }

    public void handleQuit(Player player) {
        UUID uuid = player.getUniqueId();
        leaveSearch(uuid);
        eyeThrows.remove(uuid);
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

    public void handlePickup(Player player) {
        if (isInGrounds(player)) timers.checkItemsSoon(player);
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
        return player.isOnline() && !player.isDead() && !gameManager.isInRun(player) && isInLobby(player);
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
                searches.values().forEach(Search::cancel);
                searches.clear();
                Bukkit.getOnlinePlayers().stream().filter(PracticeManager::isInLobby).forEach(p ->
                        p.sendMessage(ChatColor.RED + "The practice grounds couldn't be built. See the server log."));
                return;
            }
            waiting.forEach(Runnable::run);
        });
    }

    private void rebuild(UUID requester) {
        searches.values().forEach(Search::cancel);
        searches.clear();
        lastStarts.clear();
        eyeThrows.clear();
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
        leaveSearch(uuid);
        eyeThrows.remove(uuid);
        timers.cancel(player, null);
        dropFromVote(uuid);
        player.getPersistentDataContainer().remove(marker);
        PracticeAdvancements.restore(player, advancementsKey);
        if (isInLobby(player) && !gameManager.isInRun(player)) LobbyKit.apply(player);
    }

    private void search(Search search, Choice choice) {
        PracticeFeature feature = choice.feature;
        World world = feature.isNetherStructure() ? grounds.nether() : grounds.overworld();
        World landWorld = feature.isNether() ? grounds.nether() : grounds.overworld();
        String what = choice.type != null ? choice.type.id() + " bastion"
                : feature.isHunt() ? "stronghold and a start far from it" : feature.getDisplayName();
        members(search).forEach(member -> member.sendMessage(ChatColor.GRAY + "Looking for a " + what + "..."));
        search.job = locator.locate(world, landWorld, feature, choice.type, (result, error) -> {
            if (search.cancelled || !grounds.isCurrent(world) || !grounds.isCurrent(landWorld)) return;
            List<Player> movers = claim(search);
            if (movers.isEmpty()) return;
            if (error != null) {
                movers.forEach(member -> member.sendMessage(ChatColor.RED + error));
                return;
            }
            Start start = new Start(feature, result.getLanding(), result.getTarget(), result.getBastionType(), choice.noKit);
            String again = result.isVisitedBefore() ? ChatColor.GRAY + " Every fresh one is taken, so this one was visited before." : "";
            begin(movers, start, search.initiator, intro(start) + again);
        });
    }

    private static String intro(Start start) {
        String label = ChatColor.GREEN + start.label + ChatColor.WHITE;
        switch (start.feature) {
            case HUNT:
                return label + ". Throw eyes to find the stronghold.";
            case BLIND:
                return label + ". Travel out through the nether, build a portal back up, then follow your eyes.";
            default:
                int distance = (int) Math.round(Math.hypot(start.target.getX() - start.landing.getX(),
                        start.target.getZ() - start.landing.getZ()));
                return label + ", about " + distance + " blocks ahead.";
        }
    }

    private void teleportToEnd(Search search, boolean noKit) {
        World end = grounds.end();
        PracticeGrounds.loadAround(end, 6, 0, 1).whenComplete((ignored, error) -> {
            if (!plugin.isEnabled()) return;
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (search.cancelled || !grounds.isCurrent(end)) return;
                List<Player> movers = claim(search);
                if (movers.isEmpty()) return;
                if (error != null) {
                    movers.forEach(member -> member.sendMessage(ChatColor.RED + "The End took too long to load. Try again."));
                    return;
                }
                Start start = new Start(PracticeFeature.END, new Location(end, 100.5, 49, 0.5, 90f, 0f), null, null, noKit);
                begin(movers, start, search.initiator, ChatColor.GREEN + "The End.");
            });
        });
    }

    /** Starts an attempt for everyone: teleport, kit, armed timer, shared team time. */
    private void begin(List<Player> movers, Start start, UUID initiator, String intro) {
        World world = start.landing.getWorld();
        if (world.equals(grounds.overworld())) morning(movers);
        if (start.feature == PracticeFeature.END) buildEndPlatform(world);
        PracticeTimers.Team team = movers.size() > 1 ? new PracticeTimers.Team() : null;
        for (Player member : movers) {
            timers.cancel(member, null);
            member.leaveVehicle();
            member.setFallDistance(0f);
            member.teleport(start.landing.clone());
            String kit = equip(member, start);
            lastStarts.put(member.getUniqueId(), start);
            eyeThrows.remove(member.getUniqueId());
            member.sendMessage(intro + " " + kit);
            timers.arm(member, start.feature.getGoal(), start.key, start.label, start.target, team);
        }
        Player leader = Bukkit.getPlayer(initiator);
        if (leader != null && movers.contains(leader)) tellParty(leader, movers, " took the party along.");
        if (start.feature == PracticeFeature.END) bringDragonBack(world);
    }

    // No-kit keeps the inventory, but the nether still gets a gold helmet
    private String equip(Player player, Start start) {
        if (!start.noKit) start.feature.getKit().give(player);
        PracticeKit.Helmet helmet = player.getWorld().equals(grounds.nether())
                ? PracticeKit.goldHelmet(player) : PracticeKit.Helmet.ALREADY_GOLD;
        if (!start.noKit) return ChatColor.GRAY + "Kit for " + start.feature.getKit().getDescription() + ".";
        switch (helmet) {
            case PUT_ON:
                return ChatColor.GRAY + "Kept your inventory, with a gold helmet on.";
            case OLD_IN_ENDER_CHEST:
                return ChatColor.GRAY + "Kept your inventory, with a gold helmet on. Your old helmet is in your"
                        + " ender chest.";
            case NO_ROOM:
                return ChatColor.GRAY + "Kept your inventory. " + ChatColor.YELLOW
                        + "It's full, so put on some gold yourself before the piglins see you.";
            default:
                return ChatColor.GRAY + "Kept your inventory.";
        }
    }

    // Skipped when others in the overworld would see the sky jump
    private void morning(Collection<Player> movers) {
        World world = grounds.overworld();
        Set<UUID> moving = movers.stream().map(Player::getUniqueId).collect(Collectors.toSet());
        if (world.getPlayers().stream().anyMatch(other -> !moving.contains(other.getUniqueId()))) {
            movers.forEach(member -> member.sendMessage(ChatColor.GRAY
                    + "Left the time and weather alone, since others are in the practice overworld."));
            return;
        }
        world.setTime(MORNING);
        world.setStorm(false);
        world.setThundering(false);
        world.setWeatherDuration(CLEAR_TICKS);
    }

    private void buildEndPlatform(World end) {
        for (int x = 98; x <= 102; x++) {
            for (int z = -2; z <= 2; z++) {
                end.getBlockAt(x, 48, z).setType(Material.OBSIDIAN, false);
                for (int y = 49; y <= 51; y++) end.getBlockAt(x, y, z).setType(Material.AIR, false);
            }
        }
    }

    private void bringDragonBack(World end) {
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

    /* ==========================================================
     *                      Parties and searches
     * ========================================================== */

    // Online party members, the player not included
    private List<Player> partyMembers(Player player) {
        return gameManager.partyOf(player).orElse(List.of()).stream()
                .filter(uuid -> !uuid.equals(player.getUniqueId()))
                .map(Bukkit::getPlayer).filter(member -> member != null).collect(Collectors.toList());
    }

    private boolean eligible(Player player) {
        return player.isOnline() && !player.isDead() && !gameManager.isInRun(player) && (isInGrounds(player) || isInLobby(player));
    }

    /** Waits on a teleport for the player and, unless solo, their party, replacing earlier waits. */
    private Search startSearch(Player player, boolean solo) {
        Search search = new Search(player.getUniqueId());
        join(search, player);
        if (solo) return search;
        List<String> busy = new ArrayList<>();
        for (Player member : partyMembers(player)) {
            if (eligible(member)) join(search, member);
            else busy.add(member.getName());
        }
        if (!busy.isEmpty()) player.sendMessage(ChatColor.GRAY + "Busy, so not coming along: " + String.join(", ", busy) + ".");
        return search;
    }

    private void join(Search search, Player member) {
        leaveSearch(member.getUniqueId());
        searches.put(member.getUniqueId(), search);
        search.members.add(member.getUniqueId());
    }

    private void leaveSearch(UUID uuid) {
        Search search = searches.remove(uuid);
        if (search == null) return;
        search.members.remove(uuid);
        if (search.members.isEmpty()) search.cancel();
    }

    private List<Player> members(Search search) {
        return search.members.stream().map(Bukkit::getPlayer).filter(member -> member != null).collect(Collectors.toList());
    }

    /** Ends the search, returning the members still waiting who can move now. */
    private List<Player> claim(Search search) {
        List<Player> movers = new ArrayList<>();
        for (UUID uuid : search.members) {
            if (!searches.remove(uuid, search)) continue;
            Player member = Bukkit.getPlayer(uuid);
            if (member != null && eligible(member)) movers.add(member);
        }
        search.members.clear();
        return movers;
    }

    private static void tellParty(Player leader, List<Player> movers, String what) {
        List<String> others = movers.stream().filter(member -> member != leader).map(Player::getName).collect(Collectors.toList());
        if (others.isEmpty()) return;
        movers.stream().filter(member -> member != leader).forEach(member -> member.sendMessage(ChatColor.GRAY + leader.getName() + what));
        leader.sendMessage(ChatColor.GRAY + "Took " + String.join(", ", others) + " along.");
    }

    private Optional<Choice> parse(Player player, String first, List<String> options) {
        List<String> words = new ArrayList<>();
        words.add(first);
        words.addAll(options);
        Optional<String> place = words.stream().filter(word -> !isFlag(word)).findFirst();
        if (place.isEmpty()) {
            player.sendMessage(ChatColor.RED + "Where to? Try " + String.join(", ", featureSuggestions()) + ".");
            return Optional.empty();
        }
        Optional<PracticeFeature> feature = PracticeFeature.byId(place.get());
        if (feature.isEmpty()) {
            player.sendMessage(ChatColor.RED + "Unknown place: " + place.get() + ". Try " + String.join(", ", featureSuggestions()) + ".");
            return Optional.empty();
        }
        Choice choice = new Choice(feature.get());
        words.remove(place.get());
        for (String option : words) {
            String word = option.toLowerCase(Locale.ROOT);
            Optional<BastionType> type = BastionType.byId(word);
            if (word.equals(NO_KIT) || word.equals("nokit")) {
                choice.noKit = true;
            } else if (word.equals(SOLO)) {
                choice.solo = true;
            } else if (choice.feature == PracticeFeature.BASTION && choice.type == null && type.isPresent()) {
                choice.type = type.get();
            } else if (choice.feature == PracticeFeature.STRONGHOLD && word.equals("hunt")) {
                choice.feature = PracticeFeature.HUNT;
            } else if (choice.feature == PracticeFeature.STRONGHOLD && (word.equals("blind") || word.equals("nether"))) {
                choice.feature = PracticeFeature.BLIND;
            } else if (type.isPresent()) {
                player.sendMessage(ChatColor.RED + "Only bastions take a type: treasure, bridge, hoglin or housing.");
                return Optional.empty();
            } else {
                player.sendMessage(ChatColor.RED + "Unknown option: " + option + ". Add "
                        + String.join(", ", optionSuggestions(place.get(), List.of())) + ".");
                return Optional.empty();
            }
        }
        return Optional.of(choice);
    }

    /* ==========================================================
     *                      Eyes of ender
     * ========================================================== */

    /** Records an eye thrown in the practice overworld for assisted triangulation. */
    public void handleEyeThrow(Player player, EnderSignal eye) {
        if (!isInGrounds(player) || !eye.getWorld().equals(grounds.overworld())) return;
        List<EyeThrow> throwsSoFar = eyeThrows.computeIfAbsent(player.getUniqueId(), uuid -> new ArrayList<>());
        throwsSoFar.add(new EyeThrow(eye.getUniqueId(), player, eye.getLocation(), eye.getTargetLocation(),
                System.currentTimeMillis(), null, null, eye.getDropItem()));
        if (throwsSoFar.size() == 1) triangulation.sendFirstEyeMessage(player);
        if (throwsSoFar.size() > 2) triangulation.sendRecalculationMessage(player);
        triangulation.tryTriangulation(player, throwsSoFar);
    }

    /** Feeds where the thrower stood when their eye broke or dropped to the triangulation. */
    public void handleEyeRemoved(EnderSignal eye) {
        for (Map.Entry<UUID, List<EyeThrow>> entry : eyeThrows.entrySet()) {
            Optional<EyeThrow> found = entry.getValue().stream().filter(t -> t.getUuid().equals(eye.getUniqueId())).findFirst();
            if (found.isEmpty()) continue;
            Player player = Bukkit.getPlayer(entry.getKey());
            if (player == null) return;
            found.get().setPlayerPosition(player.getLocation());
            found.get().setPlayerViewDirection(player.getEyeLocation().getDirection().setY(0).normalize());
            triangulation.tryTriangulation(player, entry.getValue());
            return;
        }
    }

    /** Restarts the player's triangulation; {@code false} if they aren't practicing. */
    public boolean resetTriangulation(Player player) {
        if (!isInGrounds(player)) return false;
        triangulation.resetTriangulation(player, eyeThrows.computeIfAbsent(player.getUniqueId(), uuid -> new ArrayList<>()));
        return true;
    }

    private void sendMenu(Player player) {
        player.sendMessage(ChatColor.GREEN + "Practice grounds" + ChatColor.WHITE
                + ": natural worlds shared by everyone practicing, walled in by the world border.");
        TextComponent places = new TextComponent(ChatColor.YELLOW + "Go to: ");
        Arrays.stream(PracticeFeature.values()).forEach(feature -> {
            places.addExtra(button(ChatColor.AQUA + "[" + capitalize(feature.getDisplayName()) + "]",
                    "/srp practice tp " + feature.getId(), hint(feature)));
            places.addExtra(" ");
        });
        player.spigot().sendMessage(places);
        TextComponent bastions = new TextComponent(ChatColor.YELLOW + "Bastion type: ");
        Arrays.stream(BastionType.values()).forEach(type -> {
            bastions.addExtra(button(ChatColor.AQUA + "[" + capitalize(type.id()) + "]",
                    "/srp practice tp bastion " + type.id(), "Lands you near a " + type.id() + " bastion"));
            bastions.addExtra(" ");
        });
        player.spigot().sendMessage(bastions);
        player.sendMessage(ChatColor.GRAY + "Teleports bring your party and swap in the matching kit. Add "
                + ChatColor.WHITE + SOLO + ChatColor.GRAY + " to go alone, or " + ChatColor.WHITE + NO_KIT
                + ChatColor.GRAY + " to keep your inventory.");
        TextComponent kits = new TextComponent(ChatColor.YELLOW + "Kits: ");
        Arrays.stream(PracticeKit.values()).forEach(kit -> {
            kits.addExtra(button(ChatColor.AQUA + "[" + capitalize(kit.id()) + "]", "/srp practice kit " + kit.id(),
                    capitalize(kit.getDescription())));
            kits.addExtra(" ");
        });
        player.spigot().sendMessage(kits);
        TextComponent more = new TextComponent("");
        more.addExtra(button(ChatColor.GREEN + "[Retry]", "/srp practice retry",
                "Back to the start of your last teleport, with a fresh kit and timer"));
        more.addExtra(" ");
        more.addExtra(button(ChatColor.GREEN + "[Bring my party]", "/srp practice bring",
                "Pull your coop party to you; with your timer going, they join your attempt"));
        more.addExtra(" ");
        more.addExtra(button(ChatColor.GREEN + "[PBs]", "/srp practice pb", "Your practice personal bests"));
        more.addExtra(" ");
        more.addExtra(button(ChatColor.GOLD + "[Reset]", "/srp practice reset", "New seed; everyone inside must agree"));
        more.addExtra(" ");
        more.addExtra(button(ChatColor.RED + "[Leave]", "/srp practice leave", "Back to the lobby"));
        player.spigot().sendMessage(more);
    }

    /** What a teleport to the feature does, for menus. */
    public static String hint(PracticeFeature feature) {
        switch (feature) {
            case END:
                return "Lands you on the End island, with the dragon back if it was killed";
            case HUNT:
                return "Lands you 700 to 1500 blocks from a stronghold, with eyes to find it";
            case BLIND:
                return "Lands you in the nether, far from a stronghold, with eyes and obsidian to get there";
            default:
                return "Lands you near a fresh " + feature.getDisplayName();
        }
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

    /** The first word after {@code /srp practice tp}. */
    public static List<String> featureSuggestions() {
        return Arrays.stream(PracticeFeature.values()).map(feature -> feature.getId().split(" ")[0]).distinct()
                .collect(Collectors.toList());
    }

    /** The words that can come next after {@code /srp practice tp <first>}, minus those already given. */
    public static List<String> optionSuggestions(String first, List<String> given) {
        List<String> words = new ArrayList<>();
        words.add(first);
        words.addAll(given);
        Set<String> used = words.stream().map(word -> word.toLowerCase(Locale.ROOT)).collect(Collectors.toSet());
        String feature = words.stream().filter(word -> !isFlag(word)).findFirst().orElse(null);
        List<String> options = new ArrayList<>();
        boolean variant = used.stream().anyMatch(word -> BastionType.byId(word).isPresent()
                || word.equals("hunt") || word.equals("blind") || word.equals("nether"));
        if (feature == null) options.addAll(featureSuggestions());
        if ("bastion".equalsIgnoreCase(feature) && !variant) options.addAll(bastionSuggestions());
        if ("stronghold".equalsIgnoreCase(feature) && !variant) options.addAll(List.of("hunt", "blind"));
        if (!used.contains(NO_KIT)) options.add(NO_KIT);
        if (!used.contains(SOLO)) options.add(SOLO);
        return options;
    }

    /** What the first word after {@code /srp practice tp} can be: a place or a flag. */
    public static List<String> firstWordSuggestions() {
        List<String> words = new ArrayList<>(featureSuggestions());
        words.add(NO_KIT);
        words.add(SOLO);
        return words;
    }

    private static boolean isFlag(String word) {
        String lower = word.toLowerCase(Locale.ROOT);
        return lower.equals(NO_KIT) || lower.equals("nokit") || lower.equals(SOLO);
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

    /** Whether the player started a teleport that is still being searched for. */
    public boolean isSearching(Player player) {
        Search search = searches.get(player.getUniqueId());
        return search != null && search.initiator.equals(player.getUniqueId());
    }

    public boolean canRetry(Player player) {
        Start start = lastStarts.get(player.getUniqueId());
        return start != null && grounds.isCurrent(start.landing.getWorld());
    }
}
