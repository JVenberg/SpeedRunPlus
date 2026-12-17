package com.fx.srp.menu;

import com.fx.srp.Game;
import com.fx.srp.core.Phase;
import com.fx.srp.commands.Action;
import com.fx.srp.core.Mode;
import com.fx.srp.managers.practice.BastionType;
import com.fx.srp.managers.practice.PiedarScenario;
import com.fx.srp.managers.practice.PiedarWorld;
import com.fx.srp.managers.practice.PracticeFeature;
import com.fx.srp.managers.practice.PracticeGrounds;
import com.fx.srp.managers.practice.PracticeKit;
import com.fx.srp.managers.practice.PracticeManager;
import com.fx.srp.managers.practice.PracticeSets;
import com.fx.srp.managers.practice.PracticeTimers;
import com.fx.srp.party.Invite;
import com.fx.srp.party.Invites;
import com.fx.srp.party.Parties;
import com.fx.srp.run.Run;
import com.fx.srp.run.Standings;
import com.fx.srp.run.Waypoints;
import com.fx.srp.model.seed.SeedCategory.SeedType;
import com.fx.srp.util.time.TimeFormatter;
import com.fx.srp.util.ui.Bearing;
import com.fx.srp.util.ui.SidebarView;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * What the SpeedRunPlus client menu should offer a player right now, as JSON.
 *
 * <p>The client only shows buttons for the {@code actions} listed here and runs the same chat commands players
 * type, so the command handlers stay the single source of truth. The fields are described in the client mod's
 * README.</p>
 */
public class MenuSnapshot {

    static final int VERSION = 1;

    private static final int MAX_INVITE_ENTRIES = 12;

    private static final List<SeedType> SEED_TYPES = List.of(SeedType.VILLAGE, SeedType.TEMPLE, SeedType.SHIPWRECK,
            SeedType.RUINED_PORTAL, SeedType.MAPLESS, SeedType.RANDOM, SeedType.UNFILTERED);

    private static final Map<BastionType, String> BASTION_HINTS = Map.of(
            BastionType.TREASURE, "A bastion with the treasure room layout",
            BastionType.BRIDGE, "A bastion with the bridge layout",
            BastionType.HOGLIN, "A bastion with the hoglin stables layout",
            BastionType.HOUSING, "A bastion with the housing units layout"
    );

    private static final Map<SeedType, String> SEED_HINTS = Map.of(
            SeedType.VILLAGE, "A village near spawn",
            SeedType.TEMPLE, "A desert temple near spawn",
            SeedType.SHIPWRECK, "A shipwreck near spawn",
            SeedType.RUINED_PORTAL, "A ruined portal near spawn",
            SeedType.MAPLESS, "Buried treasure you can find without a map",
            SeedType.RANDOM, "Any of the five filtered types",
            SeedType.UNFILTERED, "A plain random seed"
    );

    private final Game game;
    private final PracticeManager practice;
    private final HudLines hud;

    public MenuSnapshot(Game game) {
        this.game = game;
        this.practice = game.practice();
        this.hud = new HudLines(game);
    }

