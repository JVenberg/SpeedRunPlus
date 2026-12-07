package com.fx.srp.party;

import org.bukkit.entity.Player;

import java.util.Collection;
import java.util.UUID;

/** Told when coop parties change, so practice worlds can follow their players. */
public interface PartyListener {

    void onPartyJoined(UUID leader, Player joiner);

    /** A member left the party, or the game when {@code quitting}. */
    void onPartyLeft(UUID leader, Player member, boolean quitting);

    void onPartyDisbanded(UUID leader, Collection<UUID> members);
}
