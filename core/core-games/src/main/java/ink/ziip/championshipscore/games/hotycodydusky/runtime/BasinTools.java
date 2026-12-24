package ink.ziip.championshipscore.games.hotycodydusky.runtime;

import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.arena.PlayerDecoy;
import ink.ziip.championshipscore.core.game.spatial.SpawnScatterUtil;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.core.util.glow.GlowingEntities;
import ink.ziip.championshipscore.games.hotycodydusky.mechanics.BasinLoot;

import org.bukkit.*;
import org.bukkit.attribute.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.*;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.CompassMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.*;
import org.bukkit.util.Vector;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

final class BasinTools {
    private record Owned(UUID owner, int arena, int expires) {}

    private record Shot(BasinLoot kind, Owned lifetime) {}

    private static final class DecoyRunner {
        final UUID body;
        final UUID model;
        final Owned lifetime;
        Vector heading;
        Location goal;
        Location lastSample;
        int stuckSamples;

        DecoyRunner(UUID body, UUID model, Owned lifetime, Vector heading) {
            this.body = body;
            this.model = model;
            this.lifetime = lifetime;
            this.heading = heading;
        }
    }

    static final int MAX_SLIME_USES = 2;
    static final int DECOY_DURATION_SECONDS = 18;
    private static final int COMPASS_LOCATOR_TICKS = 100;

    private static final NamespacedKey SHRUNK =
            new NamespacedKey("championshipscore", "basin_shrink");
    private static final NamespacedKey SCANS =
            new NamespacedKey("championshipscore", "basin_scans");
    private static final NamespacedKey SLIME_USES =
            new NamespacedKey("championshipscore", "basin_slime_uses");
    private static final NamespacedKey NET_USES =
            new NamespacedKey("championshipscore", "basin_net_uses");
    private static final NamespacedKey DECOY_STEP =
            new NamespacedKey("championshipscore", "basin_decoy_step");

    private final HotyCodyDuskySession area;
    private final Map<UUID, Integer> shrunk = new HashMap<>();
    private final Map<UUID, Integer> compassLocatorUntil = new HashMap<>();
    private final BasinPrisons prisons = new BasinPrisons();
    private final BasinNets nets = new BasinNets();
    private final BasinHorn horn;

    private record Reveal(UUID viewer, UUID target) {}

    private final GlowingEntities glow;
    private final Map<Reveal, Integer> reveals = new HashMap<>();
    private int tick;
    private final Map<UUID, Shot> shots = new HashMap<>();
    private final Map<UUID, DecoyRunner> decoys = new HashMap<>();
    private final Map<UUID, UUID> decoyBodyToModel = new HashMap<>();
    private final BasinSnowSmoke smoke = new BasinSnowSmoke();
    private int second;

    BasinTools(HotyCodyDuskySession area, GlowingEntities glow) {
        this.glow = glow;
        this.area = area;
        this.horn = new BasinHorn(this::hornTargets, area::refreshArenaLocatorGates);
    }

    private Owned owned(Player player, int duration) {
        return new Owned(
                player.getUniqueId(), area.arenaOf(player.getUniqueId()), tick + duration * 20);
    }

    private boolean active(Owned object) {
        Player owner = Bukkit.getPlayer(object.owner());
        return tick < object.expires()
                && owner != null
                && area.canUseBasinItem(owner)
                && object.arena() == area.arenaOf(owner.getUniqueId());
    }

    private void reveal(Player viewer, Player target, int duration) {
        if (viewer.equals(target)) return;
        var key = new Reveal(viewer.getUniqueId(), target.getUniqueId());
        if (!reveals.containsKey(key)) glow.setGlowing(target, viewer);
        reveals.merge(key, tick + duration, Math::max);
    }

    private void clearReveals(java.util.function.Predicate<Reveal> remove) {
        reveals.keySet()
                .removeIf(
                        key -> {
                            if (!remove.test(key)) return false;
                            Player viewer = Bukkit.getPlayer(key.viewer()),
                                    target = Bukkit.getPlayer(key.target());
                            if (viewer != null && target != null) glow.unsetGlowing(target, viewer);
                            return true;
                        });
    }

    boolean spendProtection(UUID player) {
        return area.spendTotem(player);
    }

    boolean hasTemporaryLocator(UUID player, int arena) {
        return compassLocatorUntil.getOrDefault(player, 0) > tick
                || horn.isArenaRevealed(arena, tick);
    }

    boolean isInSnowSmoke(Location at) {
        return smoke.contains(at);
    }

    void revealForViewer(Player viewer, Player target, int durationTicks) {
        reveal(viewer, target, durationTicks);
    }

    void clearRevealsForViewer(UUID viewer) {
        clearReveals(key -> key.viewer().equals(viewer));
    }

