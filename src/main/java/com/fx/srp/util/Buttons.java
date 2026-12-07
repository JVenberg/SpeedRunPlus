package com.fx.srp.util;

import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.ComponentBuilder;
import net.md_5.bungee.api.chat.HoverEvent;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.ChatColor;

/** Chat text that runs a command, or copies a value, when clicked. */
public final class Buttons {

    private Buttons() {
    }

    /** A button whose tooltip shows the command it runs. */
    public static TextComponent of(String label, String command) {
        return clickable(label, new ClickEvent(ClickEvent.Action.RUN_COMMAND, command), command);
    }

    /** A button whose tooltip shows the hint above the command it runs. */
    public static TextComponent of(String label, String command, String hint) {
        return clickable(label, new ClickEvent(ClickEvent.Action.RUN_COMMAND, command),
                hint + "\n" + ChatColor.GRAY + command);
    }

    /** Text that copies the value to the clipboard when clicked. */
    public static TextComponent copyable(String label, String value) {
        return clickable(label, new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, value), "Click to copy");
    }

    private static TextComponent clickable(String label, ClickEvent click, String hover) {
        TextComponent text = new TextComponent(label);
        text.setClickEvent(click);
        text.setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, new ComponentBuilder(hover).create()));
        return text;
    }
}
