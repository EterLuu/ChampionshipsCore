package ink.ziip.championshipscore.games.frostbite.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.message.FrostbiteMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.arena.GamePickup;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;
import ink.ziip.championshipscore.core.game.session.MultiTeamMatchSession;
import ink.ziip.championshipscore.core.game.session.SessionContext;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.core.util.glow.TimedPlayerGlow;
import ink.ziip.championshipscore.games.frostbite.config.FrostbiteConfig;
import ink.ziip.championshipscore.games.frostbite.model.FrostbiteItem;
import ink.ziip.championshipscore.games.frostbite.presentation.FrostbiteSidebar;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.platform.bukkit.world.generation.NearbyParticles;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.*;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;

import java.util.*;
import java.util.logging.Level;

/** Four spatially isolated solo arenas under one atomic CC round and settlement owner. */
public final class FrostbiteSession extends MultiTeamMatchSession<FrostbiteConfig> {
    private FrostbiteCombat combat;

    private FrostbiteCombat combat() {
        if (combat == null) combat = new FrostbiteCombat(this, plugin);
        return combat;
    }

    FrostbiteAbilities abilities;

    FrostbiteAbilities abilities() {
        if (abilities == null) abilities = new FrostbiteAbilities(this);
        return abilities;
    }

    final Map<Integer, Integer> pickupArenaOffsets = new HashMap<>();

    record Shot(UUID owner, FrostbiteItem item, int arena, int expires) {}

    record AvalancheCloud(UUID owner, int arena, AreaEffectCloud entity) {}

    static final class Prop {
        final UUID owner;
        final FrostbiteItem type;
        final int arena;
        final Location location;
        final ArmorStand entity;
        final BlockDisplay display;
        final int expires;

        Prop(
                UUID owner,
                FrostbiteItem type,
                int arena,
                Location location,
                ArmorStand entity,
                BlockDisplay display,
                int expires) {
            this.owner = owner;
            this.type = type;
            this.arena = arena;
            this.location = location;
            this.entity = entity;
            this.display = display;
            this.expires = expires;
        }
    }

    record Zone(
            UUID owner,
            FrostbiteItem type,
            int arena,
            Location center,
            int start,
            int until,
            List<BlockDisplay> displays) {}

    final Map<UUID, Shot> shots = new HashMap<>();
    final List<Prop> props = new ArrayList<>();
    final List<Zone> zones = new ArrayList<>();
    final Map<UUID, AvalancheCloud> avalancheClouds = new HashMap<>();
    final Map<UUID, Location> freezeLocations = new HashMap<>();
    final Map<UUID, Integer> meleeCooldown = new HashMap<>();
    final Map<UUID, Integer> useCooldown = new HashMap<>();
    final Map<UUID, Integer> invisibleUntil = new HashMap<>();

    /**
     * Viewer UUID -> players in the same arena currently highlighted after that viewer respawned.
     */
    private TimedPlayerGlow respawnGlow;

    final GamePickup.Hints supplyHints = new GamePickup.Hints();
    private final Map<UUID, Boolean> collisionBefore = new HashMap<>();

    record SupplyPoint(Location location, GamePickup display) {}

    final List<SupplyPoint> pickups = new ArrayList<>();
    final Map<UUID, Integer> fullPickupHintAt = new HashMap<>();
    final Random random = new Random();
    final NamespacedKey itemKey;
    private Map<Integer, List<Location>> roundSpawns = Map.of();
    FrostbiteRound round;
    int tick;
    private boolean ending;
    private boolean ownTeleport;

    @Override
    protected void onWorldsReady() {
        var spawns = new LinkedHashMap<Integer, List<Location>>();
        for (int arena : activeSubArenas) spawns.put(arena, config.spawns(arena));
        roundSpawns = Collections.unmodifiableMap(spawns);
    }