    /**
     * Builds the snapshot for one player.
     *
     * @param player the player whose menu this is
     * @return the snapshot
     */
    public JsonObject build(Player player) {
        UUID uuid = player.getUniqueId();
        Optional<Run> active = game.runs().active(player);
        Optional<Run> stopped = active.isPresent() ? Optional.empty() : game.runs().stopped(uuid);
        boolean practicing = active.isEmpty() && practice.isInGrounds(player);
        String where = active.map(MenuSnapshot::where)
                .orElse(practicing ? "practice" : stopped.isPresent() ? "stopped" : "lobby");
        boolean lobby = "lobby".equals(where);

        Set<String> actions = new LinkedHashSet<>();
        Map<String, String> blocked = new LinkedHashMap<>();
        if (active.isPresent()) runActions(active.get(), actions);
        else if (practicing) practiceActions(player, stopped.isPresent(), actions, blocked);
        else stopped.ifPresentOrElse(run -> stoppedActions(run, actions), () -> lobbyActions(player, actions, blocked));
        boolean idle = !practicing && active.isEmpty() && mayPractice(player);
        if (idle && inLobbyWorld(player)) {
            actions.add("practice");
            if (practice.getSets().forPlayer(player).isPresent()) rebuildActions(player, actions, blocked);
        }
        boolean inRange = PiedarWorld.isRange(player.getWorld());
        if (idle && (inRange || inLobbyWorld(player))) actions.add("piedar");

        JsonObject json = new JsonObject();
        json.addProperty("v", VERSION);
        json.addProperty("where", where);
        json.add("modes", strings(allowedModes(player).stream().map(MenuSnapshot::id)));
        json.add("actions", strings(actions.stream()));
        if (!blocked.isEmpty()) {
            JsonObject reasons = new JsonObject();
            blocked.forEach(reasons::addProperty);
            json.add("blocked", reasons);
        }
        active.or(() -> stopped).ifPresent(run -> json.add("run", run(run, where)));
        coop().partyOf(player).ifPresent(party -> json.add("party", party(party, uuid)));
        if (lobby) {
            json.add("incoming", incoming(player));
            json.add("outgoing", outgoing(uuid));
            json.add("invite", invites(player, actions));
            json.add("seeds", seeds());
        }
        if (practicing || (active.isEmpty() && mayPractice(player))) json.add("practice", practice(player, practicing));
        if (actions.contains("piedar")) json.add("piedar", piedar(inRange));
        if (player.hasPermission("srp.use")) {
            json.add("pbs", PbSnapshot.build(game, player, mayPractice(player)));
        }
        if (actions.contains("view")) {
            json.add("views", views());
            json.addProperty("view", game.sidebar().viewOf(player).name().toLowerCase(Locale.ROOT));
        }
        List<String> hudLines = hud.build(player);
        if (!hudLines.isEmpty()) json.add("hud", strings(hudLines.stream()));
        return json;
    }

    /* ==========================================================
     *                       WHERE AND WHAT
     * ========================================================== */
    // Stopped runs are not active, so they never reach here
    private static String where(Run run) {
        return run.getPhase() == Phase.STOPPED ? Phase.CREATING.id() : run.getPhase().id();
    }

    private static void runActions(Run run, Set<String> actions) {
        if (!run.isInProgress()) return;
        Mode mode = run.getMode();
        boolean paused = run.getPhase().isPaused();
        boolean resuming = run.getPhase() == Phase.RESUMING;
        offer(actions, mode, Action.PAUSE, !paused || resuming);
        offer(actions, mode, Action.RESUME, paused && !resuming);
        offer(actions, mode, Action.STOP, mode != Mode.BATTLE);
        offer(actions, mode, Action.SURRENDER, true);
        offer(actions, mode, Action.RESET, mode == Mode.BATTLE || !paused);
        offer(actions, mode, Action.HERE, true);
        offer(actions, mode, Action.WP, true);
        offer(actions, mode, Action.VIEW, true);
        offer(actions, mode, Action.PB, true);
        offer(actions, mode, Action.LEAVE, true);
    }

    private static void offer(Set<String> actions, Mode mode, Action action, boolean applies) {
        if (applies && action.isAllowedDuringRun(mode)) actions.add(action.id());
    }

    private static void stoppedActions(Run run, Set<String> actions) {
        actions.add("resume");
        actions.add("surrender");
        if (Action.PB.supports(run.getMode())) actions.add("pb");
    }

    private void lobbyActions(Player player, Set<String> actions, Map<String, String> blocked) {
        Set<Mode> modes = allowedModes(player);
        if (modes.contains(Mode.SOLO)) {
            actions.add("start.solo");
            actions.add("pb.solo");
        }
        if (modes.contains(Mode.COOP)) {
            Optional<List<UUID>> party = coop().partyOf(player);
            boolean leads = party.map(members -> members.get(0).equals(player.getUniqueId())).orElse(true);
            if (leads) actions.add("request.coop");
            party.ifPresent(members -> {
                actions.add("leave");
                actions.add("here");
                actions.add("pb.coop");
                String reason = coopStartBlocker(members, leads);
                if (reason == null) actions.add("start.coop");
                else blocked.put("start.coop", reason);
            });
        }
        if (modes.contains(Mode.BATTLE)) {
            actions.add("request.battle");
            battleStart(player, actions, blocked);
        }
    }

