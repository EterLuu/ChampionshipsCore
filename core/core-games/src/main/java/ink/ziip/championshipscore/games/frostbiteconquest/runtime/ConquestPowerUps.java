package ink.ziip.championshipscore.games.frostbiteconquest.runtime;

import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.frostbiteconquest.mechanics.ConquestWorks;
import ink.ziip.championshipscore.games.frostbiteconquest.model.ConquestRound;
import ink.ziip.championshipscore.games.frostbiteconquest.model.ConquestRound.HighlightKind;
import ink.ziip.championshipscore.games.frostbiteconquest.model.ConquestSupply;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.platform.bukkit.world.generation.NearbyParticles;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.type.Campfire;
import org.bukkit.block.data.type.Snow;
import org.bukkit.entity.*;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.*;

final class ConquestPowerUps {
    static final int SNIPER_COOLDOWN_TICKS = 24;
    static final double SNIPER_MAX_RANGE = 32.0;
    static final int WHOABALL_TELEGRAPH_TICKS = 7;
    static final double WHOABALL_RADIUS = 3.5;
    static final int WHOABALL_MAX_TARGETS = 3;
    static final int AVALANCHE_DRIFT_TICKS = 120;
    static final double AVALANCHE_DRIFT_RADIUS = 2.4;
    static final int ICE_PICK_CHARGE_TICKS = 24;
    static final int SNOWMAN_LIFETIME_TICKS = 240;
    static final double ICE_CLAW_DISTANCE = 6.5;
    static final int SPEED_DURATION_TICKS = 120;
    static final int SPAWNFIRE_LIFETIME_TICKS = 600;
    static final double SPAWNFIRE_EXCLUSION_MARGIN = 6.0;
    static final double HOT_SHOT_RADIUS = 4.0;
    static final int HOT_SHOT_MAX_TARGETS = 3;

    enum ShotKind {
        SNIPER,
        WHOABALL,
        AVALANCHE,
        HOT_SHOT
    }

    record ShotRecord(UUID owner, ShotKind kind, Location origin) {}

    record PendingWhoaball(UUID owner, Location origin, Location center, int detonateTick) {}

    record AvalancheDrift(Location center, BlockDisplay display, int team, int expiresTick) {}

    static final class DeployedSnowman {
        final Snowman entity;
        final int team;
        final int site;
        final int expiresTick;

        DeployedSnowman(Snowman entity, int team, int site, int expiresTick) {
            this.entity = entity;
            this.team = team;
            this.site = site;
            this.expiresTick = expiresTick;
        }
    }

    static final class DeployedSpawnfire {
        final UUID owner;
        final int team;
        final Block block;
        final BlockState originalState;
        final Interaction hitbox;
        final TextDisplay label;
        final int expiresTick;
        int hp = 2;
        int lastHitTick = -20;

        DeployedSpawnfire(
                UUID owner,
                int team,
                Block block,
                BlockState originalState,
                Interaction hitbox,
                TextDisplay label,
                int expiresTick) {
            this.owner = owner;
            this.team = team;
            this.block = block;
            this.originalState = originalState;
            this.hitbox = hitbox;
            this.label = label;
            this.expiresTick = expiresTick;
        }

        Location warpDestination(float yaw, float pitch) {
            return new Location(
                    block.getWorld(),
                    block.getX() + 0.5,
                    block.getY() + 0.05,
                    block.getZ() + 0.5,
                    yaw,
                    pitch);
        }

        void remove() {
            if (hitbox != null && hitbox.isValid()) hitbox.remove();
            if (label != null && label.isValid()) label.remove();
            originalState.update(true, false);
        }
    }

    private final ConquestSession area;
    private final Map<UUID, ShotRecord> shots = new HashMap<>();
    private final List<PendingWhoaball> pendingWhoaballs = new ArrayList<>();
    private final List<AvalancheDrift> drifts = new ArrayList<>();
    private final Map<UUID, DeployedSnowman> snowmen = new HashMap<>();
    private final Map<UUID, DeployedSpawnfire> spawnfiresByOwner = new HashMap<>();
    private final Map<UUID, DeployedSpawnfire> spawnfiresByHitbox = new HashMap<>();
    private final Map<UUID, Integer> icePickCharge = new HashMap<>();

    ConquestPowerUps(ConquestSession area) {
        this.area = area;
    }