    void tickEffects(int now) {
        tick = now;
        clearReveals(key -> now >= reveals.get(key));
        if (!compassLocatorUntil.isEmpty()) {
            List<UUID> expiredViewers = new ArrayList<>();
            compassLocatorUntil
                    .entrySet()
                    .removeIf(
                            e -> {
                                if (e.getValue() > now) return false;
                                expiredViewers.add(e.getKey());
                                return true;
                            });
            for (UUID viewerId : expiredViewers) {
                Player viewer = Bukkit.getPlayer(viewerId);
                if (viewer != null) area.refreshLocatorForPlayer(viewer);
            }
        }
        for (DecoyRunner decoy : List.copyOf(decoys.values())) {
            if (now >= decoy.lifetime.expires() || !tickDecoy(decoy, now)) {
                removeDecoy(decoy.model);
            }
        }
        prisons.tick(now);
        nets.tick(now);
        smoke.tick(now);
        horn.tick(now);
    }

    private boolean tickDecoy(DecoyRunner decoy, int now) {
        if (!active(decoy.lifetime)) return false;
        Player owner = Bukkit.getPlayer(decoy.lifetime.owner());
        Entity bodyEntity = Bukkit.getEntity(decoy.body);
        Entity modelEntity = Bukkit.getEntity(decoy.model);
        if (owner == null
                || !(bodyEntity instanceof Zombie zombie)
                || !(modelEntity instanceof Mannequin model)) {
            return false;
        }
        Location at = zombie.getLocation();
        Vector velocity = zombie.getVelocity();
        if (velocity.getX() * velocity.getX() + velocity.getZ() * velocity.getZ() > 0.002) {
            at.setDirection(new Vector(velocity.getX(), 0, velocity.getZ()));
        } else if (decoy.heading.lengthSquared() > 0.001) {
            at.setDirection(decoy.heading);
        }
        model.teleport(at);
        if (area.terrain() != null) {
            area.terrain().stampDecoyStep(zombie, owner, now);
        }
        if (now % 4 != 0) return true;
        int arena = decoy.lifetime.arena();
        if (decoy.lastSample != null
                && decoy.lastSample.getWorld() == at.getWorld()
                && decoy.lastSample.distanceSquared(at) < 0.04) {
            decoy.stuckSamples++;
        } else {
            decoy.stuckSamples = 0;
        }
        decoy.lastSample = at.clone();
        if (decoy.goal == null
                || decoy.goal.getWorld() != at.getWorld()
                || decoy.goal.distanceSquared(at) <= 4.5
                || decoy.stuckSamples >= 3) {
            decoy.goal = chooseDecoyGoal(arena, at, decoy.heading, decoy.stuckSamples >= 3);
            if (decoy.goal != null) {
                Vector nextDir = decoy.goal.toVector().subtract(at.toVector()).setY(0);
                if (nextDir.lengthSquared() > 0.01) decoy.heading = nextDir.normalize();
            }
            decoy.stuckSamples = 0;
        }
        if (decoy.goal != null) {
            double speed = isInSnowSmoke(at) ? 0.75 : 1.28;
            boolean pathing = zombie.getPathfinder().moveTo(decoy.goal, speed);
            if (!pathing && decoy.heading.lengthSquared() > 0.01) {
                Block ahead =
                        at.clone()
                                .add(decoy.heading.getX() * 0.8, 0, decoy.heading.getZ() * 0.8)
                                .getBlock();
                if (ahead.isPassable()) {
                    double push = isInSnowSmoke(at) ? 0.14 : 0.24;
                    zombie.setVelocity(
                            new Vector(
                                    decoy.heading.getX() * push,
                                    zombie.getVelocity().getY(),
                                    decoy.heading.getZ() * push));
                }
            }
        }
        return true;
    }

    private Location chooseDecoyGoal(
            int arena, Location from, Vector currentHeading, boolean turn) {
        var rng = ThreadLocalRandom.current();
        Vector baseDir = currentHeading.clone().setY(0);
        if (baseDir.lengthSquared() < 0.01) {
            double angle = rng.nextDouble(Math.PI * 2);
            baseDir = new Vector(Math.cos(angle), 0, Math.sin(angle));
        } else {
            baseDir.normalize();
        }
        // Bias away from nearest fish holder if one is nearby.
        Player nearestHolder =
                targets(arena).stream()
                        .filter(area::holdsFish)
                        .min(Comparator.comparingDouble(p -> p.getLocation().distanceSquared(from)))
                        .orElse(null);
        if (nearestHolder != null && nearestHolder.getLocation().distanceSquared(from) <= 18 * 18) {
            Vector flee = from.toVector().subtract(nearestHolder.getLocation().toVector()).setY(0);
            if (flee.lengthSquared() > 0.04) {
                baseDir = flee.normalize();
            }
        }
        for (int attempt = 0; attempt < 8; attempt++) {
            double jitter =
                    (turn || attempt > 0)
                            ? rng.nextDouble(-Math.PI * 0.85, Math.PI * 0.85)
                            : rng.nextDouble(-0.35, 0.35);
            double cos = Math.cos(jitter), sin = Math.sin(jitter);
            double dx = baseDir.getX() * cos - baseDir.getZ() * sin;
            double dz = baseDir.getX() * sin + baseDir.getZ() * cos;
            double dist = rng.nextDouble(8.0, 14.0);
            Location candidate = from.clone().add(dx * dist, 0, dz * dist);
            for (int dy : List.of(0, 1, -1, 2, -2)) {
                Location probe = candidate.clone().add(0, dy, 0);
                if (area.insideBasin(arena, probe) && probe.getBlock().isPassable()) {
                    return probe;
                }
            }
        }
        return null;
    }

