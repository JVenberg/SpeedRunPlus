package com.fx.srp.commands;

import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.bukkit.ChatColor.GRAY;
import static org.bukkit.ChatColor.RED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SrpCommandTest {

    private enum Shape { SQUARE, TRIANGLE }

    private final List<String> ran = new ArrayList<>();
    private final List<String> heard = new ArrayList<>();
    private final SrpCommand command = new SrpCommand(List.of(
            new Route("", Route.permission("srp.use"), handler("help")),
            new Route("help", Route.permission("srp.use"), handler("help")),
            new Route("solo start", Route.permission("srp.solo"), Route.players((player, values) -> ran.add("start")),
                    List.of(Arg.optionalWord("type", earlier -> List.of("op", "village")),
                            Arg.optionalWord("variant", earlier -> List.of("op")))),
            new Route("triangulation reset", Route.permission("srp.use"), handler("reset")),
            new Route("wp", Route.permission("srp.use"), handler("wp"),
                    List.of(Arg.optionalText("waypoint", earlier -> List.of("clear", "remove")))),
            new Route("admin stop", Route.ADMIN, handler("stop")),
            new Route("admin seed", Route.ADMIN, handler("seed"),
                    List.of(Arg.choice("type", Shape.class), Arg.range("amount", 1, 10)))));

    private final Player everyone = sender(Player.class, Set.of("srp.use", "srp.solo", "srp.admin"));
    private final Player newbie = sender(Player.class, Set.of("srp.use", "srp.solo"));

    @Test
    void unknownWordListsEveryChoiceEvenUnpermittedOnes() {
        assertEquals(syntax("/srp admin|help|solo|triangulation|wp"), reply(everyone, "nonsense"));
        assertEquals(syntax("/srp admin|help|solo|triangulation|wp"), reply(newbie, "nonsense"));
    }

    @Test
    void aSingleWayOnIsSpelledOut() {
        assertEquals(syntax("/srp triangulation reset"), reply(everyone, "triangulation"));
        assertEquals(syntax("/srp solo start [type] [variant]"), reply(everyone, "solo"));
    }

    @Test
    void missingArgumentShowsTheWholeUsage() {
        assertEquals(syntax("/srp admin seed <type> <amount>"), reply(everyone, "admin", "seed"));
        assertEquals(syntax("/srp admin seed <type> <amount>"), reply(everyone, "admin", "seed", "square"));
    }

    @Test
    void extraWordsShowTheUsageWithoutTheLastArgument() {
        assertEquals(syntax("/srp solo start [type]"), reply(everyone, "solo", "start", "a", "b", "c"));
        assertEquals(syntax("/srp admin seed <type>"), reply(everyone, "admin", "seed", "square", "5", "extra"));
        assertEquals(syntax("/srp admin stop"), reply(everyone, "admin", "stop", "extra"));
    }

    @Test
    void badArgumentsSayWhy() {
        assertEquals(RED + "Invalid Command Argument: " + GRAY + "'circle' is not one of the following: square, triangle",
                reply(everyone, "admin", "seed", "circle", "5"));
        assertEquals(RED + "Invalid Command Argument: " + GRAY + "'11' is not a valid number in the range 1 to 10",
                reply(everyone, "admin", "seed", "square", "11"));
    }

    @Test
    void literalsAndChoicesIgnoreCase() {
        command.parse(everyone, List.of("SOLO", "Start", "village", "OP")).apply(everyone);
        command.parse(everyone, List.of("admin", "seed", "TRIANGLE", "10")).apply(everyone);
        assertEquals(List.of("start", "seed"), ran);
    }

    @Test
    void greedyArgumentTakesTheRestOfTheLine() {
        command.parse(everyone, List.of("wp", "my", "base")).apply(everyone);
        assertEquals(List.of("wp"), ran);
        assertEquals(List.of("remove"), command.suggest(everyone, List.of("wp", "re")));
        assertEquals(List.of(), command.suggest(everyone, List.of("wp", "my", "c")));
    }

    @Test
    void adminRoutesNeedThePermission() {
        assertEquals(SrpCommand.NO_PERMISSION, reply(newbie, "admin", "stop"));
        assertEquals(SrpCommand.NO_PERMISSION, reply(sender(Player.class, Set.of()), "help"));
        assertTrue(ran.isEmpty());
    }

    @Test
    void theConsoleIsAnAdminWithoutThePermission() {
        ConsoleCommandSender console = sender(ConsoleCommandSender.class, Set.of());
        assertTrue(Route.ADMIN.test(console));
        assertFalse(Route.ADMIN.test(newbie));
        assertTrue(Route.ADMIN.test(everyone));
        command.parse(console, List.of("admin", "stop")).apply(console);
        assertEquals(List.of("stop"), ran);
    }

    @Test
    void playerRoutesTellTheConsoleTheyNeedAPlayer() {
        ConsoleCommandSender console = sender(ConsoleCommandSender.class, Set.of("srp.solo"));
        assertEquals("This command must be run by a player.", reply(console, "solo", "start"));
    }

    @Test
    void literalCompletionsKeepTheTypedCase() {
        assertEquals(List.of("solo"), command.suggest(everyone, List.of("so")));
        assertEquals(List.of(), command.suggest(everyone, List.of("SO")));
        assertEquals(List.of("help", "solo", "triangulation", "wp"), command.suggest(newbie, List.of("")));
    }

    @Test
    void argumentSuggestionsMatchAnyCase() {
        assertEquals(List.of("village"), command.suggest(everyone, List.of("solo", "start", "VIL")));
        assertEquals(List.of("op"), command.suggest(everyone, List.of("solo", "start", "village", "")));
        assertEquals(List.of(), command.suggest(everyone, List.of("solo", "start", "a", "b", "")));
        assertEquals(List.of("triangle"), command.suggest(everyone, List.of("admin", "seed", "t")));
    }

    @Test
    void numbersSuggestTheNextDigit() {
        assertEquals(List.of("1", "10"), command.suggest(everyone, List.of("admin", "seed", "square", "1")));
        assertEquals(List.of("1", "2", "3", "4", "5", "6", "7", "8", "9"),
                command.suggest(everyone, List.of("admin", "seed", "SQUARE", "")));
        assertEquals(List.of(), command.suggest(everyone, List.of("admin", "seed", "circle", "")));
        assertEquals(List.of(), command.suggest(newbie, List.of("admin", "seed", "")));
    }

    private Route.Handler handler(String name) {
        return (sender, values) -> ran.add(name);
    }

    private String reply(CommandSender sender, String... words) {
        heard.clear();
        command.parse(sender, List.of(words)).apply(sender);
        assertEquals(1, heard.size(), heard::toString);
        return heard.get(0);
    }

    private static String syntax(String hint) {
        return RED + "Invalid Command Syntax. Correct command syntax is: " + GRAY + hint;
    }

    // A sender that holds the given permissions and remembers what it is told
    private <T extends CommandSender> T sender(Class<T> type, Set<String> permissions) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type},
                (proxy, method, args) -> answer(method, args, permissions)));
    }

    private Object answer(Method method, Object[] args, Set<String> permissions) {
        switch (method.getName()) {
            case "hasPermission":
                return permissions.contains(String.valueOf(args[0]));
            case "sendMessage":
                heard.add(String.valueOf(args[0]));
                return Boolean.TRUE;
            default:
                throw new UnsupportedOperationException(method.getName());
        }
    }
}
