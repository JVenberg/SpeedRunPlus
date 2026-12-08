package com.fx.srp.run;

import com.fx.srp.managers.util.SplitManager;
import com.fx.srp.model.player.Speedrunner;
import com.fx.srp.util.Chat;
import com.fx.srp.util.ui.Bearing;
import com.fx.srp.util.ui.SidebarView;
import com.fx.srp.util.ui.TimerUtil;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/** Each player's sidebar view, and the splits, teammates and waypoints drawn under their timer. */
public final class Sidebar {

    private static final int MAX_TEAMMATE_LINES = 5;

    private final Map<UUID, SidebarView> views = new HashMap<>();
    private final SplitManager splits;

    public Sidebar(SplitManager splits) {
        this.splits = splits;
    }

    /** The player's chosen view, {@link SidebarView#FULL} until they pick one. */
    public SidebarView viewOf(Player player) {
        return views.getOrDefault(player.getUniqueId(), SidebarView.FULL);
    }

    /** Switches the player to a view, kept until the server restarts. */
    public void show(Player player, SidebarView view) {
        views.put(player.getUniqueId(), view);
        Chat.info(player, "Sidebar: " + ChatColor.WHITE + view.describe() + ChatColor.GRAY + ". /srp view to switch.");
    }

    /** Starts recording the splits the run's sidebar shows, if its mode keeps splits. */
    public void track(Run run) {
        if (run.getMode().tracksSplits()) splits.startTracking(run);
    }

    /** Draws the run's last sidebar and stops recording its splits. */
    public void close(Run run) {
        render(run);
        splits.stopTracking(run);
    }

    /** Redraws the sidebars of a run that tracks splits or races for places. */
    public void render(Run run) {
        if (run.racesForPlaces()) {
            List<String> lines = standings(run);
            run.getOnlinePlayers().stream().filter(this::shows).forEach(viewer -> TimerUtil.setLines(viewer, lines));
        }
        if (!run.getMode().tracksSplits()) return;
        List<String> full = splits.sidebarLines(run, false);
        List<String> compact = splits.sidebarLines(run, true);
        run.getOnlinePlayers().forEach(viewer -> draw(run, viewer, full, compact));
    }

    private boolean shows(Player viewer) {
        boolean shown = viewOf(viewer) != SidebarView.OFF;
        TimerUtil.setVisible(viewer, shown);
        return shown;
    }

    private void draw(Run run, Player viewer, List<String> full, List<String> compact) {
        if (!shows(viewer)) return;
        SidebarView view = viewOf(viewer);

        List<String> places = view.showsTeammates() ? places(run, viewer, view.showsCoords()) : List.of();
        List<String> lines = new ArrayList<>();
        if (view.showsSplits()) {
            // Full splits collapse to compact when they would push places off the sidebar
            boolean fits = full.size() + 1 + places.size() <= TimerUtil.MAX_LINES;
            lines.addAll(view == SidebarView.FULL && fits ? full : compact);
        }
        if (!lines.isEmpty() && !places.isEmpty()) lines.add("");
        lines.addAll(places);
        TimerUtil.setLines(viewer, lines);
    }

    private static List<String> places(Run run, Player viewer, boolean withCoords) {
        List<String> places = run.getRunners().stream()
                .filter(mate -> !mate.getUuid().equals(viewer.getUniqueId()))
                .limit(MAX_TEAMMATE_LINES)
                .map(mate -> mateLine(viewer, mate, withCoords))
                .collect(Collectors.toList());
        run.getWaypoints().forEach((name, location) -> places.add(ChatColor.GOLD + "◆ " + name + " "
                + Bearing.describe(viewer, location, withCoords)));
        return places;
    }

    // Places and times of finishers, then where each racer is, then who is out
    private static List<String> standings(Run run) {
        return run.getStandings().entries().stream().limit(TimerUtil.MAX_LINES).map(entry -> {
            if (entry.isPlaced()) {
                return ChatColor.GOLD + Standings.ordinal(entry.place) + " " + ChatColor.WHITE + entry.name + " "
                        + ChatColor.GRAY + entry.time();
            }
            if (entry.isOut()) return ChatColor.DARK_GRAY + entry.name + " out";
            String where = run.getRunner(entry.uuid).filter(Speedrunner::isOnline)
                    .map(racer -> Bearing.dimensionName(racer.getPlayer().getWorld())).orElse("offline");
            return ChatColor.AQUA + entry.name + " " + ChatColor.GRAY + where;
        }).collect(Collectors.toList());
    }

    private static String mateLine(Player viewer, Speedrunner mate, boolean withCoords) {
        if (!mate.isOnline()) return ChatColor.DARK_AQUA + mate.getName() + ChatColor.GRAY + " offline";
        String bearing = Bearing.describe(viewer, mate.getPlayer().getLocation(), withCoords);
        return ChatColor.AQUA + mate.getName() + " " + bearing;
    }
}
