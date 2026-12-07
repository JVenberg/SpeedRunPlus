package com.fx.srp.commands;

import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Collectors;

/** A typed argument after a command's literal words: how to read, reject and suggest it. */
public abstract class Arg<T> {

    private final String name;
    private final Class<T> type;
    private final boolean optional;

    Arg(String name, Class<T> type, boolean optional) {
        this.name = name;
        this.type = type;
        this.optional = optional;
    }

    /** The value the input stands for, if it is valid. */
    abstract Optional<T> read(String input);

    /** Why the input is not valid. */
    abstract String rejection(String input);

    /** Words to offer for the input, given the words typed for the earlier arguments. */
    abstract List<String> suggest(CommandSender sender, List<String> earlier, String input);

    /** Whether this argument takes the rest of the line. */
    boolean greedy() {
        return false;
    }

    boolean optional() {
        return optional;
    }

    String usage() {
        return optional ? "[" + name + "]" : "<" + name + ">";
    }

    T cast(Object value) {
        return type.cast(value);
    }

    /** Words to suggest, given the words typed for the earlier arguments. */
    @FunctionalInterface
    public interface Suggestions {
        List<String> from(List<String> earlier);
    }

    public static Arg<String> word(String name, Suggestions suggestions) {
        return new Word(name, false, false, suggestions);
    }

    public static Arg<String> optionalWord(String name, Suggestions suggestions) {
        return new Word(name, true, false, suggestions);
    }

    /** An optional argument that takes the rest of the line, spaces and all. */
    public static Arg<String> optionalText(String name, Suggestions suggestions) {
        return new Word(name, true, true, suggestions);
    }

    public static Arg<Player> player(String name) {
        return new Online(name, false);
    }

    public static Arg<Player> optionalPlayer(String name) {
        return new Online(name, true);
    }

    public static <E extends Enum<E>> Arg<E> optionalChoice(String name, Class<E> type) {
        return new Choice<>(name, type, true);
    }

    public static <E extends Enum<E>> Arg<E> choice(String name, Class<E> type) {
        return new Choice<>(name, type, false);
    }

    public static Arg<Integer> range(String name, int min, int max) {
        return new Range(name, min, max);
    }

    /** Any word; it never fails to read. */
    static final class Word extends Arg<String> {

        private final boolean greedy;
        private final Suggestions suggestions;

        Word(String name, boolean optional, boolean greedy, Suggestions suggestions) {
            super(name, String.class, optional);
            this.greedy = greedy;
            this.suggestions = suggestions;
        }

        @Override
        Optional<String> read(String input) {
            return Optional.of(input);
        }

        @Override
        String rejection(String input) {
            return input;
        }

        @Override
        List<String> suggest(CommandSender sender, List<String> earlier, String input) {
            return suggestions.from(earlier);
        }

        @Override
        boolean greedy() {
            return greedy;
        }
    }

    /** An online player, by exact name or the start of one. */
    static final class Online extends Arg<Player> {

        Online(String name, boolean optional) {
            super(name, Player.class, optional);
        }

        @Override
        Optional<Player> read(String input) {
            return Optional.ofNullable(Bukkit.getPlayer(input));
        }

        @Override
        String rejection(String input) {
            return "No player found for input '" + input + "'";
        }

        @Override
        List<String> suggest(CommandSender sender, List<String> earlier, String input) {
            return Bukkit.getOnlinePlayers().stream()
                    .filter(player -> !(sender instanceof Player) || ((Player) sender).canSee(player))
                    .map(Player::getName)
                    .collect(Collectors.toList());
        }
    }

    /** One of an enum's constants, by name in any case. */
    static final class Choice<E extends Enum<E>> extends Arg<E> {

        private final List<E> constants;

        Choice(String name, Class<E> type, boolean optional) {
            super(name, type, optional);
            this.constants = Arrays.asList(type.getEnumConstants());
        }

        @Override
        Optional<E> read(String input) {
            return constants.stream().filter(constant -> constant.name().equalsIgnoreCase(input)).findFirst();
        }

        @Override
        String rejection(String input) {
            return "'" + input + "' is not one of the following: " + String.join(", ", names());
        }

        @Override
        List<String> suggest(CommandSender sender, List<String> earlier, String input) {
            return names();
        }

        private List<String> names() {
            return constants.stream().map(constant -> constant.name().toLowerCase(Locale.ROOT))
                    .collect(Collectors.toList());
        }
    }

    /** A whole number from {@code min} to {@code max}. */
    static final class Range extends Arg<Integer> {

        private static final int DIGITS = 10;
        private final int min;
        private final int max;

        Range(String name, int min, int max) {
            super(name, Integer.class, false);
            this.min = min;
            this.max = max;
        }

        @Override
        Optional<Integer> read(String input) {
            try {
                return Optional.of(Integer.parseInt(input)).filter(value -> value >= min && value <= max);
            } catch (NumberFormatException e) {
                return Optional.empty();
            }
        }

        @Override
        String rejection(String input) {
            return "'" + input + "' is not a valid number in the range " + min + " to " + max;
        }

        // The typed number and the numbers one more digit would make
        @Override
        List<String> suggest(CommandSender sender, List<String> earlier, String input) {
            long typed;
            try {
                typed = input.isEmpty() ? 0 : Long.parseLong(input);
            } catch (NumberFormatException e) {
                return List.of();
            }
            List<String> numbers = new ArrayList<>();
            if (typed >= min && typed <= max) numbers.add(String.valueOf(typed));
            for (long next = typed * DIGITS; next < typed * DIGITS + DIGITS && next <= max; next++) {
                if (next >= min && next != typed) numbers.add(String.valueOf(next));
            }
            return numbers;
        }
    }
}
