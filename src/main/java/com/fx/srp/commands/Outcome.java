package com.fx.srp.commands;

import org.bukkit.command.CommandSender;

import static org.bukkit.ChatColor.GRAY;
import static org.bukkit.ChatColor.RED;

/** A route to run, or a message saying why not. */
abstract class Outcome {

    abstract void apply(CommandSender sender);

    static Outcome refused(String message) {
        return new Refused(message);
    }

    static Outcome syntax(String hint) {
        return new Refused(RED + "Invalid Command Syntax. Correct command syntax is: " + GRAY + "/" + hint);
    }

    static Outcome badArgument(String reason) {
        return new Refused(RED + "Invalid Command Argument: " + GRAY + reason);
    }

    static final class Run extends Outcome {

        private final Route route;
        private final Values values;

        Run(Route route, Values values) {
            this.route = route;
            this.values = values;
        }

        @Override
        void apply(CommandSender sender) {
            route.run(sender, values);
        }
    }

    static final class Refused extends Outcome {

        private final String message;

        Refused(String message) {
            this.message = message;
        }

        @Override
        void apply(CommandSender sender) {
            sender.sendMessage(message);
        }
    }
}
