package com.fx.srp.party;

import com.fx.srp.core.Mode;
import com.fx.srp.core.RunClock;
import com.fx.srp.model.player.Speedrunner;
import com.fx.srp.model.seed.SeedPick;
import com.fx.srp.run.Run;
import com.fx.srp.run.RunFlow;
import com.fx.srp.run.RunPause;
import com.fx.srp.run.Runs;
import com.fx.srp.util.ui.Bearing;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Sound;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Coop parties, which a leader invites players to, and battle challenges. */
public final class Parties {

    private static final ChatColor YELLOW = ChatColor.YELLOW;
    private static final ChatColor GRAY = ChatColor.GRAY;

    private final Runs runs;
    private final RunFlow flow;
    private final RunPause pause;
    private final Invites invites;
    private final Invites battles;
    private final PartyBattle battle;
    private final List<PartyListener> listeners = new CopyOnWriteArrayList<>();
    // Party leader to the members who accepted, in join order
    private final Map<UUID, Set<UUID>> byLeader = new ConcurrentHashMap<>();

    public Parties(Runs runs, RunFlow flow, RunPause pause, long inviteTimeoutMs) {
        this.runs = runs;
        this.flow = flow;
        this.pause = pause;
        this.invites = new Invites(Mode.COOP, inviteTimeoutMs, true, runs::isActive);
        this.battles = new Invites(Mode.BATTLE, inviteTimeoutMs, false, runs::isActive);
        this.battle = new PartyBattle(runs, flow, this);
    }

    public void listen(PartyListener listener) {
        listeners.add(listener);
    }

    /** The requests waiting in a mode; solo has none. */
    public Optional<Invites> invites(Mode mode) {
        switch (mode) {
            case COOP: return Optional.of(invites);
            case BATTLE: return Optional.of(battles);
            default: return Optional.empty();
        }
    }

    /** Battles for a whole party, started by its leader. */
    public PartyBattle battle() {
        return battle;
    }

    /** Invites a player to a coop party, or challenges them to a battle. */
    public void request(Mode mode, Player sender, Player target) {
        if (mode == Mode.COOP) invite(sender, target);
        else battles.send(sender, target);
    }

    /** Joins the party that invited the player, or starts the battle they were challenged to. */
    public void accept(Mode mode, Player target) {
        if (mode == Mode.COOP) {
            join(target);
            return;
        }
        battles.take(target).ifPresent(challenger -> flow.launchBattle(new Run(Mode.BATTLE,
                List.of(new Speedrunner(challenger), new Speedrunner(target)), new RunClock(0))));
    }

    /** Turns down the request waiting for the player in a mode. */
    public void decline(Mode mode, Player target) {
        invites(mode).ifPresent(found -> found.decline(target));
    }

    // Only a leader or someone without a party can invite
    private void invite(Player sender, Player target) {
        Optional<UUID> senderLeader = leaderOf(sender.getUniqueId());
        if (senderLeader.isPresent()) {
            sender.sendMessage(YELLOW + "Only " + GRAY + nameOf(senderLeader.get()) + YELLOW
                    + " can invite players. Use " + GRAY + "/srp coop leave" + YELLOW + " to start your own party.");
        } else if (isInParty(target.getUniqueId())) {
            sender.sendMessage(GRAY + target.getName() + YELLOW + " is already in a party!");
        } else {
            invites.send(sender, target);
        }
    }

    private void join(Player target) {
        if (isInParty(target.getUniqueId())) {
            target.sendMessage(YELLOW + "You are already in a party. Use " + GRAY + "/srp coop leave" + YELLOW
                    + " first.");
            return;
        }
        Optional<Player> found = invites.take(target);
        if (found.isEmpty()) return;
        Player leader = found.get();
        if (leaderOf(leader.getUniqueId()).isPresent()) {
            target.sendMessage(YELLOW + "The other player is no longer available!");
            return;
        }

        Set<UUID> members = byLeader.computeIfAbsent(leader.getUniqueId(), uuid -> new LinkedHashSet<>());
        members.add(target.getUniqueId());
        tell(leader.getUniqueId(), GRAY + target.getName() + YELLOW + " joined the party ("
                + (members.size() + 1) + " players).");
        leader.sendMessage(YELLOW + "Use " + GRAY + "/srp coop start" + YELLOW
                + " when everyone is in, or invite more with " + GRAY + "/srp coop request <player>" + YELLOW + ".");
        target.sendMessage(YELLOW + "Waiting for " + GRAY + leader.getName() + YELLOW + " to start the run.");
        listeners.forEach(listener -> listener.onPartyJoined(leader.getUniqueId(), target));
    }

    /** Leaves the player's coop run or party; a leader leaving disbands the party. */
    public void leave(Player player) {
        Optional<Run> current = runs.active(player).filter(run -> run.getMode() == Mode.COOP);
        if (current.isPresent()) {
            pause.leave(current.get(), player);
            player.teleport(Bukkit.getWorlds().get(0).getSpawnLocation());
            player.sendMessage(YELLOW + "You left the run.");
            return;
        }
        UUID uuid = player.getUniqueId();
        if (byLeader.containsKey(uuid)) {
            tell(uuid, GRAY + player.getName() + YELLOW + " disbanded the party.");
            Set<UUID> members = disband(uuid);
            listeners.forEach(listener -> listener.onPartyDisbanded(uuid, members));
            return;
        }
        Optional<UUID> leader = leaderOf(uuid);
        if (leader.isEmpty()) {
            player.sendMessage(YELLOW + "You are not in a party!");
            return;
        }
        player.sendMessage(YELLOW + "You left the party.");
        removeMember(leader.get(), uuid);
        tell(leader.get(), GRAY + player.getName() + YELLOW + " left the party.");
        listeners.forEach(listener -> listener.onPartyLeft(leader.get(), player, false));
    }

