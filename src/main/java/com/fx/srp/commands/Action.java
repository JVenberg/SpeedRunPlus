package com.fx.srp.commands;

import cloud.commandframework.arguments.CommandArgument;
import cloud.commandframework.arguments.standard.EnumArgument;
import cloud.commandframework.arguments.standard.StringArgument;
import cloud.commandframework.bukkit.parsers.PlayerArgument;
import cloud.commandframework.context.CommandContext;
import com.fx.srp.managers.GameManager;
import com.fx.srp.managers.gamemodes.CoopManager;
import com.fx.srp.model.seed.SeedCategory;
import com.fx.srp.util.ui.SidebarView;
import lombok.Getter;
import org.bukkit.ChatColor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Getter
public enum Action {

    START(Action::start, seedArgument(CommandRegistry.ContextKeys.SEED_TYPE, true),
            seedArgument(CommandRegistry.ContextKeys.SEED_VARIANT, false)),

    RESET((gameManager, ctx) -> {
        Player sender = (Player) ctx.getSender();
        GameMode gameMode = ctx.get(CommandRegistry.ContextKeys.GAME_MODE.getKey());
        gameMode.getManager().reset(sender);
    }),

    STOP((gameManager, ctx) -> gameManager.stopRun((Player) ctx.getSender())),

    SURRENDER((gameManager, ctx) -> gameManager.surrender((Player) ctx.getSender())),

    REQUEST((gameManager, ctx) -> {
        Player sender = (Player) ctx.getSender();
        GameMode gameMode = ctx.get(CommandRegistry.ContextKeys.GAME_MODE.getKey());
        Player target = ctx.get(CommandRegistry.ContextKeys.PLAYER_TARGET.getKey());
        gameMode.getManager().asMultiplayerManager().ifPresent(gameModeManager ->
                gameModeManager.request(sender, target, gameMode)
        );
    }, PlayerArgument.of(CommandRegistry.ContextKeys.PLAYER_TARGET.getKey())),

    ACCEPT((gameManager, ctx) -> {
        GameMode gameMode = ctx.get(CommandRegistry.ContextKeys.GAME_MODE.getKey());
        gameMode.getManager().asMultiplayerManager().ifPresent(gameModeManager ->
                gameModeManager.accept((Player) ctx.getSender())
        );
    }),

    DECLINE((gameManager, ctx) -> {
        GameMode gameMode = ctx.get(CommandRegistry.ContextKeys.GAME_MODE.getKey());
        gameMode.getManager().asMultiplayerManager().ifPresent(gameModeManager ->
                gameModeManager.decline((Player) ctx.getSender())
        );
    }),

    LEAVE((gameManager, ctx) -> {
        GameMode gameMode = ctx.get(CommandRegistry.ContextKeys.GAME_MODE.getKey());
        if (gameMode.getManager() instanceof CoopManager) {
            ((CoopManager) gameMode.getManager()).leave((Player) ctx.getSender());
        }
    }),

    PB((gameManager, ctx) -> {
        GameMode gameMode = ctx.get(CommandRegistry.ContextKeys.GAME_MODE.getKey());
        gameManager.sendPersonalBest((Player) ctx.getSender(), gameMode);
    }),

    HERE((gameManager, ctx) -> {
        GameMode gameMode = ctx.get(CommandRegistry.ContextKeys.GAME_MODE.getKey());
        String note = ctx.<String>getOrDefault(CommandRegistry.ContextKeys.NOTE.getKey(), "");
        if (gameMode.getManager() instanceof CoopManager) {
            ((CoopManager) gameMode.getManager()).shareLocation((Player) ctx.getSender(), note);
        }
    }, StringArgument.<CommandSender>optional(CommandRegistry.ContextKeys.NOTE.getKey(), StringArgument.StringMode.GREEDY)),

    VIEW((gameManager, ctx) -> {
        GameMode gameMode = ctx.get(CommandRegistry.ContextKeys.GAME_MODE.getKey());
        SidebarView view = ctx.<SidebarView>getOrDefault(CommandRegistry.ContextKeys.VIEW.getKey(), null);
        gameManager.setSidebarView((Player) ctx.getSender(), view, gameMode);
    }, EnumArgument.optional(SidebarView.class, CommandRegistry.ContextKeys.VIEW.getKey())),

