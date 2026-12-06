package com.fx.srp.commands;

import cloud.commandframework.Command;
import cloud.commandframework.CommandManager;
import cloud.commandframework.arguments.CommandArgument;
import cloud.commandframework.arguments.standard.EnumArgument;
import cloud.commandframework.arguments.standard.IntegerArgument;
import cloud.commandframework.arguments.standard.StringArgument;
import cloud.commandframework.bukkit.BukkitCommandManager;
import cloud.commandframework.bukkit.parsers.PlayerArgument;
import cloud.commandframework.context.CommandContext;
import com.fx.srp.managers.GameManager;
import com.fx.srp.managers.practice.PracticeGrounds;
import com.fx.srp.managers.practice.PracticeManager;
import com.fx.srp.model.seed.SeedCategory;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.bukkit.ChatColor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Central registry responsible for registering all {@code /srp} commands.
 * <p>
 * This class dynamically builds and registers commands based on available
 * {@link GameMode}s and their associated {@link Action}s. Each action defines
 * its own arguments and execution logic, allowing new commands to be added
 * by extending the corresponding enums without modifying this registry.
 * </p>
 *
 * <p>
 * The registry is static and non-instantiable.
 * </p>
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class CommandRegistry {

    private static final List<String> TP_OPTIONS = List.of("option1", "option2", "option3");

    private static final String BASE_COMMAND = "srp";

    private static final String PERMISSION_PREFIX = BASE_COMMAND + ".";

    // Context keys
    public enum ContextKeys {
        GAME_MODE("gamemode"),
        PLAYER_TARGET("target"),
        SEED_TYPE("type"),
        SEED_VARIANT("variant"),
        NOTE("note"),
        VIEW("view"),
        WAYPOINT("waypoint");

        @Getter private final String key;

        ContextKeys(String key) {
            this.key = key;
        }
    }

    /**
     * Registers all plugin commands with the provided {@link BukkitCommandManager}.
     * <p>
     * For each {@link GameMode}, all associated {@link Action}s are registered
     * under the root {@code /srp} command using the following structure:
     * </p>
     *
     * <pre>
     * /srp &lt;gamemode&gt; &lt;action&gt; [arguments...]
     * </pre>
     *
     * <p>
     * and applying permissions.
     * </p>
     *
     * @param commandManager the command manager used to register commands
     * @param gameManager   the game manager instance passed to command executors
     */
    public static void registerCommands(CommandManager<CommandSender> commandManager, GameManager gameManager) {
        String usagePermission = PERMISSION_PREFIX + "use";

        // Register game mode commands
        Arrays.stream(GameMode.values()).forEach(gameMode -> {
            final String gameModeName = gameMode.name().toLowerCase();

            gameMode.getActions().forEach(action -> {
                final String actionName = action.name().toLowerCase();

                // Start builder: /srp <gamemode> <action>
                Command.Builder<CommandSender> builder = commandManager.commandBuilder(BASE_COMMAND)
                        .literal(gameModeName)
                        .literal(actionName)
                        .permission(usagePermission)
                        .permission(PERMISSION_PREFIX + gameModeName);

                // Append any arguments that this Action declares (PlayerArgument, etc.)
                // Use copy() so each registration gets its own instance
                builder = action.getArguments().stream()
                        .map(CommandArgument::copy)
                        .reduce(
                                builder,
                                Command.Builder::argument,
                                (b1, b2) -> b1
                        );

                // Set context entries before calling executor
                builder = builder.handler(ctx -> {
                    ctx.set(ContextKeys.GAME_MODE.getKey(), gameMode);

                    // Player-only enforcement
                    if (!(ctx.getSender() instanceof Player)) {
                        ctx.getSender().sendMessage("This command must be run by a player.");
                        return;
                    }

                    // Execute action
                    action.getExecutor().accept(gameManager, ctx);
                });

                commandManager.command(builder);
            });
        });

        // Mode-less /srp <action>, so tab completion offers the actions and their arguments
        Action.SHORTCUTS.forEach(action -> {
            Command.Builder<CommandSender> builder = commandManager.commandBuilder(BASE_COMMAND)
                    .literal(action.name().toLowerCase())
                    .permission(usagePermission);
            builder = action.getArguments().stream()
                    .map(CommandArgument::copy)
                    .reduce(builder, Command.Builder::argument, (b1, b2) -> b1);
            commandManager.command(builder.handler(ctx -> {
                if (!(ctx.getSender() instanceof Player)) {
                    ctx.getSender().sendMessage("This command must be run by a player.");
                    return;
                }
                ctx.set(ContextKeys.GAME_MODE.getKey(), gameManager.shortcutMode((Player) ctx.getSender()));
                action.getExecutor().accept(gameManager, ctx);
            }));
        });

        // Register help command
        commandManager.command(
                commandManager.commandBuilder(BASE_COMMAND)
                        .literal("help")
                        .permission(usagePermission)
                        .handler(ctx -> gameManager.sendHelpMessage(ctx.getSender()))
        );

        // Bare /srp and /srp <mode> show help too
        commandManager.command(
                commandManager.commandBuilder(BASE_COMMAND)
                        .permission(usagePermission)
                        .handler(ctx -> gameManager.sendHelpMessage(ctx.getSender()))
        );
        Arrays.stream(GameMode.values()).forEach(gameMode -> commandManager.command(
                commandManager.commandBuilder(BASE_COMMAND)
                        .literal(gameMode.name().toLowerCase())
                        .permission(usagePermission)
                        .handler(ctx -> gameManager.sendHelpMessage(ctx.getSender(), gameMode))
        ));

        // Register assisted triangulation reset command
        commandManager.command(
                commandManager.commandBuilder(BASE_COMMAND)
                        .literal("triangulation")
                        .literal("reset")
                        .permission(usagePermission)
                        .handler(ctx -> gameManager.resetTriangulation(ctx.getSender()))
        );

        registerPracticeCommands(commandManager, gameManager.getPracticeManager(), usagePermission);

        // Register admin commands
        registerAdminCommands(commandManager, gameManager);
    }

    private static void registerPracticeCommands(CommandManager<CommandSender> commandManager, PracticeManager practice,
                                                 String usagePermission) {
        String practicePermission = PERMISSION_PREFIX + "practice";
        BiConsumer<Command.Builder<CommandSender>, BiConsumer<Player, CommandContext<CommandSender>>> register =
                (builder, handler) -> {
                    Command<CommandSender> command = builder
                            .permission(usagePermission)
                            .permission(practicePermission)
                            .handler(ctx -> {
                                if (!(ctx.getSender() instanceof Player)) {
                                    ctx.getSender().sendMessage("This command must be run by a player.");
                                    return;
                                }
                                handler.accept((Player) ctx.getSender(), ctx);
                            }).build();
                    commandManager.command(command);
                    // Cloud 1.8 fills these in lazily and throws when two optionals follow each other
                    command.getArguments().stream().filter(argument -> !argument.isRequired() && argument.getOwningCommand() == null)
                            .forEach(argument -> argument.setOwningCommand(command));
                };
        Command.Builder<CommandSender> root = commandManager.commandBuilder(BASE_COMMAND).literal("practice");

        register.accept(root, (player, ctx) -> practice.enter(player, false));
        register.accept(root.literal(PracticeManager.SOLO), (player, ctx) -> practice.enter(player, true));
        register.accept(root.literal("leave"), (player, ctx) -> practice.leave(player));
        register.accept(root.literal("tp")
                        .argument(suggesting("feature", PracticeManager::firstWordSuggestions, false))
                        .argument(tpOption(TP_OPTIONS.get(0)))
                        .argument(tpOption(TP_OPTIONS.get(1)))
                        .argument(tpOption(TP_OPTIONS.get(2))),
                (player, ctx) -> practice.teleport(player, ctx.get("feature"), tpOptions(ctx)));
        register.accept(root.literal("retry").argument(suggesting("solo", () -> List.of(PracticeManager.SOLO), true)),
                (player, ctx) -> {
                    Optional<String> solo = ctx.getOptional("solo");
                    if (solo.isPresent() && !PracticeManager.SOLO.equalsIgnoreCase(solo.get())) {
                        player.sendMessage(ChatColor.RED + "Retry only takes solo.");
                        return;
                    }
                    practice.retry(player, solo.isPresent());
                });
        register.accept(root.literal("kit").argument(suggesting("kit", PracticeManager::kitSuggestions, false)),
                (player, ctx) -> practice.giveKit(player, ctx.get("kit")));
        register.accept(root.literal("bring"), (player, ctx) -> practice.bringParty(player));
        register.accept(root.literal("reset").argument(suggesting("answer", () -> List.of("yes", "no"), true)),
                (player, ctx) -> practice.reset(player, ctx.<String>getOptional("answer").orElse(null)));
        register.accept(root.literal("pb"), (player, ctx) -> practice.sendRecords(player));
        register.accept(root.literal("rebuild").argument(suggesting("seed", () -> List.of("cancel"), true)),
                (player, ctx) -> {
                    Optional<String> seed = ctx.getOptional("seed");
                    if (seed.filter("cancel"::equalsIgnoreCase).isPresent()) practice.cancelRebuild(player);
                    else practice.rebuild(player, seed.orElse(null));
                });
        register.accept(root.literal("info"), (player, ctx) -> practice.sendInfo(player));
    }

    // Bastion layout, stronghold variant, no-kit and solo, in any order
    private static CommandArgument<CommandSender, String> tpOption(String name) {
        return StringArgument.<CommandSender>builder(name)
                .withSuggestionsProvider((ctx, input) -> PracticeManager.optionSuggestions(
                        ctx.<String>getOptional("feature").orElse(""), tpOptions(ctx)))
                .asOptional().build();
    }

    private static List<String> tpOptions(CommandContext<CommandSender> ctx) {
        return TP_OPTIONS.stream().map(name -> ctx.<String>getOptional(name)).filter(Optional::isPresent).map(Optional::get)
                .collect(Collectors.toList());
    }

    private static CommandArgument<CommandSender, String> suggesting(String name, Supplier<List<String>> options, boolean optional) {
        StringArgument.Builder<CommandSender> builder = StringArgument.<CommandSender>builder(name)
                .withSuggestionsProvider((ctx, input) -> options.get());
        return optional ? builder.asOptional().build() : builder.build();
    }

    private static void registerAdminCommands(CommandManager<CommandSender> commandManager, GameManager gameManager) {
        String adminPermission = PERMISSION_PREFIX + "admin";
        String adminLiteral = "admin";

        // Admin help command
        commandManager.command(
                commandManager.commandBuilder(BASE_COMMAND)
                        .literal(adminLiteral)
                        .literal("help")
                        .permission(adminPermission)
                        .handler(ctx ->
                                gameManager.sendAdminHelpMessage(ctx.getSender())
                        )
        );

        // Admin stop command
        commandManager.command(
                commandManager.commandBuilder(BASE_COMMAND)
                        .literal(adminLiteral)
                        .literal("stop")
                        .permission(adminPermission)
                        .argument(PlayerArgument.optional("target"))
                        .handler(ctx ->
                                AdminAction.STOP.getExecutor().accept(gameManager, ctx)
                        )
        );

        // Admin practice set commands
        PracticeManager practice = gameManager.getPracticeManager();
        Command.Builder<CommandSender> adminPractice = commandManager.commandBuilder(BASE_COMMAND)
                .literal(adminLiteral)
                .literal("practice")
                .permission(adminPermission);
        Supplier<List<String>> setIds = () -> practice.getSets().all().stream().map(PracticeGrounds::getId)
                .collect(Collectors.toList());
        commandManager.command(adminPractice.literal("list").handler(ctx -> practice.adminList(ctx.getSender())));
        commandManager.command(adminPractice.literal("unload").argument(suggesting("id", setIds, false))
                .handler(ctx -> practice.adminUnload(ctx.getSender(), ctx.get("id"))));
        commandManager.command(adminPractice.literal("delete").argument(suggesting("id", setIds, false))
                .handler(ctx -> practice.adminDelete(ctx.getSender(), ctx.get("id"))));

        // Admin podium command
        CommandArgument<CommandSender, String> podiumArg =
                StringArgument.<CommandSender>builder("action")
                        .withSuggestionsProvider((ctx, input) ->
                                List.of("load", "unload")
                        )
                        .build();

        commandManager.command(
                commandManager.commandBuilder(BASE_COMMAND)
                        .literal(adminLiteral)
                        .literal("podium")
                        .argument(podiumArg)
                        .permission(adminPermission)
                        .handler(ctx ->
                                AdminAction.PODIUM.getExecutor().accept(gameManager, ctx)
                        )
        );

        // Admin seed command
        CommandArgument<CommandSender, SeedCategory.SeedType> seedTypeArg = EnumArgument.of(
                SeedCategory.SeedType.class,
                "type"
        );

        CommandArgument<CommandSender, Integer> amountArg = IntegerArgument.<CommandSender>builder("amount")
                .withMin(1)
                .withMax(10)
                .build();

        commandManager.command(commandManager.commandBuilder(BASE_COMMAND)
                .literal(adminLiteral)
                .literal("seed")
                .permission(adminPermission)
                .argument(seedTypeArg)
                .argument(amountArg)
                .handler(ctx ->
                        AdminAction.SEED.getExecutor().accept(gameManager, ctx)
                )
        );
    }
}
