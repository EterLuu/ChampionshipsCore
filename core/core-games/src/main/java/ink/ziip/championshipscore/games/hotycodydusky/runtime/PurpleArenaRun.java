package ink.ziip.championshipscore.games.hotycodydusky.runtime;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;

import org.bukkit.*;
import org.bukkit.attribute.*;
import org.bukkit.entity.*;
import org.bukkit.potion.*;
import org.bukkit.util.Vector;

import java.util.*;

final class PurpleArenaRun {
    enum Ability {
        SPEED(Material.SUGAR),
        INVISIBLE(Material.PHANTOM_MEMBRANE),
        DARKNESS(Material.INK_SAC),
        CORRUPTION(Material.BLUE_DYE),
        REACH(Material.BLAZE_ROD),
        CLONE(Material.RABBIT_HIDE);

        final Material icon;
        final String messageKey;

        Ability(Material icon) {
            this.icon = icon;
            messageKey = "games.HotyCodyDusky.items.skill-" + name().toLowerCase(Locale.ROOT);
        }

        String title() {
            return MessageConfig.codeText(messageKey);
        }
    }

    private record Clone(UUID body, UUID model, UUID owner, int expires) {}

    private static final int SKILL_COOLDOWN_TICKS = 300;
    private static final NamespacedKey REACH = new NamespacedKey("championshipscore", "hoty_reach");
    private static final NamespacedKey CLONE_STEP =
            new NamespacedKey("championshipscore", "hoty_clone_step");
    private final HotyCodyDuskySession area;
    private final PurpleCorruption corruption;
    private final BasinFootprints tracks;
    private final Map<Integer, PurpleLift> lifts = new HashMap<>();
    private final Map<Integer, PurpleRope> ropes = new HashMap<>();
    private final Map<UUID, Ability> selections = new HashMap<>();
    private final Map<UUID, Integer> cooldown = new HashMap<>(),
            reach = new HashMap<>(),
            spread = new HashMap<>(),
            inkBlinded = new HashMap<>(),
            nextInkPulse = new HashMap<>();
    private final Set<UUID> invisible = new HashSet<>();
    private final Map<UUID, Clone> clones = new HashMap<>();

    private int now;

    PurpleArenaRun(HotyCodyDuskySession area, RuntimePlugin plugin) {
        this.area = area;
        corruption = new PurpleCorruption(area);
        tracks = new BasinFootprints(plugin);
    }

    Ability selected(Player player) {
        return selected(player.getUniqueId());
    }

    Ability selected(UUID id) {
        return selections.getOrDefault(id, Ability.SPEED);
    }

    boolean isSkillReady(UUID id) {
        return cooldown.getOrDefault(id, 0) <= now;
    }

    boolean isStealthed(UUID id) {
        return invisible.contains(id);
    }

    boolean cycle(Player p) {
        if (!area.canUseBasinItem(p)) return false;
        Ability[] abilities = Ability.values();
        UUID id = p.getUniqueId();
        Ability selected = abilities[(selected(p).ordinal() + 1) % abilities.length];
        selections.put(id, selected);
        if (area.holdsFish(p)) area.showSkill(p, selected);
        area.invalidatePlayerSidebar(p);
        hint(p, "games.HotyCodyDusky.items.ability", selected.title());
        return true;
    }

    private static void hint(Player p, String key, Object... args) {
        CoreMessages.sendActionBar(p, MessageConfig.codeText(key, args));
    }