    // Only a party leader can start a battle for the whole party
    private void battleStart(Player player, Set<String> actions, Map<String, String> blocked) {
        if (coop().partyOf(player).filter(party -> party.get(0).equals(player.getUniqueId())).isEmpty()) return;
        coop().battle().blocker(player).ifPresentOrElse(reason -> blocked.put("start.battle", reason),
                () -> actions.add("start.battle"));
    }

    private String coopStartBlocker(List<UUID> party, boolean leads) {
        if (!leads) return "Only " + name(party.get(0)) + " can start the run";
        Optional<UUID> holder = party.stream().filter(member -> game.runs().stopped(member).isPresent()).findFirst();
        if (holder.isPresent()) return name(holder.get()) + " has a stopped run to resume or surrender first";
        boolean anyoneFree = party.stream().skip(1).map(Bukkit::getPlayer)
                .anyMatch(member -> member != null && !game.runs().isActive(member));
        return anyoneFree ? null : "Nobody in your party is free to start";
    }

    private static Set<Mode> allowedModes(Player player) {
        Set<Mode> modes = EnumSet.noneOf(Mode.class);
        if (!player.hasPermission("srp.use")) return modes;
        Arrays.stream(Mode.values()).filter(mode -> player.hasPermission("srp." + id(mode))).forEach(modes::add);
        return modes;
    }

    /** Adds fields that change every tick, kept out of the change check so timers do not push. */
    public void addLiveFields(Player player, JsonObject json) {
        JsonObject practiceJson = json.getAsJsonObject("practice");
        JsonObject timer = practiceJson == null ? null : practiceJson.getAsJsonObject("timer");
        if (timer == null) return;
        practice.timerStatus(player).filter(status -> status.getElapsed() >= 0)
                .ifPresent(status -> timer.addProperty("elapsedMs", status.getElapsed()));
    }

    /* ==========================================================
     *                       PRACTICE
     * ========================================================== */
    private void practiceActions(Player player, boolean hasStoppedRun, Set<String> actions, Map<String, String> blocked) {
        if (hasStoppedRun) actions.add("resume");
        if (!mayPractice(player)) return;
        if (practice.isSearching(player)) blocked.put("practice.tp", "Still searching for your last teleport");
        else actions.add("practice.tp");
        actions.add("practice.kit");
        if (practice.canRetry(player)) actions.add("practice.retry");
        else blocked.put("practice.retry", "Nothing to retry yet: teleport somewhere first");
        List<UUID> party = game.parties().partyOf(player).orElse(List.of());
        if (party.size() > 1) {
            boolean anyoneOnline = party.stream().filter(member -> !member.equals(player.getUniqueId()))
                    .anyMatch(member -> Bukkit.getPlayer(member) != null);
            if (anyoneOnline) actions.add("practice.bring");
            else blocked.put("practice.bring", "Nobody else from your party is online");
        }
        rebuildActions(player, actions, blocked);
        Optional<String> rebuildBlocked = practice.rebuildBlocked(player);
        if (rebuildBlocked.isEmpty()) actions.add("practice.reset");
        actions.add("practice.pb");
        actions.add("practice.leave");
    }

    // Older clients only know practice.reset, which is why it stays next to practice.rebuild
    private void rebuildActions(Player player, Set<String> actions, Map<String, String> blocked) {
        if (practice.rebuildStatus(player).isPresent()) actions.add("practice.cancel");
        Optional<String> rebuildBlocked = practice.rebuildBlocked(player);
        if (rebuildBlocked.isEmpty()) actions.add("practice.rebuild");
        else blocked.put("practice.rebuild", rebuildBlocked.get());
    }

