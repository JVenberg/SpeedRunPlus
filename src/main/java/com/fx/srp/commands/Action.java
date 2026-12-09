package com.fx.srp.commands;

import com.fx.srp.Game;
import com.fx.srp.core.Mode;
import com.fx.srp.managers.util.SplitManager;
import com.fx.srp.model.seed.SeedCategory.SeedType;
import com.fx.srp.model.seed.SeedPick;
import com.fx.srp.run.Run;
import com.fx.srp.run.RunFlow;
import com.fx.srp.run.Shelf;
import com.fx.srp.run.Sidebar;
import com.fx.srp.util.Chat;
import com.fx.srp.util.ui.SidebarView;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.fx.srp.core.Mode.BATTLE;
import static com.fx.srp.core.Mode.COOP;
import static com.fx.srp.core.Mode.SOLO;

/** What players do in a mode, typed as {@code /srp <mode> <action>}. */
public enum Action {

    START(EnumSet.allOf(Mode.class), Action::start, Args.TYPE, Args.VARIANT),
    RESET(EnumSet.of(SOLO, BATTLE), (game, player, mode, values) -> game.resets().reset(player, mode)),
    STOP(EnumSet.allOf(Mode.class), (game, player, mode, values) -> game.shelf().stop(player)),
    SURRENDER(EnumSet.allOf(Mode.class), (game, player, mode, values) -> game.shelf().surrender(player)),
    REQUEST(EnumSet.of(COOP, BATTLE), (game, player, mode, values) ->
            game.parties().request(mode, player, values.get(Args.TARGET)), Args.TARGET),
    ACCEPT(EnumSet.of(COOP, BATTLE), (game, player, mode, values) -> game.parties().accept(mode, player)),
    DECLINE(EnumSet.of(COOP, BATTLE), (game, player, mode, values) -> game.parties().decline(mode, player)),
    LEAVE(EnumSet.of(COOP), (game, player, mode, values) -> game.parties().leave(player)),
    PB(EnumSet.of(SOLO, COOP), (game, player, mode, values) -> personalBest(game, player, mode)),
    HERE(EnumSet.of(COOP), (game, player, mode, values) ->
            game.parties().shareLocation(player, values.find(Args.NOTE).orElse("")), Args.NOTE),
    VIEW(EnumSet.of(SOLO, COOP), (game, player, mode, values) -> view(game, player, values), Args.VIEW),
    PAUSE(EnumSet.of(SOLO, COOP), (game, player, mode, values) -> pause(game, player, true)),
    RESUME(EnumSet.of(SOLO, COOP), (game, player, mode, values) -> pause(game, player, false)),
    WAYPOINT(EnumSet.of(SOLO, COOP), (game, player, mode, values) -> waypoint(game, player, values), Args.WAYPOINT),
    WP(EnumSet.of(SOLO, COOP), (game, player, mode, values) -> waypoint(game, player, values), Args.WAYPOINT);

    /** Actions that also work without a mode word, as {@code /srp <action>}. */
    public static final Set<Action> SHORTCUTS = Collections.unmodifiableSet(EnumSet.of(PAUSE, RESUME, WAYPOINT, WP,
            VIEW, HERE, STOP, SURRENDER, LEAVE, RESET, PB, START));

    // Actions that start or join a run, so they are refused during one
    private static final Set<Action> BEFORE_RUN =
            Collections.unmodifiableSet(EnumSet.of(START, REQUEST, ACCEPT, DECLINE));

    private static final String SEED_TYPES_HINT = "Seed types: village, temple, shipwreck, ruined_portal, mapless, "
            + "random, unfiltered; add op for a much closer bastion and fortress.";

    private final Set<Mode> modes;
    private final Executor executor;
    private final List<Arg<?>> args;

    Action(Set<Mode> modes, Executor executor, Arg<?>... args) {
        this.modes = modes;
        this.executor = executor;
        this.args = List.of(args);
    }

    /** What an action does for a player in a mode. */
    @FunctionalInterface
    interface Executor {
        void run(Game game, Player player, Mode mode, Values values);
    }

    /** The lowercase name typed in commands and sent to the menu. */
    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    public boolean supports(Mode mode) {
        return modes.contains(mode);
    }

    public boolean isAllowedDuringRun(Mode mode) {
        return supports(mode) && !BEFORE_RUN.contains(this);
    }

