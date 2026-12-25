package ink.ziip.championshipscore.games.buildmart.runtime;

import com.destroystokyo.paper.event.player.PlayerElytraBoostEvent;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.event.EventScope;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.buildmart.config.BuildMartConfig;
import ink.ziip.championshipscore.games.buildmart.mechanics.BuildMartCopperPolicy;
import ink.ziip.championshipscore.platform.bukkit.scheduler.ServerTickClock;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.*;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockFormEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-instance Build Mart listener for portals, build-zone flight, block protection, submissions,
 * and player lifecycle events.
 */
public class BuildMartEvents {
    private final Map<UUID, Long> lastInventoryFullNoticeAt = new ConcurrentHashMap<>();

    private final BuildMartSession session;

    /** Last portal trigger time per player, to debounce the base↔hub teleports. */
    private final Map<UUID, Long> lastPortal = new ConcurrentHashMap<>();

    protected ChampionshipTeam teamOf(Player player) {
        return session.slot().plugin().getTeamManager().getTeamByPlayer(player);
    }

    private boolean running() {
        return session != null && session.stage() == GameStageEnum.PROGRESS;
    }

    /**
     * Copper is a stable building material in Build Mart and never advances through oxidation
     * stages.
     */
    public void onCopperOxidation(BlockFormEvent event) {
        if (session == null
                || !event.getBlock().getWorld().getName().equals(session.slot().getWorldName())) {
            return;
        }
        if (BuildMartCopperPolicy.isForwardOxidation(
                event.getBlock().getType(), event.getNewState().getType())) {
            event.setCancelled(true);
        }
    }

    public void onFoodLevelChange(FoodLevelChangeEvent event) {
        if (event.getEntity() instanceof Player player
                && session != null
                && !session.slot().notAreaPlayer(player)
                && event.getFoodLevel() < player.getFoodLevel()) {
            event.setCancelled(true);
        }
    }

    public void onMovementDamage(EntityDamageEvent event) {
        if ((event.getCause() == EntityDamageEvent.DamageCause.FALL
                        || event.getCause() == EntityDamageEvent.DamageCause.FLY_INTO_WALL)
                && event.getEntity() instanceof Player player
                && session != null
                && !session.slot().notAreaPlayer(player)) {
            event.setCancelled(true);
        }
    }

    private boolean boundaryActive() {
        if (session == null || session.slot().isIntroductionPhase()) return false;
        GameStageEnum stage = session.stage();
        return stage == GameStageEnum.PREPARATION
                || stage == GameStageEnum.COUNTDOWN
                || stage == GameStageEnum.PROGRESS;
    }

    public void handleRoutedPlayerMoveNormal(PlayerMoveEvent event) {
        boolean gameRunning = running();
        if (!gameRunning && !boundaryActive()) return;
        Location to = event.getTo();
        Location from = event.getFrom();
        if (to == null) return;
        // Only act once per block step to keep this off the hot path of every sub-pixel move.
        if (to.getWorld() != null
                && to.getWorld().equals(from.getWorld())
                && to.getBlockX() == from.getBlockX()
                && to.getBlockY() == from.getBlockY()
                && to.getBlockZ() == from.getBlockZ()) return;

        Player player = event.getPlayer();
        if (session.slot().notAreaPlayer(player)) return;
        BuildMartConfig config = session.slot().getGameConfig();

        // Vanilla Nether portals wait for the portal animation before firing PlayerPortalEvent.
        // Build
        // Mart portals are local routes, so enter them immediately when the player's destination
        // block
        // is one of the configured hub/base portals. The PlayerPortalEvent handler below remains as
        // a
        // fallback for portal activation that does not produce a movement step.
        if (isBuildMartPortal(player, to) && routePortal(player, to, event)) return;

        // The playable space is the disjoint hub/base union. Returning to the hub keeps players
        // from
        // escaping through the gaps between the separated team bases.
        if (to.getWorld() == null
                || !to.getWorld().getName().equals(session.slot().getWorldName())
                || !session.inside(to)) {
            Location hub = config.getHubPortalPoint();
            if (hub != null) {
                event.setTo(hub);
                applyFlight(player, config, hub);
            }
            return;
        }

        // Formal preparation uses the same boundary but remains otherwise passive until the live
        // round.
        if (!gameRunning) return;

        // ── flight rule: fly in the build area, no fly in the hub
        // ──────────────────────────────────
        applyFlight(player, config, to);
    }

