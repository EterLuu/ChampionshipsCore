package ink.ziip.championshipscore.games.prepare;

import ink.ziip.championshipscore.core.BaseListener;
import ink.ziip.championshipscore.core.ChampionshipPermissions;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.world.EphemeralWorldClone;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.hanging.*;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.*;
import org.bukkit.event.vehicle.*;

import java.util.regex.Pattern;

/** Sandbox writes are opt-in regardless of the visitor's vanilla game mode. */
final class StudioProtection extends BaseListener {
    private static final Pattern VISITOR_COMMAND =
            Pattern.compile(
                    "(?i)^/(?:[a-z0-9_.-]+:)?(?:(?:tp|teleport|tpa|tpaccept|spawn|home|back|gamemode|gm|gmc|gms|gma|gmsp|fly|msg|tell|w|r|help)(?:\\s.*)?|cc\\s+map(?:\\s+exit)?)\\s*$");
    private final PrepareSessionManager manager;

    StudioProtection(RuntimePlugin plugin, PrepareSessionManager manager) {
        super(plugin);
        this.manager = manager;
    }

    private boolean readOnly(Player player) {
        var world = player.getWorld();
        if (!EphemeralWorldClone.edit(world.getName())) return false;
        var session = manager.getSession(player);
        if (session == null) return manager.visits().builder(player) == null;
        return !player.hasPermission(ChampionshipPermissions.ADMIN)
                || !(session.getTarget() instanceof TemplateEditorTarget target)
                || !target.owns(world)
                || !manager.currentConnection(player, session);
    }

    private void protect(Player player, Cancellable event) {
        if (player != null && readOnly(player)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void command(PlayerCommandPreprocessEvent event) {
        var player = event.getPlayer();
        if (!readOnly(player) || VISITOR_COMMAND.matcher(event.getMessage()).matches()) return;
        event.setCancelled(true);
        player.sendMessage(LegacyText.component(MessageConfig.codeText("studio.visit.blocked")));
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void interact(PlayerInteractEvent event) {
        if (!readOnly(event.getPlayer())) return;
        event.setUseInteractedBlock(Event.Result.DENY);
        event.setUseItemInHand(Event.Result.DENY);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void place(BlockPlaceEvent event) {
        protect(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void destroy(BlockBreakEvent event) {
        protect(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void empty(PlayerBucketEmptyEvent event) {
        protect(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void fill(PlayerBucketFillEvent event) {
        protect(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void sign(SignChangeEvent event) {
        protect(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void form(EntityBlockFormEvent event) {
        if (event.getEntity() instanceof Player player) protect(player, event);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void change(EntityChangeBlockEvent event) {
        if (event.getEntity() instanceof Player player) protect(player, event);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void interactEntity(PlayerInteractEntityEvent event) {
        protect(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void interactAt(PlayerInteractAtEntityEvent event) {
        protect(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void armorStand(PlayerArmorStandManipulateEvent event) {
        protect(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void damage(EntityDamageByEntityEvent event) {
        if (event.getDamageSource().getCausingEntity() instanceof Player player)
            protect(player, event);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void launch(ProjectileLaunchEvent event) {
        if (event.getEntity().getShooter() instanceof Player player) protect(player, event);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void hangingBreak(HangingBreakByEntityEvent event) {
        if (event.getRemover() instanceof Player player) protect(player, event);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void hangingPlace(HangingPlaceEvent event) {
        protect(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void vehicleEnter(VehicleEnterEvent event) {
        if (event.getEntered() instanceof Player player) protect(player, event);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void vehicleDamage(VehicleDamageEvent event) {
        if (event.getAttacker() instanceof Player player) protect(player, event);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void open(InventoryOpenEvent event) {
        if (event.getPlayer() instanceof Player player
                && readOnly(player)
                && event.getInventory().getLocation() != null) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void drop(PlayerDropItemEvent event) {
        protect(event.getPlayer(), event);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void pickup(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player player) protect(player, event);
    }
}