    void use(Player p) {
        if (!area.acting(p)) return;
        var supply = area.supplies.held(p);
        if (supply == null) return;
        if (supply == ConquestSupply.EMBER) {
            CoreMessages.sendActionBar(
                    p,
                    LegacyText.component(
                            MessageConfig.codeText("games.FrostbiteConquest.passive-item")));
            return;
        }
        if (supply == ConquestSupply.SNIPER
                || supply == ConquestSupply.HOT_SHOT
                || supply == ConquestSupply.ICE_PICK
                || supply == ConquestSupply.SPAWNFIRE_RETURN) {
            return;
        }
        if (p.hasCooldown(supply.material)) return;

        boolean used =
                switch (supply) {
                    case WHOABALL -> launchWhoaball(p);
                    case AVALANCHE -> launchAvalanche(p);
                    case SNOWMAN -> deploySnowman(p);
                    case ICE_CLAW -> dashIceClaw(p);
                    case SPEED -> triggerSpeed(p);
                    case SPAWNFIRE -> deploySpawnfire(p);
                    default -> false;
                };
        if (used) {
            area.supplies.consumeHeld(p);
            p.setCooldown(supply.material, 12);
        } else {
            p.setCooldown(supply.material, 6);
        }
    }

    private boolean launchWhoaball(Player p) {
        area.round.cancelProtectionOnAttack(p.getUniqueId(), area.tick);
        var ball =
                p.launchProjectile(
                        Snowball.class, p.getEyeLocation().getDirection().multiply(1.45));
        shots.put(
                ball.getUniqueId(),
                new ShotRecord(p.getUniqueId(), ShotKind.WHOABALL, p.getEyeLocation().clone()));
        p.getWorld().playSound(p.getLocation(), Sound.ENTITY_SNOWBALL_THROW, 0.85f, 1.1f);
        return true;
    }

    private boolean launchAvalanche(Player p) {
        area.round.cancelProtectionOnAttack(p.getUniqueId(), area.tick);
        Vector base = p.getEyeLocation().getDirection().normalize();
        for (int idx = -2; idx <= 2; idx++) {
            Vector dir = base.clone().rotateAroundY(Math.toRadians(idx * 7.5)).multiply(1.35);
            var ball = p.launchProjectile(Snowball.class, dir);
            shots.put(
                    ball.getUniqueId(),
                    new ShotRecord(
                            p.getUniqueId(), ShotKind.AVALANCHE, p.getEyeLocation().clone()));
        }
        p.getWorld().playSound(p.getLocation(), Sound.ENTITY_BREEZE_SHOOT, 0.9f, 1.15f);
        return true;
    }

    private boolean deploySnowman(Player p) {
        int team = area.team(p);
        int site = area.objectivesFlow.activeSiteAt(p.getLocation(), team);
        if (site < 0) {
            CoreMessages.sendActionBar(
                    p,
                    LegacyText.component(
                            MessageConfig.codeText("games.FrostbiteConquest.snowman-need-site")));
            return false;
        }
        boolean exists =
                snowmen.values().stream()
                        .anyMatch(s -> s.team == team && s.site == site && s.entity.isValid());
        if (exists) {
            CoreMessages.sendActionBar(
                    p,
                    LegacyText.component(
                            MessageConfig.codeText("games.FrostbiteConquest.snowman-limit")));
            return false;
        }
        Location spawnAt = p.getLocation().clone();
        var teamObj = area.teams.get(team);
        Snowman golem =
                spawnAt.getWorld()
                        .spawn(
                                spawnAt,
                                Snowman.class,
                                g -> {
                                    g.setPersistent(false);
                                    g.setAI(false);
                                    g.setInvulnerable(true);
                                    g.setSilent(true);
                                    g.setDerp(false);
                                    g.setGravity(false);
                                    g.customName(
                                            LegacyText.component(
                                                    teamObj.getColoredName() + " <info>❄"));
                                    g.setCustomNameVisible(true);
                                });
        snowmen.put(
                golem.getUniqueId(),
                new DeployedSnowman(golem, team, site, area.tick + SNOWMAN_LIFETIME_TICKS));
        spawnAt.getWorld().playSound(spawnAt, Sound.BLOCK_SNOW_PLACE, 1.0f, 1.1f);
        new NearbyParticles(spawnAt).emit(Particle.SNOWFLAKE, 1.0, 24, 0.45, 0.7, 0.45, 0.04);
        return true;
    }

    private boolean dashIceClaw(Player p) {
        Location start = p.getLocation();
        Vector dir = start.getDirection().setY(0);
        if (dir.lengthSquared() < 1e-4) {
            double rad = Math.toRadians(start.getYaw());
            dir = new Vector(-Math.sin(rad), 0, Math.cos(rad));
        } else {
            dir.normalize();
        }
        Location best = start.clone();
        int steps = 14;
        double stepLen = ICE_CLAW_DISTANCE / steps;
        for (int i = 1; i <= steps; i++) {
            Location probe = start.clone().add(dir.clone().multiply(i * stepLen));
            Location adjusted = resolvePlanarStep(best, probe);
            if (adjusted == null || !area.samePlayableHalf(start, adjusted)) break;
            best = adjusted;
            if (i % 2 == 0) {
                new NearbyParticles(best).emit(Particle.SNOWFLAKE, 0.35, 5, 0.25, 0.15, 0.25, 0.02);
            }
        }
        if (best.distanceSquared(start) < 0.25) return false;
        best.setYaw(start.getYaw());
        best.setPitch(start.getPitch());
        if (!p.teleport(best)) return false;
        p.setFallDistance(0);
        area.movement().setVelocity(p, dir.clone().multiply(0.45), 3);
        p.getWorld().playSound(best, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.9f, 1.35f);
        p.getWorld().playSound(best, Sound.BLOCK_GLASS_STEP, 0.9f, 1.5f);
        return true;
    }