    /** Brings back a restored run's party so the group can start their next run together. */
    public void restore(UUID leader, Collection<UUID> members) {
        if (isInParty(leader)) return;
        Set<UUID> rest = new LinkedHashSet<>(members);
        rest.remove(leader);
        rest.removeIf(this::isInParty);
        if (!rest.isEmpty()) byLeader.put(leader, rest);
    }

    /** Drops a player who disconnected from any party. */
    public void quit(Player player) {
        UUID uuid = player.getUniqueId();
        if (byLeader.containsKey(uuid)) {
            Set<UUID> members = disband(uuid);
            onlinePlayers(members).forEach(member -> member.sendMessage(GRAY + player.getName() + YELLOW
                    + " left the game, so the party was disbanded."));
            listeners.forEach(listener -> listener.onPartyDisbanded(uuid, members));
            return;
        }
        leaderOf(uuid).ifPresent(leader -> {
            removeMember(leader, uuid);
            tell(leader, GRAY + player.getName() + YELLOW + " left the game and the party.");
            listeners.forEach(listener -> listener.onPartyLeft(leader, player, true));
        });
    }

    /** Starts a run for the leader and their free online members. */
    public void start(Player leader, SeedPick pick) {
        Optional<UUID> otherLeader = leaderOf(leader.getUniqueId());
        if (otherLeader.isPresent()) {
            leader.sendMessage(YELLOW + "Only " + GRAY + nameOf(otherLeader.get()) + YELLOW + " can start the run.");
            return;
        }
        if (runs.isActive(leader)) {
            leader.sendMessage(ChatColor.RED + "You are already in a speedrun!");
            return;
        }
        List<Player> members = onlinePlayers(byLeader.getOrDefault(leader.getUniqueId(), Set.of())).stream()
                .filter(member -> !runs.isActive(member))
                .collect(Collectors.toList());
        if (members.isEmpty()) {
            leader.sendMessage(YELLOW + "Invite players first with " + GRAY + "/srp coop request <player>" + YELLOW
                    + ".");
            return;
        }
        List<Speedrunner> party = new ArrayList<>(List.of(new Speedrunner(leader)));
        members.forEach(member -> party.add(new Speedrunner(member)));
        flow.launch(new Run(Mode.COOP, party, new RunClock(0)), pick);
    }

    /** Sends the player's coordinates and an optional note to their team. */
    public void shareLocation(Player player, String note) {
        String message = ChatColor.AQUA + "[Ping] " + ChatColor.WHITE + player.getName() + " " + GRAY
                + Bearing.coordinates(player.getLocation()) + (note.isBlank() ? "" : ChatColor.WHITE + " " + note);
        List<Player> recipients = runs.active(player)
                .filter(run -> run.getMode() == Mode.COOP)
                .map(Run::getOnlinePlayers)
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

    /** The leader and then the members of the player's party, if they are in one. */
    public Optional<List<UUID>> partyOf(Player player) {
        UUID uuid = player.getUniqueId();
        Optional<UUID> leader = byLeader.containsKey(uuid) ? Optional.of(uuid) : leaderOf(uuid);
        return leader.map(this::withLeader);
    }

    private List<UUID> withLeader(UUID leader) {
        return Stream.concat(Stream.of(leader), byLeader.getOrDefault(leader, Set.of()).stream())
                .collect(Collectors.toList());
    }

    private Optional<UUID> leaderOf(UUID member) {
        return byLeader.entrySet().stream()
                .filter(entry -> entry.getValue().contains(member))
                .map(Map.Entry::getKey)
                .findFirst();
    }

    private boolean isInParty(UUID uuid) {
        return byLeader.containsKey(uuid) || leaderOf(uuid).isPresent();
    }

    private Set<UUID> disband(UUID leader) {
        Set<UUID> members = byLeader.getOrDefault(leader, Set.of());
        byLeader.remove(leader);
        return members;
    }

    private void removeMember(UUID leader, UUID member) {
        Set<UUID> members = byLeader.get(leader);
        if (members == null) return;
        members.remove(member);
        if (members.isEmpty()) byLeader.remove(leader);
    }

    private void tell(UUID leader, String message) {
        onlinePlayers(withLeader(leader)).forEach(player -> player.sendMessage(message));
    }

    private List<Player> onlinePlayers(Collection<UUID> uuids) {
        return uuids.stream()
                .map(Bukkit::getPlayer)
                .filter(Objects::nonNull)
                .filter(Player::isOnline)
                .collect(Collectors.toList());
    }

    private static String nameOf(UUID uuid) {
        return Optional.ofNullable(Bukkit.getOfflinePlayer(uuid).getName()).orElse("the party leader");
    }
}