    boolean activate(Player player) {
        if (!area.holdsFish(player) || !area.canUseBasinItem(player) || !area.activeWave())
            return false;
        UUID id = player.getUniqueId();
        int remaining = cooldown.getOrDefault(id, 0) - now;
        if (remaining > 0) {
            hint(player, "games.HotyCodyDusky.items.cooldown", (remaining + 19) / 20);
            return true;
        }
        Ability ability = selected(player);
        cooldown.put(id, now + SKILL_COOLDOWN_TICKS);
        area.invalidatePlayerSidebar(player);
        player.playSound(player, Sound.BLOCK_CHORUS_FLOWER_GROW, 1, 2);
        player.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 200, 2));
        switch (ability) {
            case SPEED -> player.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 100, 3));
            case INVISIBLE -> {
                invisible.add(id);
                area.setHolderStealthArmor(player, true);
                player.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, 400, 0));
                player.getWorld()
                        .spawnParticle(
                                Particle.DUST_COLOR_TRANSITION,
                                player.getLocation().add(0, 1.0, 0),
                                12,
                                0.3,
                                0.45,
                                0.3,
                                0,
                                BasinParticles.SEA_FOAM);
            }
            case DARKNESS ->
                    nearbyRunners(player, 20, 5)
                            .forEach(
                                    target -> {
                                        target.addPotionEffect(
                                                new PotionEffect(
                                                        PotionEffectType.DARKNESS, 200, 0));
                                        UUID victimId = target.getUniqueId();
                                        inkBlinded.put(victimId, now + 200);
                                        nextInkPulse.put(victimId, now + 10);
                                        Location head = target.getLocation().add(0, 1.35, 0);
                                        target.getWorld()
                                                .playSound(
                                                        head,
                                                        Sound.ENTITY_SQUID_SQUIRT,
                                                        1.0f,
                                                        0.95f);
                                        target.getWorld()
                                                .spawnParticle(
                                                        Particle.SQUID_INK,
                                                        head,
                                                        16,
                                                        0.3,
                                                        0.35,
                                                        0.3,
                                                        0.04);
                                        target.getWorld()
                                                .spawnParticle(
                                                        Particle.DUST_COLOR_TRANSITION,
                                                        head,
                                                        10,
                                                        0.35,
                                                        0.35,
                                                        0.35,
                                                        0,
                                                        BasinParticles.ABYSS_INK);
                                        hint(target, "games.HotyCodyDusky.items.darkness-hit");
                                    });
            case CORRUPTION -> {
                splashAhead(player);
                spread.put(id, now + 100);
            }
            case REACH -> {
                AttributeInstance range = player.getAttribute(Attribute.ENTITY_INTERACTION_RANGE);
                if (range != null && range.getModifier(REACH) == null) {
                    range.addTransientModifier(
                            new AttributeModifier(
                                    REACH, 3, AttributeModifier.Operation.MULTIPLY_SCALAR_1));
                    reach.put(id, now + 200);
                    Location loc = player.getLocation();
                    loc.getWorld().playSound(loc, Sound.ENTITY_FISHING_BOBBER_THROW, 1.0f, 1.2f);
                    loc.getWorld().playSound(loc, Sound.ITEM_TRIDENT_RIPTIDE_1, 0.55f, 1.55f);
                    loc.getWorld()
                            .spawnParticle(
                                    Particle.DUST_COLOR_TRANSITION,
                                    loc.clone().add(0, 1.1, 0),
                                    12,
                                    0.35,
                                    0.3,
                                    0.35,
                                    0,
                                    BasinParticles.SEA_FOAM);
                }
            }
            case CLONE -> {
                Zombie body =
                        player.getWorld()
                                .spawn(
                                        player.getLocation(),
                                        Zombie.class,
                                        e -> {
                                            e.setPersistent(false);
                                            e.setShouldBurnInDay(false);
                                            e.setCanPickupItems(false);
                                            e.setAdult();
                                            e.setSilent(true);
                                            e.setInvulnerable(true);
                                            Bukkit.getMobGoals().removeAllGoals(e);
                                            e.addPotionEffect(
                                                    new PotionEffect(
                                                            PotionEffectType.INVISIBILITY,
                                                            -1,
                                                            0,
                                                            false,
                                                            false));
                                            e.setCollidable(false);
                                            AttributeInstance step =
                                                    e.getAttribute(Attribute.STEP_HEIGHT);
                                            if (step != null
                                                    && step.getModifier(CLONE_STEP) == null) {
                                                step.addTransientModifier(
                                                        new AttributeModifier(
                                                                CLONE_STEP,
                                                                1.0,
                                                                AttributeModifier.Operation
                                                                        .ADD_NUMBER));
                                            }
                                        });
                try {
                    Mannequin model =
                            player.getWorld()
                                    .spawn(
                                            player.getLocation(),
                                            Mannequin.class,
                                            e -> {
                                                e.setPersistent(false);
                                                e.setImmovable(true);
                                                e.setInvulnerable(true);
                                                e.setCollidable(false);
                                                area.copyAppearance(player, e);
                                            });
                    clones.put(
                            id, new Clone(body.getUniqueId(), model.getUniqueId(), id, now + 250));
                } catch (RuntimeException failure) {
                    body.remove();
                    throw failure;
                }
            }
        }
        return true;
    }

    private void splashAhead(Player holder) {
        UUID source = holder.getUniqueId();
        var targets = new ArrayList<>(nearbyRunners(holder, 100, 2));
        targets.add(holder);
        for (Player target : targets) {
            Location at = target.getLocation();
            corruption.spread(
                    at.add(at.getDirection().multiply(2)),
                    area.arenaOf(source),
                    source,
                    2,
                    10,
                    now);
        }
    }

    void splashOnCapture(Player player) {
        corruption.spread(
                player.getLocation(), area.arenaOf(player.getUniqueId()), null, 3, 15, now);
    }

    void stampDecoyStep(Zombie body, Player owner, int tick) {
        tracks.cloneStep(body, owner, tick);
    }

    void forgetDecoyStep(UUID bodyId) {
        tracks.forget(bodyId);
    }

    private List<Player> nearbyRunners(Player source, double range, int limit) {
        int arena = area.arenaOf(source.getUniqueId());
        Location at = source.getLocation();
        return area.participants().stream()
                .map(Bukkit::getPlayer)
                .filter(Objects::nonNull)
                .filter(
                        p ->
                                area.arenaOf(p.getUniqueId()) == arena
                                        && !area.holdsFish(p)
                                        && area.canUseBasinItem(p)
                                        && p.getLocation().distanceSquared(at) <= range * range)
                .sorted(Comparator.comparingDouble(p -> p.getLocation().distanceSquared(at)))
                .limit(limit)
                .toList();
    }

    boolean recentlyClickedRope(Player p) {
        PurpleRope rope = ropes.get(area.arenaOf(p.getUniqueId()));
        return rope != null && rope.recentlyClicked(p.getUniqueId(), now);
    }

    boolean handleRope(Player p, Entity target, boolean right) {
        PurpleRope rope = ropes.get(area.arenaOf(p.getUniqueId()));
        return rope != null && rope.click(p, target, right, now);
    }

    private Location origin(int index) {
        return area.slot()
                .getGameConfig()
                .getCopyGrid()
                .origin(index)
                .toLocation(Bukkit.getWorld(area.slot().getWorldName()));
    }

    private List<Player> arenaPlayers(int arena) {
        List<Player> players = new ArrayList<>();
        for (UUID id : area.participants()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null
                    && area.arenaOf(id) == arena
                    && !area.getDeathPlayer().contains(id)
                    && area.isGameplayParticipant(p)
                    && area.isInsideAssignedArena(p)) players.add(p);
        }
        return players;
    }

    boolean pressLift(Player p, Entity target) {
        if (!target.getScoreboardTags().contains("elevator.interaction")
                || !area.canUseBasinItem(p)
                || !target.getWorld().equals(p.getWorld())
                || target.getLocation().distanceSquared(p.getLocation()) > 36) return false;
        int arena = area.arenaOf(p.getUniqueId());
        var lift = lifts.get(arena);
        return lift != null && lift.press(target, arenaPlayers(arena), now);
    }

    void dismount(UUID id) {
        int arena = area.arenaOf(id);
        PurpleLift lift = lifts.get(arena);
        if (lift != null) lift.dismount(id, now);
        PurpleRope rope = ropes.get(arena);
        if (rope != null) rope.dismount(id);
    }

    void tick(int ticks) {
        now = ticks;
        var config = area.slot().getGameConfig();
        Map<Integer, List<Player>> groups = new HashMap<>();
        for (UUID id : area.participants()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null
                    && !area.getDeathPlayer().contains(id)
                    && area.isGameplayParticipant(p)
                    && area.isInsideAssignedArena(p))
                groups.computeIfAbsent(area.arenaOf(id), k -> new ArrayList<>()).add(p);
        }
        groups.values().removeIf(players -> players.size() < 2);
        if (now % 5 == 0 && area.basinItems() != null)
            groups.values().forEach(players -> players.forEach(area.basinItems().tools::conceal));
        if (now % 20 == 0) {
            var marks = new BasinParticleFrame();
            for (var players : groups.values())
                for (Player player : players)
                    if (area.holdsFish(player)
                            && !player.hasPotionEffect(PotionEffectType.INVISIBILITY))
                        marks.add(player.getLocation().add(0, 1.25, 0));
            marks.show(
                    24,
                    2,
                    (viewer, at) ->
                            viewer.spawnParticle(
                                    Particle.DUST, at, 4, .28, .5, .28, 0, BasinParticles.COD));
        }
        tracks.tick(now, groups);
        for (Clone clone : clones.values()) {
            Player owner = Bukkit.getPlayer(clone.owner());
            if (owner != null
                    && area.holdsFish(owner)
                    && area.canUseBasinItem(owner)
                    && Bukkit.getEntity(clone.body()) instanceof Zombie body)
                tracks.cloneStep(body, owner, now);
        }
        var caught = new ArrayList<UUID>();
        for (var entry : groups.entrySet()) {
            int arena = entry.getKey();
            if (config.getEscapeRope() != null)
                ropes.computeIfAbsent(
                                arena,
                                k ->
                                        new PurpleRope(
                                                area,
                                                origin(k),
                                                config.getEscapeRope(),
                                                config.getQuicksand()))
                        .tick(ticks, entry.getValue(), caught);
            if (ticks % 20 == 0 && area.activeWave() && !config.getMeteorSpawns().isEmpty()) {
                var items = area.basinItems();
                corruption.launch(arena, items == null ? List.of() : items.occupied(arena), now);
            }
            if (config.getElevatorBase() != null)
                lifts.computeIfAbsent(
                                arena, k -> new PurpleLift(origin(k).add(config.getElevatorBase())))
                        .tick(entry.getValue(), ticks);
        }
        if (!caught.isEmpty()) area.capture(caught, true);
        for (UUID id : List.copyOf(cooldown.keySet())) {
            if (now >= cooldown.get(id)) {
                cooldown.remove(id);
                Player p = Bukkit.getPlayer(id);
                if (p != null) area.invalidatePlayerSidebar(p);
            }
        }
        for (UUID id : List.copyOf(reach.keySet())) {
            if (now >= reach.get(id)) removeReach(id, true);
        }
        for (UUID id : List.copyOf(invisible)) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && !p.hasPotionEffect(PotionEffectType.INVISIBILITY)) {
                invisible.remove(id);
                if (area.holdsFish(p)) area.setHolderStealthArmor(p, false);
            }
        }
        tickInkProximityPulse(groups);
        if (now % 5 == 0) {
            for (UUID id : List.copyOf(spread.keySet())) {
                Player p = Bukkit.getPlayer(id);
                if (now > spread.get(id)
                        || p == null
                        || !area.holdsFish(p)
                        || !area.canUseBasinItem(p)) {
                    spread.remove(id);
                    continue;
                }
                splashAhead(p);
            }
            for (Clone clone : List.copyOf(clones.values())) tickClone(clone);
        }
        corruption.tick(now, groups);
    }

    private void tickInkProximityPulse(Map<Integer, List<Player>> groups) {
        if (inkBlinded.isEmpty()) return;
        for (UUID victimId : List.copyOf(inkBlinded.keySet())) {
            Player victim = Bukkit.getPlayer(victimId);
            if (victim == null
                    || now >= inkBlinded.get(victimId)
                    || !victim.hasPotionEffect(PotionEffectType.DARKNESS)
                    || area.holdsFish(victim)
                    || !area.canUseBasinItem(victim)) {
                inkBlinded.remove(victimId);
                nextInkPulse.remove(victimId);
                continue;
            }
            if (now < nextInkPulse.getOrDefault(victimId, 0)) continue;
            List<Player> arenaGroup = groups.get(area.arenaOf(victimId));
            if (arenaGroup == null) continue;
            Location at = victim.getLocation();
            double closestSq = Double.MAX_VALUE;
            for (Player other : arenaGroup) {
                if (area.holdsFish(other) && other.getWorld() == at.getWorld()) {
                    closestSq = Math.min(closestSq, other.getLocation().distanceSquared(at));
                }
            }
            if (closestSq <= 64.0) {
                victim.playSound(victim, Sound.BLOCK_NOTE_BLOCK_BASEDRUM, 0.95f, 0.75f);
                victim.playSound(victim, Sound.BLOCK_CONDUIT_ATTACK_TARGET, 0.75f, 1.35f);
                victim.playSound(victim, Sound.ENTITY_COD_FLOP, 0.8f, 1.2f);
                nextInkPulse.put(victimId, now + 10);
            } else if (closestSq <= 256.0) {
                victim.playSound(victim, Sound.BLOCK_NOTE_BLOCK_BASEDRUM, 0.75f, 0.6f);
                victim.playSound(victim, Sound.BLOCK_CONDUIT_AMBIENT_SHORT, 0.75f, 1.15f);
                victim.playSound(victim, Sound.ENTITY_COD_FLOP, 0.45f, 0.95f);
                nextInkPulse.put(victimId, now + 18);
            } else if (closestSq <= 676.0) {
                victim.playSound(victim, Sound.BLOCK_CONDUIT_AMBIENT_SHORT, 0.55f, 0.9f);
                victim.playSound(victim, Sound.BLOCK_BUBBLE_COLUMN_WHIRLPOOL_AMBIENT, 0.5f, 0.85f);
                nextInkPulse.put(victimId, now + 28);
            } else {
                nextInkPulse.put(victimId, now + 20);
            }
        }
    }

    private void tickClone(Clone clone) {
        Player owner = Bukkit.getPlayer(clone.owner());
        Entity body = Bukkit.getEntity(clone.body());
        if (!(body instanceof Zombie zombie)
                || now >= clone.expires()
                || owner == null
                || !area.holdsFish(owner)
                || !area.canUseBasinItem(owner)) {
            removeClone(clone.owner());
            return;
        }
        Entity model = Bukkit.getEntity(clone.model());
        if (model == null) {
            removeClone(clone.owner());
            return;
        }
        Location at = zombie.getLocation();
        Vector vel = zombie.getVelocity();
        if (vel.getX() * vel.getX() + vel.getZ() * vel.getZ() > 0.002) {
            at.setDirection(new Vector(vel.getX(), 0, vel.getZ()));
        }
        model.teleport(at);
        Player target =
                nearbyRunners(owner, 180, Integer.MAX_VALUE).stream()
                        .min(Comparator.comparingDouble(p -> p.getLocation().distanceSquared(at)))
                        .orElse(null);
        if (target == null) return;
        double speed =
                area.basinItems() != null && area.basinItems().tools.isInSnowSmoke(at) ? 0.72 : 1.3;
        zombie.getPathfinder().moveTo(target, speed);
        if (target.getLocation().distanceSquared(at) <= 3 && zombie.hasLineOfSight(target)) {
            area.passFishFromClone(owner, target, at);
        }
    }

    Entity cloneModel(UUID owner) {
        Clone clone = clones.get(owner);
        return clone == null ? null : Bukkit.getEntity(clone.model());
    }

    private void removeClone(UUID id) {
        Clone clone = clones.remove(id);
        if (clone != null) {
            tracks.forget(clone.body());
            Entity body = Bukkit.getEntity(clone.body());
            if (body != null) body.remove();
            Entity model = Bukkit.getEntity(clone.model());
            if (model != null) model.remove();
        }
    }

    private void removeReach(UUID id, boolean naturalExpiry) {
        if (reach.remove(id) == null) return;
        Player p = Bukkit.getPlayer(id);
        if (p != null) {
            if (p.getAttribute(Attribute.ENTITY_INTERACTION_RANGE) != null)
                p.getAttribute(Attribute.ENTITY_INTERACTION_RANGE).removeModifier(REACH);
            if (naturalExpiry && p.isOnline() && area.holdsFish(p))
                p.playSound(p, Sound.ENTITY_FISHING_BOBBER_RETRIEVE, 0.85f, 1.0f);
        }
    }

    void releaseSource(Player p) {
        UUID id = p.getUniqueId();
        removeReach(id, false);
        spread.remove(id);
        if (invisible.remove(id)) p.removePotionEffect(PotionEffectType.INVISIBILITY);
        removeClone(id);
    }

    void clearExposure(UUID id) {
        corruption.forget(id);
        inkBlinded.remove(id);
        nextInkPulse.remove(id);
    }

    void startWave() {
        cooldown.clear();
        inkBlinded.clear();
        nextInkPulse.clear();
    }

    void forget(UUID id) {
        dismount(id);
        ropes.values().forEach(rope -> rope.forget(id));
        tracks.forget(id);
        corruption.forget(id);
        inkBlinded.remove(id);
        nextInkPulse.remove(id);
        Player p = Bukkit.getPlayer(id);
        if (p != null) releaseSource(p);
    }

    void close() {
        for (UUID id : area.participants()) forget(id);
        for (UUID ownerId : List.copyOf(clones.keySet())) removeClone(ownerId);
        inkBlinded.clear();
        nextInkPulse.clear();
        corruption.close();
        tracks.close();
        ropes.values().forEach(PurpleRope::close);
        ropes.clear();
        lifts.values().forEach(PurpleLift::close);
        lifts.clear();
    }
}