    private Location resolvePlanarStep(Location prev, Location probe) {
        World w = probe.getWorld();
        int bx = probe.getBlockX();
        int bz = probe.getBlockZ();
        int baseY = (int) Math.floor(prev.getY());
        for (int dy : new int[] {0, 1, -1}) {
            int y = baseY + dy;
            if (y < 65) continue;
            Block floor = w.getBlockAt(bx, y - 1, bz);
            Block feet = w.getBlockAt(bx, y, bz);
            Block head = w.getBlockAt(bx, y + 1, bz);
            if (!floor.getType().isSolid()
                    || floor.getType() == Material.WATER
                    || floor.getType() == Material.BARRIER) continue;
            if (!passableAir(feet) || !passableAir(head)) continue;
            return new Location(w, probe.getX(), y + 0.02, probe.getZ());
        }
        return null;
    }

    private static boolean passableAir(Block block) {
        Material m = block.getType();
        return block.isPassable() && m != Material.WATER && m != Material.BARRIER;
    }

    private boolean triggerSpeed(Player p) {
        p.addPotionEffect(
                new PotionEffect(PotionEffectType.SPEED, SPEED_DURATION_TICKS, 2, true, false));
        p.playSound(p.getLocation(), Sound.ENTITY_PHANTOM_FLAP, 0.85f, 1.4f);
        new NearbyParticles(p.getLocation()).emit(Particle.CLOUD, 0.4, 14, 0.35, 0.2, 0.35, 0.04);
        return true;
    }

    private boolean deploySpawnfire(Player p) {
        Location loc = p.getLocation();
        Block target = loc.getBlock();
        Block below = target.getRelative(0, -1, 0);
        Material belowType = below.getType();
        boolean engineeringSpan =
                area.dualHarborLayout()
                        && ConquestWorks.isEngineeringColumn(target.getX(), target.getZ());
        if (!p.isOnGround()
                || engineeringSpan
                || !passableAir(target)
                || !passableAir(target.getRelative(0, 1, 0))
                || target.getType() == Material.CAMPFIRE
                || !belowType.isSolid()
                || belowType == Material.BARRIER
                || belowType == Material.ICE
                || belowType == Material.PACKED_ICE
                || belowType == Material.BLUE_ICE
                || loc.getY() < 66.0
                || !isOutsideSpawnfireExclusion(loc)) {
            CoreMessages.sendActionBar(
                    p,
                    LegacyText.component(
                            MessageConfig.codeText("games.FrostbiteConquest.spawnfire-blocked")));
            return false;
        }
        removeSpawnfire(p.getUniqueId());
        BlockState original = target.getState();
        target.setType(Material.CAMPFIRE, false);
        if (target.getBlockData() instanceof Campfire data) {
            data.setLit(true);
            data.setSignalFire(false);
            target.setBlockData(data, false);
        }
        Location center =
                new Location(
                        loc.getWorld(), target.getX() + 0.5, target.getY(), target.getZ() + 0.5);
        Interaction hitbox =
                center.getWorld()
                        .spawn(
                                center,
                                Interaction.class,
                                i -> {
                                    i.setPersistent(false);
                                    i.setInteractionWidth(1.15f);
                                    i.setInteractionHeight(1.15f);
                                    i.setResponsive(true);
                                });
        int team = area.team(p);
        var teamObj = area.teams.get(team);
        TextDisplay label =
                center.getWorld()
                        .spawn(
                                center.clone().add(0, 1.35, 0),
                                TextDisplay.class,
                                d -> {
                                    d.setPersistent(false);
                                    d.setBillboard(Display.Billboard.CENTER);
                                    d.text(
                                            LegacyText.component(
                                                    teamObj.getColoredName()
                                                            + " <accent>🔥 <danger>❤❤"));
                                });
        var fire =
                new DeployedSpawnfire(
                        p.getUniqueId(),
                        team,
                        target,
                        original,
                        hitbox,
                        label,
                        area.tick + SPAWNFIRE_LIFETIME_TICKS);
        spawnfiresByOwner.put(p.getUniqueId(), fire);
        spawnfiresByHitbox.put(hitbox.getUniqueId(), fire);
        center.getWorld().playSound(center, Sound.ITEM_FIRECHARGE_USE, 0.9f, 1.1f);
        CoreMessages.sendActionBar(
                p,
                LegacyText.component(
                        MessageConfig.codeText("games.FrostbiteConquest.spawnfire-placed")));
        return true;
    }

