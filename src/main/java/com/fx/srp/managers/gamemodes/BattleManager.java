package com.fx.srp.managers.gamemodes;

import com.fx.srp.SpeedRunPlus;
import com.fx.srp.core.Mode;
import com.fx.srp.core.RunClock;
import com.fx.srp.managers.GameManager;
import com.fx.srp.managers.util.WorldManager;
import com.fx.srp.model.player.Speedrunner;
import com.fx.srp.run.Run;
import com.fx.srp.run.RunFlow;
import org.bukkit.entity.Player;

import java.util.List;

/** Battle requests: an accepted challenge starts a 1v1 run, each runner in their own worlds. */
public class BattleManager extends MultiplayerGameModeManager {

    public BattleManager(SpeedRunPlus plugin, GameManager gameManager, WorldManager worldManager) {
        super(plugin, gameManager, worldManager);
    }

    @Override
    public void accept(Player challengee) {
        Player challenger = getRequestSender(challengee);
        if (challenger == null) return;

        Run run = new Run(Mode.BATTLE, List.of(new Speedrunner(challenger), new Speedrunner(challengee)),
                new RunClock(0));
        RunFlow flow = gameManager.getFlow();
        flow.create(run);
        worldManager.createWorldsForPlayers(List.of(challenger, challengee), sets -> flow.begin(run, sets));
    }
}
