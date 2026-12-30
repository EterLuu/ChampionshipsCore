package ink.ziip.championshipscore.platform.bukkit.minehunt.mechanics;

import ink.ziip.championshipscore.platform.bukkit.minehunt.MineHuntMatch;
import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.protocol.minehunt.MineHuntSettings;

import org.bukkit.*;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.EnderDragon;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/** Bound only for the life of this generation's match. */
public final class MineHuntEvents implements Listener {
    private final MineHuntMatch match;
    private final Map<UUID, Inventory> chests = new ConcurrentHashMap<>();

    private final PlatformScheduler scheduler;

    public MineHuntEvents(MineHuntMatch match, PlatformScheduler scheduler) {
        this.scheduler = scheduler;
        this.match = match;
    }

    private boolean participant(Player player) {
        return match.current()
                && match.worlds().contains(player.getWorld())
                && match.audience(player.getUniqueId());
    }

    private boolean held(Player player) {
        UUID id = player.getUniqueId();
        return participant(player) && match.alive(id) && (!match.running() || match.frozen(id));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void movement(PlayerMoveEvent event) {
        if (event.hasChangedPosition() && held(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void mine(BlockBreakEvent event) {
        if (match.restricted(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void place(BlockPlaceEvent event) {
        if (match.restricted(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void interact(PlayerInteractEntityEvent event) {
        var player = event.getPlayer();
        if (match.restricted(player)
                || participant(player)
                        && match.boundCompass(player.getInventory().getItem(event.getHand())))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void interactAt(PlayerInteractAtEntityEvent event) {
        interact(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void hunger(FoodLevelChangeEvent event) {
        if (event.getEntity() instanceof Player p && held(p)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void pickup(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player p && match.restricted(p)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void enterPortal(EntityPortalEnterEvent event) {
        if (event.getEntity() instanceof Player p && held(p)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void mount(EntityMountEvent event) {
        if (event.getEntity() instanceof Player p && match.restricted(p)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void shoot(ProjectileLaunchEvent event) {
        if (event.getEntity().getShooter() instanceof Player p && match.restricted(p))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void damage(EntityDamageEvent event) {
        if (!match.current() || !match.worlds().contains(event.getEntity().getWorld())) return;
        var cause = event.getDamageSource().getCausingEntity();
        if (cause instanceof Player attacker) {
            var id = attacker.getUniqueId();
            if (!match.canAttack(id)) {
                event.setCancelled(true);
                return;
            }
            if (event.getEntity() instanceof Player target
                    && !id.equals(target.getUniqueId())
                    && match.rules().runners().contains(id)
                            == match.rules().runners().contains(target.getUniqueId())) {
                event.setCancelled(true);
                return;
            }
        }
        if (!(event.getEntity() instanceof Player victim)) return;
        if (!match.playing(victim) || match.frozen(victim.getUniqueId())) {
            event.setCancelled(true);
            return;
        }
        var s = match.rules().settings();
        var factor =
                damageFactor(
                        s,
                        event.getDamageSource().getDamageType() == DamageType.BAD_RESPAWN_POINT,
                        event.getCause() == EntityDamageEvent.DamageCause.LAVA);
        if (factor != 1) event.setDamage(event.getDamage() * factor);
    }

    static double damageFactor(MineHuntSettings s, boolean bedOrAnchor, boolean lava) {
        return bedOrAnchor ? s.bedExplosionMultiplier() : lava ? s.lavaDamageMultiplier() : 1;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void barter(PiglinBarterEvent event) {
        if (!match.running() || event.getEntity().getWorld() != match.worlds().nether()) return;
        if (event.getOutcome().stream().anyMatch(item -> item.getType() == Material.ENDER_PEARL))
            return;
        var rng = ThreadLocalRandom.current();
        if (rng.nextDouble() < match.rules().settings().piglinPearlChance()) {
            event.getOutcome().clear();
            event.getOutcome().add(new ItemStack(Material.ENDER_PEARL, rng.nextInt(2, 5)));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void dragon(EntityDeathEvent event) {
        if (!(event.getEntity() instanceof EnderDragon dragon)
                || dragon.getWorld() != match.worlds().end()) return;
        var battle = dragon.getDragonBattle();
        var active = battle == null ? null : battle.getEnderDragon();
        if (active == null
                || active == dragon
                || Bukkit.isOwnedByCurrentRegion(active)
                        && active.getUniqueId().equals(dragon.getUniqueId())) match.dragon();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void advancement(PlayerAdvancementDoneEvent event) {
        if (event.getAdvancement()
                .getKey()
                .equals(NamespacedKey.minecraft("story/follow_ender_eye")))
            match.announceStronghold(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void drops(PlayerDeathEvent event) {
        if (participant(event.getPlayer())) event.getDrops().removeIf(match::boundCompass);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void died(PlayerDeathEvent event) {
        Player victim = event.getPlayer();
        if (!match.playing(victim)) return;
        var killer = victim.getKiller();
        match.death(victim.getUniqueId(), killer == null ? null : killer.getUniqueId());
        match.respawnIfDead(victim);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void respawn(PlayerRespawnEvent event) {
        var p = event.getPlayer();
        var id = p.getUniqueId();
        if (!match.running()
                || !match.audience(id)
                || !match.alive(id)
                || !match.rules().hunters().contains(id)
                || event.getRespawnReason() == PlayerRespawnEvent.RespawnReason.END_PORTAL) return;
        if (!(event.isBedSpawn() || event.isAnchorSpawn())
                || !match.worlds().contains(event.getRespawnLocation().getWorld()))
            event.setRespawnLocation(match.spawn(id));
        scheduler.runEntity(
                p,
                () -> {
                    if (match.connected(p)) match.point(p, false);
                });
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void quit(PlayerQuitEvent event) {
        match.disconnected(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void join(PlayerJoinEvent event) {
        match.reconnected(event.getPlayer());
    }

    // PlayerInteractEvent is initially cancelled for right-click-air; handle that path as well.
    @EventHandler(priority = EventPriority.HIGHEST)
    public void use(PlayerInteractEvent event) {
        Player p = event.getPlayer();
        if (!participant(p)) return;
        if (match.restricted(p)) {
            event.setCancelled(true);
            return;
        }
        if (!event.getAction().isRightClick()) return;
        if (match.boundCompass(event.getItem())) {
            event.setCancelled(true);
            match.point(p, true);
            return;
        }
        var block = event.getClickedBlock();
        if (block != null
                && Bukkit.isOwnedByCurrentRegion(block.getLocation())
                && block.getType() == Material.ENDER_CHEST) {
            boolean allowed = event.useInteractedBlock() != Event.Result.DENY;
            event.setCancelled(true);
            if (allowed && !block.getRelative(0, 1, 0).getType().isOccluding()) virtualChest(p);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void chest(InventoryOpenEvent event) {
        if (!(event.getPlayer() instanceof Player p) || !match.audience(p.getUniqueId())) return;
        if (event.getInventory().getHolder() instanceof MineHuntChest chest) {
            if (!chest.owner().equals(p.getUniqueId())
                    || !match.playing(p)
                    || chests.get(p.getUniqueId()) != chest.getInventory())
                event.setCancelled(true);
            return;
        }
        if (event.getInventory().getType() != InventoryType.ENDER_CHEST) return;
        event.setCancelled(true);
        if (match.playing(p) && !held(p)) virtualChest(p);
    }

    private void virtualChest(Player p) {
        scheduler.runEntity(
                p,
                () -> {
                    if (!match.connected(p) || !match.playing(p) || held(p) || p.isDead()) return;
                    var chest =
                            chests.computeIfAbsent(
                                    p.getUniqueId(), id -> new MineHuntChest(id).getInventory());
                    if (match.running()) p.openInventory(chest);
                });
    }

    public void clearChests(Plugin plugin, PlatformScheduler scheduler) {
        chests.forEach(
                (id, inv) -> {
                    var p = plugin.getServer().getPlayer(id);
                    if (p != null && plugin.isEnabled())
                        scheduler.runEntity(
                                p,
                                () -> {
                                    if (p.getOpenInventory().getTopInventory().equals(inv))
                                        p.closeInventory();
                                    inv.clear();
                                });
                });
        chests.clear();
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void click(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player p) || !participant(p)) return;
        if (match.restricted(p)) {
            event.setCancelled(true);
            return;
        }
        var top = event.getView().getTopInventory();
        int slot = event.getHotbarButton();
        boolean involved =
                match.boundCompass(event.getCurrentItem())
                        || match.boundCompass(event.getCursor())
                        || slot >= 0 && match.boundCompass(p.getInventory().getItem(slot))
                        || event.getClick() == ClickType.SWAP_OFFHAND
                                && match.boundCompass(p.getInventory().getItemInOffHand());
        if (involved
                && (isBundle(event.getCurrentItem())
                        || isBundle(event.getCursor())
                        || !allowedMove(
                                top.getType() == InventoryType.CRAFTING,
                                top.getSize(),
                                event.getRawSlot(),
                                event.getAction()))) event.setCancelled(true);
    }

    static boolean isBundle(ItemStack item) {
        return item != null && item.getType().name().endsWith("BUNDLE");
    }

    // In the survival view slots 0..4 craft, 5..8 equip armour and 45 is the offhand.
    static boolean personalSlot(boolean self, int size, int raw) {
        return self ? raw >= 9 && raw <= 45 : raw >= size && raw < size + 36;
    }

    static boolean allowedMove(boolean self, int size, int raw, InventoryAction action) {
        if (!personalSlot(self, size, raw)) return false;
        return switch (action) {
            case PICKUP_ALL,
                    PICKUP_SOME,
                    PICKUP_HALF,
                    PICKUP_ONE,
                    PLACE_ALL,
                    PLACE_ONE,
                    PLACE_SOME,
                    SWAP_WITH_CURSOR,
                    HOTBAR_SWAP,
                    HOTBAR_MOVE_AND_READD ->
                    true;
            case MOVE_TO_OTHER_INVENTORY -> self;
            default -> false;
        };
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void drag(InventoryDragEvent event) {
        if (!(event.getWhoClicked() instanceof Player p) || !participant(p)) return;
        if (match.restricted(p)) {
            event.setCancelled(true);
            return;
        }
        var top = event.getView().getTopInventory();
        if (match.boundCompass(event.getOldCursor())
                && event.getRawSlots().stream()
                        .anyMatch(
                                raw ->
                                        !personalSlot(
                                                top.getType() == InventoryType.CRAFTING,
                                                top.getSize(),
                                                raw))) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void drop(PlayerDropItemEvent event) {
        if (participant(event.getPlayer())
                && (match.restricted(event.getPlayer())
                        || match.boundCompass(event.getItemDrop().getItemStack())))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void craft(CraftItemEvent event) {
        if (event.getWhoClicked() instanceof Player p
                && participant(p)
                && Arrays.stream(event.getInventory().getMatrix()).anyMatch(match::boundCompass))
            event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void command(PlayerCommandPreprocessEvent event) {
        var p = event.getPlayer();
        if (match.audience(p.getUniqueId())
                && !p.hasPermission("cc.admin")
                && blocked(event.getMessage())) event.setCancelled(true);
    }

    static boolean blocked(String command) {
        var parts = command.trim().toLowerCase(Locale.ROOT).split("\\s+");
        boolean execute = false;
        for (int i = 0; i < parts.length; i++) {
            String token = parts[i];
            String name = token.substring(token.lastIndexOf(':') + 1).replaceFirst("^/+", "");
            if (i == 0) {
                execute = name.equals("execute");
                if (!execute) return name.equals("seed") || name.equals("locate");
            } else if (execute && (name.equals("seed") || name.equals("locate"))) return true;
        }
        return false;
    }
}
