package ink.ziip.championshipscore.core.listener;

import ink.ziip.championshipscore.core.BaseManager;
import ink.ziip.championshipscore.core.RuntimePlugin;

import org.bukkit.entity.Player;

public class ListenerManager extends BaseManager {
    private PlayerListener playerListener;
    private ProtectionListener protectionListener;
    private PortalGuardListener portalGuardListener;
    private PublicChatMuteListener publicChatMuteListener;

    public ListenerManager(RuntimePlugin championshipsCore) {
        super(championshipsCore);
    }

    @Override
    public void load() {
        playerListener = new PlayerListener(plugin);
        protectionListener = new ProtectionListener(plugin);
        portalGuardListener = new PortalGuardListener(plugin);
        playerListener.register();
        protectionListener.register();
        portalGuardListener.register();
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
        if (portalGuardListener != null) {
            portalGuardListener.unRegister();
            portalGuardListener = null;
        }
    }
}