    /** Build Mart owns participant portal routing; vanilla destination lookup must never run. */
    public void onPlayerPortal(PlayerPortalEvent event) {
        Player player = event.getPlayer();
        if (!portalActive(player) || !isBuildMartPortal(player, event.getFrom())) return;
        event.setCancelled(true);
        routePortal(player, event.getFrom(), null);
    }

    private boolean portalActive(Player player) {
        return session != null
                && (running() || boundaryActive())
                && !session.slot().notAreaPlayer(player);
    }

    /**
     * Only real Nether portal blocks in the player's own base or the shared hub participate. The
     * two configured points are landing locations, so admins never need separate outbound/inbound
     * spawns.
     */
    private boolean isBuildMartPortal(Player player, Location location) {
        if (location == null || location.getBlock().getType() != Material.NETHER_PORTAL)
            return false;
        BuildMartConfig config = session.slot().getGameConfig();
        ChampionshipTeam team = teamOf(player);
        Integer seat = team == null ? null : session.seatOf(team);
        return config.isInHub(location) || seat != null && config.isInBase(location, seat);
    }

    /** Routes a portal entry and returns whether a destination was actually triggered. */
    private boolean routePortal(Player player, Location from, PlayerMoveEvent moveEvent) {
        BuildMartConfig config = session.slot().getGameConfig();
        ChampionshipTeam team = teamOf(player);
        Integer seat = team == null ? null : session.seatOf(team);
        BuildMartBase base = seat == null ? null : session.cachedBaseForSeat(seat);
        if (base == null || onCooldown(player)) return false;

        if (config.isInBase(from, seat)) {
            Location target = config.getHubPortalPoint();
            if (target == null) return false;
            if (moveEvent != null) moveEvent.setTo(target);
            triggerPortal(player, target);
            return true;
        }
        if (config.isInHub(from)) {
            Location target = session.playerBaseSpawn(player.getUniqueId());
            if (target == null) return false;
            if (moveEvent != null) moveEvent.setTo(target);
            triggerPortal(player, target);
            return true;
        }
        return false;
    }

    public void onElytraBoost(PlayerElytraBoostEvent event) {
        Player player = event.getPlayer();
        if (running() && session.isGameplayParticipant(player)) {
            session.slot()
                    .plugin()
                    .getMovementAuthority()
                    .grantTemporaryFlightExemption(player, 50);
        }
    }

    void applyFlight(Player player, BuildMartConfig config, Location to) {
        if (session.slot().isManagedSpectator(player) || player.getGameMode() == GameMode.CREATIVE)
            return;
        var team = teamOf(player);
        Integer seat = team == null ? null : session.seatOf(team);
        if (seat == null
                || !config.isInBase(to, seat)
                || config.isInHub(to)
                || config.isInJumpPadFlightPath(to)) {
            if (player.getAllowFlight()) {
                player.setFlying(false);
                player.setAllowFlight(false);
            }
        } else if (!player.getAllowFlight()) {
            session.slot()
                    .plugin()
                    .getMovementAuthority()
                    .grantTemporaryFlightExemption(player, 20);
            player.setAllowFlight(true);
        }
    }

    private boolean onCooldown(Player player) {
        Long last = lastPortal.get(player.getUniqueId());
        long cd = session.slot().getGameConfig().getPortalCooldownMillis();
        return last != null && ServerTickClock.currentTick() - last < Math.ceilDiv(cd, 50L);
    }

    private void triggerPortal(Player player, Location target) {
        long generation = session.slot().captureGameGeneration();
        lastPortal.put(player.getUniqueId(), ServerTickClock.currentTick());
        long cooldownMillis =
                Math.max(50L, session.slot().getGameConfig().getPortalCooldownMillis());
        player.setPortalCooldown((int) Math.min(Integer.MAX_VALUE, (cooldownMillis + 49L) / 50L));
        player.teleport(target);
        if (!session.slot().isCurrentParticipantConnection(generation, player)) return;
        // Re-evaluate flight at the destination on the next tick (after the teleport settles).
        session.slot()
                .scheduleGameplayAction(
                        player,
                        () ->
                                applyFlight(
                                        player,
                                        session.slot().getGameConfig(),
                                        player.getLocation()),
                        1L);
    }