    public static Set<Action> of(Mode mode) {
        return Arrays.stream(values()).filter(action -> action.supports(mode))
                .collect(Collectors.toCollection(() -> EnumSet.noneOf(Action.class)));
    }

    /** The action a word names, in any case. */
    public static Optional<Action> named(String word) {
        return Arrays.stream(values()).filter(action -> action.name().equalsIgnoreCase(word)).findFirst();
    }

    /** A route running this action in the mode {@code modeOf} picks for each player. */
    Route route(String words, Predicate<CommandSender> permission, Game game, Function<Player, Mode> modeOf) {
        return new Route(words, permission, Route.players((player, values) ->
                executor.run(game, player, modeOf.apply(player), values)), args);
    }

    private static void view(Game game, Player player, Values values) {
        Sidebar sidebar = game.sidebar();
        sidebar.show(player, values.find(Args.VIEW).orElseGet(() -> sidebar.viewOf(player).next()));
    }

    private static void waypoint(Game game, Player player, Values values) {
        game.waypoints().handle(player, values.find(Args.WAYPOINT).orElse(""));
    }

    private static void start(Game game, Player player, Mode mode, Values values) {
        List<String> words = Stream.of(Args.TYPE, Args.VARIANT).map(values::find).flatMap(Optional::stream)
                .collect(Collectors.toCollection(ArrayList::new));
        boolean op = words.removeIf("op"::equalsIgnoreCase);
        Optional<SeedType> type = words.stream().findFirst().flatMap(word -> Arrays.stream(SeedType.values())
                .filter(candidate -> candidate.name().equalsIgnoreCase(word)).findFirst());
        if (words.size() > 1 || (!words.isEmpty() && type.isEmpty())) {
            Chat.error(player, "Unknown seed type: " + String.join(" ", words) + ". " + SEED_TYPES_HINT);
            return;
        }
        if (game.shelf().refusesNewRun(player, mode)) return;
        SeedPick pick = type.map(found -> SeedPick.of(found, op)).orElseGet(() -> SeedPick.weighted(op));
        switch (mode) {
            case COOP: game.parties().start(player, pick); break;
            case BATTLE: game.parties().battle().start(player, pick); break;
            default: game.flow().startSolo(player, pick);
        }
    }

    private static void personalBest(Game game, Player player, Mode mode) {
        game.splits().sendSummary(player, pbGroup(game, player, mode));
    }

    /** The group a PB command shows: the run being played, else solo or the party. */
    public static String pbGroup(Game game, Player player, Mode mode) {
        return game.runs().active(player).flatMap(game.splits()::groupKeyOf).orElseGet(() -> mode == COOP
                ? game.parties().partyOf(player).map(SplitManager::groupKey).orElse("")
                : SplitManager.groupKey(List.of(player.getUniqueId())));
    }

    private static void pause(Game game, Player player, boolean pausing) {
        Optional<Run> found = game.runs().active(player);
        if (found.isEmpty()) {
            boolean stopped = game.runs().isStopped(player.getUniqueId());
            if (stopped && !pausing) game.shelf().resume(player);
            else Chat.error(player, stopped ? Shelf.IS_STOPPED : RunFlow.NOT_IN_RUN);
            return;
        }
        Run run = found.get();
        if (!PAUSE.supports(run.getMode())) Chat.error(player, "This kind of run cannot be paused.");
        else if (pausing) game.pause().pause(run, player);
        else game.pause().resume(run, player);
    }

    // Enum constants cannot name the enum's own static fields, so the arguments live here
    private static final class Args {

        static final List<String> TYPE_WORDS = Stream.concat(Stream.of("op"), Arrays.stream(SeedType.values())
                .filter(type -> !type.isOp()).map(type -> type.name().toLowerCase(Locale.ROOT)))
                .collect(Collectors.toList());
        static final Arg<String> TYPE = Arg.optionalWord("type", earlier -> TYPE_WORDS);
        static final Arg<String> VARIANT = Arg.optionalWord("variant", earlier -> List.of("op"));
        static final Arg<Player> TARGET = Arg.player("target");
        static final Arg<String> NOTE = Arg.optionalText("note", earlier -> List.of());
        static final Arg<SidebarView> VIEW = Arg.optionalChoice("view", SidebarView.class);
        static final Arg<String> WAYPOINT = Arg.optionalText("waypoint", earlier -> List.of("clear", "remove"));

        private Args() {
        }
    }
}