    private void removeDecoy(UUID modelId) {
        DecoyRunner removed = decoys.remove(modelId);
        if (removed == null) return;
        decoyBodyToModel.remove(removed.body);
        if (area.terrain() != null) area.terrain().forgetDecoyStep(removed.body);
        removeEntity(removed.body);
        removeEntity(removed.model);
    }

    private List<LivingEntity> hornTargets(int arena) {
        var players = targets(arena);
        List<LivingEntity> targets = new ArrayList<>(players);
        for (Player player : players) {
            if (area.terrain().cloneModel(player.getUniqueId()) instanceof Mannequin model)
                targets.add(model);
        }
        for (var entry : decoys.entrySet()) {
            if (entry.getValue().lifetime.arena() == arena
                    && Bukkit.getEntity(entry.getKey()) instanceof Mannequin decoy)
                targets.add(decoy);
        }
        return targets;
    }

    void tick() {
        second++;
        for (UUID id : List.copyOf(shrunk.keySet())) if (second >= shrunk.get(id)) restoreSize(id);
        shots.entrySet().removeIf(entry -> expire(entry.getKey(), entry.getValue().lifetime()));
        for (DecoyRunner decoy : List.copyOf(decoys.values())) {
            if (!active(decoy.lifetime)
                    || Bukkit.getEntity(decoy.model) == null
                    || Bukkit.getEntity(decoy.body) == null) {
                removeDecoy(decoy.model);
            }
        }
    }

    private List<Player> targets(int arena) {
        return area.participants().stream()
                .map(Bukkit::getPlayer)
                .filter(Objects::nonNull)
                .filter(p -> area.arenaOf(p.getUniqueId()) == arena && area.canUseBasinItem(p))
                .toList();
    }

    private boolean expire(UUID id, Owned owned) {
        if (active(owned) && Bukkit.getEntity(id) != null) return false;
        removeEntity(id);
        return true;
    }

    private static void removeEntity(UUID id) {
        Entity entity = Bukkit.getEntity(id);
        if (entity != null) entity.remove();
    }

    void forget(UUID id) {
        clearReveals(key -> key.viewer().equals(id) || key.target().equals(id));
        compassLocatorUntil.remove(id);
        restoreSize(id);
        prisons.release(id);
        horn.forget(id);
        for (DecoyRunner decoy : List.copyOf(decoys.values())) {
            if (decoy.lifetime.owner().equals(id)) removeDecoy(decoy.model);
        }
        shots.entrySet()
                .removeIf(
                        e -> {
                            if (!e.getValue().lifetime().owner().equals(id)) return false;
                            removeEntity(e.getKey());
                            return true;
                        });
    }

    void close() {
        for (UUID id : List.copyOf(shrunk.keySet())) restoreSize(id);
        clearReveals(key -> true);
        compassLocatorUntil.clear();
        prisons.close();
        nets.close();
        horn.close();
        shots.keySet().forEach(BasinTools::removeEntity);
        shots.clear();
        for (UUID modelId : List.copyOf(decoys.keySet())) removeDecoy(modelId);
        decoys.clear();
        decoyBodyToModel.clear();
        smoke.close();
    }

    boolean isJailed(Player p) {
        return prisons.contains(p) && area.canUseBasinItem(p);
    }

    void releasePrisonOnEscape(Player p, Location destination) {
        if (!prisons.contains(p)) return;
        prisons.release(p.getUniqueId(), true);
        Location fx = destination != null ? destination : p.getLocation();
        if (fx.getWorld() != null) {
            fx.getWorld()
                    .spawnParticle(Particle.SPLASH, fx.clone().add(0, 1.0, 0), 14, 0.3, 0.4, 0.3);
            fx.getWorld()
                    .spawnParticle(
                            Particle.DUST_COLOR_TRANSITION,
                            fx.clone().add(0, 1.0, 0),
                            8,
                            0.3,
                            0.35,
                            0.3,
                            0,
                            BasinParticles.SEA_FOAM);
        }
        CoreMessages.sendActionBar(
                p, MessageConfig.codeText("games.HotyCodyDusky.items.prison-escaped"));
    }

