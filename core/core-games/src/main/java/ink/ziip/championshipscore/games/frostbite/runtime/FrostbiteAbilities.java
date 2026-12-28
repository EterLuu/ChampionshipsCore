package ink.ziip.championshipscore.games.frostbite.runtime;

import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.arena.GamePickup;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.frostbite.model.FrostbiteItem;
import ink.ziip.championshipscore.games.frostbite.presentation.FrostbiteItemPresentation;
import ink.ziip.championshipscore.platform.bukkit.hud.SoundCueProfile;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.platform.bukkit.world.generation.NearbyParticles;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.*;
import org.bukkit.block.data.type.Snow;
import org.bukkit.entity.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.*;
import org.bukkit.util.Vector;

import java.util.*;

final class FrostbiteAbilities {
    private final FrostbiteSession area;

    FrostbiteAbilities(FrostbiteSession area) {
        this.area = area;
    }

    private static final int AVALANCHE_ZONE_TICKS = 400;

    private static final int AVALANCHE_SLOWNESS_TICKS = 10;

    boolean has(Player p, FrostbiteItem item) {
        for (ItemStack s : p.getInventory().getStorageContents())
            if (area.item(s) == item) return true;
        return false;
    }

    private int itemCount(Player p) {
        int n = 0;
        for (ItemStack s : p.getInventory().getStorageContents()) if (area.item(s) != null) n++;
        return n;
    }

    void consume(Player p) {
        p.getInventory().setItemInMainHand(null);
    }

    void giveRandom(Player p, FrostbiteItem exclude) {
        if (itemCount(p) >= 2) return;
        List<FrostbiteItem> pool =
                Arrays.stream(FrostbiteItem.values())
                        .filter(
                                i ->
                                        i != exclude
                                                && i != FrostbiteItem.ICICLE
                                                && (exclude == null || i != FrostbiteItem.MYSTERY))
                        .toList();
        FrostbiteItem type = pool.get(area.random.nextInt(pool.size()));
        // Icicles cannot recursively generate themselves or boxes; regular pickups add them
        // separately.
        give(p, type);
    }

    private void give(Player p, FrostbiteItem type) {
        int slot = p.getInventory().getItem(0) == null ? 0 : 1;
        p.getInventory().setItem(slot, FrostbiteItemPresentation.create(type, area.itemKey));
        if (type == FrostbiteItem.BOW)
            p.getInventory().setItem(8, new ItemStack(Material.ARROW, 3));
        area.supplyHints.announce(
                p, LegacyText.component(FrostbiteItemPresentation.pickupHint(type)), area.tick);
        SoundCueProfile.step().play(p);
    }