    private boolean isOutsideSpawnfireExclusion(Location loc) {
        for (int i = 0; i < area.objectives.size(); i++) {
            double minDist = ConquestRound.radius(i) + SPAWNFIRE_EXCLUSION_MARGIN;
            if (ConquestSession.horizontal(loc, area.objectives.get(i)) < minDist * minDist) {
                return false;
            }
        }
        double spawnSq = SPAWNFIRE_EXCLUSION_MARGIN * SPAWNFIRE_EXCLUSION_MARGIN;
        for (Location sp : area.spawns) {
            if (ConquestSession.horizontal(loc, sp) < spawnSq) return false;
        }
        return true;
    }

    boolean hasActiveSpawnfire(UUID owner) {
        DeployedSpawnfire fire = spawnfiresByOwner.get(owner);
        return fire != null && area.tick < fire.expiresTick;
    }

    boolean tryCrawlWarp(Player p) {
        var seat = area.round.seat(p.getUniqueId());
        if (seat == null || !seat.canCrawl(area.tick)) return false;
        if (area.supplies.held(p) != ConquestSupply.SPAWNFIRE_RETURN) return false;
        DeployedSpawnfire fire = spawnfiresByOwner.get(p.getUniqueId());
        if (fire == null || area.tick >= fire.expiresTick) return false;

        Block headAbove = fire.block.getRelative(0, 1, 0);
        if (!passableAir(headAbove)) return false;

        Location origin = p.getLocation().clone();
        Location dest = fire.warpDestination(origin.getYaw(), origin.getPitch());
        removeSpawnfire(p.getUniqueId());
        if (!p.teleport(dest)) {
            return false;
        }
        if (!area.round.rescueWithHeat(
                p.getUniqueId(), area.tick, ConquestRound.CAMPFIRE_HEAT_TICKS)) {
            return false;
        }
        new NearbyParticles(origin).emit(Particle.FLAME, 0.8, 22, 0.35, 0.5, 0.35, 0.04);
        p.setFallDistance(0);
        area.restoreAfterThaw(p);
        new NearbyParticles(dest).emit(Particle.FLAME, 0.9, 28, 0.45, 0.6, 0.45, 0.05);
        dest.getWorld().playSound(dest, Sound.ENTITY_ENDERMAN_TELEPORT, 0.85f, 1.25f);
        dest.getWorld().playSound(dest, Sound.BLOCK_CAMPFIRE_CRACKLE, 1.0f, 1.2f);
        CoreMessages.sendActionBar(
                p,
                LegacyText.component(
                        MessageConfig.codeText("games.FrostbiteConquest.spawnfire-warped")));
        return true;
    }

    void removeSpawnfire(UUID owner) {
        DeployedSpawnfire fire = spawnfiresByOwner.remove(owner);
        if (fire != null) {
            if (fire.hitbox != null) spawnfiresByHitbox.remove(fire.hitbox.getUniqueId());
            fire.remove();
        }
    }

    boolean useRangedSupply(Player p) {
        if (!area.acting(p)) return false;
        var supply = area.supplies.held(p);
        if (supply == ConquestSupply.SNIPER) {
            return !p.hasCooldown(Material.BOW);
        }
        if (supply == ConquestSupply.HOT_SHOT) {
            area.supplies.prepareHotShot(p.getInventory().getItemInMainHand());
            return !p.hasCooldown(Material.CROSSBOW);
        }
        return false;
    }

    void bowShot(EntityShootBowEvent event, Player p) {
        int heldSlot = p.getInventory().getHeldItemSlot();
        if (!area.acting(p)
                || event.getHand() != EquipmentSlot.HAND
                || (heldSlot != 0 && heldSlot != 1)) {
            event.setCancelled(true);
            return;
        }
        var supply = area.supplies.kind(event.getBow());
        var projectile = event.getProjectile();
        if (supply == ConquestSupply.SNIPER && projectile instanceof AbstractArrow arrow) {
            if (p.hasCooldown(Material.BOW)) {
                event.setCancelled(true);
                return;
            }
            area.round.cancelProtectionOnAttack(p.getUniqueId(), area.tick);
            arrow.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
            p.setCooldown(Material.BOW, SNIPER_COOLDOWN_TICKS);
            area.supplies.consumeSniperShot(p);
            shots.put(
                    projectile.getUniqueId(),
                    new ShotRecord(p.getUniqueId(), ShotKind.SNIPER, p.getEyeLocation().clone()));
            return;
        }
        if (supply == ConquestSupply.HOT_SHOT && projectile instanceof Firework) {
            shots.put(
                    projectile.getUniqueId(),
                    new ShotRecord(p.getUniqueId(), ShotKind.HOT_SHOT, p.getEyeLocation().clone()));
            area.supplies.consumeSlot(p, ConquestSupply.HOT_SHOT.slot);
            p.setCooldown(Material.CROSSBOW, 16);
            return;
        }
        event.setCancelled(true);
    }

    boolean ownsShot(Entity projectile) {
        return shots.containsKey(projectile.getUniqueId());
    }

