package com.fx.srp.commands;

import com.fx.srp.core.Mode;
import com.fx.srp.managers.practice.PracticeManager;
import com.fx.srp.party.Parties;
import com.fx.srp.run.Run;
import com.fx.srp.run.Runs;
import com.fx.srp.run.Shelf;
import com.fx.srp.util.Chat;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/** Expands shortcuts and practice aliases; limits players in a run to its commands. */
public final class Rules implements Listener {

    private static final Set<Action> ANYWHERE =
            Collections.unmodifiableSet(EnumSet.of(Action.VIEW, Action.PB, Action.START));

    // What a member of a stopped run can do from the lobby
    private static final Set<Action> STOPPED_RUN_ACTIONS =
            Collections.unmodifiableSet(EnumSet.of(Action.RESUME, Action.SURRENDER, Action.STOP));

    private final Runs runs;
    private final Parties parties;
    private final PracticeManager practice;

    public Rules(Runs runs, Parties parties, PracticeManager practice) {
        this.runs = runs;
        this.parties = parties;
        this.practice = practice;
    }

    /** Mode-less actions use the player's run or stopped run, else their lobby mode. */
    public static Mode shortcutMode(Runs runs, Parties parties, Player player) {
        return runs.active(player).map(Run::getMode)
                .or(() -> runs.stopped(player.getUniqueId()).map(Run::getMode))
                .orElseGet(() -> parties.partyOf(player).isPresent() ? Mode.COOP : Mode.SOLO);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        judge(event.getPlayer(), event.getMessage()).apply(event);
    }

    private Verdict judge(Player player, String typed) {
        Optional<Run> run = runs.active(player);
        boolean practicing = run.isEmpty() && practice.isInGrounds(player);
        String message = practicing ? practiceAlias(typed) : typed;
        Optional<Action> shortcut = shortcut(message);
        Optional<String> refusal = shortcut.flatMap(action -> refusal(player, run.isPresent(), action));
        if (refusal.isPresent()) return new Block(refusal.get());
        String expanded = shortcut.isPresent() ? withMode(message, shortcutMode(runs, parties, player)) : message;
        if (Route.ADMIN.test(player) || run.isEmpty()) return new Allow(expanded);
        return duringRun(run.get(), expanded);
    }

    // In the practice grounds, /srp leave and /srp reset mean the practice ones
    private static String practiceAlias(String message) {
        String[] parts = head(message);
        if (parts.length < 2 || !isSrp(parts[0])) return message;
        if (!"leave".equalsIgnoreCase(parts[1]) && !"reset".equalsIgnoreCase(parts[1])) return message;
        return "/srp practice " + parts[1].toLowerCase(Locale.ROOT) + rest(parts);
    }

    private static Optional<Action> shortcut(String message) {
        String[] parts = head(message);
        if (parts.length < 2 || !isSrp(parts[0])) return Optional.empty();
        return Action.named(parts[1]).filter(Action.SHORTCUTS::contains);
    }

    private Optional<String> refusal(Player player, boolean inRun, Action shortcut) {
        if (inRun) return shortcut == Action.START ? Optional.of("You're already in a run.") : Optional.empty();
        Optional<Mode> stopped = runs.stopped(player.getUniqueId()).map(Run::getMode);
        if (ANYWHERE.contains(shortcut) || (stopped.isPresent() && STOPPED_RUN_ACTIONS.contains(shortcut))) {
            return Optional.empty();
        }
        return Optional.of(stopped.isPresent() ? Shelf.IS_STOPPED : "You're not in a run.");
    }

    // /srp pause becomes /srp <mode> pause
    private static String withMode(String message, Mode mode) {
        String[] parts = head(message);
        return "/srp " + mode.id() + " " + parts[1] + rest(parts);
    }

    private static Verdict duringRun(Run run, String message) {
        if (isHelp(message)) return new Allow(message);
        if (!run.isInProgress()) return new Block("Please wait...");
        String[] parts = message.substring(1).split(" ", 4);
        boolean allowed = parts.length >= 3 && isSrp(parts[0])
                && (isTriangulationReset(parts[1], parts[2]) || isRunAction(parts[1], parts[2]));
        return allowed ? new Allow(message) : new Block("You cannot use this command during a run!");
    }

    // /srp, /srp help and /srp <mode> only print help
    private static boolean isHelp(String message) {
        String[] parts = message.substring(1).trim().split("\\s+");
        boolean helpWord = parts.length == 2 && ("help".equalsIgnoreCase(parts[1]) || Mode.named(parts[1]).isPresent());
        return isSrp(parts[0]) && (parts.length == 1 || helpWord);
    }

    private static boolean isSrp(String word) {
        return "srp".equalsIgnoreCase(word);
    }

    // The reset button in triangulation messages has to work mid-run
    private static boolean isTriangulationReset(String first, String second) {
        return "triangulation".equalsIgnoreCase(first) && "reset".equalsIgnoreCase(second);
    }

    private static boolean isRunAction(String modeWord, String actionWord) {
        Optional<Mode> mode = Mode.named(modeWord);
        Optional<Action> action = Action.named(actionWord);
        return mode.isPresent() && action.isPresent() && action.get().isAllowedDuringRun(mode.get());
    }

    // The command word and the next, then the rest
    private static String[] head(String message) {
        return message.substring(1).split(" ", 3);
    }

    private static String rest(String[] parts) {
        return parts.length > 2 ? " " + parts[2] : "";
    }

    /** What happens to a typed command: it goes on, perhaps reworded, or it is blocked. */
    private abstract static class Verdict {
        abstract void apply(PlayerCommandPreprocessEvent event);
    }

    private static final class Allow extends Verdict {

        private final String message;

        Allow(String message) {
            this.message = message;
        }

        @Override
        void apply(PlayerCommandPreprocessEvent event) {
            event.setMessage(message);
        }
    }

    private static final class Block extends Verdict {

        private final String reason;

        Block(String reason) {
            this.reason = reason;
        }

        @Override
        void apply(PlayerCommandPreprocessEvent event) {
            event.setCancelled(true);
            Chat.error(event.getPlayer(), reason);
        }
    }
}