    PAUSE((gameManager, ctx) -> gameManager.pauseRun((Player) ctx.getSender(), true)),

    RESUME((gameManager, ctx) -> gameManager.pauseRun((Player) ctx.getSender(), false)),

    WAYPOINT(Action::waypoint, waypointArgument()),

    WP(Action::waypoint, waypointArgument());

    /** Actions that also work without a mode word, as {@code /srp <action>}. */
    public static final Set<Action> SHORTCUTS = Collections.unmodifiableSet(EnumSet.of(PAUSE, RESUME, WAYPOINT, WP,
            VIEW, HERE, STOP, SURRENDER, LEAVE, RESET, PB, START));

    private static void waypoint(GameManager gameManager, CommandContext<CommandSender> ctx) {
        String input = ctx.<String>getOrDefault(CommandRegistry.ContextKeys.WAYPOINT.getKey(), "");
        gameManager.handleWaypoint((Player) ctx.getSender(), input);
    }

    private static final String SEED_TYPES_HINT = "Seed types: village, temple, shipwreck, ruined_portal, mapless, "
            + "random, unfiltered; add op for a much closer bastion and fortress.";

    private static void start(GameManager gameManager, CommandContext<CommandSender> ctx) {
        Player sender = (Player) ctx.getSender();
        GameMode gameMode = ctx.get(CommandRegistry.ContextKeys.GAME_MODE.getKey());
        List<String> words = Stream.of(CommandRegistry.ContextKeys.SEED_TYPE, CommandRegistry.ContextKeys.SEED_VARIANT)
                .map(key -> ctx.<String>getOrDefault(key.getKey(), null))
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(ArrayList::new));
        boolean op = words.removeIf("op"::equalsIgnoreCase);
        Optional<SeedCategory.SeedType> seedType = words.stream().findFirst().flatMap(word ->
                Arrays.stream(SeedCategory.SeedType.values()).filter(type -> type.name().equalsIgnoreCase(word)).findFirst());
        if (words.size() > 1 || (!words.isEmpty() && seedType.isEmpty())) {
            sender.sendMessage(ChatColor.RED + "Unknown seed type: " + String.join(" ", words) + ". " + SEED_TYPES_HINT);
            return;
        }
        if (gameManager.refusesNewRun(sender, gameMode)) return;
        gameMode.getManager().start(sender, seedType.orElse(null), op);
    }

    private static CommandArgument<CommandSender, String> seedArgument(CommandRegistry.ContextKeys key, boolean typeFirst) {
        List<String> suggestions = new ArrayList<>(List.of("op"));
        if (typeFirst) {
            Arrays.stream(SeedCategory.SeedType.values())
                    .filter(type -> !type.isOp())
                    .forEach(type -> suggestions.add(type.name().toLowerCase(Locale.ROOT)));
        }
        return StringArgument.<CommandSender>builder(key.getKey())
                .asOptional()
                .withSuggestionsProvider((ctx, input) -> suggestions)
                .build();
    }

    private static CommandArgument<CommandSender, String> waypointArgument() {
        return StringArgument.<CommandSender>builder(CommandRegistry.ContextKeys.WAYPOINT.getKey())
                .greedy()
                .asOptional()
                .withSuggestionsProvider((ctx, input) -> List.of("clear", "remove"))
                .build();
    }

    private final BiConsumer<GameManager, CommandContext<CommandSender>> executor;
    private final List<CommandArgument<CommandSender, ?>> arguments;

    /**
     * Creates an action for the SRP Commands.
     *
     * @param executor the executor for the command
     */
    @SafeVarargs
    Action(BiConsumer<GameManager, CommandContext<CommandSender>> executor, CommandArgument<CommandSender, ?>... args) {
        this.executor = executor;
        this.arguments = new ArrayList<>();
        if (args != null) this.arguments.addAll(Arrays.asList(args));
    }
}