    void impact(Entity projectile, Entity hitEntity) {
        ShotRecord record = shots.remove(projectile.getUniqueId());
        if (record == null) return;
        Player shooter = Bukkit.getPlayer(record.owner());
        Location impactLoc = projectile.getLocation().clone();
        projectile.remove();
        if (shooter == null || !area.eligible(shooter)) return;
        if (!area.samePlayableHalf(record.origin(), impactLoc)) return;

        switch (record.kind()) {
            case SNIPER -> handleSniperImpact(shooter, record.origin(), impactLoc, hitEntity);
            case WHOABALL -> {
                pendingWhoaballs.add(
                        new PendingWhoaball(
                                shooter.getUniqueId(),
                                record.origin(),
                                impactLoc,
                                area.tick + WHOABALL_TELEGRAPH_TICKS));
                impactLoc
                        .getWorld()
                        .playSound(impactLoc, Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 1.1f, 1.55f);
                emitRing(impactLoc, WHOABALL_RADIUS, Color.fromRGB(0x5E, 0xE7, 0xFF));
            }
            case AVALANCHE -> spawnAvalancheDrift(shooter, record.origin(), impactLoc);
            case HOT_SHOT -> detonateHotShot(shooter, record.origin(), impactLoc);
        }
    }

    private void handleSniperImpact(
            Player shooter, Location origin, Location impactLoc, Entity hitEntity) {
        if (origin.getWorld() != impactLoc.getWorld()
                || origin.distanceSquared(impactLoc) > SNIPER_MAX_RANGE * SNIPER_MAX_RANGE) {
            return;
        }
        if (hitEntity != null && tacticalEntity(hitEntity)) {
            if (area.samePlayableHalf(origin, hitEntity.getLocation())) {
                hitTacticalEntity(shooter, hitEntity);
            }
            return;
        }
        if (!(hitEntity instanceof Player target) || !area.eligible(target)) return;
        if (!area.samePlayableHalf(origin, target.getLocation())) return;
        if (area.team(shooter) == area.team(target)) {
            area.thawBy(shooter, target);
        } else {
            area.freezeTarget(shooter, target);
        }
    }

    private void spawnAvalancheDrift(Player shooter, Location origin, Location impactLoc) {
        World w = impactLoc.getWorld();
        int bx = impactLoc.getBlockX();
        int bz = impactLoc.getBlockZ();
        int y = impactLoc.getBlockY();
        for (int dy = 1; dy >= -3; dy--) {
            Block floor = w.getBlockAt(bx, y + dy - 1, bz);
            Block air = w.getBlockAt(bx, y + dy, bz);
            if (floor.getType().isSolid()
                    && floor.getType() != Material.WATER
                    && passableAir(air)) {
                y = y + dy;
                break;
            }
        }
        Location driftCenter = new Location(w, impactLoc.getX(), y + 0.02, impactLoc.getZ());
        if (!area.samePlayableHalf(origin, driftCenter)) return;

        Snow snowData = (Snow) Material.SNOW.createBlockData();
        snowData.setLayers(3);
        float visualDiameter = (float) (AVALANCHE_DRIFT_RADIUS * 2.0);
        BlockDisplay display =
                w.spawn(
                        driftCenter
                                .clone()
                                .subtract(AVALANCHE_DRIFT_RADIUS, 0, AVALANCHE_DRIFT_RADIUS),
                        BlockDisplay.class,
                        d -> {
                            d.setPersistent(false);
                            d.setBlock(snowData);
                            d.setTransformation(
                                    new Transformation(
                                            new Vector3f(0f, 0f, 0f),
                                            new AxisAngle4f(),
                                            new Vector3f(visualDiameter, 0.45f, visualDiameter),
                                            new AxisAngle4f()));
                        });
        drifts.add(
                new AvalancheDrift(
                        driftCenter,
                        display,
                        area.team(shooter),
                        area.tick + AVALANCHE_DRIFT_TICKS));
        new NearbyParticles(driftCenter).emit(Particle.SNOWFLAKE, 0.5, 22, 1.2, 0.25, 1.2, 0.03);
        w.playSound(driftCenter, Sound.BLOCK_POWDER_SNOW_PLACE, 0.9f, 0.95f);
    }

    private void detonateHotShot(Player shooter, Location origin, Location end) {
        new NearbyParticles(end).emit(Particle.FIREWORK, 0.4, 48, 0.8, 0.6, 0.8, 0.1);
        new NearbyParticles(end).emit(Particle.FLAME, 0.4, 26, 1.1, 0.4, 1.1, 0.04);
        end.getWorld().playSound(end, Sound.ENTITY_FIREWORK_ROCKET_BLAST, 1.1f, 1.15f);
        int team = area.team(shooter);
        List<Player> candidates =
                area.onlineParticipants().stream()
                        .filter(other -> area.team(other) == team)
                        .filter(other -> area.round.seat(other.getUniqueId()).cooling())
                        .filter(other -> area.samePlayableHalf(origin, other.getLocation()))
                        .filter(
                                other ->
                                        other.getLocation().distanceSquared(end)
                                                <= HOT_SHOT_RADIUS * HOT_SHOT_RADIUS)
                        .filter(other -> hasLineOfSight(end, other))
                        .sorted(
                                Comparator.comparingDouble(
                                        other -> other.getLocation().distanceSquared(end)))
                        .limit(HOT_SHOT_MAX_TARGETS)
                        .toList();
        for (Player ally : candidates) {
            area.thawBy(shooter, ally);
        }
    }