    @Override
    public Collection<Location> preloadLocations() {
        List<Location> locations = new ArrayList<>();
        for (int a : activeSubArenas) {
            locations.addAll(roundSpawns.get(a));
            for (var p : config.getItemPoints()) locations.add(config.point(p, a));
        }
        return locations;
    }

    @Override
    public void prepareBout(int bout) {
        try {
            config.validate();
            int roundIndex =
                    slot.isFormalEventRun()
                            ? plugin.getScheduleManager()
                                            .roundNumber(GameTypeEnum.FrostbiteShowdown)
                                    - 1
                            : 0;
            var ordered =
                    teams().stream()
                            .sorted(Comparator.comparingInt(ChampionshipTeam::getId))
                            .toList();
            roundTeams = ordered;
            round =
                    new FrostbiteRound(
                            ordered.stream()
                                    .map(t -> t.getMembers().stream().sorted().toList())
                                    .toList(),
                            roundIndex,
                            activeSubArenas);
            for (int arena : activeSubArenas)
                if (round.seats().values().stream().filter(s -> s.arena() == arena).count()
                        > roundSpawns.get(arena).size()) {
                    if (!slot.hasCapacityOverride())
                        throw new IllegalArgumentException("Insufficient Frostbite spawn points");
                    plugin.getLogger().warning("Sharing Frostbite spawn points in arena " + arena);
                }
            tick = 0;
            ending = false;
            recovery.resetParticipants();
            var reserved = new HashSet<org.bukkit.util.Vector>();
            for (UUID id : round.seats().keySet()) {
                Player player = Bukkit.getPlayer(id);
                if (player == null) {
                    round.disconnect(id);
                    continue;
                }
                collisionBefore.put(id, player.isCollidable());
                player.setCollidable(false);
                spawn(player, false, reserved);
                player.sendMessage(
                        LegacyText.component(
                                FrostbiteMessages.FROSTBITE_ARENA
                                        .replace(
                                                "%arena%",
                                                Integer.toString(round.seats().get(id).arena() + 1))
                                        .replace(
                                                "%freeze%",
                                                Integer.toString(
                                                        config.games()
                                                                .frostbiteShowdown()
                                                                .rules()
                                                                .freezeSeconds()))));
            }
            abilities().createPickups();
            audience.preparation(FrostbiteMessages.FROSTBITE_START_PREPARATION);
            startFinalCountdown(
                    5,
                    slot.getGameTypeEnum().toString(),
                    FrostbiteMessages.FROSTBITE_GAME_START_TITLE,
                    FrostbiteMessages.FROSTBITE_GAME_START_SUBTITLE,
                    this::begin);
        } catch (RuntimeException failure) {
            slot.log(
                    Level.SEVERE,
                    MessageConfig.logText("logs.games.FrostbiteShowdown.session.preparation-tag"),
                    failure.getMessage());
            abortAndReset();
        }
    }

    private void begin() {
        round.seats()
                .keySet()
                .forEach(
                        id ->
                                round.heat(
                                        id,
                                        config.games().frostbiteShowdown().rules().heatSeconds()
                                                * 20));
        eachGameTick(1L, this::tickRound);
        roundClock()
                .start(
                        config.getTimer(),
                        remaining -> {
                            timerBar.show(
                                    FrostbiteMessages.FROSTBITE_BOSS_BAR.replace(
                                            "%time%", CoreMessages.bossBarTime(remaining)),
                                    remaining,
                                    config.getTimer());
                        },
                        this::finishBout);
    }

    public boolean participant(Player player) {
        return !slot.notAreaPlayer(player) && stage() != GameStageEnum.WAITING;
    }

    public boolean playing(Player player) {
        return stage() == GameStageEnum.PROGRESS
                && round != null
                && round.active(player.getUniqueId())
                && isGameplayParticipant(player);
    }

    boolean acting(Player player) {
        return playing(player) && round.canAct(player.getUniqueId());
    }

    int arena(UUID id) {
        return round.seats().get(id).arena();
    }

