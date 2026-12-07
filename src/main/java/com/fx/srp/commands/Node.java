package com.fx.srp.commands;

import org.bukkit.command.CommandSender;

import java.util.Collection;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** A literal word of the {@code /srp} tree, and the route ending there. */
final class Node {

    private final String name;
    private final String path;
    private final Map<String, Node> children = new TreeMap<>();
    private Optional<Route> route = Optional.empty();

    Node(String name, String path) {
        this.name = name;
        this.path = path;
    }

    static Node tree(Collection<Route> routes) {
        Node root = new Node("srp", "srp");
        routes.forEach(route -> root.add(route, 0));
        return root;
    }

    private void add(Route added, int depth) {
        if (depth == added.words().size()) {
            route = Optional.of(added);
            return;
        }
        String word = added.words().get(depth);
        children.computeIfAbsent(word, child -> new Node(child, path + " " + child)).add(added, depth + 1);
    }

    /** The child the token names, in any case. */
    Optional<Node> child(String token) {
        return Optional.ofNullable(children.get(token.toLowerCase(Locale.ROOT)));
    }

    Optional<Route> route() {
        return route;
    }

    /** Whether the sender may use any route at or below this word. */
    boolean permits(CommandSender sender) {
        return route.filter(found -> found.permits(sender)).isPresent()
                || children.values().stream().anyMatch(child -> child.permits(sender));
    }

    /** The permitted child words that complete the token, typed case and all. */
    Collection<String> completing(CommandSender sender, String token) {
        return children.values().stream()
                .filter(child -> child.name.startsWith(token) && !child.name.equals(token) && child.permits(sender))
                .map(child -> child.name)
                .collect(Collectors.toList());
    }

    /** The path to here, then every next word, or the only way on. */
    String hint() {
        return path + next();
    }

    private String next() {
        if (children.size() > 1) return " " + String.join("|", children.keySet());
        Optional<Node> only = children.values().stream().findFirst();
        if (only.isPresent()) return " " + only.get().name + only.get().next();
        return route.map(Route::argsHint).orElse("");
    }
}
