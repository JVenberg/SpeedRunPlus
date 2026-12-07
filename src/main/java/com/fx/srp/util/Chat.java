package com.fx.srp.util;

import org.bukkit.ChatColor;
import org.bukkit.command.CommandSender;

/** The colour each kind of chat message starts with. */
public final class Chat {

    private Chat() {
    }

    public static void error(CommandSender to, String text) {
        to.sendMessage(ChatColor.RED + text);
    }

    public static void info(CommandSender to, String text) {
        to.sendMessage(ChatColor.YELLOW + text);
    }

    public static void hint(CommandSender to, String text) {
        to.sendMessage(ChatColor.GRAY + text);
    }

    public static void success(CommandSender to, String text) {
        to.sendMessage(ChatColor.GREEN + text);
    }
}
