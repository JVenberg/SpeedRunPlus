package com.fx.srp.commands;

import com.fx.srp.Game;
import com.fx.srp.config.Text;
import com.fx.srp.core.Mode;
import com.fx.srp.core.Phase;
import com.fx.srp.managers.practice.PracticeGrounds;
import com.fx.srp.managers.practice.PiedarScenario;
import com.fx.srp.managers.practice.PracticeManager;
import com.fx.srp.model.seed.SeedCategory.SeedType;
import com.fx.srp.run.Run;
import com.fx.srp.util.Chat;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** The routes of {@code /srp}, apart from the lobby hub's own. */
public final class Routes {

    private static final Predicate<CommandSender> USE = Route.permission("srp.use");
    private static final Predicate<CommandSender> PRACTICE = Route.permission("srp.practice");
    private static final Arg<String> KIT = Arg.word("kit", earlier -> PracticeManager.kitSuggestions());
    private static final Arg<String> SOLO =
            Arg.optionalWord(PracticeManager.SOLO, earlier -> List.of(PracticeManager.SOLO));
    private static final Arg<String> ANSWER = Arg.optionalWord("answer", earlier -> List.of("yes", "no"));
    private static final Arg<String> SCENARIO = Arg.optionalWord("scenario", earlier -> PiedarScenario.ids());
    private static final Arg<String> CHOICE = Arg.word("choice", earlier -> List.of("1", "2", "3", "4"));
    private static final Arg<String> SEED = Arg.optionalWord("seed", earlier -> List.of("cancel"));

    private Routes() {
    }

    public static List<Route> all(Game game) {
        List<Route> routes = new ArrayList<>(help());
        routes.addAll(actions(game));
        routes.add(new Route("triangulation reset", USE, (sender, values) -> {
            if (sender instanceof Player) resetEyes(game, (Player) sender);
        }));
        routes.addAll(practice(game.practice()));
        routes.addAll(admin(game));
        return routes;
    }

    // Bare /srp, /srp help and /srp <mode> only print help
    private static List<Route> help() {
        List<Route> routes = new ArrayList<>(List.of(
                new Route("", USE, help("all", true, true)),
                new Route("help", USE, help("all", true, true))));
        for (Mode mode : Mode.values()) {
            routes.add(new Route(mode.id(), USE, help(mode.id(), mode == Mode.COOP, mode != Mode.BATTLE)));
        }
        return routes;
    }

    private static Route.Handler help(String section, boolean disconnect, boolean views) {
        return (sender, values) -> {
            List<String> lines = new ArrayList<>(Text.lines("help.header"));
            lines.addAll(Text.lines("help." + section));
            if (disconnect) lines.addAll(Text.lines("help.disconnect"));
            lines.addAll(Text.lines("help.seeds"));
            if (views) lines.addAll(Text.lines("help.views"));
            lines.addAll(Text.lines("help.footer"));
            lines.forEach(sender::sendMessage);
        };
    }

    // The reset button in triangulation messages, for a run or the practice grounds
    private static void resetEyes(Game game, Player player) {
        game.runs().runner(player).ifPresentOrElse(game.triangulation()::resetTriangulation,
                () -> game.practice().resetTriangulation(player));
    }

    // Each action under each mode's word, and the shortcuts in the mode the player is in
    private static List<Route> actions(Game game) {
        List<Route> routes = new ArrayList<>();
        for (Mode mode : Mode.values()) {
            Predicate<CommandSender> permission = Route.permission("srp." + mode.id());
            Action.of(mode).forEach(action ->
                    routes.add(action.route(mode.id() + " " + action.id(), permission, game, player -> mode)));
        }
        Action.SHORTCUTS.forEach(action -> routes.add(action.route(action.id(), USE, game,
                player -> Rules.shortcutMode(game.runs(), game.parties(), player))));
        return routes;
    }

    private static List<Route> practice(PracticeManager practice) {
        return List.of(
                practice("", (player, values) -> practice.enter(player, false)),
                practice(PracticeManager.SOLO, (player, values) -> practice.enter(player, true)),
                practice("leave", (player, values) -> practice.leave(player)),
                teleport(practice),
                practice("retry", (player, values) -> retry(practice, player, values), SOLO),
                practice("kit", (player, values) -> practice.giveKit(player, values.get(KIT)), KIT),
                practice("bring", (player, values) -> practice.bringParty(player)),
                practice("reset", (player, values) -> practice.reset(player, values.find(ANSWER).isPresent()), ANSWER),
                practice("pb", (player, values) -> practice.sendRecords(player)),
                practice("rebuild", (player, values) -> rebuild(practice, player, values), SEED),
                practice("info", (player, values) -> practice.sendInfo(player)),
                practice("piedar", (player, values) -> piedar(practice, player, values), SCENARIO),
                practice("piedar reveal", (player, values) -> practice.getPiedar().reveal(player)),
                practice("piedar example", (player, values) -> practice.getPiedar().example(player)),
                practice("piedar quiz", (player, values) -> practice.getPiedar().quiz(player)),
                practice("piedar answer", (player, values) -> practice.getPiedar().answer(player, values.get(CHOICE)),
                        CHOICE));
    }

