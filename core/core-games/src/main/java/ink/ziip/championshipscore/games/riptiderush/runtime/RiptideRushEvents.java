package ink.ziip.championshipscore.games.riptiderush.runtime;

import ink.ziip.championshipscore.games.riptiderush.course.RiptideCourseGenerator;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorStateService;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;

public final class RiptideRushEvents {
    private final RiptideRushSession session;

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onAcceptedMathMovement(PlayerMoveEvent event) {
        if (event.getTo() == null || session.slot().notAreaPlayer(event.getPlayer())) return;
        session.recordMathMovement(event.getPlayer(), event.getFrom(), event.getTo());
    }

    public RiptideRushEvents(RiptideRushSession session) {
        this.session = session;
    }

    public void handleRoutedPlayerMoveLow(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (session.slot().notAreaPlayer(player)
                || session.slot().isIntroductionPhase()
                || event.getTo() == null) return;
        GameStageEnum stage = session.stage();
        if (stage == GameStageEnum.PREPARATION
                && RiptideCourseGenerator.isGenerating(player.getWorld())) return;
        if (stage == GameStageEnum.PREPARATION || stage == GameStageEnum.COUNTDOWN) {
            if (session.slot().notInArea(event.getTo())) session.teleportPlayerToSpawnPoint(player);
            return;
        }
        if (stage != GameStageEnum.PROGRESS) return;
        if (session.isEliminated(player.getUniqueId())) return;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player && activeParticipant(player))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onFood(FoodLevelChangeEvent event) {
        if (event.getEntity() instanceof Player player && activeParticipant(player))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrop(PlayerDropItemEvent event) {
        if (activeParticipant(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onBreak(BlockBreakEvent event) {
        if (activeParticipant(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlace(BlockPlaceEvent event) {
        if (activeParticipant(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteract(PlayerInteractEvent event) {
        if (activeParticipant(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInventoryClick(InventoryClickEvent event) {
        if (event.getWhoClicked() instanceof Player player
                && (session.isColorFloorParticipant(player)
                        // The boots are all that teammates can see of each other.
                        || event.getSlotType() == InventoryType.SlotType.ARMOR
                                && activeParticipant(player))) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (event.getWhoClicked() instanceof Player player
                && session.isColorFloorParticipant(player)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onSwapHands(PlayerSwapHandItemsEvent event) {
        if (session.isColorFloorParticipant(event.getPlayer())) event.setCancelled(true);
    }

    private boolean activeParticipant(Player player) {
        return !session.slot().notAreaPlayer(player)
                && session.stage() != GameStageEnum.WAITING
                && !SpectatorStateService.isSpectatorMode(player.getGameMode());
    }
}