    List<Player> opponents(UUID id, Location point, double radius) {
        return round.seats().keySet().stream()
                .filter(other -> round.enemies(id, other))
                .map(Bukkit::getPlayer)
                .filter(Objects::nonNull)
                .filter(this::playing)
                .filter(
                        p ->
                                p.getWorld().equals(point.getWorld())
                                        && p.getLocation().distanceSquared(point)
                                                <= radius * radius)
                .toList();
    }

    // Victim to killer, or null for an environmental death. Survives reconnects.
    private final Map<UUID, UUID> pendingRespawns = new HashMap<>();
    private final Map<UUID, Integer> ignoreLiquidsThrough = new HashMap<>();

    private void tickRound() {
        if (stage() != GameStageEnum.PROGRESS || round == null || ending) return;
        var expected = round;
        tick++;
        pickups.forEach(point -> point.display().tick(tick));
        if (tick % 10 == 0 && !pendingRespawns.isEmpty()) {
            for (UUID id : List.copyOf(pendingRespawns.keySet())) {
                Player p = Bukkit.getPlayer(id);
                if (p == null || !round.active(id) || p.isDead()) continue;
                respawn(p, pendingRespawns.get(id));
                if (!roundRunning(expected)) return;
            }
        }
        for (UUID id : round.expired(tick)) {
            if (!isGameplayParticipant(id)) continue;
            UUID killer = round.die(id);
            handleElimination(killer, id);
            if (!roundRunning(expected)) return;
        }
        for (UUID id : round.seats().keySet()) {
            if (!round.active(id) || pendingRespawns.containsKey(id)) continue;
            Player p = Bukkit.getPlayer(id);
            if (p == null) {
                disconnectPlayer(id);
                continue;
            }
            if (!isGameplayParticipant(p)) continue;
            Location location = p.getLocation();
            if (!config.contains(location, arena(id))
                    || triggers.below(location, config.getArenaMin().getY() + 1)
                    || (tick > ignoreLiquidsThrough.getOrDefault(id, -1)
                            && (p.isInWater() || p.isInLava()))) {
                handleElimination(round.die(id), id);
                if (!roundRunning(expected)) return;
                continue;
            }
            if (invisibleUntil.getOrDefault(id, Integer.MAX_VALUE) <= tick) reveal(p);
            updateHeatState(p);
            if (tick % 5 == 0) {
                var frozen = round.freezeState(id);
                if (frozen != null) {
                    plugin.getMovementAuthority().setVelocity(p, new Vector(), 5);
                    p.setFreezeTicks(130);
                    CoreMessages.sendActionBar(
                            p,
                            LegacyText.component(
                                    FrostbiteMessages.FROSTBITE_FROZEN_ACTIONBAR
                                            .replace(
                                                    "%seconds%",
                                                    String.format(
                                                            java.util.Locale.ROOT,
                                                            "%.1f",
                                                            (frozen.until() - tick) / 20D))
                                            .replace(
                                                    "%campfire%",
                                                    abilities().camp(id) != null
                                                            ? MessageConfig.codeText(
                                                                    "games.FrostbiteShowdown.campfire-return-pending")
                                                            : "")));
                } else {
                    abilities().collect(p);
                    if (!supplyHints.refresh(p, tick))
                        CoreMessages.sendActionBar(
                                p,
                                LegacyText.component(
                                        FrostbiteMessages.FROSTBITE_STATUS_ACTIONBAR
                                                .replace(
                                                        "%kills%",
                                                        Integer.toString(round.kills(id)))
                                                .replace("%arena%", Integer.toString(arena(id) + 1))
                                                .replace(
                                                        "%heated%",
                                                        round.heated(id, tick)
                                                                ? MessageConfig.codeText(
                                                                        "games.FrostbiteShowdown.warmth-active")
                                                                : "")));
                }
            }
        }
        for (var it = shots.entrySet().iterator(); it.hasNext(); ) {
            var entry = it.next();
            Entity entity = Bukkit.getEntity(entry.getKey());
            if (entity == null || !entity.isValid() || entry.getValue().expires <= tick) {
                if (entity != null) entity.remove();
                it.remove();
            }
        }
        for (var it = avalancheClouds.entrySet().iterator(); it.hasNext(); ) {
            var entry = it.next();
            if (!ownerActive(entry.getValue().owner())) entry.getValue().entity().remove();
            if (!entry.getValue().entity().isValid()) it.remove();
        }
        abilities().tickProps();
        for (Zone zone : List.copyOf(zones)) {
            if (zone.until <= tick || !ownerActive(zone.owner)) {
                abilities().removeZone(zone);
                continue;
            }
            if (tick % 5 != 0) continue;
            if (zone.type == FrostbiteItem.FROST_TRAP) {
                for (Player p : opponents(zone.owner, zone.center, 2.5)) freeze(zone.owner, p);
            } else if (zone.type == FrostbiteItem.BEACON) {
                Player owner = Bukkit.getPlayer(zone.owner);
                if (owner != null
                        && acting(owner)
                        && owner.getWorld().equals(zone.center.getWorld())
                        && owner.getLocation().distanceSquared(zone.center) <= 16)
                    round.heat(zone.owner, tick + 30);
            }
            if (tick % 10 == 0)
                new NearbyParticles(zone.center)
                        .emit(
                                zone.type == FrostbiteItem.BEACON
                                        ? Particle.FLAME
                                        : Particle.SNOWFLAKE,
                                0,
                                10,
                                1.5,
                                .2,
                                1.5,
                                0);
        }
    }

