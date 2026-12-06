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
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.BiConsumer;

@Getter
public enum Action {

    START((gameManager, ctx) -> {
        Player sender = (Player) ctx.getSender();
        GameMode gameMode = ctx.get(CommandRegistry.ContextKeys.GAME_MODE.getKey());
        SeedCategory.SeedType seedType = ctx.<SeedCategory.SeedType>getOrDefault(CommandRegistry.ContextKeys.SEED_TYPE.getKey(), null);
        gameMode.getManager().start(sender, seedType);
    }, EnumArgument.optional(SeedCategory.SeedType.class, CommandRegistry.ContextKeys.SEED_TYPE.getKey())),

    RESET((gameManager, ctx) -> {
        Player sender = (Player) ctx.getSender();
        GameMode gameMode = ctx.get(CommandRegistry.ContextKeys.GAME_MODE.getKey());
        gameMode.getManager().reset(sender);
    }),

    STOP((gameManager, ctx) -> {
        Player sender = (Player) ctx.getSender();
        gameManager.abortRun(sender);
    }),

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

    private static void waypoint(GameManager gameManager, CommandContext<CommandSender> ctx) {
        String input = ctx.<String>getOrDefault(CommandRegistry.ContextKeys.WAYPOINT.getKey(), "");
        gameManager.handleWaypoint((Player) ctx.getSender(), input);
    }

    private static CommandArgument<CommandSender, String> waypointArgument() {
        return StringArgument.optional(CommandRegistry.ContextKeys.WAYPOINT.getKey(), StringArgument.StringMode.GREEDY);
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
