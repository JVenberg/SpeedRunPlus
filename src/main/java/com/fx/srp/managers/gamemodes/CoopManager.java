package com.fx.srp.managers.gamemodes;

import com.fx.srp.SpeedRunPlus;
import com.fx.srp.commands.GameMode;
import com.fx.srp.managers.GameManager;
import com.fx.srp.managers.util.WorldManager;
import com.fx.srp.model.player.Speedrunner;
import com.fx.srp.model.run.CoopSpeedrun;
import com.fx.srp.model.run.Speedrun;
import com.fx.srp.model.seed.SeedCategory;
import com.fx.srp.util.time.TimeFormatter;
import lombok.NonNull;
import org.apache.commons.lang.time.StopWatch;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Manager for the Coop game mode: parties of any size share one world set and timer.
 *
 * <p>The leader invites players with {@code request}; each {@code accept} joins the party, and
 * {@code start} begins a run for everyone in it. The party stays together between runs.</p>
 */
public class CoopManager extends MultiplayerGameModeManager<CoopSpeedrun> {

    private static final ChatColor YELLOW = ChatColor.YELLOW;
    private static final ChatColor GRAY = ChatColor.GRAY;
    private static final ChatColor RED = ChatColor.RED;
    private static final int MAX_TEAMMATE_LINES = 5;
    private static final String[] ARROWS = {"\u2191", "\u2197", "\u2192", "\u2198", "\u2193", "\u2199", "\u2190", "\u2196"};

    // Party leader -> members who accepted, in join order; only touched on the main thread
    private final Map<UUID, Set<UUID>> parties = new ConcurrentHashMap<>();

    public CoopManager(SpeedRunPlus plugin, GameManager gameManager, WorldManager worldManager) {
        super(plugin, gameManager, worldManager);
    }

    @Override
    protected boolean allowsMultipleRequests() {
        return true;
    }

    @Override
    protected boolean tracksSplits() {
        return true;
    }

    /* ==========================================================
     *                       PARTY
     * ========================================================== */

    @Override
    public void request(Player sender, Player target, GameMode gameMode) {
        Optional<UUID> senderLeader = findLeaderOf(sender.getUniqueId());
        if (senderLeader.isPresent()) {
            sender.sendMessage(YELLOW + "Only " + GRAY + nameOf(senderLeader.get()) + YELLOW
                    + " can invite players. Use " + GRAY + "/srp coop leave" + YELLOW + " to start your own party.");
            return;
        }
        if (target != null && isInParty(target.getUniqueId())) {
            sender.sendMessage(GRAY + target.getName() + YELLOW + " is already in a party!");
            return;
        }
        super.request(sender, target, gameMode);
    }

    /** Joins the party of whoever invited {@code target}. */
    @Override
    public void accept(Player target) {
        if (isInParty(target.getUniqueId())) {
            target.sendMessage(YELLOW + "You are already in a party. Use " + GRAY + "/srp coop leave" + YELLOW + " first.");
            return;
        }
        Player leader = getRequestSender(target);
        if (leader == null) return;
        if (findLeaderOf(leader.getUniqueId()).isPresent()) {
            target.sendMessage(YELLOW + "The other player is no longer available!");
            return;
        }

        Set<UUID> members = parties.computeIfAbsent(leader.getUniqueId(), uuid -> new LinkedHashSet<>());
        members.add(target.getUniqueId());

        tellParty(leader.getUniqueId(), GRAY + target.getName() + YELLOW + " joined the party ("
                + (members.size() + 1) + " players).");
        leader.sendMessage(YELLOW + "Use " + GRAY + "/srp coop start" + YELLOW + " when everyone is in, or invite more with "
                + GRAY + "/srp coop request <player>" + YELLOW + ".");
        target.sendMessage(YELLOW + "Waiting for " + GRAY + leader.getName() + YELLOW + " to start the run.");
    }

    /** Leaves the player's party; a leader leaving disbands it. */
    public void leave(Player player) {
        UUID uuid = player.getUniqueId();
        if (parties.containsKey(uuid)) {
            tellParty(uuid, GRAY + player.getName() + YELLOW + " disbanded the party.");
            parties.remove(uuid);
            return;
        }
        Optional<UUID> leader = findLeaderOf(uuid);
        if (leader.isEmpty()) {
            player.sendMessage(YELLOW + "You are not in a party!");
            return;
        }
        player.sendMessage(YELLOW + "You left the party.");
        removeMember(leader.get(), uuid);
        tellParty(leader.get(), GRAY + player.getName() + YELLOW + " left the party.");
    }

    /** Drops a player who disconnected from any party. */
    public void handleQuit(Player player) {
        UUID uuid = player.getUniqueId();
        if (parties.containsKey(uuid)) {
            parties.remove(uuid).forEach(member -> Optional.ofNullable(Bukkit.getPlayer(member)).ifPresent(p ->
                    p.sendMessage(GRAY + player.getName() + YELLOW + " left the game, so the party was disbanded.")
            ));
            return;
        }
        findLeaderOf(uuid).ifPresent(leader -> {
            removeMember(leader, uuid);
            tellParty(leader, GRAY + player.getName() + YELLOW + " left the game and the party.");
        });
    }

