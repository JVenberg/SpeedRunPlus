package com.fx.srp.party;

import com.fx.srp.core.Mode;
import com.fx.srp.util.Chat;
import com.fx.srp.util.Tasks;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/** Coop or battle requests, one per target, that expire unless answered. */
public final class Invites {

    private static final ChatColor YELLOW = ChatColor.YELLOW;
    private static final ChatColor GRAY = ChatColor.GRAY;
    private static final String NO_REQUEST = "You have no pending request!";

    private final Mode mode;
    private final long timeoutMs;
    private final boolean severalPerSender;
    private final Predicate<Player> inRun;
    private final Map<UUID, Invite> byTarget = new ConcurrentHashMap<>();

    public Invites(Mode mode, long timeoutMs, boolean severalPerSender, Predicate<Player> inRun) {
        this.mode = mode;
        this.timeoutMs = timeoutMs;
        this.severalPerSender = severalPerSender;
        this.inRun = inRun;
    }

    /** Sends a request unless the target is busy or the sender already waits. */
    public void send(Player sender, Player target) {
        if (refuses(sender, target)) return;
        String id = mode.id();
        sender.sendMessage(YELLOW + "You’ve sent a request to " + GRAY + target.getName() + YELLOW + "!");
        target.sendMessage(YELLOW + "You’ve been requested to a " + id + " run by "
                + GRAY + sender.getName() + YELLOW + "!");
        target.sendMessage(YELLOW + "Use " + GRAY + "/srp " + id + " accept" + YELLOW + ", or "
                + GRAY + "/srp " + id + " decline" + YELLOW + "!");

        UUID targetId = target.getUniqueId();
        BukkitTask expiry = Tasks.later(() -> {
            byTarget.remove(targetId);
            sender.sendMessage(YELLOW + "Your request to " + GRAY + target.getName() + " " + YELLOW + "has expired!");
            Chat.info(target, "The speedrun request has expired.");
        }, timeoutMs / 50L);
        byTarget.put(targetId, new Invite(sender.getUniqueId(), System.currentTimeMillis(), expiry));
    }

    private boolean refuses(Player sender, Player target) {
        UUID senderId = sender.getUniqueId();
        if (senderId.equals(target.getUniqueId())) {
            Chat.error(sender, "You cannot challenge yourself!");
        } else if (inRun.test(target)) {
            sender.sendMessage(GRAY + target.getName() + " " + YELLOW + " is already in a speedrun!");
        } else if (byTarget.containsKey(target.getUniqueId())) {
            sender.sendMessage(GRAY + target.getName() + " " + YELLOW + " already has a pending request!");
        } else if (!severalPerSender && byTarget.values().stream().anyMatch(invite -> invite.isFrom(senderId))) {
            Chat.info(sender, " You've already sent a request! Please wait.");
        } else {
            return false;
        }
        return true;
    }

    /** Turns down the request waiting for the target. */
    public void decline(Player target) {
        Invite invite = byTarget.remove(target.getUniqueId());
        if (invite == null) {
            Chat.info(target, NO_REQUEST);
            return;
        }
        invite.cancelExpiry();
        Chat.info(target, "You’ve decline the request!");
        Optional.ofNullable(Bukkit.getPlayer(invite.getFrom())).ifPresent(sender ->
                sender.sendMessage(GRAY + target.getName() + " " + YELLOW + "has declined your request!"));
    }

    /** Uses up the target's request and returns its sender if both are free. */
    public Optional<Player> take(Player target) {
        Invite invite = byTarget.remove(target.getUniqueId());
        if (invite == null) {
            Chat.info(target, NO_REQUEST);
            return Optional.empty();
        }
        if (inRun.test(target)) {
            Chat.error(target, "You are already in a speedrun!");
            return Optional.empty();
        }
        Player sender = Bukkit.getPlayer(invite.getFrom());
        if (sender == null || !sender.isOnline() || inRun.test(sender)) {
            Chat.info(target, "The other player is no longer available!");
            return Optional.empty();
        }
        invite.cancelExpiry();
        return Optional.of(sender);
    }

    /** The request waiting for the player to answer, if any. */
    public Optional<Invite> incoming(UUID target) {
        return Optional.ofNullable(byTarget.get(target));
    }

    /** The player's unanswered requests, by the player they were sent to. */
    public Map<UUID, Invite> outgoing(UUID sender) {
        Map<UUID, Invite> sent = new LinkedHashMap<>();
        byTarget.forEach((target, invite) -> {
            if (invite.isFrom(sender)) sent.put(target, invite);
        });
        return sent;
    }

    /** Whole seconds until the request expires, rounded up. */
    public long secondsLeft(Invite invite) {
        long left = invite.getSentAtMs() + timeoutMs - System.currentTimeMillis();
        return Math.max(0L, (left + 999L) / 1000L);
    }
}