    // ── physical submit buttons ────────────────────────────────────────────────────────────────

    /**
     * Right-clicking a team's submit button commits that plot. Normal plots submit on the first
     * click; the golden plot needs a confirming second click (handled in the area). The interact is
     * cancelled so the button neither fires redstone nor consumes a held block.
     */
    public void onSubmitButton(PlayerInteractEvent event) {
        if (!running()) return;
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Block clicked = event.getClickedBlock();
        if (clicked == null) return;
        Player player = event.getPlayer();
        if (session.slot().notAreaPlayer(player)) return;
        ChampionshipTeam team = teamOf(player);
        if (team == null) return;
        String slotId = session.submitSlotIdAt(team, clicked.getLocation());
        if (slotId == null) return;
        event.setCancelled(true);
        if (event.getHand() == EquipmentSlot.HAND) session.handleSubmitClick(player, slotId);
    }

    /**
     * Allows work blocks in a team's base while restricting structural controls outside build
     * volumes.
     */
    public void onBaseBlockInteract(PlayerInteractEvent event) {
        if (!running()
                || event.getAction() != Action.RIGHT_CLICK_BLOCK
                        && event.getAction() != Action.PHYSICAL) return;
        Player player = event.getPlayer();
        if (session.slot().notAreaPlayer(player)) return;
        Block clicked = event.getClickedBlock();
        if (clicked == null || !isAnyTeamBase(clicked.getLocation())) return;
        ChampionshipTeam team = teamOf(player);
        if (team == null || !isOwnTeamBase(team, clicked.getLocation())) {
            denyInteraction(event);
            return;
        }
        if (session.isBuildZoneBlock(
                team, clicked.getWorld(), clicked.getX(), clicked.getY(), clicked.getZ())) return;

        Material type = clicked.getType();
        boolean restricted =
                event.getAction() == Action.PHYSICAL
                        ? Tag.PRESSURE_PLATES.isTagged(type)
                        : isRestrictedBaseControl(type);
        if (restricted) denyInteraction(event);
    }

    private boolean isOwnTeamBase(ChampionshipTeam team, Location location) {
        Integer seat = session.seatOf(team);
        return seat != null && session.slot().getGameConfig().isInBase(location, seat);
    }

    private static boolean isRestrictedBaseControl(Material type) {
        return Tag.DOORS.isTagged(type)
                || Tag.TRAPDOORS.isTagged(type)
                || Tag.FENCE_GATES.isTagged(type)
                || Tag.BUTTONS.isTagged(type)
                || Tag.PRESSURE_PLATES.isTagged(type)
                || type == Material.LEVER;
    }

    private static void denyInteraction(PlayerInteractEvent event) {
        event.setCancelled(true);
        event.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
        event.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
    }

    private boolean isAnyTeamBase(Location location) {
        BuildMartConfig config = session.slot().getGameConfig();
        for (int seat = 0; seat < session.teams().size(); seat++) {
            if (config.isInBase(location, seat)) return true;
        }
        return false;
    }

    // ── build zone protection + validation ──────────────────────────────────────────────────────

    /**
     * No placement in the hub. Builds are not auto-validated on placement; players commit a plot
     * explicitly via the physical submit buttons (see {@link BuildMartSession#submitSlot}).
     */
    public void onPlace(BlockPlaceEvent event) {
        if (protectedReference(event.getBlock())
                || event instanceof BlockMultiPlaceEvent multi
                        && multi.getReplacedBlockStates().stream()
                                .anyMatch(state -> protectedReference(state.getBlock()))) {
            event.setCancelled(true);
            return;
        }
        if (!running()) return;
        Player player = event.getPlayer();
        if (session.slot().notAreaPlayer(player)) return;
        ChampionshipTeam team = teamOf(player);
        if (!canBuild(team, event.getBlock())
                || event instanceof BlockMultiPlaceEvent multi
                        && multi.getReplacedBlockStates().stream()
                                .anyMatch(state -> !canBuild(team, state.getBlock()))) {
            event.setCancelled(true);
        }
    }

