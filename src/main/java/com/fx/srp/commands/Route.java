package com.fx.srp.commands;

import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.command.RemoteConsoleCommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** One command after {@code /srp}: its literal words, arguments, permission and handler. */
public final class Route {

    /** Admins, and the console, which Bukkit denies {@code srp.admin} by default. */
    public static final Predicate<CommandSender> ADMIN = sender -> sender instanceof ConsoleCommandSender
            || sender instanceof RemoteConsoleCommandSender || sender.hasPermission("srp.admin");

    private final List<String> words;
    private final Predicate<CommandSender> permission;
    private final Handler handler;
    private final List<Arg<?>> args;

    /** A route for the space-separated words after {@code /srp}; optional arguments come last. */
    public Route(String words, Predicate<CommandSender> permission, Handler handler, List<Arg<?>> args) {
        this.words = Arrays.stream(words.split(" ")).filter(word -> !word.isEmpty()).collect(Collectors.toList());
        this.permission = permission;
        this.handler = handler;
        this.args = List.copyOf(args);
    }

    public Route(String words, Predicate<CommandSender> permission, Handler handler) {
        this(words, permission, handler, List.of());
    }

    /** What a route does with the sender and the values read for its arguments. */
    @FunctionalInterface
    public interface Handler {
        void run(CommandSender sender, Values values);
    }

    public static Predicate<CommandSender> permission(String name) {
        return sender -> sender.hasPermission(name);
    }

    /** A handler for players; anyone else is told it needs a player. */
    public static Handler players(BiConsumer<Player, Values> handler) {
        return (sender, values) -> {
            if (sender instanceof Player) handler.accept((Player) sender, values);
            else sender.sendMessage("This command must be run by a player.");
        };
    }

    List<String> words() {
        return words;
    }

    boolean hasArgs() {
        return !args.isEmpty();
    }

    boolean permits(CommandSender sender) {
        return permission.test(sender);
    }

    void run(CommandSender sender, Values values) {
        handler.run(sender, values);
    }

    // A missing required argument shows the whole usage; extra words show it without the last argument
    Outcome read(List<String> typed) {
        Map<Arg<?>, Object> values = new HashMap<>();
        int next = 0;
        for (Arg<?> arg : args) {
            if (next == typed.size()) {
                if (arg.optional()) break;
                return Outcome.syntax(usage(args.size()));
            }
            String input = arg.greedy() ? String.join(" ", typed.subList(next, typed.size())) : typed.get(next);
            Optional<?> value = arg.read(input);
            if (value.isEmpty()) return Outcome.badArgument(arg.rejection(input));
            values.put(arg, value.get());
            next = arg.greedy() ? typed.size() : next + 1;
        }
        if (next < typed.size()) return Outcome.syntax(usage(args.size() - 1));
        return new Outcome.Run(this, new Values(values));
    }

    // Reads the earlier words as arguments; the argument the last word falls on offers its words
    List<String> suggest(CommandSender sender, List<String> typed) {
        List<String> earlier = new ArrayList<>();
        for (Arg<?> arg : args) {
            List<String> unread = typed.subList(earlier.size(), typed.size());
            String input = arg.greedy() ? String.join(" ", unread) : unread.get(0);
            if (unread.size() == 1 || arg.greedy()) return startingWith(arg.suggest(sender, earlier, input), input);
            if (earlier.size() == args.size() - 1 || arg.read(input).isEmpty()) return List.of();
            earlier.add(input);
        }
        return List.of();
    }

    private static List<String> startingWith(List<String> suggestions, String input) {
        String start = input.toLowerCase(Locale.ROOT);
        return suggestions.stream().filter(word -> word.toLowerCase(Locale.ROOT).startsWith(start))
                .collect(Collectors.toList());
    }

    /** The arguments as a syntax hint shows them, each after a space. */
    String argsHint() {
        return args.stream().map(arg -> " " + arg.usage()).collect(Collectors.joining());
    }

    /** The command and its first {@code count} arguments, as a syntax hint shows them. */
    private String usage(int count) {
        Stream<String> literals = Stream.concat(Stream.of("srp"), words.stream());
        return Stream.concat(literals, args.stream().limit(count).map(Arg::usage)).collect(Collectors.joining(" "));
    }
}