    private void detonateWhoaball(PendingWhoaball pending) {
        Location end = pending.center();
        new NearbyParticles(end).emit(Particle.SNOWFLAKE, 0.4, 85, 1.8, 0.45, 1.8, 0.05);
        end.getWorld().playSound(end, Sound.BLOCK_GLASS_BREAK, 1.0f, 1.2f);
        Player shooter = Bukkit.getPlayer(pending.owner());
        if (shooter == null || !area.eligible(shooter)) return;
        int shooterTeam = area.team(shooter);

        for (DeployedSnowman sm : List.copyOf(snowmen.values())) {
            if (sm.team != shooterTeam
                    && sm.entity.isValid()
                    && area.samePlayableHalf(pending.origin(), sm.entity.getLocation())
                    && sm.entity.getLocation().distanceSquared(end)
                            <= WHOABALL_RADIUS * WHOABALL_RADIUS
                    && hasPointLineOfSight(
                            end.clone().add(0, 0.8, 0),
                            sm.entity.getLocation().clone().add(0, 0.9, 0))) {
                destroySnowman(shooter, sm);
            }
        }

        List<Player> targets =
                area.onlineParticipants().stream()
                        .filter(other -> area.team(other) != shooterTeam && area.acting(other))
                        .filter(
                                other ->
                                        area.samePlayableHalf(
                                                pending.origin(), other.getLocation()))
                        .filter(
                                other ->
                                        other.getLocation().distanceSquared(end)
                                                <= WHOABALL_RADIUS * WHOABALL_RADIUS)
                        .filter(other -> hasLineOfSight(end, other))
                        .sorted(
                                Comparator.comparingDouble(
                                        other -> other.getLocation().distanceSquared(end)))
                        .limit(WHOABALL_MAX_TARGETS)
                        .toList();
        for (Player victim : targets) {
            area.freezeTarget(shooter, victim);
        }
    }

    static boolean hasLineOfSight(Location burst, Player target) {
        Location start = burst.clone().add(0, 0.85, 0);
        Location eye = target.getEyeLocation();
        Location chest = target.getLocation().clone().add(0, 0.9, 0);
        return hasPointLineOfSight(start, eye) || hasPointLineOfSight(start, chest);
    }

    private static boolean hasPointLineOfSight(Location from, Location to) {
        if (from.getWorld() == null || !from.getWorld().equals(to.getWorld())) return false;
        Vector delta = to.toVector().subtract(from.toVector());
        double dist = delta.length();
        if (dist < 0.25) return true;
        RayTraceResult hit =
                from.getWorld()
                        .rayTraceBlocks(
                                from, delta.normalize(), dist, FluidCollisionMode.NEVER, true);
        return hit == null;
    }

    private static void emitRing(Location center, double radius, Color color) {
        var audience = new NearbyParticles(center);
        if (audience.empty()) return;
        var dust = new Particle.DustOptions(color, 1.25f);
        for (int i = 0; i < 20; i++) {
            double angle = 2 * Math.PI * i / 20;
            audience.dust(radius * Math.cos(angle), 0.25, radius * Math.sin(angle), dust);
        }
    }

    boolean isIcePickCharged(Player p) {
        return icePickCharge.getOrDefault(p.getUniqueId(), 0) >= ICE_PICK_CHARGE_TICKS;
    }

    void consumeIcePickCharge(Player p) {
        icePickCharge.remove(p.getUniqueId());
        area.supplies.consumeSlot(p, ConquestSupply.ICE_PICK.slot);
    }

    int snowmanVotes(int site, int team) {
        for (DeployedSnowman sm : snowmen.values()) {
            if (sm.site == site
                    && sm.team == team
                    && sm.entity.isValid()
                    && area.tick < sm.expiresTick) {
                return 1;
            }
        }
        return 0;
    }

    boolean tacticalEntity(Entity entity) {
        UUID id = entity.getUniqueId();
        return snowmen.containsKey(id) || spawnfiresByHitbox.containsKey(id);
    }

