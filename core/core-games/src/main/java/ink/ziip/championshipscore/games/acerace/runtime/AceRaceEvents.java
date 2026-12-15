package ink.ziip.championshipscore.games.acerace.runtime;

import com.destroystokyo.paper.event.player.PlayerJumpEvent;

import ink.ziip.championshipscore.core.game.event.EventScope;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import io.papermc.paper.event.entity.EntityAttemptSpinAttackEvent;

import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerRiptideEvent;

record AceRaceEvents(AceRaceSession session) {
    void open(EventScope events) {
        events.on(PlayerJoinEvent.class, EventPriority.MONITOR, false, this::onPlayerJoin);
        events.on(EntityDamageEvent.class, EventPriority.LOWEST, false, this::onDamage);
        events.on(
                EntityDamageByEntityEvent.class,
                EventPriority.LOWEST,
                false,
                this::onDamageByEntity);
        events.on(FoodLevelChangeEvent.class, EventPriority.LOWEST, false, this::onFoodChange);
        events.on(BlockBreakEvent.class, EventPriority.LOWEST, false, this::onBlockBreak);
        events.on(BlockPlaceEvent.class, EventPriority.LOWEST, false, this::onBlockPlace);
        events.on(PlayerInteractEvent.class, EventPriority.LOWEST, false, this::onInteract);
    }

    void preparation(EventScope events) {
        events.onMove(EventPriority.LOW, this::move);
    }

    void progress(EventScope events) {
        events.on(PlayerJumpEvent.class, EventPriority.LOWEST, true, this::onPlayerJump);
        events.on(PlayerRiptideEvent.class, EventPriority.HIGHEST, true, this::onPlayerRiptide);
        events.on(
                EntityAttemptSpinAttackEvent.class,
                EventPriority.HIGHEST,
                true,
                this::onSpinAttackContact);
        events.onMove(EventPriority.LOW, session::handlePlayerMove);
    }

    private void move(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (session.slot().notAreaPlayer(player)) return;
        if (session.slot().isIntroductionPhase()) return;
        if (session.stage() == GameStageEnum.PREPARATION
                && session.slot().notInArea(player.getLocation())) {
            player.teleport(
                    session.slot()
                            .getPreparationTeleportLocation(
                                    session.slot().getGameConfig().getStartSpawnPoint()));
        }
    }

    private void onPlayerJump(PlayerJumpEvent event) {
        session.handlePlayerJump(event.getPlayer());
    }

    private void onPlayerJoin(PlayerJoinEvent event) {
        session.presentation().handleVisibilityJoin(event.getPlayer());
    }

    private void onDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player && !session.slot().notAreaPlayer(player)) {
            event.setCancelled(true);
        }
    }

    private void onDamageByEntity(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Player player && !session.slot().notAreaPlayer(player))
            event.setCancelled(true);
    }

    private void onFoodChange(FoodLevelChangeEvent event) {
        if (event.getEntity() instanceof Player player && !session.slot().notAreaPlayer(player))
            event.setCancelled(true);
    }

    private void onBlockBreak(BlockBreakEvent event) {
        if (!session.slot().notAreaPlayer(event.getPlayer())) event.setCancelled(true);
    }

    private void onBlockPlace(BlockPlaceEvent event) {
        if (!session.slot().notAreaPlayer(event.getPlayer())) event.setCancelled(true);
    }

    private void onInteract(PlayerInteractEvent event) {
        if (session.slot().notAreaPlayer(event.getPlayer())) return;
        Action action = event.getAction();
        if (action == Action.PHYSICAL) {
            event.setCancelled(true);
            return;
        }
        if (action == Action.RIGHT_CLICK_BLOCK) {
            // Protect buttons, containers, doors, etc. without cancelling use of the held item.
            event.setUseInteractedBlock(Event.Result.DENY);
        }
    }

    private void onPlayerRiptide(PlayerRiptideEvent event) {
        session.applyIntermediateRiptideBoost(event);
        session.handleRiptideStart(event.getPlayer());
    }

    /** Prevents a riptiding racer from attacking another player and losing momentum on contact. */
    private void onSpinAttackContact(EntityAttemptSpinAttackEvent event) {
        if (!(event.getEntity() instanceof Player player) || !(event.getTarget() instanceof Player))
            return;
        if (session.stage() == GameStageEnum.PROGRESS && !session.slot().notAreaPlayer(player)) {
            event.setCancelled(true);
            session.handleRiptideStart(player);
        }
    }
}
