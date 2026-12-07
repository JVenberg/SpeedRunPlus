package com.fx.srp.managers.practice;

import com.fx.srp.SpeedRunPlus;
import com.fx.srp.managers.GameManager;
import com.fx.srp.managers.util.LobbyKit;
import com.fx.srp.managers.util.TriangulationManager;
import com.fx.srp.model.EyeThrow;
import com.fx.srp.model.EyeThrows;
import com.fx.srp.model.TriangulationResult;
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
import org.bukkit.command.CommandSender;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.EnderDragon;
import org.bukkit.entity.EnderSignal;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.world.PortalCreateEvent;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataContainer;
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

/** Practice teleports, kits, timers and rebuilds in each party's own worlds, kept by {@link PracticeSets}. */
public class PracticeManager {

    private static final double PORTAL_CREDIT_RANGE = 12;
    private static final long MORNING = 1000;
    private static final int CLEAR_TICKS = 20 * 60 * 10;
    public static final String NO_KIT = "no-kit";
    public static final String SOLO = "solo";

    private final SpeedRunPlus plugin;
    private final GameManager gameManager;
    @Getter private final PracticeSets sets;
    private final FeatureLocator locator;
    @Getter private final PracticeTimers timers;
    private final NamespacedKey legacyMarker;
    private final NamespacedKey setKey;
    private final NamespacedKey returnKey;
    private final NamespacedKey advancementsKey;

    private final TriangulationManager triangulation = new TriangulationManager();

    private final Map<UUID, Search> searches = new HashMap<>();
    private final Map<UUID, Start> lastStarts = new HashMap<>();
    private final Map<UUID, EyeThrows> eyeThrows = new HashMap<>();
    // Player -> id of the set they died in, so they respawn there
    private final Map<UUID, String> diedIn = new HashMap<>();
    // Players who logged off inside, waiting in the lobby for their set to load
    private final Set<UUID> returning = new HashSet<>();
    // Set id -> rebuild counting down
    private final Map<String, PendingRebuild> rebuilds = new HashMap<>();
    // Owner -> when their set was last rebuilt
    private final Map<UUID, Long> lastRebuild = new HashMap<>();

    /** A rebuild that waits a few seconds so others inside can cancel it. */
    private static final class PendingRebuild {
        private final UUID requester;
        private final Long seed;
        private final long endsAt;
        private BukkitTask task;

        private PendingRebuild(UUID requester, Long seed, long endsAt) {
            this.requester = requester;
            this.seed = seed;
            this.endsAt = endsAt;
        }
    }

    /** A teleport that hasn't happened yet, and the players waiting on it. */
    private static final class Search {
        private final UUID initiator;
        private final Set<UUID> members = new LinkedHashSet<>();
        private FeatureLocator.Job job;
        private String setId;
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
        this.locator = new FeatureLocator(plugin);
        this.timers = new PracticeTimers(plugin);
        this.legacyMarker = new NamespacedKey(plugin, "practice-generation");
        this.setKey = new NamespacedKey(plugin, "practice-set");
        this.returnKey = new NamespacedKey(plugin, "practice-return");
        this.advancementsKey = new NamespacedKey(plugin, "practice-advancements");
        this.sets = new PracticeSets(plugin, this::ownerOf, new PracticeSets.Hooks() {
            @Override
            public void releasing(PracticeGrounds set) {
                release(set);
            }

            @Override
            public void forgetting(PracticeGrounds set) {
                locator.forget(set.worldIds());
            }
        });
    }

    /** Cleans up practice worlds from before the restart and restores practicing parties. */
    public void start() {
        sets.startup();
        sets.takeSavedParties().forEach(gameManager::restoreParty);
    }

    /** Remembers where everyone inside stands, so they come back there after the restart. */
    public void shutdown() {
        searches.values().forEach(Search::cancel);
        searches.clear();
        rebuilds.values().forEach(pending -> pending.task.cancel());
        rebuilds.clear();
        Bukkit.getOnlinePlayers().forEach(player -> {
            if (isInGrounds(player)) rememberReturn(player);
            timers.forget(player.getUniqueId());
        });
        sets.shutdown(owner -> Optional.ofNullable(Bukkit.getPlayer(owner)).flatMap(gameManager::partyOf).orElse(List.of()));
    }

    // Drops searches, retry starts and eye throws pointing into a set that is going away
    private void release(PracticeGrounds set) {
        List<Search> stale = searches.values().stream().filter(search -> set.getId().equals(search.setId))
                .distinct().collect(Collectors.toList());
        stale.forEach(search -> {
            search.cancel();
            search.members.forEach(uuid -> searches.remove(uuid, search));
        });
        lastStarts.values().removeIf(start -> !start.landing.isWorldLoaded() || set.contains(start.landing.getWorld()));
        set.players().forEach(player -> eyeThrows.remove(player.getUniqueId()));
        PendingRebuild pending = rebuilds.remove(set.getId());
        if (pending != null) pending.task.cancel();
    }

    private UUID ownerOf(Player player) {
        return gameManager.partyOf(player).map(party -> party.get(0)).orElse(player.getUniqueId());
    }

    /* ==========================================================
     *                      Commands
     * ========================================================== */