    private boolean roundRunning(FrostbiteRound expected) {
        return round == expected && !ending && current() && stage() == GameStageEnum.PROGRESS;
    }

    void handleElimination(UUID killer, UUID victim) {
        Player victimPlayer = Bukkit.getPlayer(victim);
        Location deathLoc = victimPlayer != null ? victimPlayer.getLocation() : null;
        if (victimPlayer != null && deathLoc != null && deathLoc.getWorld() != null) {
            victimPlayer.playHurtAnimation(0F);
            World w = deathLoc.getWorld();
            var particles = new NearbyParticles(deathLoc);
            particles.emit(
                    Particle.BLOCK, 1, 16, .35, .55, .35, 0, Material.PACKED_ICE.createBlockData());
            particles.emit(Particle.SNOWFLAKE, 1, 18, .45, .6, .45, .04);
            w.playSound(deathLoc, Sound.ENTITY_PLAYER_DEATH, 0.65f, 0.95f);
        }
        awardKill(killer, victim);
        if (killer == null && victimPlayer != null) {
            audience.message(
                    MessageConfig.codeText(
                            "games.FrostbiteShowdown.environment-death",
                            CoreMessages.formatPlayerName(plugin, victimPlayer)));
        }
        abilities().removeOwnedProps(victim);
        if (victimPlayer == null) return;
        clearCombat(victimPlayer);
        var expected = round;
        if (respawn(victimPlayer, killer) || !roundRunning(expected)) return;
        pendingRespawns.put(victim, killer);
        slot.log(
                Level.WARNING,
                MessageConfig.logText("logs.games.FrostbiteShowdown.session.respawn-deferred"),
                victim.toString());
        Location specAt =
                deathLoc != null && config.contains(deathLoc, arena(victim))
                        ? deathLoc
                        : spectatorSpawn();
        respawns.sideline(victimPlayer, SidelineReason.RESPAWNING, specAt);
    }