    boolean useKey(Player attacker, Entity clicked) {
        ItemStack item = attacker.getInventory().getItemInMainHand();
        if (BasinLoot.of(item) != BasinLoot.KEY
                || !(clicked instanceof Player victim)
                || attacker.equals(victim)) return false;
        if (!area.activeWave()
                || !area.canUseBasinItem(attacker)
                || !area.canUseBasinItem(victim)
                || area.arenaOf(attacker.getUniqueId()) != area.arenaOf(victim.getUniqueId())
                || attacker.getWorld() != victim.getWorld()
                || !attacker.canSee(victim)
                || !attacker.hasLineOfSight(victim)
                || attacker.getEyeLocation().distanceSquared(victim.getEyeLocation()) > 25)
            return true;
        int arena = area.arenaOf(attacker.getUniqueId());
        if (!prisons.place(victim, tick, loc -> area.withinArena(arena, loc))) return true;
        victim.getWorld()
                .spawnParticle(
                        Particle.DUST,
                        victim.getX(),
                        victim.getY() + 1,
                        victim.getZ(),
                        24,
                        0.4,
                        0.8,
                        0.4,
                        0,
                        BasinParticles.COD);
        consume(attacker, item);
        return true;
    }

    boolean useSlime(Player attacker, Entity clicked) {
        ItemStack item = attacker.getInventory().getItemInMainHand();
        if (BasinLoot.of(item) != BasinLoot.SLIME) return false;
        if (!area.canUseBasinItem(attacker)) return true;
        if (!area.activeWave()) {
            CoreMessages.sendActionBar(
                    attacker, MessageConfig.codeText("games.HotyCodyDusky.tool-wait-wave"));
            return true;
        }
        if (attacker.hasCooldown(item)) return true;
        Player victim = null;
        if (clicked instanceof Player candidate && validSlimeTarget(attacker, candidate, 20.25)) {
            victim = candidate;
        } else {
            victim = findConeSlimeTarget(attacker);
        }
        if (victim == null) {
            CoreMessages.sendActionBar(
                    attacker, MessageConfig.codeText("games.HotyCodyDusky.tool-no-target"));
            return true;
        }
        Location origin = attacker.getLocation();
        Location targetLoc = victim.getLocation();
        victim.playHurtAnimation(
                HotyCodyDuskySession.hurtAnimationYaw(
                        origin.getX(),
                        origin.getZ(),
                        targetLoc.getX(),
                        targetLoc.getZ(),
                        targetLoc.getYaw()));
        if (!isJailed(victim)) {
            Vector push = targetLoc.toVector().subtract(origin.toVector()).setY(0);
            if (push.lengthSquared() < 1e-4) push = origin.getDirection().setY(0);
            if (push.lengthSquared() > 1e-4) push.normalize().multiply(1.35);
            area.movement().applyImpulse(victim, push.setY(0.50), 16);
        }
        var world = targetLoc.getWorld();
        Location burst = targetLoc.clone().add(0, 1.0, 0);
        world.playSound(targetLoc, Sound.ENTITY_FISHING_BOBBER_SPLASH, 0.95f, 1.2f);
        world.playSound(targetLoc, Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, 1.0f, 1.1f);
        world.playSound(targetLoc, Sound.ENTITY_COD_FLOP, 0.9f, 1.3f);
        world.spawnParticle(Particle.SPLASH, burst, 18, 0.35, 0.4, 0.35);
        world.spawnParticle(Particle.BUBBLE_POP, burst, 10, 0.3, 0.35, 0.3, 0.03);
        world.spawnParticle(
                Particle.DUST_COLOR_TRANSITION,
                burst,
                10,
                0.35,
                0.35,
                0.35,
                0,
                BasinParticles.SEA_FOAM);
        var meta = item.getItemMeta();
        int uses =
                meta.getPersistentDataContainer()
                                .getOrDefault(SLIME_USES, PersistentDataType.INTEGER, 0)
                        + 1;
        attacker.setCooldown(item, BasinLoot.SLIME.cooldownTicks());
        if (uses >= MAX_SLIME_USES) {
            consume(attacker, item);
        } else {
            meta.getPersistentDataContainer().set(SLIME_USES, PersistentDataType.INTEGER, uses);
            item.setItemMeta(meta);
            attacker.getInventory().setItemInMainHand(item);
        }
        CoreMessages.sendActionBar(
                attacker,
                MessageConfig.codeText(
                        "games.HotyCodyDusky.items.slime-hit",
                        victim.getName(),
                        MAX_SLIME_USES - uses));
        CoreMessages.sendActionBar(
                victim, MessageConfig.codeText("games.HotyCodyDusky.items.slime-struck"));
        return true;
    }

