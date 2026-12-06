package com.fx.srp.model.run;

import com.fx.srp.commands.GameMode;
import com.fx.srp.managers.gamemodes.CoopManager;
import com.fx.srp.model.player.Speedrunner;
import com.fx.srp.util.ui.TimerUtil;
import lombok.Getter;
import org.apache.commons.lang.time.StopWatch;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

/**
 * A coop speedrun: a party leader and any number of members sharing one world set and timer.
 */
public class CoopSpeedrun extends Speedrun {

    @Getter
    private final Speedrunner leader;

    private final List<Speedrunner> speedrunners;

    /**
     * Constructs a new {@code CoopSpeedrun}.
     *
     * @param gameMode the {@code GameMode} that the run represents
     * @param leader the {@code Speedrunner} who leads the party; the worlds are created for them
     * @param members the other {@code Speedrunner}s in the party
     * @param stopWatch the shared {@code StopWatch}
     * @param seed the world seed, or {@code null} to pick one
     */
    public CoopSpeedrun(GameMode gameMode,
                        Speedrunner leader,
                        List<Speedrunner> members,
                        StopWatch stopWatch,
                        Long seed
    ) {
        super(gameMode, leader, stopWatch, seed);
        this.leader = leader;
        this.speedrunners = new CopyOnWriteArrayList<>();
        this.speedrunners.add(leader);
        this.speedrunners.addAll(members);
    }

    @Override
    public void initializeTimers() {
        TimerUtil.createTimer(getPlayers(), getStopWatch());
    }

    @Override
    public List<Speedrunner> getSpeedrunners() {
        return List.copyOf(speedrunners);
    }

    public List<Player> getPlayers() {
        return speedrunners.stream().map(Speedrunner::getPlayer).collect(Collectors.toList());
    }

    public Optional<Speedrunner> getSpeedrunner(Player player) {
        return speedrunners.stream().filter(runner -> runner.getPlayer().equals(player)).findFirst();
    }

    /**
     * Drops a speedrunner from the run. The last one is kept so the run's worlds can still be deleted.
     *
     * @return whether the speedrunner was removed
     */
    public boolean removeSpeedrunner(Speedrunner speedrunner) {
        if (speedrunners.size() <= 1) return false;
        return speedrunners.remove(speedrunner);
    }

    @Override
    public void onPlayerLeave(Player leaver) {
        ((CoopManager) gameMode.getManager()).handleLeave(this, leaver);
    }
}
