package com.fx.srp.party;

import com.fx.srp.core.Mode;
import com.fx.srp.core.RunClock;
import com.fx.srp.model.player.Speedrunner;
import com.fx.srp.model.seed.SeedPick;
import com.fx.srp.run.Run;
import com.fx.srp.run.RunFlow;
import com.fx.srp.run.Runs;
import com.fx.srp.util.Chat;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

/** A party leader's battle: every member races solo in their own worlds on one seed. */
public final class PartyBattle {

    private final Runs runs;
    private final RunFlow flow;
    private final Parties parties;

    public PartyBattle(Runs runs, RunFlow flow, Parties parties) {
        this.runs = runs;
        this.flow = flow;
        this.parties = parties;
    }

    /** Why the player cannot start a battle for their party, if anything stops them. */
    public Optional<String> blocker(Player player) {
        Optional<List<UUID>> party = parties.partyOf(player);
        if (party.isEmpty()) return Optional.of("Start a party first with /srp coop request <player>");
        List<UUID> members = party.get();
        if (!members.get(0).equals(player.getUniqueId())) {
            return Optional.of("Only " + nameOf(members.get(0)) + " can start the battle");
        }
        return flow.battleSizeRefusal(members.size())
                .or(() -> members.stream().map(this::unavailable).flatMap(Optional::stream).findFirst());
    }

    /** Starts a battle for the leader's whole party, or tells them why it cannot start. */
    public void start(Player leader, SeedPick pick) {
        Optional<String> blocker = blocker(leader);
        if (blocker.isPresent()) {
            Chat.error(leader, blocker.get());
            return;
        }
        List<Speedrunner> racers = parties.partyOf(leader).orElse(List.of()).stream().map(Bukkit::getPlayer)
                .filter(Objects::nonNull).map(Speedrunner::new).collect(Collectors.toList());
        flow.launchBattle(new Run(Mode.BATTLE, racers, new RunClock(0)), pick);
    }

    // Practising members are free: a run takes them out of the practice grounds
    private Optional<String> unavailable(UUID member) {
        if (Bukkit.getPlayer(member) == null) return Optional.of(nameOf(member) + " is offline");
        if (runs.isActive(member)) return Optional.of(nameOf(member) + " is in a run");
        if (runs.isStopped(member)) {
            return Optional.of(nameOf(member) + " has a stopped run to resume or surrender first");
        }
        return Optional.empty();
    }

    private static String nameOf(UUID uuid) {
        return Optional.ofNullable(Bukkit.getOfflinePlayer(uuid).getName()).orElse("A party member");
    }
}
