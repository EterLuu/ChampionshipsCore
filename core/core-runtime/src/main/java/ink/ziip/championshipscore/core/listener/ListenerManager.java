package ink.ziip.championshipscore.core.listener;

import ink.ziip.championshipscore.core.BaseManager;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.platform.bukkit.world.portal.MultiWorldPortalRouter;

import org.bukkit.entity.Player;

public class ListenerManager extends BaseManager {
    private PlayerListener playerListener;
    private ProtectionListener protectionListener;
    private MultiWorldPortalRouter portals;
    private PublicChatMuteListener publicChatMuteListener;

    public ListenerManager(RuntimePlugin championshipsCore) {
        super(championshipsCore);
    }

    @Override
    public void load() {
        playerListener = new PlayerListener(plugin);
        protectionListener = new ProtectionListener(plugin);
        portals =
                new MultiWorldPortalRouter(
                        plugin,
                        false,
                        world -> plugin.getWorldManager().portalWorlds(world),
                        (entity, from, to) ->
                                plugin.getWorldManager().portalDeparture(entity, from, to));
        playerListener.register();
        playerListener.startChatSnapshots();
        protectionListener.register();

        publicChatMuteListener = new PublicChatMuteListener(plugin);
        publicChatMuteListener.register();
    }

    /** AuthMe can emit LoginEvent inside PlayerJoinEvent. Resume once both have returned. */
    public void onTestLoginConfirmed(Player player) {
        var owner = playerListener;
        if (owner == null) return;
        plugin.getServer()
                .getScheduler()
                .runTask(
                        plugin,
                        () -> {
                            if (owner == playerListener) owner.confirmTestLogin(player);
                        });
    }

    /** Publishes initial HUD lifecycle state once AuthBridge confirms an official Bot login. */
    public void onFormalBotLoginConfirmed(Player player) {
        var owner = playerListener;
        if (owner == null || player == null) return;
        try {
            player.getScheduler()
                    .run(
                            plugin,
                            ignored -> {
                                if (owner == playerListener && player.isOnline())
                                    owner.confirmFormalBotLogin(player);
                            },
                            null);
        } catch (RuntimeException fallback) {
            plugin.getServer()
                    .getScheduler()
                    .runTask(
                            plugin,
                            () -> {
                                if (owner == playerListener) owner.confirmFormalBotLogin(player);
                            });
        }
    }

    @Override
    public void unload() {
        if (publicChatMuteListener != null) {
            publicChatMuteListener.unRegister();
            publicChatMuteListener = null;
        }
        if (playerListener != null) {
            playerListener.detach();
            playerListener.unRegister();
            playerListener = null;
        }
        if (protectionListener != null) {
            protectionListener.unRegister();
            protectionListener = null;
        }
        if (portals != null) {
            portals.close();
            portals = null;
        }
    }
}
