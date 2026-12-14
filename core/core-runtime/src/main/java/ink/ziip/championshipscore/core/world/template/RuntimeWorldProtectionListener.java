package ink.ziip.championshipscore.core.world.template;

import ink.ziip.championshipscore.core.BaseListener;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.presence.ActorPresence.Role;
import ink.ziip.championshipscore.core.world.EphemeralWorldClone;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.hanging.*;
import org.bukkit.event.player.*;

import java.util.*;
import java.util.regex.Pattern;

public final class RuntimeWorldProtectionListener extends BaseListener {
    private static final Pattern EDIT =
            Pattern.compile(
                    "(?i)^/(?:/|(?:worldedit:|fawe:)?(?:we|worldedit|fawe)(?:\\s|$)|(?:worldedit|fawe):/)");
    private final Map<UUID, Long> warned = new HashMap<>();

    public RuntimeWorldProtectionListener(RuntimePlugin plugin) {
        super(plugin);
    }

    private void protect(Player player, Cancellable event) {
        if (player == null) return;
        String world = player.getWorld().getName();
        if (EphemeralWorldClone.edit(world)) return;
        if (!EphemeralWorldClone.runtime(world)) return;
        UUID id = player.getUniqueId();
        var actor = plugin.getGameManager().presence().presenceOf(id);
        var match = actor.activeMatch();
        if (actor.role() == Role.COMPETITOR_ALIVE
                && match != null
                && match.getGameStageEnum() == GameStageEnum.PROGRESS
                && match.eventWorlds().contains(world)
                && match.isGameplayParticipant(player)) return;
        event.setCancelled(true);
        long now = System.nanoTime();
        var last = warned.get(id);
        if (last == null || now - last >= 3_000_000_000L) {
            warned.put(id, now);
            player.sendMessage(MessageConfig.codeText("template-runtime.readonly-world-hint"));
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        warned.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onBreak(BlockBreakEvent event) {
        protect(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlace(BlockPlaceEvent event) {
        protect(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onEmpty(PlayerBucketEmptyEvent event) {
        protect(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onFill(PlayerBucketFillEvent event) {
        protect(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onHangingBreak(HangingBreakByEntityEvent event) {
        if (event.getRemover() instanceof Player player) protect(player, event);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onHangingPlace(HangingPlaceEvent event) {
        protect(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        if (EDIT.matcher(event.getMessage()).find()) protect(event.getPlayer(), event);
    }
}
