package com.fx.srp.util;

import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.ComponentBuilder;
import net.md_5.bungee.api.chat.HoverEvent;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.ChatColor;

/** Chat text that runs a command when clicked. */
public final class Buttons {

    private Buttons() {
    }

    /** A button whose tooltip shows the hint above the command it runs. */
    public static TextComponent of(String label, String command, String hint) {
        TextComponent button = new TextComponent(label);
        button.setClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command));
        button.setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                new ComponentBuilder(hint + "\n" + ChatColor.GRAY + command).create()));
        return button;
    }
}