    void hitTacticalEntity(Player attacker, Entity entity) {
        if (!area.acting(attacker)) return;
        if (!area.samePlayableHalf(attacker.getLocation(), entity.getLocation())) return;
        UUID id = entity.getUniqueId();
        DeployedSnowman sm = snowmen.get(id);
        if (sm != null) {
            if (sm.team != area.team(attacker)) {
                area.round.cancelProtectionOnAttack(attacker.getUniqueId(), area.tick);
                destroySnowman(attacker, sm);
            }
            return;
        }
        DeployedSpawnfire fire = spawnfiresByHitbox.get(id);
        if (fire != null && fire.team != area.team(attacker)) {
            damageSpawnfire(attacker, fire);
        }
    }

    boolean tryHitSpawnfireBlock(Player attacker, Block block) {
        if (!area.acting(attacker) || block.getType() != Material.CAMPFIRE) return false;
        if (!area.samePlayableHalf(attacker.getLocation(), block.getLocation())) return false;
        for (DeployedSpawnfire fire : List.copyOf(spawnfiresByOwner.values())) {
            if (fire.block.equals(block)) {
                if (fire.team != area.team(attacker)) {
                    damageSpawnfire(attacker, fire);
                }
                return true;
            }
        }
        return false;
    }

    private void destroySnowman(Player attacker, DeployedSnowman sm) {
        snowmen.remove(sm.entity.getUniqueId());
        Location loc = sm.entity.getLocation();
        sm.entity.remove();
        new NearbyParticles(loc)
                .emit(
                        Particle.BLOCK,
                        0.7,
                        28,
                        0.35,
                        0.55,
                        0.35,
                        0.05,
                        Material.SNOW_BLOCK.createBlockData());
        loc.getWorld().playSound(loc, Sound.BLOCK_SNOW_BREAK, 1.0f, 0.95f);
        CoreMessages.sendActionBar(
                attacker,
                LegacyText.component(
                        MessageConfig.codeText("games.FrostbiteConquest.snowman-broken")));
        area.grantHighlight(attacker, null, loc, HighlightKind.SNOWMAN_BREAK);
    }

    private void damageSpawnfire(Player attacker, DeployedSpawnfire fire) {
        if (area.tick - fire.lastHitTick < 8) return;
        fire.lastHitTick = area.tick;
        area.round.cancelProtectionOnAttack(attacker.getUniqueId(), area.tick);
        fire.hp--;
        Location loc = fire.block.getLocation().add(0.5, 0.5, 0.5);
        if (fire.hp > 0) {
            var teamObj = area.teams.get(fire.team);
            if (fire.label != null && fire.label.isValid()) {
                fire.label.text(
                        LegacyText.component(teamObj.getColoredName() + " <accent>🔥 <danger>❤"));
            }
            loc.getWorld().playSound(loc, Sound.BLOCK_WOOD_HIT, 1.0f, 0.9f);
            new NearbyParticles(loc).emit(Particle.SMOKE, 0.3, 14, 0.3, 0.3, 0.3, 0.03);
            return;
        }
        removeSpawnfire(fire.owner);
        loc.getWorld().playSound(loc, Sound.BLOCK_FIRE_EXTINGUISH, 1.0f, 1.0f);
        new NearbyParticles(loc).emit(Particle.LARGE_SMOKE, 0.3, 20, 0.35, 0.4, 0.35, 0.03);
        CoreMessages.sendActionBar(
                attacker,
                LegacyText.component(
                        MessageConfig.codeText(
                                "games.FrostbiteConquest.spawnfire-destroyed-enemy")));
        Player owner = Bukkit.getPlayer(fire.owner);
        if (owner != null && owner.isOnline()) {
            owner.sendMessage(
                    LegacyText.component(
                            MessageConfig.codeText("games.FrostbiteConquest.spawnfire-broken")));
            owner.playSound(owner.getLocation(), Sound.BLOCK_FIRE_EXTINGUISH, 0.8f, 0.85f);
        }
        area.grantHighlight(attacker, fire.owner, loc, HighlightKind.SPAWNFIRE_BREAK);
    }