    /* ==========================================================
     *                       START COOP
     * ========================================================== */

    /** Starts a {@link CoopSpeedrun} for the leader and every online member of their party. */
    @Override
    public void start(Player leader) {
        start(leader, null);
    }

    @Override
    public void start(Player leader, SeedCategory.SeedType seedType) {
        UUID leaderUUID = leader.getUniqueId();
        Optional<UUID> otherLeader = findLeaderOf(leaderUUID);
        if (otherLeader.isPresent()) {
            leader.sendMessage(YELLOW + "Only " + GRAY + nameOf(otherLeader.get()) + YELLOW + " can start the run.");
            return;
        }
        if (gameManager.isInRun(leader)) {
            leader.sendMessage(RED + "You are already in a speedrun!");
            return;
        }
        List<Player> members = onlinePlayers(parties.getOrDefault(leaderUUID, Set.of())).stream()
                .filter(member -> !gameManager.isInRun(member))
                .collect(Collectors.toList());
        if (members.isEmpty()) {
            leader.sendMessage(YELLOW + "Invite players first with " + GRAY + "/srp coop request <player>" + YELLOW + ".");
            return;
        }

        StopWatch stopWatch = new StopWatch();
        Speedrunner leaderRunner = new Speedrunner(leader, stopWatch);
        List<Speedrunner> memberRunners = members.stream()
                .map(member -> new Speedrunner(member, stopWatch))
                .collect(Collectors.toList());
        CoopSpeedrun run = new CoopSpeedrun(GameMode.COOP, leaderRunner, memberRunners, stopWatch, null);

        run.getSpeedrunners().forEach(Speedrunner::captureState);
        gameManager.registerRun(run);
        initializeRun(run);

        run.getPlayers().forEach(player -> player.sendMessage(YELLOW + "Creating the world..."));
        worldManager.createWorldsForPlayers(List.of(leader), seedType, message ->
                run.getPlayers().forEach(player -> player.sendMessage(message)), sets -> {
            WorldManager.WorldSet worldSet = sets.get(leaderUUID);
            List<Speedrunner> runners = run.getSpeedrunners();
            runners.forEach(runner -> runner.setWorldSet(worldSet));

            if (run.getState() != Speedrun.State.CREATING_WORLDS) {
                worldManager.deleteWorldsForPlayers(List.of(leaderRunner), () -> {});
                return;
            }

            run.setSeed(worldSet.getOverworld().getSeed());
            run.setSeedType(worldSet.getSeedType());

            runners.forEach(Speedrunner::freeze);
            runners.forEach(runner -> runner.getPlayer().teleport(worldSet.getSpawn()));
            runners.forEach(Speedrunner::resetState);

            startCountdown(run, runners);
        });
    }

    /* ==========================================================
     *                       RESET COOP
     * ========================================================== */

    @Override
    public void reset(Player player) {
        // Not supported: stop the run and start a new one
    }

    /* ==========================================================
     *                       LEAVE / STOP COOP
     * ========================================================== */

    /** Removes a disconnecting player from the run; the run ends only when nobody is left. */
    public void handleLeave(CoopSpeedrun run, Player leaver) {
        Optional<Speedrunner> runner = run.getSpeedrunner(leaver);
        if (runner.isEmpty()) return;

        // The player's data is saved right after the quit event, so restore it now
        runner.get().unfreeze();
        gameManager.getSplitManager().withoutSplits(leaver, runner.get()::restoreState);

        if (run.getState() != Speedrun.State.RUNNING || !run.removeSpeedrunner(runner.get())) {
            abort(run, null, leaver.getName() + " left the game!");
            return;
        }
        gameManager.removeFromRun(leaver);

        List<Player> remaining = run.getPlayers();
        remaining.forEach(player -> player.sendMessage(GRAY + leaver.getName() + YELLOW + " left the run. "
                + remaining.size() + (remaining.size() == 1 ? " player is" : " players are") + " still going."));
    }

    @Override
    public void stop(@NonNull Player winner) {
        Optional<Speedrun> optional = gameManager.getActiveRun(winner);
        if (optional.isEmpty()) {
            winner.sendMessage(RED + "You are not in a speedrun!");
            return;
        }
        CoopSpeedrun run = (CoopSpeedrun) optional.get();
        run.setState(Speedrun.State.FINISHED);

        String formattedTime = new TimeFormatter(run.getStopWatch())
                .withHours()
                .withSuperscriptMs()
                .format();
        run.getPlayers().forEach(player -> player.sendTitle(
                ChatColor.GREEN + "You won! ",
                ChatColor.GREEN + "With a time of: " + ChatColor.ITALIC + GRAY + formattedTime,
                10,
                140,
                20
        ));

        finishRun(run, 200);
    }

    /* ==========================================================
     *                       TEAMMATE LOCATIONS
     * ========================================================== */