    private JsonObject practice(Player viewer, boolean inside) {
        JsonObject json = new JsonObject();
        json.add("players", strings(practice.setPlayers(viewer).stream()
                .map(Player::getName).sorted(String.CASE_INSENSITIVE_ORDER)));
        json.addProperty("noKit", true);
        PracticeSets sets = practice.getSets();
        json.add("set", set(sets, viewer));
        JsonObject slots = new JsonObject();
        slots.addProperty("used", sets.used());
        slots.addProperty("max", sets.getSettings().getMaxLoadedSets());
        json.add("slots", slots);
        practice.rebuildStatus(viewer).ifPresent(pending -> {
            JsonObject rebuild = new JsonObject();
            rebuild.addProperty("by", name(pending.getRequester()));
            rebuild.addProperty("secondsLeft", pending.getSecondsLeft());
            json.add("rebuildPending", rebuild);
        });
        practice.timerStatus(viewer).ifPresent(status -> json.add("timer", timer(status)));
        if (!inside) return json;
        String together = partyOnline(viewer) ? ". Your party comes too" : "";
        JsonArray features = new JsonArray();
        Arrays.stream(PracticeFeature.values()).forEach(feature -> features.add(option(feature.getId(),
                capitalize(feature.getDisplayName()), PracticeManager.hint(feature) + together, feature.getGoal().summary())));
        json.add("features", features);
        JsonArray bastions = new JsonArray();
        Arrays.stream(BastionType.values()).forEach(type -> bastions.add(option(type.id(), capitalize(type.id()),
                BASTION_HINTS.get(type) + together, PracticeFeature.BASTION.getGoal().summary())));
        json.add("bastions", bastions);
        JsonArray kits = new JsonArray();
        Arrays.stream(PracticeKit.values()).forEach(kit -> kits.add(option(kit.id(), capitalize(kit.id()),
                capitalize(kit.getDescription()), null)));
        json.add("kits", kits);
        return json;
    }

    private static JsonObject piedar(boolean inside) {
        JsonObject json = new JsonObject();
        json.addProperty("inside", inside);
        JsonArray scenarios = new JsonArray();
        Arrays.stream(PiedarScenario.values()).forEach(scenario -> scenarios.add(option(scenario.getId(),
                scenario.getTitle(), scenario.getDetail(), null)));
        json.add("scenarios", scenarios);
        return json;
    }

    private static JsonObject set(PracticeSets sets, Player viewer) {
        PracticeGrounds set = sets.forPlayer(viewer).orElse(null);
        JsonObject json = new JsonObject();
        json.addProperty("status", sets.status(set));
        if (set == null) return json;
        json.addProperty("progress", set.getProgress());
        json.addProperty("ahead", sets.ahead(set));
        json.addProperty("id", set.getId());
        json.addProperty("seed", String.valueOf(set.getSeed()));
        json.addProperty("owner", set.getOwnerName());
        json.addProperty("youOwn", set.getOwner().equals(viewer.getUniqueId()));
        if (set.getOverworldHalf() > 0) json.addProperty("border", (int) set.getOverworldHalf());
        return json;
    }

    private boolean partyOnline(Player viewer) {
        return game.parties().partyOf(viewer).orElse(List.of()).stream()
                .anyMatch(member -> !member.equals(viewer.getUniqueId()) && Bukkit.getPlayer(member) != null);
    }

    private static JsonObject option(String id, String name, String hint, String goal) {
        JsonObject json = new JsonObject();
        json.addProperty("id", id);
        json.addProperty("name", name);
        json.addProperty("hint", hint);
        if (goal != null) json.addProperty("goal", goal);
        return json;
    }

    private static JsonObject timer(PracticeTimers.Status status) {
        JsonObject json = new JsonObject();
        json.addProperty("label", status.getLabel());
        json.addProperty("goal", status.getGoal().summary());
        json.addProperty("started", status.getElapsed() >= 0);
        return json;
    }