    private boolean validSlimeTarget(Player attacker, Player victim, double maxDistSq) {
        return !attacker.equals(victim)
                && area.canUseBasinItem(victim)
                && area.arenaOf(attacker.getUniqueId()) == area.arenaOf(victim.getUniqueId())
                && attacker.getWorld() == victim.getWorld()
                && attacker.canSee(victim)
                && attacker.hasLineOfSight(victim)
                && attacker.getEyeLocation().distanceSquared(victim.getEyeLocation()) <= maxDistSq;
    }

    private Player findConeSlimeTarget(Player attacker) {
        Entity exact = attacker.getTargetEntity(4);
        if (exact instanceof Player candidate && validSlimeTarget(attacker, candidate, 20.25)) {
            return candidate;
        }
        int arena = area.arenaOf(attacker.getUniqueId());
        Vector look = attacker.getEyeLocation().getDirection().normalize();
        Location eye = attacker.getEyeLocation();
        Player best = null;
        double bestScore = Double.MAX_VALUE;
        for (Player candidate : targets(arena)) {
            if (!validSlimeTarget(attacker, candidate, 16.0)) continue;
            Vector toTarget = candidate.getEyeLocation().toVector().subtract(eye.toVector());
            double distSq = toTarget.lengthSquared();
            if (distSq < 1e-4) return candidate;
            if (toTarget.clone().normalize().dot(look) < 0.50) continue;
            if (distSq < bestScore) {
                bestScore = distSq;
                best = candidate;
            }
        }
        return best;
    }

    private DecoyRunner resolveDecoy(Entity entity) {
        UUID id = entity.getUniqueId();
        DecoyRunner direct = decoys.get(id);
        if (direct != null) return direct;
        UUID modelId = decoyBodyToModel.get(id);
        return modelId == null ? null : decoys.get(modelId);
    }

    boolean isDecoy(Entity entity) {
        return resolveDecoy(entity) != null;
    }