    private void awardKill(UUID killer, UUID victim) {
        if (killer == null) return;
        CoreMessages.killCue(Bukkit.getPlayer(killer));
        addPlayerPoints(killer, config.games().frostbiteShowdown().scoring().kill());
        Player victimPlayer = Bukkit.getPlayer(victim);
        String victimName =
                victimPlayer == null
                        ? CoreMessages.formatPlayerName(plugin, victim)
                        : CoreMessages.formatPlayerName(plugin, victimPlayer);
        Player killerPlayer = Bukkit.getPlayer(killer);
        String killerName =
                killerPlayer == null
                        ? CoreMessages.formatPlayerName(plugin, killer)
                        : CoreMessages.formatPlayerName(plugin, killerPlayer);
        audience.message(
                FrostbiteMessages.FROSTBITE_KILL
                        .replace("%killer%", killerName)
                        .replace("%victim%", victimName));
    }

    private boolean respawn(Player p, UUID killer) {
        var expected = round;
        if (!spawn(p, true)
                || !roundRunning(expected)
                || !playing(p)
                || p.getGameMode() != GameMode.ADVENTURE
                || slot.isManagedSpectator(p)) return false;
        UUID id = p.getUniqueId();
        pendingRespawns.remove(id);
        // Bukkit's liquid flags can still describe the death location until the next entity tick.
        ignoreLiquidsThrough.put(id, tick + 1);
        int seconds = config.games().frostbiteShowdown().rules().heatSeconds();
        round.heat(id, tick + seconds * 20);
        updateHeatState(p);
        p.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 20, 0, false, false, false));
        announceRespawn(p, killer, seconds);
        return true;
    }

    private void announceRespawn(Player p, UUID killer, int seconds) {
        String subtitle =
                killer == null
                        ? MessageConfig.codeText(
                                "games.FrostbiteShowdown.respawn-after-fall", seconds)
                        : MessageConfig.codeText(
                                "games.FrostbiteShowdown.respawn-after-kill",
                                CoreMessages.formatPlayerName(plugin, killer),
                                seconds);
        showRespawnGlow(p.getUniqueId());
        p.playSound(p.getLocation(), Sound.BLOCK_GLASS_BREAK, .5F, .7F);
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.3f, 1.35f);
        p.sendTitle(
                LegacyText.translateColorCodes(FrostbiteMessages.FROSTBITE_RESPAWN_TITLE),
                LegacyText.translateColorCodes(subtitle),
                0,
                30,
                10);
    }

    /**
     * Shows the respawned player the other active players in their isolated arena for three
     * seconds.
     */
    private void showRespawnGlow(UUID viewerId) {
        Player viewer = Bukkit.getPlayer(viewerId);
        if (viewer == null || round == null || !round.active(viewerId)) return;
        if (respawnGlow == null) respawnGlow = new TimedPlayerGlow(plugin);
        int viewerArena = arena(viewerId);
        List<Player> targets =
                round.seats().keySet().stream()
                        .filter(
                                id ->
                                        !id.equals(viewerId)
                                                && round.active(id)
                                                && arena(id) == viewerArena)
                        .map(Bukkit::getPlayer)
                        .filter(Objects::nonNull)
                        .filter(this::playing)
                        .toList();
        respawnGlow.show(viewer, targets, 60L);
    }

    private boolean spawn(Player p, boolean respawn) {
        return spawn(p, respawn, null);
    }

    private boolean spawn(Player p, boolean respawn, Set<org.bukkit.util.Vector> reserved) {
        int a = arena(p.getUniqueId());
        List<Location> candidates = new ArrayList<>(roundSpawns.getOrDefault(a, List.of()));
        Collections.shuffle(candidates, random);
        List<Location> enemies =
                round.seats().keySet().stream()
                        .filter(id -> round.enemies(p.getUniqueId(), id))
                        .map(Bukkit::getPlayer)
                        .filter(Objects::nonNull)
                        .filter(other -> config.contains(other.getLocation(), a))
                        .map(Player::getLocation)
                        .toList();
        Location selected = null;
        double best = -1;
        for (Location candidate : candidates) {
            if (!safe(candidate)
                    || reserved != null && reserved.contains(candidate.toVector().toBlockVector()))
                continue;
            double nearest =
                    enemies.stream()
                            .mapToDouble(e -> e.distanceSquared(candidate))
                            .min()
                            .orElse(1E9);
            // Sequential spawns must also spread out before all players have entered this arena.
            if (nearest > best) {
                best = nearest;
                selected = candidate;
            }
        }
        if (selected == null) {
            if (reserved != null && slot.hasCapacityOverride()) return spawn(p, respawn);
            if (respawn) return false;
            throw new IllegalStateException(
                    MessageConfig.codeText("games.FrostbiteShowdown.no-safe-spawn"));
        }
        Location destination = selected.clone();
        if (reserved != null) reserved.add(selected.toVector().toBlockVector());
        var expected = round;
        var equipped = new java.util.concurrent.atomic.AtomicBoolean();
        respawns.restore(
                p,
                () -> teleport(p, destination),
                GameMode.ADVENTURE,
                () -> {
                    if (respawn && !roundRunning(expected)) return;
                    p.setCollidable(false);
                    p.setHealth(20);
                    p.setFoodLevel(20);
                    equipTeamArmor(p);
                    if (!respawn) updateHeatState(p);
                    equipped.set(true);
                });
        return equipped.get();
    }

    private boolean safe(Location l) {
        return l.getBlock().isPassable()
                && l.clone().add(0, 1, 0).getBlock().isPassable()
                && !l.clone().subtract(0, .15, 0).getBlock().isPassable()
                && !l.getBlock().isLiquid();
    }

    boolean teleport(Player p, Location l) {
        ownTeleport = true;
        try {
            return p.teleport(l);
        } finally {
            ownTeleport = false;
        }
    }

    public void move(PlayerMoveEvent e) {
        if (!playing(e.getPlayer()) || e.getTo() == null) return;
        Location frozen = freezeLocations.get(e.getPlayer().getUniqueId());
        if (frozen != null) {
            Location to = frozen.clone();
            to.setYaw(e.getTo().getYaw());
            to.setPitch(e.getTo().getPitch());
            e.setTo(to);
        }
    }

    public void teleportEvent(PlayerTeleportEvent e) {
        if (playing(e.getPlayer()) && !ownTeleport) e.setCancelled(true);
    }

    public void melee(Player attacker, Player victim) {
        combat().melee(attacker, victim);
    }

    boolean freeze(UUID attacker, Player victim) {
        return combat().freeze(attacker, victim);
    }

    void applyFrozenState(Player victim) {
        combat().applyFrozenState(victim);
    }

    void clearCombat(Player p) {
        combat().clearCombat(p);
    }

    void reveal(Player p) {
        combat().reveal(p);
    }

    private List<ChampionshipTeam> roundTeams = List.of();

    void equipTeamArmor(Player p) {
        ChampionshipTeam team = roundTeams.get(round.seats().get(p.getUniqueId()).team());
        p.getInventory().setHelmet(team.getHelmet());
        p.getInventory().setChestplate(null);
        p.getInventory().setLeggings(team.getLeggings());
        p.getInventory().setBoots(null);
    }

    void updateHeatState(Player p) {
        if (round.freezeState(p.getUniqueId()) != null) return;
        p.setFireTicks(round.heated(p.getUniqueId(), tick) ? 2 : 0);
    }

    public FrostbiteItem item(ItemStack stack) {
        if (stack == null || !stack.hasItemMeta()) return null;
        String name =
                stack.getItemMeta()
                        .getPersistentDataContainer()
                        .get(itemKey, PersistentDataType.STRING);
        try {
            return name == null ? null : FrostbiteItem.valueOf(name);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    public void use(Player p) {
        abilities().use(p);
    }

    public void shoot(EntityShootBowEvent e) {
        abilities().shoot(e);
    }

    public boolean ownedProjectile(Entity entity) {
        return shots.containsKey(entity.getUniqueId());
    }

    public void hit(ProjectileHitEvent e) {
        abilities().hit(e);
    }

    void remove(Prop p) {
        abilities().remove(p);
    }

    public boolean prop(Entity entity) {
        return abilities().prop(entity);
    }

    public void strikeProp(Player player, Entity entity) {
        abilities().strikeProp(player, entity);
    }

    public void areaEffectCloud(AreaEffectCloudApplyEvent event) {
        abilities().areaEffectCloud(event);
    }

    @Override
    protected void beforeSettlement() {
        ending = true;
        if (round == null || stage() != GameStageEnum.PROGRESS) {
            stopRuntime();
            return;
        }
        for (UUID id : round.expired(tick)) {
            UUID killer = round.die(id);
            awardKill(killer, id);
        }
        stopRuntime();
        round.rankingRewards(config.games().frostbiteShowdown().scoring().rankPointsPerPlayer())
                .forEach(
                        (id, points) -> {
                            if (points > 0) addPlayerPoints(id, points);
                        });
    }

    @Override
    protected void publishResult() {
        audience.end(
                FrostbiteMessages.FROSTBITE_END_TITLE, FrostbiteMessages.FROSTBITE_END_SUBTITLE);
        audience.message(slot.getTeamPointsRank());
    }

    private void cleanupPlayer(UUID id) {
        if (respawnGlow != null) respawnGlow.clearPlayer(id);
        Player p = Bukkit.getPlayer(id);
        if (p != null) {
            clearCombat(p);
            Boolean previous = collisionBefore.remove(id);
            if (previous != null) p.setCollidable(previous);
        } else {
            freezeLocations.remove(id);
            invisibleUntil.remove(id);
            collisionBefore.remove(id);
        }
        abilities().removeOwnedProps(id);
        ignoreLiquidsThrough.remove(id);
        meleeCooldown.remove(id);
        useCooldown.remove(id);
        supplyHints.clear(id);
        fullPickupHintAt.remove(id);
    }

    boolean ownerActive(UUID id) {
        return round != null
                && round.active(id)
                && isGameplayParticipant(id)
                && !pendingRespawns.containsKey(id);
    }

    private void stopRuntime() {
        roundClock().cancel();
        for (UUID id : List.copyOf(participants())) cleanupPlayer(id);
        for (UUID id : shots.keySet()) {
            Entity entity = Bukkit.getEntity(id);
            if (entity != null) entity.remove();
        }
        shots.clear();
        for (Prop p : List.copyOf(props)) remove(p);
        for (Zone zone : List.copyOf(zones)) abilities().removeZone(zone);
        for (AvalancheCloud cloud : avalancheClouds.values()) cloud.entity().remove();
        avalancheClouds.clear();
        pickups.forEach(point -> point.display().remove());
        pickups.clear();
        pickupArenaOffsets.clear();
        roundSpawns = Map.of();
        freezeLocations.clear();
        meleeCooldown.clear();
        useCooldown.clear();
        invisibleUntil.clear();
        supplyHints.clear();
        fullPickupHintAt.clear();
        pendingRespawns.clear();
        ignoreLiquidsThrough.clear();
        if (respawnGlow != null) respawnGlow.clear();
    }

    @Override
    public void resetArena() {
        stopRuntime();
        round = null;
        ending = false;
        roundClock().reset();
    }

    @Override
    protected void onClose() {
        stopRuntime();
    }

    @Override
    public void handlePlayerQuit(@NotNull PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        if (hasPreparedRound()) disconnectPlayer(id);
        else cleanupPlayer(id);
    }

    private void disconnectPlayer(UUID id) {
        boolean frozen = stage() == GameStageEnum.PROGRESS && round.freezeState(id) != null;
        UUID killer = round.disconnect(id);
        if (frozen) {
            awardKill(killer, id);
            round.heat(id, tick + config.games().frostbiteShowdown().rules().heatSeconds() * 20);
        }
        cleanupPlayer(id);
    }

    private boolean hasPreparedRound() {
        return round != null
                && (stage() == GameStageEnum.PREPARATION
                        || stage() == GameStageEnum.COUNTDOWN
                        || stage() == GameStageEnum.PROGRESS);
    }

    @Override
    public void handlePlayerJoin(@NotNull Player p) {
        if (!slot.isCurrentParticipantConnection(slot.captureGameGeneration(), p)) return;
        if (hasPreparedRound()) {
            if (round.reconnect(p.getUniqueId())) {
                collisionBefore.putIfAbsent(p.getUniqueId(), p.isCollidable());
                p.setCollidable(false);
                if (pendingRespawns.containsKey(p.getUniqueId()))
                    respawns.sideline(p, SidelineReason.RESPAWNING, spectatorSpawn());
                else spawn(p, false);
            } else {
                respawns.sideline(p, SidelineReason.ELIMINATED, spectatorSpawn());
            }
        } else {
            teleport(p, spectatorSpawn());
            p.setGameMode(GameMode.ADVENTURE);
        }
    }

    @Override
    public void handlePlayerDeath(@NotNull PlayerDeathEvent e) {
        e.getDrops().clear();
        e.setDroppedExp(0);
        e.setKeepInventory(true);
        e.setKeepLevel(true);
        Player player = e.getEntity();
        if (!hasPreparedRound() || slot.notAreaPlayer(player)) return;
        disconnectPlayer(player.getUniqueId());
        slot.scheduleParticipantRespawn(player, () -> handlePlayerJoin(player));
    }

    public void respawnEvent(PlayerRespawnEvent e) {
        if (!participant(e.getPlayer()) || !hasPreparedRound()) return;
        var target = spectatorSpawn();
        if (target != null && target.getWorld() != null) e.setRespawnLocation(target);
    }

    @Override
    public Map<Integer, Location> spectatorArenaLocations() {
        Map<Integer, Location> locations = new LinkedHashMap<>();
        if (roundSpawns != null && !roundSpawns.isEmpty()) {
            roundSpawns.forEach(
                    (index, spawns) -> {
                        if (spawns != null && !spawns.isEmpty())
                            locations.put(index, spawns.getFirst().clone());
                    });
        }
        return locations;
    }

    @Override
    public Location spectatorSpawn() {
        for (var spawns : roundSpawns.values())
            if (!spawns.isEmpty()) return spawns.getFirst().clone();
        Location l = config.getSpectatorSpawnPoint();
        if (l != null) {
            l = l.clone();
            l.setWorld(Bukkit.getWorld(slot.getWorldName()));
            return l;
        }
        World world = Bukkit.getWorld(slot.getWorldName());
        return world == null ? CCConfig.lobbyLocation() : world.getSpawnLocation();
    }

    public int getPlayerKills(UUID id) {
        return round == null ? 0 : round.kills(id);
    }

    public String getPlayerStateKey(UUID id) {
        if (stage() == GameStageEnum.END) return "ended";
        if (round != null && !round.active(id)) return "spectator";
        if (stage() != GameStageEnum.PROGRESS || round == null) return "waiting";
        if (round.freezeState(id) != null) return "frozen";
        return round.heated(id, tick) ? "heated" : "active";
    }

    @Override
    public void contributeSidebar(SidebarContribution sidebar) {
        FrostbiteSidebar.contribute(this, sidebar);
    }

    private final FrostbiteEvents bindings = new FrostbiteEvents(this);

    @Override
    protected void onOpen() {
        bindings.open(events);
    }

    public FrostbiteSession(SessionContext<FrostbiteConfig> request) {
        super(request);
        itemKey = new NamespacedKey(plugin, "frostbite_item");
    }

    @Override
    public int focusArena(UUID id) {
        return round != null && round.seats().containsKey(id) ? arena(id) : -1;
    }

    @Override
    public boolean focusContains(int index, Location at) {
        return config.contains(at, index);
    }
}
