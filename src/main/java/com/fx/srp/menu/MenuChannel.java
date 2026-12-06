package com.fx.srp.menu;

import com.fx.srp.SpeedRunPlus;
import com.fx.srp.managers.GameManager;
import com.google.gson.JsonObject;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRegisterChannelEvent;
import org.bukkit.plugin.messaging.Messenger;
import org.bukkit.plugin.messaging.PluginMessageListener;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Plugin-message link to the SpeedRunPlus client mod's menu.
 *
 * <p>The client registers {@value #STATE} when it joins and sends {@value #QUERY} when its menu opens; the server
 * answers with a {@link MenuSnapshot}. Snapshots are also pushed whenever a player's snapshot changes, so an open menu
 * follows the game live. Players without the mod never register the channel and get nothing.</p>
 */
public class MenuChannel implements PluginMessageListener, Listener {

    public static final String STATE = "srp:state";
    public static final String QUERY = "srp:query";

    private static final long PUSH_INTERVAL_TICKS = 10L;

    private final SpeedRunPlus plugin;
    private final MenuSnapshot snapshot;
    private final Map<UUID, String> lastSent = new HashMap<>();

    public MenuChannel(SpeedRunPlus plugin, GameManager gameManager) {
        this.plugin = plugin;
        this.snapshot = new MenuSnapshot(gameManager);
    }

    /** Registers the channels, the listener and the push task. */
    public void register() {
        Messenger messenger = Bukkit.getMessenger();
        messenger.registerOutgoingPluginChannel(plugin, STATE);
        messenger.registerIncomingPluginChannel(plugin, QUERY, this);
        Bukkit.getPluginManager().registerEvents(this, plugin);
        Bukkit.getScheduler().runTaskTimer(plugin, this::pushChanges, PUSH_INTERVAL_TICKS, PUSH_INTERVAL_TICKS);
    }

    @Override
    public void onPluginMessageReceived(String channel, Player player, byte[] message) {
        if (QUERY.equals(channel)) onMainThread(() -> send(player, true));
    }

    @EventHandler
    public void onRegister(PlayerRegisterChannelEvent event) {
        if (STATE.equals(event.getChannel())) onMainThread(() -> send(event.getPlayer(), true));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        Player player = event.getPlayer();
        Bukkit.getScheduler().runTask(plugin, () -> send(player, false));
    }

    // Commands change other players' menus too, such as a reset vote or a party invite
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        if (event.getMessage().regionMatches(true, 0, "/srp", 0, 4)) Bukkit.getScheduler().runTask(plugin, this::pushChanges);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        lastSent.remove(event.getPlayer().getUniqueId());
    }

    private void pushChanges() {
        Bukkit.getOnlinePlayers().forEach(player -> send(player, false));
    }

    private void send(Player player, boolean always) {
        if (!player.isOnline() || !player.getListeningPluginChannels().contains(STATE)) return;
        JsonObject json = snapshot.build(player);
        String key = json.toString();
        if (!always && key.equals(lastSent.get(player.getUniqueId()))) return;
        lastSent.put(player.getUniqueId(), key);
        snapshot.addLiveFields(player, json);
        player.sendPluginMessage(plugin, STATE, json.toString().getBytes(StandardCharsets.UTF_8));
    }

    private void onMainThread(Runnable task) {
        if (Bukkit.isPrimaryThread()) task.run();
        else Bukkit.getScheduler().runTask(plugin, task);
    }
}