    boolean decoyHit(Player attacker, Entity entity) {
        DecoyRunner decoy = resolveDecoy(entity);
        if (decoy == null) return false;
        if (!active(decoy.lifetime)
                || !area.canUseBasinItem(attacker)
                || area.arenaOf(attacker.getUniqueId()) != decoy.lifetime.arena()) {
            return true;
        }
        if (area.holdsFish(attacker)) {
            PlayerDecoy.mislead(attacker);
            attacker.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 60, 1));
            Location burst = entity.getLocation().add(0, 1.0, 0);
            var world = burst.getWorld();
            world.playSound(burst, Sound.ENTITY_SQUID_SQUIRT, 1.0f, 1.1f);
            world.playSound(burst, Sound.ENTITY_COD_FLOP, 1.0f, 0.85f);
            world.spawnParticle(Particle.SQUID_INK, burst, 14, 0.3, 0.4, 0.3, 0.04);
            world.spawnParticle(Particle.SPLASH, burst, 16, 0.35, 0.4, 0.35);
            world.spawnParticle(
                    Particle.DUST_COLOR_TRANSITION,
                    burst,
                    10,
                    0.35,
                    0.4,
                    0.35,
                    0,
                    BasinParticles.ABYSS_INK);
            CoreMessages.sendActionBar(
                    attacker, MessageConfig.codeText("games.HotyCodyDusky.items.decoy-tricked"));
            Player owner = Bukkit.getPlayer(decoy.lifetime.owner());
            if (owner != null && !owner.equals(attacker) && area.canUseBasinItem(owner)) {
                owner.playSound(owner, Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.7f, 1.35f);
                CoreMessages.sendActionBar(
                        owner,
                        MessageConfig.codeText(
                                "games.HotyCodyDusky.items.decoy-triggered", attacker.getName()));
            }
            removeDecoy(decoy.model);
        } else {
            attacker.playSound(entity.getLocation(), Sound.ENTITY_ARMOR_STAND_HIT, 0.45f, 1.4f);
            CoreMessages.sendActionBar(
                    attacker, MessageConfig.codeText("games.HotyCodyDusky.items.decoy-whisper"));
        }
        return true;
    }

    boolean use(Player player, ItemStack stack) {
        return use(player, stack, null, null);
    }

    boolean use(Player player, ItemStack stack, Block clickedBlock, BlockFace clickedFace) {
        BasinLoot kind = BasinLoot.of(stack);
        if (kind == null) return false;
        if (!area.canUseBasinItem(player)) return true;
        if (kind == BasinLoot.PEARL && !area.slot().getGameConfig().pearlEnabled()) return true;
        if (!area.activeWave()
                && (kind == BasinLoot.CLOCK
                        || kind == BasinLoot.COMPASS
                        || kind == BasinLoot.KEY
                        || kind == BasinLoot.SLIME
                        || kind == BasinLoot.COBWEB
                        || kind == BasinLoot.DECOY
                        || kind == BasinLoot.HORN
                        || kind == BasinLoot.TRIDENT
                        || kind == BasinLoot.BAIT)) {
            CoreMessages.sendActionBar(
                    player, MessageConfig.codeText("games.HotyCodyDusky.tool-wait-wave"));
            return true;
        }
        // Only Wind Charges remain blocked inside a fish cage; Pearl and Chorus can break out!
        if (isJailed(player) && kind == BasinLoot.WIND) {
            CoreMessages.sendActionBar(
                    player, MessageConfig.codeText("games.HotyCodyDusky.tool-jailed"));
            return true;
        }
        if (player.hasCooldown(stack)) return true;
        if (kind == BasinLoot.HORN && stack.getType() == Material.GOAT_HORN) {
            ItemStack hornStack = kind.stack();
            hornStack.setAmount(stack.getAmount());
            player.getInventory().setItemInMainHand(hornStack);
            player.startUsingItem(EquipmentSlot.HAND);
            return true;
        }
        int arena = area.arenaOf(player.getUniqueId());
        Location at = player.getLocation();
        switch (kind) {
            case VEST -> {
                CoreMessages.sendActionBar(
                        player, MessageConfig.codeText("games.HotyCodyDusky.items.vest-passive"));
                return true;
            }
            case TOTEM -> {
                CoreMessages.sendActionBar(
                        player, MessageConfig.codeText("games.HotyCodyDusky.items.totem-passive"));
                return true;
            }
            case TRIDENT, BAIT, MUSHROOM, SMOKE, CHORUS, HORN -> {
                return false; // Native charge, throw or consume animation.
            }
            case KEY -> {
                Entity target = player.getTargetEntity(4);
                if (!useKey(player, target)) {
                    CoreMessages.sendActionBar(
                            player, MessageConfig.codeText("games.HotyCodyDusky.tool-no-target"));
                }
                return true;
            }
            case SLIME -> {
                return useSlime(player, null);
            }
            case COBWEB -> {
                boolean placed =
                        nets.cast(
                                player,
                                clickedBlock,
                                clickedFace,
                                tick,
                                area.arenaSpawn(arena),
                                loc -> area.withinArena(arena, loc));
                if (!placed) {
                    CoreMessages.sendActionBar(
                            player,
                            MessageConfig.codeText("games.HotyCodyDusky.items.cobweb-blocked"));
                    return true;
                }
                var meta = stack.getItemMeta();
                int uses =
                        meta.getPersistentDataContainer()
                                        .getOrDefault(NET_USES, PersistentDataType.INTEGER, 0)
                                + 1;
                player.setCooldown(stack, kind.cooldownTicks());
                if (uses >= BasinNets.MAX_CHARGES) {
                    consume(player, stack);
                } else {
                    meta.getPersistentDataContainer()
                            .set(NET_USES, PersistentDataType.INTEGER, uses);
                    stack.setItemMeta(meta);
                    player.getInventory().setItemInMainHand(stack);
                }
                CoreMessages.sendActionBar(
                        player,
                        MessageConfig.codeText(
                                "games.HotyCodyDusky.items.cobweb-cast",
                                BasinNets.MAX_CHARGES - uses));
                return true;
            }
            case CLOCK -> {
                if (!area.freezeClock(player)) {
                    CoreMessages.sendActionBar(
                            player,
                            MessageConfig.codeText("games.HotyCodyDusky.tool-clock-frozen"));
                    return true;
                }
                player.getWorld()
                        .spawnParticle(
                                Particle.DUST_COLOR_TRANSITION,
                                at.clone().add(0, 1.1, 0),
                                14,
                                0.4,
                                0.4,
                                0.4,
                                0,
                                BasinParticles.SEA_FOAM);
                for (Player p : targets(arena)) {
                    p.playSound(p, Sound.BLOCK_CONDUIT_DEACTIVATE, 0.85f, 1.45f);
                }
            }
            case COMPASS -> {
                Player target =
                        targets(arena).stream()
                                .filter(t -> area.holdsFish(t) != area.holdsFish(player))
                                .min(
                                        Comparator.comparingDouble(
                                                t -> t.getLocation().distanceSquared(at)))
                                .orElse(null);
                var meta = (CompassMeta) stack.getItemMeta();
                int scans =
                        meta.getPersistentDataContainer()
                                        .getOrDefault(SCANS, PersistentDataType.INTEGER, 0)
                                + 1;
                if (scans > 4) {
                    consume(player, stack);
                    return true;
                }
                if (target == null) {
                    CoreMessages.sendActionBar(
                            player, MessageConfig.codeText("games.HotyCodyDusky.tool-no-target"));
                    return true;
                }
                meta.setLodestone(target.getLocation());
                meta.setLodestoneTracked(false);
                meta.getPersistentDataContainer().set(SCANS, PersistentDataType.INTEGER, scans);
                stack.setItemMeta(meta);
                reveal(player, target, 40);
                compassLocatorUntil.put(player.getUniqueId(), tick + COMPASS_LOCATOR_TICKS);
                area.refreshLocatorForPlayer(player);
                player.playSound(player, Sound.ITEM_LODESTONE_COMPASS_LOCK, 1, 1);
                target.playSound(target, Sound.BLOCK_CONDUIT_ATTACK_TARGET, 0.85f, 1.35f);
                target.playSound(target, Sound.ENTITY_COD_FLOP, 0.6f, 1.5f);
                CoreMessages.sendActionBar(
                        target, MessageConfig.codeText("games.HotyCodyDusky.items.compass-warn"));
                player.setCooldown(stack, kind.cooldownTicks());
                if (scans == 4) consume(player, stack);
                else player.getInventory().setItemInMainHand(stack);
                CoreMessages.sendActionBar(
                        player,
                        MessageConfig.codeText(
                                "games.HotyCodyDusky.items.compass-result",
                                target.getName(),
                                4 - scans));
                return true;
            }
            case DECOY -> {
                spawnMovingDecoy(player);
            }
            case PEARL, WIND -> {
                Snowball projectile = player.launchProjectile(Snowball.class);
                projectile.setPersistent(false);
                projectile.setItem(stack.asOne());
                shots.put(projectile.getUniqueId(), new Shot(kind, owned(player, 10)));
            }
        }
        if (kind.cooldownTicks() > 0) player.setCooldown(stack, kind.cooldownTicks());
        consume(player, stack);
        return true;
    }

    private void spawnMovingDecoy(Player player) {
        Location start = player.getLocation();
        Vector heading = start.getDirection().setY(0);
        if (heading.lengthSquared() < 0.01) heading = new Vector(0, 0, 1);
        else heading.normalize();
        Zombie body =
                player.getWorld()
                        .spawn(
                                start,
                                Zombie.class,
                                e -> {
                                    e.setPersistent(false);
                                    e.setShouldBurnInDay(false);
                                    e.setCanPickupItems(false);
                                    e.setAdult();
                                    e.setSilent(true);
                                    e.setInvulnerable(true);
                                    e.setRemoveWhenFarAway(false);
                                    Bukkit.getMobGoals().removeAllGoals(e);
                                    e.addPotionEffect(
                                            new PotionEffect(
                                                    PotionEffectType.INVISIBILITY,
                                                    -1,
                                                    0,
                                                    false,
                                                    false));
                                    e.setCollidable(false);
                                    AttributeInstance step = e.getAttribute(Attribute.STEP_HEIGHT);
                                    if (step != null && step.getModifier(DECOY_STEP) == null) {
                                        step.addTransientModifier(
                                                new AttributeModifier(
                                                        DECOY_STEP,
                                                        1.0,
                                                        AttributeModifier.Operation.ADD_NUMBER));
                                    }
                                });
        Mannequin doublePlayer = null;
        try {
            doublePlayer =
                    PlayerDecoy.spawn(
                            player,
                            e -> {
                                e.setCollidable(false);
                                area.copyAppearance(player, e);
                            });
            DecoyRunner runner =
                    new DecoyRunner(
                            body.getUniqueId(),
                            doublePlayer.getUniqueId(),
                            owned(player, DECOY_DURATION_SECONDS),
                            heading);
            runner.goal =
                    chooseDecoyGoal(area.arenaOf(player.getUniqueId()), start, heading, false);
            decoys.put(doublePlayer.getUniqueId(), runner);
            decoyBodyToModel.put(body.getUniqueId(), doublePlayer.getUniqueId());
            start.getWorld().playSound(start, Sound.ENTITY_BOAT_PADDLE_WATER, 0.9f, 1.25f);
            start.getWorld()
                    .spawnParticle(
                            Particle.DUST_COLOR_TRANSITION,
                            start.clone().add(0, 1.0, 0),
                            10,
                            0.3,
                            0.4,
                            0.3,
                            0,
                            BasinParticles.SEA_FOAM);
        } catch (RuntimeException failure) {
            if (doublePlayer != null) {
                decoys.remove(doublePlayer.getUniqueId());
                doublePlayer.remove();
            }
            decoyBodyToModel.remove(body.getUniqueId());
            body.remove();
            throw failure;
        }
    }

    void finishConsumption(Player player, BasinLoot kind) {
        if (kind == BasinLoot.HORN) {
            horn.blow(player.getUniqueId(), area.arenaOf(player.getUniqueId()), tick);
        } else if (kind == BasinLoot.BAIT) {
            restoreSize(player.getUniqueId());
            clearReveals(key -> key.target().equals(player.getUniqueId()));
            player.removePotionEffect(PotionEffectType.GLOWING);
            player.removePotionEffect(PotionEffectType.SPEED);
            area.shedFish(player);
            player.playSound(player, Sound.BLOCK_BELL_RESONATE, 1, 1.5f);
        } else if (kind == BasinLoot.MUSHROOM) {
            var scale = player.getAttribute(Attribute.SCALE);
            if (scale == null) return;
            if (scale.getModifier(SHRUNK) == null)
                scale.addTransientModifier(
                        new AttributeModifier(
                                SHRUNK, -0.5, AttributeModifier.Operation.ADD_NUMBER));
            shrunk.put(player.getUniqueId(), second + 10);
            player.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 200, 0));
            player.getWorld()
                    .playSound(
                            player.getLocation(), Sound.ENTITY_PUFFER_FISH_BLOW_OUT, 0.9f, 1.35f);
        }
    }

    void conceal(Player player) {
        smoke.conceal(player);
    }

    void trackThrown(Player owner, Projectile projectile, BasinLoot kind) {
        if (projectile instanceof Trident trident)
            trident.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
        projectile.setPersistent(false);
        shots.put(projectile.getUniqueId(), new Shot(kind, owned(owner, 60)));
    }

    private static void consume(Player player, ItemStack stack) {
        if (stack.getAmount() <= 1) player.getInventory().setItemInMainHand(null);
        else {
            stack.setAmount(stack.getAmount() - 1);
            player.getInventory().setItemInMainHand(stack);
        }
    }

    boolean isGameTrident(Entity entity) {
        return entity instanceof Trident && shots.containsKey(entity.getUniqueId());
    }

    boolean hit(
            Projectile projectile,
            Entity target,
            org.bukkit.block.Block block,
            org.bukkit.block.BlockFace face) {
        Shot shot = shots.get(projectile.getUniqueId());
        if (shot == null) return false;
        if (shot.kind() == BasinLoot.TRIDENT && target != null) {
            if (target instanceof Player victim && active(shot.lifetime())) {
                Player owner = Bukkit.getPlayer(shot.lifetime().owner());
                if (owner != null) area.passFish(owner, victim, projectile.getLocation());
            }
            // Vanilla marks the trident as spent on impact and lets it fall until it hits a block.
            return false;
        }
        shots.remove(projectile.getUniqueId());
        Location at = projectile.getLocation();
        if (block != null && face != null)
            at = block.getRelative(face).getLocation().add(0.5, 0.5, 0.5);
        projectile.remove();
        if (shot.kind() == BasinLoot.TRIDENT
                || !active(shot.lifetime())
                || !area.withinArena(shot.lifetime().arena(), at)) return true;
        Player owner = Bukkit.getPlayer(shot.lifetime().owner());
        if (owner == null) return true;
        switch (shot.kind()) {
            case PEARL -> {
                if (!area.slot().getGameConfig().pearlEnabled()) return true;
                boolean wasJailed = isJailed(owner);
                if (land(owner, at) && wasJailed) {
                    releasePrisonOnEscape(owner, owner.getLocation());
                }
            }
            case SMOKE -> {
                smoke.land(
                        at.getBlock(),
                        tick,
                        b -> area.withinArena(shot.lifetime().arena(), b.getLocation()));
                at.getWorld().playSound(at, Sound.BLOCK_POWDER_SNOW_PLACE, 1, 0.7f);
            }
            case WIND -> {
                at.getWorld().spawnParticle(Particle.GUST, at, 1);
                at.getWorld()
                        .spawnParticle(
                                Particle.DUST, at, 12, 0.6, 0.4, 0.6, 0, BasinParticles.SPRAY);
                for (Player p : targets(shot.lifetime().arena())) {
                    Vector away = p.getLocation().toVector().subtract(at.toVector());
                    if (away.lengthSquared() > 16 || isJailed(p)) continue;
                    away.setY(0);
                    if (away.lengthSquared() > 0.01) away.normalize().multiply(0.9);
                    area.movement().applyImpulse(p, away.setY(0.85), 20);
                }
            }
            default ->
                    throw new IllegalStateException("Unexpected Basin projectile " + shot.kind());
        }
        return true;
    }

    private boolean land(Player p, Location candidate) {
        Location dest = candidate.toBlockLocation().add(0.5, 0, 0.5);
        for (int i = 0; i < 14; i++, dest.subtract(0, 1, 0)) {
            if (!area.insideBasin(area.arenaOf(p.getUniqueId()), dest)) return false;
            var safe =
                    SpawnScatterUtil.supported(
                            dest, at -> area.insideBasin(area.arenaOf(p.getUniqueId()), at));
            if (safe == null || safe.getY() != dest.getY()) continue;
            dest.setDirection(p.getLocation().getDirection());
            return p.teleport(dest);
        }
        return false;
    }

    private void restoreSize(UUID id) {
        if (shrunk.remove(id) == null) return;
        Player player = Bukkit.getPlayer(id);
        if (player != null) {
            if (player.getAttribute(Attribute.SCALE) != null)
                player.getAttribute(Attribute.SCALE).removeModifier(SHRUNK);
            if (player.isOnline())
                player.getWorld()
                        .playSound(
                                player.getLocation(),
                                Sound.ENTITY_PUFFER_FISH_BLOW_UP,
                                0.85f,
                                1.15f);
        }
    }
}
