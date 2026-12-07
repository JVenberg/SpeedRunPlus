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

    /** Redraws the sidebar of everyone online in a run that tracks splits. */
    public void render(Run run) {
        if (!run.getMode().tracksSplits()) return;
        List<String> full = splits.sidebarLines(run, false);
        List<String> compact = splits.sidebarLines(run, true);
        run.getOnlinePlayers().forEach(viewer -> draw(run, viewer, full, compact));
    }

    private void draw(Run run, Player viewer, List<String> full, List<String> compact) {
        SidebarView view = viewOf(viewer);
        TimerUtil.setVisible(viewer, view != SidebarView.OFF);
        if (view == SidebarView.OFF) return;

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

    private static String mateLine(Player viewer, Speedrunner mate, boolean withCoords) {
        if (!mate.isOnline()) return ChatColor.DARK_AQUA + mate.getName() + ChatColor.GRAY + " offline";
        String bearing = Bearing.describe(viewer, mate.getPlayer().getLocation(), withCoords);
        return ChatColor.AQUA + mate.getName() + " " + bearing;
    }
}