    void use(Player p) {
        if (!area.acting(p) || area.useCooldown.getOrDefault(p.getUniqueId(), 0) > area.tick)
            return;
        FrostbiteItem type = area.item(p.getInventory().getItemInMainHand());
        if (type == null) return;
        if (type == FrostbiteItem.PHOENIX) {
            CoreMessages.sendActionBar(
                    p,
                    LegacyText.component(
                            MessageConfig.codeText("games.FrostbiteConquest.passive-item")));
            return;
        }
        if (type == FrostbiteItem.BOW || type == FrostbiteItem.AXE || type == FrostbiteItem.ICICLE)
            return;
        if ((type == FrostbiteItem.BLAZE
                        || type == FrostbiteItem.BEACON
                        || type == FrostbiteItem.FROST_TRAP)
                && !p.isOnGround()) {
            CoreMessages.sendActionBar(
                    p,
                    LegacyText.component(
                            MessageConfig.codeText("games.FrostbiteShowdown.ground-only")));
            return;
        }
        area.useCooldown.put(p.getUniqueId(), area.tick + 5);
        consume(p);
        switch (type) {
            case HOT_ROD -> {
                area.round.heat(p.getUniqueId(), area.tick + 70);
                area.updateHeatState(p);
                p.getWorld().playSound(p.getLocation(), Sound.ENTITY_BLAZE_SHOOT, 0.9f, 0.8f);
            }
            case SPEED -> {
                p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 240, 2, true, false));
                p.playSound(p.getLocation(), Sound.ENTITY_PHANTOM_FLAP, 0.8f, 1.4f);
            }
            case INVIS -> {
                p.addPotionEffect(
                        new PotionEffect(PotionEffectType.INVISIBILITY, 200, 0, true, false));
                area.invisibleUntil.put(p.getUniqueId(), area.tick + 200);
                p.playSound(p.getLocation(), Sound.ENTITY_ILLUSIONER_CAST_SPELL, 0.8f, 1.25f);
            }
            case GLOW -> {
                p.playSound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.9f, 1.25f);
                area.opponents(p.getUniqueId(), p.getLocation(), 512).stream()
                        .min(
                                Comparator.comparingDouble(
                                        o -> o.getLocation().distanceSquared(p.getLocation())))
                        .ifPresent(
                                other ->
                                        other.addPotionEffect(
                                                new PotionEffect(
                                                        PotionEffectType.GLOWING,
                                                        160,
                                                        0,
                                                        true,
                                                        false)));
            }
            case BLAZE -> {
                place(p, type);
                p.getWorld().playSound(p.getLocation(), Sound.ITEM_FLINTANDSTEEL_USE, 0.9f, 1.0f);
            }
            case MYSTERY -> {
                giveRandom(p, FrostbiteItem.MYSTERY);
            }
            case BEACON, FROST_TRAP -> {
                createZone(
                        p.getUniqueId(),
                        type,
                        area.arena(p.getUniqueId()),
                        p.getLocation(),
                        type == FrostbiteItem.BEACON ? 160 : 120);
                p.getWorld()
                        .playSound(
                                p.getLocation(),
                                type == FrostbiteItem.BEACON
                                        ? Sound.BLOCK_BEACON_ACTIVATE
                                        : Sound.BLOCK_GLASS_PLACE,
                                0.8f,
                                1.1f);
            }
            case AVALANCHE -> launch(p, type, p.getLocation().getDirection().multiply(.8));
            case WHOABALL -> launch(p, type, p.getLocation().getDirection().multiply(1.4));
            case EXPLOSION -> {
                p.getWorld().playSound(p.getLocation(), Sound.ENTITY_GENERIC_EXPLODE, 0.6f, 1.25f);
                var particles = new NearbyParticles(p.getWorld(), p.getX(), p.getY(), p.getZ());
                particles.emit(Particle.EXPLOSION, 1, 2, .5, .3, .5, 0);
                particles.emit(Particle.SNOWFLAKE, 1, 45, 2.5, .6, 2.5, .05);
                for (Player enemy : area.opponents(p.getUniqueId(), p.getLocation(), 6))
                    area.freeze(p.getUniqueId(), enemy);
                area.round.selfFreeze(
                        p.getUniqueId(),
                        area.tick,
                        area.slot()
                                        .getGameConfig()
                                        .games()
                                        .frostbiteShowdown()
                                        .rules()
                                        .freezeSeconds()
                                * 20);
                area.clearCombat(p);
                area.applyFrozenState(p);
            }
            default -> {}
        }
    }

    private void launch(Player p, FrostbiteItem type, Vector velocity) {
        Snowball ball = p.launchProjectile(Snowball.class, velocity);
        area.shots.put(
                ball.getUniqueId(),
                new FrostbiteSession.Shot(
                        p.getUniqueId(), type, area.arena(p.getUniqueId()), area.tick + 100));
    }

    void shoot(EntityShootBowEvent e) {
        if (!(e.getEntity() instanceof Player p) || !area.participant(p)) return;
        if (!area.acting(p) || area.item(e.getBow()) != FrostbiteItem.BOW) {
            e.setCancelled(true);
            return;
        }
        area.shots.put(
                e.getProjectile().getUniqueId(),
                new FrostbiteSession.Shot(
                        p.getUniqueId(),
                        FrostbiteItem.BOW,
                        area.arena(p.getUniqueId()),
                        area.tick + 100));
        if (e.getProjectile() instanceof AbstractArrow arrow)
            arrow.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
        // The bow event runs before vanilla finishes consuming its arrow. Clearing the bow here
        // when the stack is at one causes that third projectile to be discarded on Paper.
        if (p.getInventory().getItem(8) == null || p.getInventory().getItem(8).getAmount() <= 1) {
            int bowSlot =
                    e.getHand() == org.bukkit.inventory.EquipmentSlot.OFF_HAND
                            ? 40
                            : p.getInventory().getHeldItemSlot();
            ItemStack firedBow = e.getBow().clone();
            area.slot()
                    .scheduleGameplayAction(
                            p,
                            () -> {
                                if (!area.acting(p)
                                        || !firedBow.isSimilar(p.getInventory().getItem(bowSlot)))
                                    return;
                                ItemStack arrows = p.getInventory().getItem(8);
                                if (arrows == null
                                        || arrows.getType() != Material.ARROW
                                        || arrows.getAmount() <= 0)
                                    p.getInventory().setItem(bowSlot, null);
                            },
                            1L);
        }
        area.reveal(p);
    }

    void hit(ProjectileHitEvent e) {
        FrostbiteSession.Shot shot = area.shots.remove(e.getEntity().getUniqueId());
        if (shot == null) return;
        e.setCancelled(true);
        Location l = e.getEntity().getLocation();
        e.getEntity().remove();
        if (area.stage() != GameStageEnum.PROGRESS
                || !area.ownerActive(shot.owner())
                || !area.isGameplayParticipant(shot.owner())
                || !area.slot().getGameConfig().contains(l, shot.arena())) return;
        switch (shot.item()) {
            case BOW -> {
                if (e.getHitEntity() instanceof Player p) area.freeze(shot.owner(), p);
            }
            case WHOABALL -> {
                new NearbyParticles(l).emit(Particle.SNOWFLAKE, 0, 100, 2.5, .5, 2.5, .05);
                for (Player p : area.opponents(shot.owner(), l, 5)) area.freeze(shot.owner(), p);
            }
            case AVALANCHE -> {
                Location ground =
                        e.getHitBlock() == null
                                ? l.clone()
                                : e.getHitBlock().getLocation().add(.5, 1, .5);
                if (e.getHitBlock() == null) {
                    ground.setX(Math.floor(ground.getX()) + .5);
                    ground.setY(Math.floor(ground.getY()));
                    ground.setZ(Math.floor(ground.getZ()) + .5);
                }
                createAvalancheCloud(shot.owner(), shot.arena(), ground);
            }
            default -> {}
        }
        new NearbyParticles(l).emit(Particle.SNOWFLAKE, 0, 15, .5, .5, .5, .02);
    }

    private void place(Player p, FrostbiteItem type) {
        if (type == FrostbiteItem.BLAZE) {
            FrostbiteSession.Prop old = camp(p.getUniqueId());
            if (old != null) remove(old);
        }
        Location location = p.getLocation();
        ArmorStand stand =
                location.getWorld()
                        .spawn(
                                location,
                                ArmorStand.class,
                                s -> {
                                    s.setVisible(false);
                                    s.setGravity(false);
                                    s.setSmall(true);
                                    s.setInvulnerable(false);
                                    s.setPersistent(false);
                                });
        Location displayLocation = location.getBlock().getLocation();
        BlockDisplay display =
                location.getWorld()
                        .spawn(
                                displayLocation,
                                BlockDisplay.class,
                                d -> {
                                    d.setBlock(Bukkit.createBlockData(Material.CAMPFIRE));
                                    d.setRotation(0, 0);
                                    d.setPersistent(false);
                                });
        area.props.add(
                new FrostbiteSession.Prop(
                        p.getUniqueId(),
                        type,
                        area.arena(p.getUniqueId()),
                        location,
                        stand,
                        display,
                        area.tick + 600));
    }

    FrostbiteSession.Prop camp(UUID owner) {
        return area.props.stream()
                .filter(p -> p.owner.equals(owner) && p.type == FrostbiteItem.BLAZE)
                .findFirst()
                .orElse(null);
    }

    void remove(FrostbiteSession.Prop p) {
        p.entity.remove();
        p.display.remove();
        area.props.remove(p);
    }

    void removeOwnedProps(UUID id) {
        for (var entry : Map.copyOf(area.shots).entrySet()) {
            if (!entry.getValue().owner().equals(id)) continue;
            area.shots.remove(entry.getKey());
            Entity shot = Bukkit.getEntity(entry.getKey());
            if (shot != null) shot.remove();
        }
        for (var zone : List.copyOf(area.zones)) if (zone.owner().equals(id)) removeZone(zone);
        for (var cloud : List.copyOf(area.avalancheClouds.values()))
            if (cloud.owner().equals(id)) {
                cloud.entity().remove();
                area.avalancheClouds.remove(cloud.entity().getUniqueId());
            }
        for (FrostbiteSession.Prop p : List.copyOf(area.props)) if (p.owner.equals(id)) remove(p);
    }

    boolean prop(Entity entity) {
        return area.props.stream()
                .anyMatch(p -> p.entity.getUniqueId().equals(entity.getUniqueId()));
    }

    void strikeProp(Player player, Entity entity) {
        if (!area.acting(player)) return;
        for (FrostbiteSession.Prop p : List.copyOf(area.props))
            if (p.entity.getUniqueId().equals(entity.getUniqueId())
                    && area.round.enemies(player.getUniqueId(), p.owner)) {
                remove(p);
            }
    }

    void tickProps() {
        for (FrostbiteSession.Prop p : List.copyOf(area.props)) {
            if (area.tick >= p.expires || !p.entity.isValid() || !p.display.isValid()) {
                remove(p);
                continue;
            }
        }
    }

    private void createAvalancheCloud(UUID owner, int arena, Location center) {
        AreaEffectCloud cloud =
                center.getWorld()
                        .spawn(
                                center,
                                AreaEffectCloud.class,
                                effect -> {
                                    effect.setRadius(1.7F);
                                    effect.setDuration(AVALANCHE_ZONE_TICKS);
                                    effect.setWaitTime(0);
                                    effect.setReapplicationDelay(5);
                                    effect.setRadiusOnUse(0F);
                                    effect.setRadiusPerTick(0F);
                                    effect.addCustomEffect(
                                            new PotionEffect(
                                                    PotionEffectType.SLOWNESS,
                                                    AVALANCHE_SLOWNESS_TICKS,
                                                    2,
                                                    true,
                                                    false),
                                            true);
                                    effect.setParticle(Particle.ENTITY_EFFECT, effect.getColor());
                                    effect.setPersistent(false);
                                });
        area.avalancheClouds.put(
                cloud.getUniqueId(), new FrostbiteSession.AvalancheCloud(owner, arena, cloud));
    }

    void areaEffectCloud(AreaEffectCloudApplyEvent event) {
        FrostbiteSession.AvalancheCloud cloud =
                area.avalancheClouds.get(event.getEntity().getUniqueId());
        if (cloud == null) return;
        if (!area.ownerActive(cloud.owner())) {
            event.getAffectedEntities().clear();
            removeOwnedProps(cloud.owner());
            return;
        }
        event.getAffectedEntities()
                .removeIf(
                        entity ->
                                !(entity instanceof Player player)
                                        || !area.playing(player)
                                        || !area.round.enemies(cloud.owner(), player.getUniqueId())
                                        || area.arena(player.getUniqueId()) != cloud.arena()
                                        || !cloud.entity().getWorld().equals(player.getWorld()));
    }

    private void createZone(
            UUID owner, FrostbiteItem type, int arena, Location center, int duration) {
        List<BlockDisplay> displays = new ArrayList<>();
        if (type == FrostbiteItem.BEACON) {
            displays.add(
                    center.getWorld()
                            .spawn(
                                    center.clone().add(-.5, 0, -.5),
                                    BlockDisplay.class,
                                    d -> {
                                        d.setBlock(Bukkit.createBlockData(Material.MAGMA_BLOCK));
                                        d.setPersistent(false);
                                    }));
        } else {
            for (int x = -1; x <= 1; x++)
                for (int z = -1; z <= 1; z++) {
                    Location tile = center.clone().add(x - .5, 0, z - .5);
                    displays.add(
                            center.getWorld()
                                    .spawn(
                                            tile,
                                            BlockDisplay.class,
                                            d -> {
                                                Snow snow =
                                                        (Snow)
                                                                Bukkit.createBlockData(
                                                                        Material.SNOW);
                                                snow.setLayers(3);
                                                d.setBlock(snow);
                                                d.setPersistent(false);
                                            }));
                }
        }
        area.zones.add(
                new FrostbiteSession.Zone(
                        owner,
                        type,
                        arena,
                        center.clone(),
                        area.tick,
                        area.tick + duration,
                        displays));
    }

    void removeZone(FrostbiteSession.Zone zone) {
        zone.displays().forEach(Entity::remove);
        area.zones.remove(zone);
    }

    void createPickups() {
        ItemStack mask = new ItemStack(Material.GOLD_BLOCK);
        for (int arena : area.activeSubArenas()) {
            area.pickupArenaOffsets.put(arena, area.pickups.size());
            for (var text : area.slot().getGameConfig().getItemPoints()) {
                Location point = area.slot().getGameConfig().point(text, arena);
                var display =
                        new GamePickup(
                                point.clone().add(0, .8, 0),
                                mask,
                                GamePickup.Motion.FLOAT_AND_SPIN,
                                false);
                area.pickups.add(new FrostbiteSession.SupplyPoint(point, display));
            }
        }
    }

    void collect(Player p) {
        int a = area.arena(p.getUniqueId()),
                count = area.slot().getGameConfig().getItemPoints().size();
        Integer offset = area.pickupArenaOffsets.get(a);
        if (offset == null) return;
        for (int i = offset; i < offset + count; i++) {
            var point = area.pickups.get(i);
            if (point.display().available()
                    && p.getLocation().distanceSquared(point.location()) <= 2.25) {
                if (itemCount(p) > 0) {
                    if (area.fullPickupHintAt.getOrDefault(p.getUniqueId(), -100) + 100
                            <= area.tick) {
                        area.fullPickupHintAt.put(p.getUniqueId(), area.tick);
                        area.supplyHints.announce(
                                p,
                                LegacyText.component(
                                        MessageConfig.codeText(
                                                "games.FrostbiteShowdown.inventory-full")),
                                area.tick);
                    }
                    return;
                }
                point.display()
                        .hideUntil(
                                area.tick
                                        + area.slot()
                                                        .getGameConfig()
                                                        .games()
                                                        .frostbiteShowdown()
                                                        .rules()
                                                        .itemRespawnSeconds()
                                                * 20);
                if (area.random.nextInt(15) == 0) give(p, FrostbiteItem.ICICLE);
                else giveRandom(p, null);
                return;
            }
        }
    }
}
