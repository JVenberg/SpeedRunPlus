package com.fx.srp.commands;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

import static org.bukkit.ChatColor.RED;

/** Runs the route the typed words name, or says why it cannot. */
public final class SrpCommand implements TabExecutor {

    static final String NO_PERMISSION = RED + "I'm sorry, but you do not have permission to perform this "
            + "command. Please contact the server administrators if you believe that this is in error.";

    private final Node root;

    public SrpCommand(Collection<Route> routes) {
        this.root = Node.tree(routes);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        parse(sender, words(args, false)).apply(sender);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        return suggest(sender, words(args, true));
    }

    // Spaces never make empty words, but a trailing space starts a new word to complete
    private static List<String> words(String[] args, boolean completing) {
        List<String> words = Arrays.stream(args).filter(arg -> !arg.isEmpty()).collect(Collectors.toList());
        if (completing && args.length > 0 && args[args.length - 1].isEmpty()) words.add("");
        return words;
    }

    /** What the words after {@code /srp} come to. */
    Outcome parse(CommandSender sender, List<String> words) {
        return parse(sender, root, words);
    }

    private static Outcome parse(CommandSender sender, Node node, List<String> words) {
        if (!node.permits(sender)) return Outcome.refused(NO_PERMISSION);
        Optional<Node> child = words.isEmpty() ? Optional.empty() : node.child(words.get(0));
        if (child.isPresent()) return parse(sender, child.get(), words.subList(1, words.size()));
        Optional<Route> route = node.route().filter(found -> words.isEmpty() || found.hasArgs());
        if (route.isEmpty()) return Outcome.syntax(node.hint());
        if (!route.get().permits(sender)) return Outcome.refused(NO_PERMISSION);
        return route.get().read(words);
    }

    /** The words that could complete the last of the words after {@code /srp}. */
    List<String> suggest(CommandSender sender, List<String> words) {
        if (words.isEmpty() || !root.permits(sender)) return List.of();
        Node node = root;
        int at = 0;
        while (at < words.size() - 1) {
            Optional<Node> child = node.child(words.get(at));
            if (child.isEmpty()) break;
            node = child.get();
            at++;
            if (!node.permits(sender)) return List.of();
        }
        List<String> rest = words.subList(at, words.size());
        List<String> suggestions = new ArrayList<>(rest.size() == 1 ? node.completing(sender, rest.get(0)) : List.of());
        node.route().ifPresent(route -> suggestions.addAll(route.suggest(sender, rest)));
        return suggestions;
    }
}
