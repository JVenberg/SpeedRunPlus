package com.fx.srp.party;

import org.bukkit.scheduler.BukkitTask;

import java.util.UUID;

/** A request waiting for an answer: its sender, when it was sent, and its expiry. */
public final class Invite {

    private final UUID from;
    private final long sentAtMs;
    private final BukkitTask expiry;

    Invite(UUID from, long sentAtMs, BukkitTask expiry) {
        this.from = from;
        this.sentAtMs = sentAtMs;
        this.expiry = expiry;
    }

    public UUID getFrom() {
        return from;
    }

    public long getSentAtMs() {
        return sentAtMs;
    }

    public boolean isFrom(UUID player) {
        return from.equals(player);
    }

    void cancelExpiry() {
        expiry.cancel();
    }
}