    // Bastion layout, stronghold variant, no-kit and solo, in any order
    private static Route teleport(PracticeManager practice) {
        Arg<String> feature = Arg.word("feature", earlier -> PracticeManager.firstWordSuggestions());
        List<Arg<String>> options = Stream.of("option1", "option2", "option3")
                .map(name -> Arg.optionalWord(name, earlier ->
                        PracticeManager.optionSuggestions(earlier.get(0), earlier.subList(1, earlier.size()))))
                .collect(Collectors.toList());
        List<Arg<?>> args = new ArrayList<>(List.of(feature));
        args.addAll(options);
        return new Route("practice tp", PRACTICE, Route.players((player, values) -> practice.teleport(player,
                values.get(feature), options.stream().map(values::find).flatMap(Optional::stream)
                        .collect(Collectors.toList()))), args);
    }

    private static Route practice(String words, BiConsumer<Player, Values> handler, Arg<?>... args) {
        return new Route("practice " + words, PRACTICE, Route.players(handler), List.of(args));
    }

    private static void piedar(PracticeManager practice, Player player, Values values) {
        Optional<String> word = values.find(SCENARIO);
        if (word.isEmpty()) {
            practice.getPiedar().enter(player);
        } else {
            PiedarScenario.byId(word.get()).ifPresentOrElse(scenario -> practice.getPiedar().begin(player, scenario),
                    () -> Chat.error(player, "No piedar scenario " + word.get() + ". Try "
                            + String.join(", ", PiedarScenario.ids()) + "."));
        }
    }

    private static void retry(PracticeManager practice, Player player, Values values) {
        Optional<String> solo = values.find(SOLO);
        if (solo.filter(word -> !PracticeManager.SOLO.equalsIgnoreCase(word)).isPresent()) {
            Chat.error(player, "Retry only takes solo.");
            return;
        }
        practice.retry(player, solo.isPresent());
    }

    private static void rebuild(PracticeManager practice, Player player, Values values) {
        Optional<String> seed = values.find(SEED);
        if (seed.filter("cancel"::equalsIgnoreCase).isPresent()) practice.cancelRebuild(player);
        else seed.ifPresentOrElse(text -> practice.rebuild(player, text), () -> practice.rebuild(player));
    }

    private static List<Route> admin(Game game) {
        PracticeManager practice = game.practice();
        Arg<Player> target = Arg.optionalPlayer("target");
        Arg<String> id = Arg.word("id", earlier -> practice.getSets().all().stream().map(PracticeGrounds::getId)
                .collect(Collectors.toList()));
        Arg<String> podium = Arg.word("action", earlier -> List.of("load", "unload"));
        Arg<SeedType> type = Arg.choice("type", SeedType.class);
        Arg<Integer> amount = Arg.range("amount", 1, 10);
        return List.of(
                admin("help", (sender, values) -> Text.lines("admin-help").forEach(sender::sendMessage)),
                admin("stop", (sender, values) -> values.find(target)
                        .ifPresentOrElse(player -> stop(game, player), () -> stopAll(game)), target),
                admin("practice list", (sender, values) -> practice.adminList(sender)),
                admin("practice unload", (sender, values) -> practice.adminUnload(sender, values.get(id)), id),
                admin("practice delete", (sender, values) -> practice.adminDelete(sender, values.get(id)), id),
                admin("podium", (sender, values) -> podium(game, values.get(podium)), podium),
                admin("seed", (sender, values) ->
                        game.seeds().addSeedAsync(values.get(type), values.get(amount), sender), type, amount));
    }

    private static Route admin(String words, Route.Handler handler, Arg<?>... args) {
        return new Route("admin " + words, Route.ADMIN, handler, List.of(args));
    }

    private static void stop(Game game, Player player) {
        game.runs().active(player).ifPresent(run -> game.flow().forfeitNow(run, player, ""));
    }

    private static void stopAll(Game game) {
        for (Run run : game.runs().all()) {
            if (run.getPhase() == Phase.STOPPED) game.shelf().release(run);
            game.flow().abortNow(run, "");
        }
    }

    private static void podium(Game game, String action) {
        if ("load".equalsIgnoreCase(action)) game.leaderboard().loadPodium();
        else if ("unload".equalsIgnoreCase(action)) game.leaderboard().unloadPodium();
    }
}