    /** One sidebar line per teammate: direction and distance, or their dimension, then optionally x and z. */
    @Override
    protected List<String> extraSidebarLines(CoopSpeedrun run, Player viewer, boolean withCoords) {
        return run.getPlayers().stream()
                .filter(mate -> !mate.equals(viewer) && mate.isOnline())
                .limit(MAX_TEAMMATE_LINES)
                .map(mate -> locationLine(viewer, mate, withCoords))
                .collect(Collectors.toList());
    }

    /** Sends the player's coordinates and an optional note to their run or party. */
    public void shareLocation(Player player, String note) {
        Location location = player.getLocation();
        String message = ChatColor.AQUA + "[Ping] " + ChatColor.WHITE + player.getName() + " " + GRAY
                + dimensionName(location.getWorld()) + " " + location.getBlockX() + " " + location.getBlockY()
                + " " + location.getBlockZ() + (note == null || note.isBlank() ? "" : ChatColor.WHITE + " " + note);

        List<Player> recipients = gameManager.getActiveRun(player)
                .filter(CoopSpeedrun.class::isInstance)
                .map(run -> ((CoopSpeedrun) run).getPlayers())
                .orElseGet(() -> partyOf(player).map(this::onlinePlayers).orElse(List.of()));
        if (recipients.isEmpty()) {
            player.sendMessage(YELLOW + "You are not in a coop run or party!");
            return;
        }
        recipients.forEach(recipient -> {
            recipient.sendMessage(message);
            if (!recipient.equals(player)) {
                recipient.playSound(recipient.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, 1f, 1.4f);
            }
        });
    }

    /** The leader and members of the player's party, if they are in one. */
    public Optional<List<UUID>> partyOf(Player player) {
        UUID uuid = player.getUniqueId();
        Optional<UUID> leader = parties.containsKey(uuid) ? Optional.of(uuid) : findLeaderOf(uuid);
        return leader.map(leaderUUID -> Stream.concat(Stream.of(leaderUUID), parties.getOrDefault(leaderUUID, Set.of()).stream())
                .collect(Collectors.toList()));
    }

    private static String locationLine(Player viewer, Player mate, boolean withCoords) {
        Location from = viewer.getLocation();
        Location to = mate.getLocation();
        StringBuilder line = new StringBuilder().append(ChatColor.AQUA).append(mate.getName()).append(' ');
        if (Objects.equals(from.getWorld(), to.getWorld())) {
            double dx = to.getX() - from.getX();
            double dz = to.getZ() - from.getZ();
            long distance = Math.round(Math.sqrt(dx * dx + dz * dz));
            line.append(ChatColor.WHITE).append(arrow(from.getYaw(), dx, dz, distance))
                    .append(' ').append(GRAY).append(distance).append('m');
        } else {
            line.append(ChatColor.LIGHT_PURPLE).append(dimensionName(to.getWorld()));
        }
        if (withCoords) {
            line.append(' ').append(ChatColor.DARK_GRAY).append(to.getBlockX()).append(' ').append(to.getBlockZ());
        }
        return line.toString();
    }

    // Minecraft yaw 0 faces +z and grows clockwise, so the target's yaw is atan2(-dx, dz)
    private static String arrow(float viewerYaw, double dx, double dz, long distance) {
        if (distance < 2) return "•";
        double targetYaw = Math.toDegrees(Math.atan2(-dx, dz));
        double relative = ((targetYaw - viewerYaw) % 360 + 360) % 360;
        return ARROWS[(int) Math.round(relative / 45) % ARROWS.length];
    }

    private static String dimensionName(World world) {
        if (world == null) return "?";
        switch (world.getEnvironment()) {
            case NETHER: return "Nether";
            case THE_END: return "End";
            default: return "Overworld";
        }
    }

    /* ==========================================================
     *                       HELPERS
     * ========================================================== */

    private Optional<UUID> findLeaderOf(UUID member) {
        return parties.entrySet().stream()
                .filter(entry -> entry.getValue().contains(member))
                .map(Map.Entry::getKey)
                .findFirst();
    }

    private boolean isInParty(UUID uuid) {
        return parties.containsKey(uuid) || findLeaderOf(uuid).isPresent();
    }

    private void removeMember(UUID leader, UUID member) {
        Set<UUID> members = parties.get(leader);
        if (members == null) return;
        members.remove(member);
        if (members.isEmpty()) parties.remove(leader);
    }

    private void tellParty(UUID leader, String message) {
        Stream.concat(Stream.of(leader), parties.getOrDefault(leader, Set.of()).stream())
                .map(Bukkit::getPlayer)
                .filter(Objects::nonNull)
                .forEach(player -> player.sendMessage(message));
    }

    private List<Player> onlinePlayers(Collection<UUID> uuids) {
        return uuids.stream()
                .map(Bukkit::getPlayer)
                .filter(Objects::nonNull)
                .filter(Player::isOnline)
                .collect(Collectors.toList());
    }

    private String nameOf(UUID uuid) {
        return Optional.ofNullable(Bukkit.getOfflinePlayer(uuid).getName()).orElse("the party leader");
    }
}