    void tick() {
        // 1. Prune Sniper arrows past 32m.
        var shotIt = shots.entrySet().iterator();
        while (shotIt.hasNext()) {
            var e = shotIt.next();
            Entity proj = Bukkit.getEntity(e.getKey());
            if (proj == null || !proj.isValid()) {
                shotIt.remove();
                continue;
            }
            if (e.getValue().kind() == ShotKind.SNIPER
                    && proj.getLocation().distanceSquared(e.getValue().origin())
                            > (SNIPER_MAX_RANGE + 1.0) * (SNIPER_MAX_RANGE + 1.0)) {
                proj.remove();
                shotIt.remove();
            }
        }

        // 2. Pending Whoaball telegraphs & detonations.
        var wbIt = pendingWhoaballs.iterator();
        while (wbIt.hasNext()) {
            PendingWhoaball wb = wbIt.next();
            if (area.tick >= wb.detonateTick()) {
                wbIt.remove();
                detonateWhoaball(wb);
            } else if (area.tick % 2 == 0) {
                emitRing(wb.center(), WHOABALL_RADIUS, Color.fromRGB(0x5E, 0xE7, 0xFF));
            }
        }

        // 3. Avalanche drifts (6s ~40% slow zone via Slowness III).
        var driftIt = drifts.iterator();
        while (driftIt.hasNext()) {
            AvalancheDrift drift = driftIt.next();
            if (area.tick >= drift.expiresTick() || !drift.display().isValid()) {
                if (drift.display().isValid()) drift.display().remove();
                driftIt.remove();
                continue;
            }
            if (area.tick % 6 == 0) {
                new NearbyParticles(drift.center())
                        .emit(Particle.SNOWFLAKE, 0.35, 3, 1.1, 0.15, 1.1, 0.01);
                double rSq = AVALANCHE_DRIFT_RADIUS * AVALANCHE_DRIFT_RADIUS;
                for (Player other : area.onlineParticipants()) {
                    if (area.team(other) != drift.team()
                            && area.acting(other)
                            && Math.abs(other.getY() - drift.center().getY()) <= 2.0
                            && ConquestSession.horizontal(other.getLocation(), drift.center())
                                    <= rSq) {
                        other.addPotionEffect(
                                new PotionEffect(PotionEffectType.SLOWNESS, 24, 2, true, false));
                    }
                }
            }
        }

        // 4. Snowmen expiry & closed-site cleanup.
        snowmen.values()
                .removeIf(
                        sm -> {
                            if (area.tick >= sm.expiresTick
                                    || !sm.entity.isValid()
                                    || !area.round.open(sm.site, area.tick)) {
                                if (sm.entity.isValid()) sm.entity.remove();
                                return true;
                            }
                            return false;
                        });

        // 5. Spawnfires expiry.
        for (UUID owner : List.copyOf(spawnfiresByOwner.keySet())) {
            DeployedSpawnfire fire = spawnfiresByOwner.get(owner);
            if (fire != null && area.tick >= fire.expiresTick) {
                removeSpawnfire(owner);
            }
        }

        // 6. Ice Pick hold-to-charge (with -15% Slowness I movement counterplay) & Speed ice clamp.
        for (Player p : area.onlineParticipants()) {
            area.supplies.syncAmmo(p);
            if (!area.acting(p)) {
                icePickCharge.remove(p.getUniqueId());
                continue;
            }
            if (area.supplies.held(p) == ConquestSupply.ICE_PICK) {
                int prev = icePickCharge.getOrDefault(p.getUniqueId(), 0);
                int next = Math.min(ICE_PICK_CHARGE_TICKS, prev + 1);
                icePickCharge.put(p.getUniqueId(), next);
                p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 8, 0, true, false));
                if (next == ICE_PICK_CHARGE_TICKS && prev < ICE_PICK_CHARGE_TICKS) {
                    p.playSound(p.getLocation(), Sound.BLOCK_ANVIL_LAND, 0.45f, 1.65f);
                    CoreMessages.sendActionBar(
                            p,
                            LegacyText.component(
                                    MessageConfig.codeText(
                                            "games.FrostbiteConquest.ice-pick-ready")));
                } else if (next < ICE_PICK_CHARGE_TICKS && next % 6 == 0) {
                    String rem =
                            String.format(
                                    Locale.ROOT, "%.1f", (ICE_PICK_CHARGE_TICKS - next) / 20.0);
                    CoreMessages.sendActionBar(
                            p,
                            LegacyText.component(
                                    MessageConfig.codeText(
                                            "games.FrostbiteConquest.ice-pick-charging", rem)));
                }
            } else {
                icePickCharge.remove(p.getUniqueId());
            }

            if (p.hasPotionEffect(PotionEffectType.SPEED)) {
                Material under = p.getLocation().clone().subtract(0, 0.2, 0).getBlock().getType();
                if (under == Material.BLUE_ICE || under == Material.PACKED_ICE) {
                    Vector vel = p.getVelocity();
                    double horiz = Math.hypot(vel.getX(), vel.getZ());
                    if (horiz > 0.72) {
                        double scale = 0.72 / horiz;
                        area.movement()
                                .setVelocity(
                                        p,
                                        new Vector(
                                                vel.getX() * scale, vel.getY(), vel.getZ() * scale),
                                        1);
                    }
                }
            }
        }
    }

    void clear() {
        for (UUID id : shots.keySet()) {
            Entity proj = Bukkit.getEntity(id);
            if (proj != null) proj.remove();
        }
        shots.clear();
        pendingWhoaballs.clear();
        for (AvalancheDrift drift : drifts) {
            if (drift.display().isValid()) drift.display().remove();
        }
        drifts.clear();
        for (DeployedSnowman sm : snowmen.values()) {
            if (sm.entity.isValid()) sm.entity.remove();
        }
        snowmen.clear();
        for (UUID owner : List.copyOf(spawnfiresByOwner.keySet())) {
            removeSpawnfire(owner);
        }
        spawnfiresByOwner.clear();
        spawnfiresByHitbox.clear();
        icePickCharge.clear();
    }
}