    private static boolean mayPractice(Player player) {
        return player.hasPermission("srp.use") && player.hasPermission("srp.practice");
    }

    private static boolean inLobbyWorld(Player player) {
        return player.getWorld().equals(Bukkit.getWorlds().get(0));
    }

    /* ==========================================================
     *                       RUN AND PARTY
     * ========================================================== */
    private JsonObject run(Run run, String where) {
        JsonObject json = new JsonObject();
        json.addProperty("mode", id(run.getMode()));
        if (run.getMode() == Mode.COOP) json.addProperty("leader", run.getLeader().getName());
        JsonArray members = new JsonArray();
        run.getRunners().forEach(runner -> members.add(member(runner.getName(), runner.getUuid())));
        json.add("members", members);
        run.getSeedType().ifPresent(seedType -> json.addProperty("seedType", seedName(seedType)));
        if (Set.of("paused", "resuming", "stopped").contains(where)) {
            json.addProperty("time", new TimeFormatter(run.getClock().elapsedMs()).withHours().format());
        }
        if (run.racesForPlaces()) json.add("standings", standings(run.getStandings()));
        if (run.isInProgress() && run.getPhase() != Phase.STOPPED) {
            JsonArray waypoints = new JsonArray();
            run.getWaypoints().forEach((name, location) -> {
                JsonObject waypoint = new JsonObject();
                waypoint.addProperty("name", name);
                waypoint.addProperty("at", Bearing.coordinates(location));
                waypoints.add(waypoint);
            });
            json.add("waypoints", waypoints);
            json.addProperty("maxWaypoints", Waypoints.MAX);
            json.addProperty("maxWaypointName", Waypoints.MAX_NAME);
        }
        return json;
    }

    private static JsonArray standings(Standings standings) {
        JsonArray entries = new JsonArray();
        standings.entries().forEach(entry -> {
            JsonObject json = new JsonObject();
            json.addProperty("name", entry.name);
            if (entry.isPlaced()) {
                json.addProperty("place", entry.place);
                json.addProperty("time", entry.time());
            }
            if (entry.isOut()) json.addProperty("out", true);
            entries.add(json);
        });
        return entries;
    }

    private JsonObject party(List<UUID> party, UUID viewer) {
        JsonObject json = new JsonObject();
        json.addProperty("leader", name(party.get(0)));
        json.addProperty("youLead", party.get(0).equals(viewer));
        JsonArray members = new JsonArray();
        party.forEach(uuid -> members.add(member(name(uuid), uuid)));
        json.add("members", members);
        return json;
    }

    private static JsonObject member(String name, UUID uuid) {
        JsonObject json = new JsonObject();
        json.addProperty("name", name);
        json.addProperty("online", Bukkit.getPlayer(uuid) != null);
        return json;
    }

    /* ==========================================================
     *                       REQUESTS
     * ========================================================== */
    private JsonArray incoming(Player player) {
        JsonArray requests = new JsonArray();
        multiplayerModes().forEach(mode -> manager(mode).incoming(player.getUniqueId()).ifPresent(request -> {
            JsonObject json = request(mode, "from", request.getFrom(), request);
            if (mode == Mode.COOP && coop().partyOf(player).isPresent()) {
                json.addProperty("blocked", "Leave your party first");
            }
            requests.add(json);
        }));
        return requests;
    }

    private JsonArray outgoing(UUID sender) {
        JsonArray requests = new JsonArray();
        multiplayerModes().forEach(mode -> manager(mode).outgoing(sender).forEach((target, request) ->
                requests.add(request(mode, "to", target, request))));
        return requests;
    }

    private JsonObject request(Mode mode, String key, UUID other, Invite request) {
        JsonObject json = new JsonObject();
        json.addProperty(key, name(other));
        json.addProperty("mode", id(mode));
        json.addProperty("secondsLeft", manager(mode).secondsLeft(request));
        return json;
    }