    /** Takes a lobby player, and their party unless {@code solo}, into their practice worlds. */
    public void enter(Player player, boolean solo) {
        if (refuses(player)) return;
        if (isInGrounds(player)) {
            sendMenu(player);
            return;
        }
        List<Player> group = new ArrayList<>();
        group.add(player);
        if (!solo) partyMembers(player).stream().filter(this::canEnter).forEach(group::add);
        sets.ensureReady(player, set -> set.entry(entry -> {
            List<Player> movers = group.stream().filter(member -> canEnter(member) && sets.resolves(member, set))
                    .collect(Collectors.toList());
            if (!movers.contains(player)) return;
            morning(set);
            movers.forEach(member -> member.teleport(entry));
            tellParty(player, movers, " took the party to your practice worlds.");
        }));
    }

    /** Sends a player in practice back to the lobby. */
    public void leave(Player player) {
        if (!isInGrounds(player)) {
            player.sendMessage(ChatColor.RED + "You're not in your practice worlds.");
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
        boolean accepted = sets.ensureReady(player, set -> {
            if (search.cancelled) return;
            search.setId = set.getId();
            if (choice.feature == PracticeFeature.END) teleportToEnd(search, set, choice.noKit);
            else search(search, set, choice);
        });
        if (!accepted) new ArrayList<>(search.members).forEach(this::leaveSearch);
    }

    /** Sends the player, and their party unless {@code solo}, back to their last start. */
    public void retry(Player player, boolean solo) {
        if (refuses(player)) return;
        Start start = lastStarts.get(player.getUniqueId());
        World world = start == null || !start.landing.isWorldLoaded() ? null : start.landing.getWorld();
        Optional<PracticeGrounds> set = sets.byWorld(world).filter(found -> sets.resolves(player, found));
        if (start == null || set.isEmpty() || !sets.isCurrent(world)) {
            player.sendMessage(ChatColor.YELLOW + "Nothing to retry yet. " + ChatColor.GRAY
                    + "Retry takes you back to where your last /srp practice tp put you.");
            return;
        }
        Search search = startSearch(player, solo);
        search.setId = set.get().getId();
        Location landing = start.landing;
        PracticeGrounds.loadAround(world, landing.getBlockX() >> 4, landing.getBlockZ() >> 4, 1).whenComplete((ignored, error) -> sync(() -> {
            if (search.cancelled || !sets.isCurrent(world)) return;
            List<Player> movers = claim(search, set.get());
            if (movers.isEmpty()) return;
            if (error != null) {
                movers.forEach(member -> member.sendMessage(ChatColor.RED + "The start took too long to load. Try again."));
                return;
            }
            begin(set.get(), movers, start, search.initiator, ChatColor.GREEN + "Retry: " + ChatColor.WHITE + start.label + ".");
        }));
    }

    /** Replaces the player's inventory with a speedrun kit. */
    public void giveKit(Player player, String kitId) {
        if (!isInGrounds(player)) {
            player.sendMessage(ChatColor.RED + "Kits only work in your practice worlds: /srp practice");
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
        Optional<PracticeGrounds> set = sets.byWorld(player.getWorld()).filter(found -> sets.resolves(player, found));
        if (set.isEmpty() || !set.get().isReady()) {
            player.sendMessage(ChatColor.RED + "Go to your practice worlds first: /srp practice");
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
            if (!eligible(member, set.get())) {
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

    /** Rebuilds under the old name that older clients still send. */
    public void reset(Player player, String answer) {
        if (answer != null) {
            player.sendMessage(ChatColor.YELLOW + "Votes are gone: anyone in your party can rebuild your practice worlds with "
                    + ChatColor.WHITE + "/srp practice rebuild" + ChatColor.YELLOW + ", and others inside get a few seconds to cancel.");
            return;
        }
        rebuild(player, null);
    }

    /** Replaces the party's practice worlds; others inside get a few seconds to cancel. */
    public void rebuild(Player player, String seedText) {
        if (refuses(player)) return;
        Long seed = seedText == null ? null : parseSeed(seedText);
        Optional<PracticeGrounds> found = sets.forPlayer(player);
        if (found.isEmpty()) {
            sets.ensureReady(player, seed, set -> set.entry(entry -> {
                if (canEnter(player) && sets.resolves(player, set)) player.teleport(entry);
            }), () -> { });
            return;
        }
        PracticeGrounds set = found.get();
        if (rebuilds.containsKey(set.getId())) {
            player.sendMessage(ChatColor.RED + "A rebuild is already counting down. " + ChatColor.GRAY + "/srp practice rebuild cancel stops it.");
            return;
        }
        if (set.getState() != PracticeGrounds.State.READY && set.getState() != PracticeGrounds.State.UNLOADED) {
            player.sendMessage(ChatColor.RED + "Your practice worlds are busy (" + sets.status(set) + "). Try again when they're ready.");
            return;
        }
        long wait = lastRebuild.getOrDefault(set.getOwner(), 0L) + sets.getSettings().getRebuildCooldownSeconds() * 1000L
                - System.currentTimeMillis();
        if (wait > 0) {
            player.sendMessage(ChatColor.RED + "Your practice worlds were just rebuilt. Try again in " + (wait + 999) / 1000 + " seconds.");
            return;
        }
        if (set.getState() == PracticeGrounds.State.UNLOADED && !sets.reserveSlot()) {
            player.sendMessage(ChatColor.RED + sets.fullMessage(true));
            return;
        }
        List<Player> others = set.players().stream().filter(other -> other != player).collect(Collectors.toList());
        int delay = sets.getSettings().getRebuildDelaySeconds();
        if (others.isEmpty() || delay == 0) {
            doRebuild(set, seed, player.getUniqueId());
            return;
        }
        PendingRebuild pending = new PendingRebuild(player.getUniqueId(), seed, System.currentTimeMillis() + delay * 1000L);
        pending.task = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (rebuilds.remove(set.getId(), pending) && set.isReady()) doRebuild(set, pending.seed, pending.requester);
        }, delay * 20L);
        rebuilds.put(set.getId(), pending);
        TextComponent notice = new TextComponent(ChatColor.GRAY + player.getName() + ChatColor.YELLOW + " is rebuilding your practice worlds "
                + (seed == null ? "with a new seed" : "with seed " + seed) + " in " + delay + " seconds. Everyone inside goes along. ");
        notice.addExtra(button(ChatColor.RED + "[Cancel]", "/srp practice rebuild cancel", "Keep these worlds"));
        rebuildAudience(set).forEach(member -> member.spigot().sendMessage(notice));
    }

    /** Stops a rebuild that is still counting down. */
    public void cancelRebuild(Player player) {
        Optional<PracticeGrounds> set = sets.forPlayer(player);
        PendingRebuild pending = set.map(found -> rebuilds.remove(found.getId())).orElse(null);
        if (pending == null) {
            player.sendMessage(ChatColor.RED + "There's no rebuild to cancel.");
            return;
        }
        pending.task.cancel();
        rebuildAudience(set.get()).forEach(member -> member.sendMessage(ChatColor.GRAY + player.getName()
                + ChatColor.YELLOW + " cancelled the rebuild."));
    }

    // Everyone inside, and the party online in the lobby
    private List<Player> rebuildAudience(PracticeGrounds set) {
        Set<Player> audience = new LinkedHashSet<>(set.players());
        Bukkit.getOnlinePlayers().stream().filter(other -> sets.resolves(other, set)).forEach(audience::add);
        return new ArrayList<>(audience);
    }

    // Moves everyone out, replaces the worlds, then brings back whoever is still free to come
    private void doRebuild(PracticeGrounds old, Long seed, UUID requester) {
        lastRebuild.put(old.getOwner(), System.currentTimeMillis());
        Set<UUID> comingBack = new LinkedHashSet<>();
        old.players().forEach(player -> {
            comingBack.add(player.getUniqueId());
            moveAlive(player, GameManager.lobbySpawn());
        });
        comingBack.add(requester);
        PracticeGrounds fresh = sets.rebuild(old, seed);
        comingBack.forEach(uuid -> Optional.ofNullable(Bukkit.getPlayer(uuid)).ifPresent(player -> {
            sets.whenReady(fresh, player, set -> set.entry(entry -> {
                if (!player.isOnline() || !canEnter(player) || !sets.resolves(player, set)) return;
                moveAlive(player, entry);
                player.sendMessage(ChatColor.GREEN + "New practice worlds are ready. " + ChatColor.GRAY + "Seed " + set.getSeed() + ".");
            }), () -> { });
        }));
    }

    // Numbers are used as is; other text is hashed the way the game does it
    private static long parseSeed(String text) {
        try {
            return Long.parseLong(text.trim());
        } catch (NumberFormatException e) {
            return text.hashCode();
        }
    }

    /** Shows which practice worlds the player uses and how busy the server is. */
    public void sendInfo(Player player) {
        Optional<PracticeGrounds> set = sets.forPlayer(player);
        String slots = sets.used() + "/" + sets.getSettings().getMaxLoadedSets();
        if (set.isEmpty()) {
            player.sendMessage(ChatColor.YELLOW + "You have no practice worlds yet. " + ChatColor.GRAY + "/srp practice builds them. Slots in use: " + slots + ".");
            return;
        }
        PracticeGrounds found = set.get();
        String owner = found.getOwner().equals(player.getUniqueId()) ? "yours" : found.getOwnerName() + "'s";
        player.sendMessage(ChatColor.GREEN + "Practice worlds " + found.getId() + ChatColor.WHITE + " (" + owner + "): "
                + describe(sets.status(found)) + ", seed " + found.getSeed()
                + (found.getOverworldHalf() > 0 ? ", border " + (int) found.getOverworldHalf() + " blocks out" : "") + ".");
        player.sendMessage(ChatColor.GRAY + "Slots in use: " + slots + ". Empty worlds unload after "
                + duration(sets.getSettings().getUnloadAfterSeconds()) + " and are deleted after "
                + sets.getSettings().getDeleteAfterHours() + " h unused.");
    }

    private static String describe(String status) {
        switch (status) {
            case "full": return "saved, waiting for a free slot";
            case "unloaded": return "saved, loads when you go in";
            default: return status;
        }
    }

    private static String duration(int seconds) {
        return seconds < 120 ? seconds + " s" : seconds / 60 + " min";
    }

    /* ==========================================================
     *                      Admin
     * ========================================================== */

    public void adminList(CommandSender sender) {
        List<PracticeGrounds> all = sets.all();
        sender.sendMessage(ChatColor.GOLD + "Practice sets: " + all.size() + " stored, " + sets.used() + "/"
                + sets.getSettings().getMaxLoadedSets() + " slots in use"
                + (sets.pendingDeletes().isEmpty() ? "" : ", waiting to delete: " + String.join(", ", sets.pendingDeletes())) + ".");
        long now = System.currentTimeMillis();
        for (PracticeGrounds set : all) {
            String players = set.players().stream().map(Player::getName).collect(Collectors.joining(", "));
            sender.sendMessage(ChatColor.YELLOW + set.getId() + ChatColor.WHITE + " " + set.getOwnerName() + ": " + set.getState().name().toLowerCase(Locale.ROOT)
                    + ", used " + duration((int) ((now - set.getLastUsed()) / 1000)) + " ago"
                    + (players.isEmpty() ? "" : ", inside: " + players));
        }
    }

    public void adminUnload(CommandSender sender, String id) {
        Optional<PracticeGrounds> set = sets.byId(id);
        if (set.isEmpty() || set.get().getState() != PracticeGrounds.State.READY) {
            sender.sendMessage(ChatColor.RED + "No loaded practice set " + id + ".");
            return;
        }
        set.get().players().forEach(player -> {
            moveAlive(player, GameManager.lobbySpawn());
            player.sendMessage(ChatColor.YELLOW + "An admin unloaded your practice worlds. They load again when you go back in.");
        });
        sets.unload(set.get(), false);
        sender.sendMessage(ChatColor.GREEN + "Unloading practice set " + id + ".");
    }

    public void adminDelete(CommandSender sender, String id) {
        Optional<PracticeGrounds> set = sets.byId(id).filter(found -> found.getState() != PracticeGrounds.State.DELETING);
        if (set.isEmpty()) {
            sender.sendMessage(ChatColor.RED + "No practice set " + id + ".");
            return;
        }
        set.get().players().forEach(player -> {
            moveAlive(player, GameManager.lobbySpawn());
            player.sendMessage(ChatColor.YELLOW + "An admin deleted your practice worlds.");
        });
        sets.delete(set.get(), "deleted by " + sender.getName());
        sender.sendMessage(ChatColor.GREEN + "Deleting practice set " + id + ".");
    }

    /* ==========================================================
     *                      Hooks from GameManager
     * ========================================================== */

    /** Moves players who are about to join a run out of their practice worlds first. */
    public void releaseForRun(Collection<UUID> players) {
        Set<PracticeGrounds> left = new LinkedHashSet<>();
        players.forEach(uuid -> {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null) return;
            if (returning.remove(uuid)) {
                sets.forgetWaiter(uuid);
                leftPractice(player);
            }
            if (!isInGrounds(player)) return;
            sets.byWorld(player.getWorld()).ifPresent(left::add);
            player.teleport(GameManager.lobbySpawn());
            player.sendMessage(ChatColor.YELLOW + "You left your practice worlds for your run.");
        });
        left.forEach(sets::releasedForRun);
    }

    /** Lets a returning player spawn inside only if their set is loaded and still theirs. */
    public void handleSpawnLocation(PlayerSpawnLocationEvent event) {
        Player player = event.getPlayer();
        PersistentDataContainer data = player.getPersistentDataContainer();
        World world = event.getSpawnLocation().getWorld();
        boolean marked = data.has(setKey, PersistentDataType.STRING) || data.has(legacyMarker, PersistentDataType.INTEGER);
        if (!marked && (world == null || !PracticeGrounds.isPracticeName(world.getName()))) return;
        Optional<PracticeGrounds> set = sets.byWorld(world).filter(PracticeGrounds::isReady);
        if (set.isPresent() && sets.resolves(player, set.get()) && !data.has(legacyMarker, PersistentDataType.INTEGER)) return;
        event.setSpawnLocation(GameManager.lobbySpawn());
    }

    /**
     * Welcomes back a player who logged off in practice, returning them to their spot.
     *
     * @return {@code true} if the player keeps their practice state
     */
    public boolean handleJoin(Player player) {
        PersistentDataContainer data = player.getPersistentDataContainer();
        if (isInGrounds(player)) {
            data.remove(returnKey);
            player.sendMessage(ChatColor.YELLOW + "You're in your practice worlds. " + ChatColor.GRAY
                    + "/srp practice for the menu, /srp practice leave for the lobby.");
            return true;
        }
        String id = data.get(setKey, PersistentDataType.STRING);
        if (id != null && !data.has(legacyMarker, PersistentDataType.INTEGER) && takeBack(player, id)) return true;
        leftPractice(player);
        return false;
    }

    // Gives back the advancements from before practice and forgets the player was inside
    private void leftPractice(Player player) {
        PersistentDataContainer data = player.getPersistentDataContainer();
        data.remove(legacyMarker);
        data.remove(setKey);
        data.remove(returnKey);
        PracticeAdvancements.restore(player, advancementsKey);
    }

    // Loads the set the player logged off in and puts them back where they stood
    private boolean takeBack(Player player, String id) {
        if (!sets.getSettings().isReturnOnJoin()) return false;
        String[] spot = Optional.ofNullable(player.getPersistentDataContainer().get(returnKey, PersistentDataType.STRING))
                .map(text -> text.split(";")).orElse(new String[0]);
        Optional<PracticeGrounds> set = sets.byId(id).filter(found -> sets.resolves(player, found));
        if (spot.length != 6 || set.isEmpty()) return false;
        UUID uuid = player.getUniqueId();
        Runnable giveUp = () -> {
            if (!returning.remove(uuid) || !player.isOnline()) return;
            leftPractice(player);
            if (isInLobby(player) && !gameManager.isInRun(player)) LobbyKit.apply(player);
        };
        returning.add(uuid);
        boolean accepted = sets.ensureReady(player, null, ready -> {
            if (!returning.contains(uuid)) return;
            if (!player.isOnline() || !isInLobby(player) || gameManager.isInRun(player)) {
                returning.remove(uuid);
                return;
            }
            World world = Bukkit.getWorld(spot[5]);
            if (world == null || !ready.contains(world)) {
                ready.entry(entry -> arrive(player, entry));
                return;
            }
            Location to;
            try {
                to = PracticeGrounds.clampToBorder(new Location(world, Double.parseDouble(spot[0]), Double.parseDouble(spot[1]),
                        Double.parseDouble(spot[2]), Float.parseFloat(spot[3]), Float.parseFloat(spot[4])), 2);
            } catch (NumberFormatException e) {
                ready.entry(entry -> arrive(player, entry));
                return;
            }
            PracticeGrounds.loadAround(world, to.getBlockX() >> 4, to.getBlockZ() >> 4, 1).whenComplete((ignored, error) -> sync(() -> {
                if (ready.isReady()) arrive(player, to);
                else giveUp.run();
            }));
        }, giveUp);
        if (!accepted) {
            returning.remove(uuid);
            return false;
        }
        player.sendMessage(ChatColor.YELLOW + "Taking you back to your practice worlds...");
        return true;
    }

    private void arrive(Player player, Location to) {
        UUID uuid = player.getUniqueId();
        if (!returning.contains(uuid)) return;
        if (!player.isOnline() || !isInLobby(player)) {
            returning.remove(uuid);
            return;
        }
        player.teleport(to);
        returning.remove(uuid);
        player.getPersistentDataContainer().remove(returnKey);
        player.sendMessage(ChatColor.GREEN + "Back in your practice worlds.");
    }

    private void rememberReturn(Player player) {
        Location at = player.getLocation();
        player.getPersistentDataContainer().set(returnKey, PersistentDataType.STRING, at.getX() + ";" + at.getY() + ";"
                + at.getZ() + ";" + at.getYaw() + ";" + at.getPitch() + ";" + at.getWorld().getName());
    }

    /**
     * Keeps a player who died in practice inside their set.
     *
     * @return {@code true} if the respawn was handled here
     */
    public boolean handleRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        String died = diedIn.remove(player.getUniqueId());
        Optional<PracticeGrounds> set = died != null ? sets.byId(died) : sets.byWorld(player.getWorld());
        if (set.isEmpty() || !set.get().isReady() || !sets.resolves(player, set.get())) return false;
        Location spawn = event.getRespawnLocation();
        boolean ownSpawn = (event.isBedSpawn() || event.isAnchorSpawn()) && set.get().contains(spawn.getWorld());
        if (!ownSpawn) event.setRespawnLocation(set.get().entry());
        return true;
    }

    /* ==========================================================
     *                      Party changes
     * ========================================================== */

    /** Moves a new party member into the party's worlds, or hands the party theirs. */
    public void onPartyJoined(UUID leader, Player joiner) {
        Optional<PracticeGrounds> own = sets.forOwner(joiner.getUniqueId());
        boolean practicing = own.isPresent() && own.get().contains(joiner.getWorld());
        if (practicing && sets.forOwner(leader).isEmpty()) {
            sets.transferOwner(own.get(), leader);
            Optional.ofNullable(Bukkit.getPlayer(leader)).ifPresent(p -> p.sendMessage(ChatColor.GRAY + joiner.getName()
                    + ChatColor.YELLOW + "'s practice worlds are now your party's: /srp practice"));
            return;
        }
        if (!isInGrounds(joiner)) return;
        Player lead = Bukkit.getPlayer(leader);
        Optional<PracticeGrounds> partySet = sets.forOwner(leader).filter(PracticeGrounds::isReady);
        if (lead != null && partySet.isPresent() && partySet.get().contains(lead.getWorld()) && !lead.isDead()) {
            moveAlive(joiner, lead.getLocation());
            joiner.sendMessage(ChatColor.YELLOW + "You joined " + lead.getName() + " in your party's practice worlds. "
                    + ChatColor.GRAY + "Your own are kept for when you practice alone.");
            return;
        }
        moveAlive(joiner, GameManager.lobbySpawn());
        TextComponent text = new TextComponent(ChatColor.YELLOW + "You joined a party, so you left your own practice worlds; they're kept for later. ");
        text.addExtra(button(ChatColor.GREEN + "[Practice with your party]", "/srp practice", "Go to your party's practice worlds"));
        joiner.spigot().sendMessage(text);
    }

    /** Sends a player who left a party out of its worlds. */
    public void onPartyLeft(UUID leader, Player member, boolean quitting) {
        lastStarts.remove(member.getUniqueId());
        if (quitting) return;
        sendOutAlone(member, leader, "You left the party");
    }

    /** Sends a disbanded party's members out of its worlds, which stay with the leader. */
    public void onPartyDisbanded(UUID leader, Collection<UUID> members) {
        members.forEach(uuid -> {
            lastStarts.remove(uuid);
            Player member = Bukkit.getPlayer(uuid);
            if (member != null) sendOutAlone(member, leader, "The party was disbanded");
        });
        if (!sets.getSettings().isDeleteOnDisband()) return;
        sets.forOwner(leader).ifPresent(set -> {
            set.players().forEach(player -> moveAlive(player, GameManager.lobbySpawn()));
            sets.delete(set, "its party was disbanded");
        });
    }

    private void sendOutAlone(Player member, UUID leader, String why) {
        Optional<PracticeGrounds> set = sets.byWorld(member.getWorld());
        if (set.isEmpty() || !set.get().getOwner().equals(leader) || sets.resolves(member, set.get())) return;
        moveAlive(member, GameManager.lobbySpawn());
        TextComponent text = new TextComponent(ChatColor.YELLOW + why + ", so you left its practice worlds. ");
        text.addExtra(button(ChatColor.GREEN + "[Practice alone]", "/srp practice", "Go to your own practice worlds"));
        member.spigot().sendMessage(text);
    }

    /* ==========================================================
     *                      Events
     * ========================================================== */

    public void handleWorldChange(Player player, World from) {
        Optional<String> fromId = PracticeGrounds.idOf(from.getName());
        Optional<String> toId = PracticeGrounds.idOf(player.getWorld().getName());
        if (fromId.isEmpty() && toId.isPresent()) onEnter(player, toId.get());
        if (fromId.isPresent() && toId.isEmpty()) onLeave(player);
        if (fromId.isPresent() && toId.isPresent() && !fromId.equals(toId)) onSwitch(player, toId.get());
        if (toId.isPresent() && player.getWorld().getEnvironment() == World.Environment.THE_END) timers.enteredEnd(player);
    }

    public void handleDeath(Player player) {
        Optional<String> id = PracticeGrounds.idOf(player.getWorld().getName());
        if (id.isEmpty()) return;
        diedIn.put(player.getUniqueId(), id.get());
        timers.cancel(player, "you died");
    }

    public void handleQuit(Player player) {
        UUID uuid = player.getUniqueId();
        if (isInGrounds(player)) rememberReturn(player);
        leaveSearch(uuid);
        eyeThrows.remove(uuid);
        timers.forget(uuid);
        diedIn.remove(uuid);
        returning.remove(uuid);
        sets.forgetWaiter(uuid);
    }

    public void handleMove(Player player, Location to) {
        if (timers.isEmpty() || !isInGrounds(player)) return;
        timers.onMove(player, to);
    }

    public void handlePortalCreate(PortalCreateEvent event) {
        World world = event.getWorld();
        if (event.getReason() != PortalCreateEvent.CreateReason.FIRE || !PracticeGrounds.isGroundsWorld(world)
                || world.getEnvironment() != World.Environment.NORMAL) return;
        List<Location> blocks = event.getBlocks().stream().map(BlockState::getLocation).collect(Collectors.toList());
        world.getPlayers().forEach(player -> {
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
        if (!PracticeGrounds.isGroundsWorld(world) || world.getEnvironment() != World.Environment.THE_END) return;
        world.getPlayers().forEach(player -> timers.reach(player, PracticeGoal.DRAGON));
    }

    /** Keeps portal travel inside the player's own set and its borders. */
    public void handlePortal(PlayerPortalEvent event) {
        World fromWorld = event.getFrom().getWorld();
        if (!PracticeGrounds.isGroundsWorld(fromWorld)) return;
        Optional<PracticeGrounds> set = sets.byWorld(fromWorld).filter(PracticeGrounds::isReady);
        Location to = event.getTo();
        if (set.isPresent() && to != null && set.get().contains(to.getWorld())) {
            event.setTo(PracticeGrounds.clampToBorder(to, 16));
            return;
        }
        Location within = set.map(found -> destinationWithin(found, event.getFrom())).orElse(null);
        if (within != null) {
            event.setTo(within);
            return;
        }
        event.setCancelled(true);
        event.getPlayer().sendMessage(ChatColor.RED + "That portal doesn't lead anywhere in your practice worlds.");
    }

    // Where vanilla would send the player, but in this set's worlds
    private static Location destinationWithin(PracticeGrounds set, Location from) {
        World world = from.getWorld();
        boolean endPortal = from.getBlock().getType() == Material.END_PORTAL;
        switch (world.getEnvironment()) {
            case NORMAL:
                if (endPortal) return new Location(set.end(), 100.5, 49, 0.5, 90f, 0f);
                return PracticeGrounds.clampToBorder(new Location(set.nether(), from.getX() / 8, from.getY(), from.getZ() / 8,
                        from.getYaw(), from.getPitch()), 16);
            case NETHER:
                return PracticeGrounds.clampToBorder(new Location(set.overworld(), from.getX() * 8, from.getY(), from.getZ() * 8,
                        from.getYaw(), from.getPitch()), 16);
            case THE_END:
                return set.entry();
            default:
                return null;
        }
    }

    /** Sends the end exit back into the set; pearls and gateways stop at the border. */
    public void handleTeleport(PlayerTeleportEvent event) {
        Location to = event.getTo();
        World from = event.getFrom().getWorld();
        Optional<PracticeGrounds> fromSet = sets.byWorld(from);
        if (fromSet.isPresent() && from.getEnvironment() == World.Environment.THE_END
                && event.getFrom().getBlock().getType() == Material.END_PORTAL) {
            timers.reach(event.getPlayer(), PracticeGoal.DRAGON);
            boolean outside = to == null || !fromSet.get().contains(to.getWorld());
            if (outside && fromSet.get().isReady()) event.setTo(fromSet.get().entry());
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

    private void sync(Runnable task) {
        if (plugin.isEnabled()) Bukkit.getScheduler().runTask(plugin, task);
    }

    // A player on the death screen can't be teleported, and would keep a world from unloading
    private static void moveAlive(Player player, Location to) {
        if (player.isDead()) player.spigot().respawn();
        player.teleport(to);
    }

    private void onEnter(Player player, String id) {
        PersistentDataContainer data = player.getPersistentDataContainer();
        data.set(setKey, PersistentDataType.STRING, id);
        data.remove(legacyMarker);
        sendMenu(player);
        PracticeAdvancements.remember(player, advancementsKey);
        if (returning.remove(player.getUniqueId())) return;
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
        // Multiverse applies the world's game mode a tick after a world change
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (player.isOnline() && isInGrounds(player)) player.setGameMode(GameMode.SURVIVAL);
        }, 5L);
    }

    private void onLeave(Player player) {
        UUID uuid = player.getUniqueId();
        leaveSearch(uuid);
        eyeThrows.remove(uuid);
        timers.cancel(player, null);
        leftPractice(player);
        if (isInLobby(player) && !gameManager.isInRun(player)) LobbyKit.apply(player);
    }

    // Moving between sets keeps the inventory but ends what belonged to the old one
    private void onSwitch(Player player, String id) {
        UUID uuid = player.getUniqueId();
        leaveSearch(uuid);
        eyeThrows.remove(uuid);
        lastStarts.remove(uuid);
        timers.cancel(player, null);
        player.getPersistentDataContainer().set(setKey, PersistentDataType.STRING, id);
    }

    private void search(Search search, PracticeGrounds set, Choice choice) {
        PracticeFeature feature = choice.feature;
        World world = feature.isNetherStructure() ? set.nether() : set.overworld();
        World landWorld = feature.isNether() ? set.nether() : set.overworld();
        String what = choice.type != null ? choice.type.id() + " bastion"
                : feature.isHunt() ? "stronghold and a start far from it"
                : feature == PracticeFeature.INSIDE ? "spot inside a stronghold" : feature.getDisplayName();
        members(search).forEach(member -> member.sendMessage(ChatColor.GRAY + "Looking for a " + what + "..."));
        search.job = locator.locate(world, landWorld, feature, choice.type, (result, error) -> {
            if (search.cancelled || !sets.isCurrent(world) || !sets.isCurrent(landWorld)) return;
            List<Player> movers = claim(search, set);
            if (movers.isEmpty()) return;
            if (error != null) {
                movers.forEach(member -> member.sendMessage(ChatColor.RED + error));
                return;
            }
            Start start = new Start(feature, result.getLanding(), result.getTarget(), result.getBastionType(), choice.noKit);
            String again = result.isVisitedBefore() ? ChatColor.GRAY + " Every fresh one is taken, so this one was visited before." : "";
            begin(set, movers, start, search.initiator, intro(start) + again);
        });
    }

    private static String intro(Start start) {
        String label = ChatColor.GREEN + start.label + ChatColor.WHITE;
        switch (start.feature) {
            case HUNT:
                return label + ". Throw eyes to find the stronghold.";
            case BLIND:
                return label + ". Travel out through the nether, build a portal back up, then follow your eyes.";
            case INSIDE:
                return label + ", about " + distance(start) + " blocks away. Find it with the F3 pie chart:"
                        + " its spawner shows under blockentities.";
            default:
                return label + ", about " + distance(start) + " blocks ahead.";
        }
    }

    private static int distance(Start start) {
        return (int) Math.round(Math.hypot(start.target.getX() - start.landing.getX(),
                start.target.getZ() - start.landing.getZ()));
    }

    private void teleportToEnd(Search search, PracticeGrounds set, boolean noKit) {
        World end = set.end();
        PracticeGrounds.loadAround(end, 6, 0, 1).whenComplete((ignored, error) -> sync(() -> {
            if (search.cancelled || !sets.isCurrent(end)) return;
            List<Player> movers = claim(search, set);
            if (movers.isEmpty()) return;
            if (error != null) {
                movers.forEach(member -> member.sendMessage(ChatColor.RED + "The End took too long to load. Try again."));
                return;
            }
            Start start = new Start(PracticeFeature.END, new Location(end, 100.5, 49, 0.5, 90f, 0f), null, null, noKit);
            begin(set, movers, start, search.initiator, ChatColor.GREEN + "The End.");
        }));
    }

    /** Starts an attempt for everyone: teleport, kit, armed timer, shared team time. */
    private void begin(PracticeGrounds set, List<Player> movers, Start start, UUID initiator, String intro) {
        World world = start.landing.getWorld();
        if (world.equals(set.overworld())) morning(set);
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
        boolean nether = player.getWorld().getEnvironment() == World.Environment.NETHER && isInGrounds(player);
        PracticeKit.Helmet helmet = nether ? PracticeKit.goldHelmet(player) : PracticeKit.Helmet.ALREADY_GOLD;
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

    private static void morning(PracticeGrounds set) {
        World world = set.overworld();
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
            if (battle == null || !sets.isCurrent(end) || end.getPlayers().isEmpty()) return;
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

    /* ==========================================================
     *                      Parties and searches
     * ========================================================== */

    // Online party members, the player not included
    private List<Player> partyMembers(Player player) {
        return gameManager.partyOf(player).orElse(List.of()).stream()
                .filter(uuid -> !uuid.equals(player.getUniqueId()))
                .map(Bukkit::getPlayer).filter(member -> member != null).collect(Collectors.toList());
    }

    // Free to move within the set: not in a run, in the lobby or set
    private boolean eligible(Player player, PracticeGrounds set) {
        return player.isOnline() && !player.isDead() && !gameManager.isInRun(player) && sets.resolves(player, set)
                && (set.contains(player.getWorld()) || isInLobby(player));
    }

    private boolean eligible(Player player) {
        return player.isOnline() && !player.isDead() && !gameManager.isInRun(player)
                && (sets.forPlayer(player).filter(set -> set.contains(player.getWorld())).isPresent() || isInLobby(player));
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

    /** Ends the search, returning the members still waiting who can move within the set now. */
    private List<Player> claim(Search search, PracticeGrounds set) {
        List<Player> movers = new ArrayList<>();
        for (UUID uuid : search.members) {
            if (!searches.remove(uuid, search)) continue;
            Player member = Bukkit.getPlayer(uuid);
            if (member != null && eligible(member, set)) movers.add(member);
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
            } else if (choice.feature == PracticeFeature.STRONGHOLD && word.equals("inside")) {
                choice.feature = PracticeFeature.INSIDE;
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
        if (!isInGrounds(player) || !PracticeGrounds.isGroundsWorld(eye.getWorld())
                || eye.getWorld().getEnvironment() != World.Environment.NORMAL) return;
        EyeThrows throwsSoFar = eyeThrows.computeIfAbsent(player.getUniqueId(), uuid -> new EyeThrows());
        throwsSoFar.add(new EyeThrow(eye.getUniqueId(), player, eye.getLocation(), eye.getTargetLocation(),
                System.currentTimeMillis(), null, null, eye.getDropItem()));
        if (throwsSoFar.size() == 1) triangulation.sendFirstEyeMessage(player);
        if (throwsSoFar.size() > 2) triangulation.sendRecalculationMessage(player);
        triangulation.tryTriangulation(player, throwsSoFar);
    }

    /** Feeds where the thrower stood when their eye broke or dropped to the triangulation. */
    public void handleEyeRemoved(EnderSignal eye) {
        for (Map.Entry<UUID, EyeThrows> entry : eyeThrows.entrySet()) {
            Optional<EyeThrow> found = entry.getValue().find(eye.getUniqueId());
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
        triangulation.resetTriangulation(player, eyeThrows.computeIfAbsent(player.getUniqueId(), uuid -> new EyeThrows()));
        return true;
    }

    /** The stronghold the player last triangulated in their practice worlds. */
    public Optional<TriangulationResult> getStronghold(Player player) {
        return Optional.ofNullable(eyeThrows.get(player.getUniqueId())).flatMap(EyeThrows::getStronghold);
    }

    private void sendMenu(Player player) {
        String id = sets.byWorld(player.getWorld()).map(set -> " " + set.getId()).orElse("");
        player.sendMessage(ChatColor.GREEN + "Practice worlds" + id + ChatColor.WHITE
                + ": natural worlds for you and your party, walled in by the world border.");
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
        more.addExtra(button(ChatColor.GOLD + "[Rebuild]", "/srp practice rebuild",
                "New worlds with a new seed; others inside get a few seconds to cancel"));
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
            case INSIDE:
                return "Lands you inside a stronghold, at least 30 blocks from the portal room";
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
                || word.equals("hunt") || word.equals("blind") || word.equals("nether") || word.equals("inside"));
        if (feature == null) options.addAll(featureSuggestions());
        if ("bastion".equalsIgnoreCase(feature) && !variant) options.addAll(bastionSuggestions());
        if ("stronghold".equalsIgnoreCase(feature) && !variant) options.addAll(List.of("inside", "hunt", "blind"));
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

    /** A read-only view of a rebuild counting down. */
    @Getter
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static final class RebuildStatus {
        private final UUID requester;
        private final int secondsLeft;
    }

    public Optional<RebuildStatus> rebuildStatus(Player player) {
        PendingRebuild pending = sets.forPlayer(player).map(set -> rebuilds.get(set.getId())).orElse(null);
        if (pending == null) return Optional.empty();
        int secondsLeft = (int) Math.max(0, (pending.endsAt - System.currentTimeMillis() + 999) / 1000);
        return Optional.of(new RebuildStatus(pending.requester, secondsLeft));
    }

    /** Why the player can't rebuild right now, or empty if they can. */
    public Optional<String> rebuildBlocked(Player player) {
        Optional<PracticeGrounds> set = sets.forPlayer(player);
        if (set.isEmpty()) return Optional.empty();
        if (rebuilds.containsKey(set.get().getId())) return Optional.of("A rebuild is already counting down");
        PracticeGrounds.State state = set.get().getState();
        if (state != PracticeGrounds.State.READY && state != PracticeGrounds.State.UNLOADED) {
            return Optional.of("Your practice worlds are busy");
        }
        long wait = lastRebuild.getOrDefault(set.get().getOwner(), 0L) + sets.getSettings().getRebuildCooldownSeconds() * 1000L
                - System.currentTimeMillis();
        return wait > 0 ? Optional.of("Just rebuilt: wait " + (wait + 999) / 1000 + " s") : Optional.empty();
    }

    /** Online players in the viewer's set, or in their own set from the lobby. */
    public List<Player> setPlayers(Player viewer) {
        Optional<PracticeGrounds> set = sets.byWorld(viewer.getWorld());
        if (set.isEmpty()) set = sets.forPlayer(viewer);
        return set.map(PracticeGrounds::players).orElse(List.of());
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
        if (start == null || !start.landing.isWorldLoaded() || !sets.isCurrent(start.landing.getWorld())) return false;
        return sets.byWorld(start.landing.getWorld()).filter(set -> sets.resolves(player, set)).isPresent();
    }
}