    /**
     * Allows breaks only in material/build plots, protects reference builds and submit buttons, and
     * routes allowed survival drops straight into the breaker's inventory. A full inventory does
     * not create a world drop.
     */
    public void onBreak(BlockBreakEvent event) {
        if (event.isCancelled()) return;
        if (protectedReference(event.getBlock())) {
            event.setCancelled(true);
            return;
        }
        if (!running()) return;
        Player player = event.getPlayer();
        if (session.slot().notAreaPlayer(player)) return;
        Block block = event.getBlock();
        if (session.isSubmitButtonBlock(
                block.getWorld(), block.getX(), block.getY(), block.getZ())) {
            event.setCancelled(true);
            return;
        }
        if (session.isProtectedReferenceBlock(
                block.getWorld(), block.getX(), block.getY(), block.getZ())) {
            event.setCancelled(true);
            return;
        }
        ChampionshipTeam team = teamOf(player);
        if (!session.isMaterialZoneBlock(block.getWorld(), block.getX(), block.getY(), block.getZ())
                && (team == null
                        || !session.isBuildZoneBlock(
                                team,
                                block.getWorld(),
                                block.getX(),
                                block.getY(),
                                block.getZ()))) {
            event.setCancelled(true);
            return;
        }
        // Creative admins keep vanilla break behaviour; participants run SURVIVAL during a round.
        if (player.getGameMode() == GameMode.CREATIVE) return;
        // Suppress the vanilla ground drop and give the broken block's drops directly to the
        // breaker.
        event.setDropItems(false);
        Collection<ItemStack> drops =
                block.getDrops(player.getInventory().getItemInMainHand(), player);
        boolean overflowed = false;
        for (ItemStack drop : drops) {
            if (!player.getInventory().addItem(drop).isEmpty()) overflowed = true;
        }
        if (overflowed) {
            long now = ServerTickClock.currentTick();
            Long last = lastInventoryFullNoticeAt.get(player.getUniqueId());
            if (last == null || now - last >= 40L) {
                lastInventoryFullNoticeAt.put(player.getUniqueId(), now);
                CoreMessages.sendActionBar(
                        player, MessageConfig.codeText("games.BuildMart.inventory-full"));
                player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.55F, 0.75F);
            }
        }
    }

    public void onMaterialBreak(BlockBreakEvent event) {
        if (!event.isCancelled()) recordMaterialHarvest(event.getPlayer(), event.getBlock());
    }

    public void onMaterialBucketFill(PlayerBucketFillEvent event) {
        if (!event.isCancelled()) recordMaterialHarvest(event.getPlayer(), event.getBlock());
    }

    private void recordMaterialHarvest(Player player, Block block) {
        if (running() && !session.slot().notAreaPlayer(player)) session.onMaterialHarvest(block);
    }

    private boolean protectionActive() {
        return session != null && (running() || session.stage() == GameStageEnum.COUNTDOWN);
    }

    private boolean protectedReference(Block block) {
        return block != null
                && protectionActive()
                && session.isProtectedReferenceBlock(
                        block.getWorld(), block.getX(), block.getY(), block.getZ());
    }

    private boolean inArena(Block block) {
        return protectionActive() && !session.slot().notInArea(block.getLocation());
    }

    private boolean canBuild(ChampionshipTeam team, Block block) {
        return team != null
                && !protectedReference(block)
                && session.isBuildZoneBlock(
                        team, block.getWorld(), block.getX(), block.getY(), block.getZ());
    }

    /** Includes tools, containers, physical actions and the shared hub display, for either hand. */
    public void onReferenceInteract(PlayerInteractEvent event) {
        if (protectedReference(event.getClickedBlock())) denyInteraction(event);
    }

    public void onBucketEmpty(PlayerBucketEmptyEvent event) {
        Block target = event.getBlock();
        if (protectedReference(target)) {
            event.setCancelled(true);
            return;
        }
        if (running()
                && !session.slot().notAreaPlayer(event.getPlayer())
                && !canBuild(teamOf(event.getPlayer()), target)) event.setCancelled(true);
    }

    public void onBucketFill(PlayerBucketFillEvent event) {
        Block target = event.getBlock();
        if (protectedReference(target)) {
            event.setCancelled(true);
            return;
        }
        if (running()
                && !session.slot().notAreaPlayer(event.getPlayer())
                && !canBuild(teamOf(event.getPlayer()), target)
                && !session.isMaterialZoneBlock(
                        target.getWorld(), target.getX(), target.getY(), target.getZ()))
            event.setCancelled(true);
    }

    private boolean deniedTransfer(Block from, Block to) {
        return protectedReference(from)
                || protectedReference(to)
                || (inArena(from) || inArena(to)) && !session.allowsBlockTransfer(from, to);
    }

    public void onFluid(BlockFromToEvent event) {
        if (deniedTransfer(event.getBlock(), event.getToBlock())) event.setCancelled(true);
    }

    private boolean deniedPiston(
            Block piston,
            org.bukkit.block.BlockFace direction,
            java.util.List<Block> blocks,
            boolean retract) {
        org.bukkit.block.BlockFace facing =
                ((org.bukkit.block.data.Directional) piston.getBlockData()).getFacing();
        if (deniedTransfer(piston, piston.getRelative(facing))) return true;
        if (retract) direction = facing.getOppositeFace();
        for (Block block : blocks) {
            if (deniedTransfer(piston, block)
                    || deniedTransfer(block, block.getRelative(direction))) return true;
        }
        return false;
    }

    public void onPistonExtend(BlockPistonExtendEvent event) {
        if (deniedPiston(event.getBlock(), event.getDirection(), event.getBlocks(), false))
            event.setCancelled(true);
    }

    public void onPistonRetract(BlockPistonRetractEvent event) {
        if (deniedPiston(event.getBlock(), event.getDirection(), event.getBlocks(), true))
            event.setCancelled(true);
    }

    public void onReferencePhysics(BlockPhysicsEvent event) {
        if (protectedReference(event.getBlock())) event.setCancelled(true);
    }

    public void onReferenceGrow(BlockGrowEvent event) {
        if (protectedReference(event.getBlock())) event.setCancelled(true);
    }

    public void onReferenceSpread(BlockSpreadEvent event) {
        if (deniedTransfer(event.getSource(), event.getBlock())) event.setCancelled(true);
    }

    public void onReferenceForm(BlockFormEvent event) {
        if (protectedReference(event.getBlock())) event.setCancelled(true);
    }

    public void onReferenceFade(BlockFadeEvent event) {
        if (protectedReference(event.getBlock())) event.setCancelled(true);
    }

    public void onReferenceDecay(LeavesDecayEvent event) {
        if (protectedReference(event.getBlock())) event.setCancelled(true);
    }

    public void onReferenceBurn(BlockBurnEvent event) {
        if (protectedReference(event.getBlock())) event.setCancelled(true);
    }

    public void onReferenceIgnite(BlockIgniteEvent event) {
        if (protectedReference(event.getBlock())) event.setCancelled(true);
    }

    public void onReferenceEntityChange(EntityChangeBlockEvent event) {
        if (protectedReference(event.getBlock())) event.setCancelled(true);
    }

    public void onReferenceRedstone(BlockRedstoneEvent event) {
        if (protectedReference(event.getBlock())) event.setNewCurrent(event.getOldCurrent());
    }

    public void onEntityExplosion(EntityExplodeEvent event) {
        event.blockList().removeIf(this::protectedReference);
    }

    public void onBlockExplosion(BlockExplodeEvent event) {
        event.blockList().removeIf(this::protectedReference);
    }

    /** No PvP / friendly fire in Build Mart: cancel any player-on-player damage. */
    public void onDamage(org.bukkit.event.entity.EntityDamageByEntityEvent event) {
        if (!running()) return;
        if (!(event.getEntity() instanceof Player victim) || session.slot().notAreaPlayer(victim))
            return;
        if (event.getDamager() instanceof Player) {
            event.setCancelled(true);
        } else if (event.getDamager() instanceof org.bukkit.entity.Projectile projectile
                && projectile.getShooter() instanceof Player) {
            event.setCancelled(true);
        }
    }

    public void clearCooldowns() {
        lastPortal.clear();
    }

    BuildMartEvents(BuildMartSession session) {
        this.session = session;
    }

    void open(EventScope events) {
        events.on(
                org.bukkit.event.player.PlayerChangedWorldEvent.class,
                EventPriority.MONITOR,
                false,
                e -> session.refreshMap(e.getPlayer()));
        events.on(BlockFormEvent.class, EventPriority.LOWEST, true, this::onCopperOxidation);
        events.on(FoodLevelChangeEvent.class, EventPriority.LOWEST, true, this::onFoodLevelChange);
        events.on(EntityDamageEvent.class, EventPriority.LOWEST, false, this::onMovementDamage);
        events.on(PlayerPortalEvent.class, EventPriority.LOWEST, true, this::onPlayerPortal);
        events.on(PlayerElytraBoostEvent.class, EventPriority.MONITOR, true, this::onElytraBoost);
        events.on(PlayerInteractEvent.class, EventPriority.NORMAL, false, this::onSubmitButton);
        events.on(PlayerInteractEvent.class, EventPriority.HIGH, true, this::onBaseBlockInteract);
        events.on(BlockPlaceEvent.class, EventPriority.NORMAL, true, this::onPlace);
        events.on(BlockBreakEvent.class, EventPriority.HIGHEST, true, this::onBreak);
        events.on(BlockBreakEvent.class, EventPriority.MONITOR, true, this::onMaterialBreak);
        events.on(
                PlayerBucketFillEvent.class,
                EventPriority.MONITOR,
                true,
                this::onMaterialBucketFill);
        events.on(
                PlayerInteractEvent.class, EventPriority.HIGHEST, false, this::onReferenceInteract);
        events.on(PlayerBucketEmptyEvent.class, EventPriority.NORMAL, true, this::onBucketEmpty);
        events.on(PlayerBucketFillEvent.class, EventPriority.NORMAL, true, this::onBucketFill);
        events.on(BlockFromToEvent.class, EventPriority.NORMAL, true, this::onFluid);
        events.on(BlockPistonExtendEvent.class, EventPriority.NORMAL, true, this::onPistonExtend);
        events.on(BlockPistonRetractEvent.class, EventPriority.NORMAL, true, this::onPistonRetract);
        events.on(BlockPhysicsEvent.class, EventPriority.NORMAL, true, this::onReferencePhysics);
        events.on(BlockGrowEvent.class, EventPriority.NORMAL, true, this::onReferenceGrow);
        events.on(BlockSpreadEvent.class, EventPriority.NORMAL, true, this::onReferenceSpread);
        events.on(BlockFormEvent.class, EventPriority.NORMAL, true, this::onReferenceForm);
        events.on(BlockFadeEvent.class, EventPriority.NORMAL, true, this::onReferenceFade);
        events.on(LeavesDecayEvent.class, EventPriority.NORMAL, true, this::onReferenceDecay);
        events.on(BlockBurnEvent.class, EventPriority.NORMAL, true, this::onReferenceBurn);
        events.on(BlockIgniteEvent.class, EventPriority.NORMAL, true, this::onReferenceIgnite);
        events.on(
                EntityChangeBlockEvent.class,
                EventPriority.NORMAL,
                true,
                this::onReferenceEntityChange);
        events.on(BlockRedstoneEvent.class, EventPriority.NORMAL, true, this::onReferenceRedstone);
        events.on(EntityExplodeEvent.class, EventPriority.NORMAL, true, this::onEntityExplosion);
        events.on(BlockExplodeEvent.class, EventPriority.NORMAL, true, this::onBlockExplosion);
        events.on(
                org.bukkit.event.entity.EntityDamageByEntityEvent.class,
                EventPriority.LOW,
                true,
                this::onDamage);
        events.onMove(EventPriority.NORMAL, this::handleRoutedPlayerMoveNormal);
    }
}