    /** Online players the viewer could request, per mode they can request in, with why some are busy. */
    private JsonObject invites(Player viewer, Set<String> actions) {
        JsonObject json = new JsonObject();
        List<UUID> party = coop().partyOf(viewer).orElse(List.of());
        List<Player> others = Bukkit.getOnlinePlayers().stream()
                .filter(other -> !other.equals(viewer))
                .sorted(Comparator.comparing(Player::getName, String.CASE_INSENSITIVE_ORDER))
                .collect(Collectors.toList());
        multiplayerModes().filter(mode -> actions.contains("request." + id(mode))).forEach(mode -> {
            JsonArray entries = new JsonArray();
            others.stream()
                    .filter(other -> mode != Mode.COOP || !party.contains(other.getUniqueId()))
                    .limit(MAX_INVITE_ENTRIES)
                    .forEach(other -> {
                        JsonObject entry = new JsonObject();
                        entry.addProperty("name", other.getName());
                        String busy = busyReason(viewer, other, mode);
                        if (busy != null) entry.addProperty("busy", busy);
                        entries.add(entry);
                    });
            json.add(id(mode), entries);
        });
        return json;
    }

    private String busyReason(Player viewer, Player other, Mode mode) {
        if (game.runs().isActive(other)) return "In a run";
        if (mode == Mode.COOP && coop().partyOf(other).isPresent()) return "In another party";
        Optional<Invite> pending = manager(mode).incoming(other.getUniqueId());
        if (pending.isPresent()) {
            return pending.get().isFrom(viewer.getUniqueId()) ? "Already invited" : "Has another request";
        }
        return null;
    }

    /* ==========================================================
     *                       SEEDS AND VIEWS
     * ========================================================== */
    private JsonArray seeds() {
        JsonArray seeds = new JsonArray();
        seeds.add(seed("", "Default", game.seeds().isFiltered(), game.seeds().isFiltered()
                ? "One of the filtered types, picked by the server's weights" : "A plain random seed"));
        SEED_TYPES.forEach(type -> seeds.add(seed(type.name().toLowerCase(Locale.ROOT), seedName(type),
                type == SeedType.RANDOM || type.op().isPresent(), SEED_HINTS.get(type))));
        return seeds;
    }

    private static JsonObject seed(String id, String name, boolean op, String hint) {
        JsonObject json = new JsonObject();
        json.addProperty("id", id);
        json.addProperty("name", name);
        json.addProperty("op", op);
        json.addProperty("hint", hint);
        return json;
    }

    private static String seedName(SeedType type) {
        String base = type.base().name().replace('_', ' ').toLowerCase(Locale.ROOT);
        return Character.toUpperCase(base.charAt(0)) + base.substring(1) + (type.isOp() ? " OP" : "");
    }

    private static JsonArray views() {
        JsonArray views = new JsonArray();
        Arrays.stream(SidebarView.values()).forEach(view -> {
            JsonObject json = new JsonObject();
            json.addProperty("id", view.name().toLowerCase(Locale.ROOT));
            json.addProperty("hint", view.description());
            views.add(json);
        });
        return views;
    }

    /* ==========================================================
     *                       HELPERS
     * ========================================================== */
    private static Stream<Mode> multiplayerModes() {
        return Stream.of(Mode.COOP, Mode.BATTLE);
    }

    private Invites manager(Mode mode) {
        return game.parties().invites(mode).orElseThrow();
    }

    private Parties coop() {
        return game.parties();
    }

    private static String id(Mode mode) {
        return mode.id();
    }

    private static String capitalize(String text) {
        return text.isEmpty() ? text : Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }

    private static String name(UUID uuid) {
        Player online = Bukkit.getPlayer(uuid);
        if (online != null) return online.getName();
        OfflinePlayer offline = Bukkit.getOfflinePlayer(uuid);
        return offline.getName() != null ? offline.getName() : "?";
    }

    private static JsonArray strings(Stream<String> values) {
        JsonArray array = new JsonArray();
        values.forEach(array::add);
        return array;
    }
}
