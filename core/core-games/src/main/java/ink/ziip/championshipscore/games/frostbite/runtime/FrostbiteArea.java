package ink.ziip.championshipscore.games.frostbite.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.message.FrostbiteMessages;
import ink.ziip.championshipscore.core.config.message.GameMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.arena.GamePickup;
import ink.ziip.championshipscore.core.game.instance.multiteam.BaseMultiTeamGameInstance;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.frostbite.config.FrostbiteConfig;
import ink.ziip.championshipscore.games.frostbite.model.FrostbiteItem;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.game.SubArenaPolicy;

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
public final class FrostbiteArea extends BaseMultiTeamGameInstance {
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
    private ink.ziip.championshipscore.core.util.glow.TimedPlayerGlow respawnGlow;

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

    public FrostbiteArea(
            RuntimePlugin plugin, FrostbiteConfig config, boolean firstTime, String name) {
        super(plugin, GameTypeEnum.FrostbiteFrenzy, new FrostbiteHandler(plugin), config);
        itemKey = new NamespacedKey(plugin, "frostbite_item");
        getGameHandler().setArea(this);
        config.setAreaName(name);
        if (firstTime) {
            transitionTo(GameStageEnum.WAITING);
        }
    }

    public void preloadMap() {
        loadPublishedMapOrDraft(World.Environment.NORMAL);
    }

    @Override
    public boolean tryStartGame(List<ChampionshipTeam> teams) {
        if (!validRoster(teams)) return false;
        return super.tryStartGame(teams);
    }

    @Override
    public boolean tryStartGame(List<ChampionshipTeam> teams, List<UUID> players) {
        if (!validRoster(teams)
                || players == null
                || !new HashSet<>(players)
                        .equals(
                                teams.stream()
                                        .flatMap(t -> t.getMembers().stream())
                                        .collect(java.util.stream.Collectors.toSet())))
            return false;
        return super.tryStartGame(teams, players);
    }

    private boolean validRoster(List<ChampionshipTeam> teams) {
        if (teams == null
                || teams.size() < 2
                || teams.size() > 16
                || teams.stream()
                        .anyMatch(
                                t ->
                                        t == null
                                                || t.getMembers().isEmpty()
                                                || t.getMembers().size() > 4)) {
            logGame(
                    Level.WARNING,
                    MessageConfig.codeText("frostbite-area.valid-roster-1"),
                    MessageConfig.codeText("frostbite-area.valid-roster-2"));
            return false;
        }
        return true;
    }

    @Override
    protected Collection<Location> getStartPreloadLocations() {
        List<Location> locations = new ArrayList<>();
        for (int a : getSelectedArenaIndices(4)) {
            locations.addAll(getGameConfig().spawns(a));
            for (String p : getGameConfig().getItemPoints())
                locations.add(getGameConfig().point(p, a));
        }
        return locations;
    }

    @Override
    protected void startFormalPreparation() {
        try {
            getGameConfig().validate();
            int index =
                    isFormalEventRun()
                            ? plugin.getScheduleManager().roundNumber(GameTypeEnum.FrostbiteFrenzy)
                                    - 1
                            : 0;
            var ordered =
                    gameTeams.stream()
                            .sorted(Comparator.comparingInt(ChampionshipTeam::getId))
                            .toList();
            roundTeams = ordered;
            round =
                    new FrostbiteRound(
                            ordered.stream()
                                    .map(t -> t.getMembers().stream().sorted().toList())
                                    .toList(),
                            index,
                            getSelectedArenaIndices(4));
            Map<Integer, List<Location>> spawns = new HashMap<>();
            for (int arena : getSelectedArenaIndices(4))
                spawns.put(arena, getGameConfig().spawns(arena));
            roundSpawns = Map.copyOf(spawns);
            tick = 0;
            ending = false;
            resetParticipants();
            setParticipantMode(GameMode.ADVENTURE);
            for (UUID id : round.seats().keySet()) {
                Player player = Bukkit.getPlayer(id);
                if (player == null) {
                    // Formal rosters retain their assigned arena while waiting to reconnect.
                    if (isEventRun()) round.disconnect(id);
                    else round.leave(id);
                    continue;
                }
                collisionBefore.put(id, player.isCollidable());
                player.setCollidable(false);
                spawn(player, false);
                player.sendMessage(
                        LegacyText.component(
                                FrostbiteMessages.FROSTBITE_ARENA
                                        .replace(
                                                "%arena%",
                                                Integer.toString(round.seats().get(id).arena() + 1))
                                        .replace(
                                                "%freeze%",
                                                Integer.toString(
                                                        getGameConfig().getFreezeSeconds()))));
            }
            abilities().createPickups();
            announceGamePreparation(FrostbiteMessages.FROSTBITE_START_PREPARATION);
            startFinalCountdown(
                    GameMessages.GAME_FROSTBITE,
                    FrostbiteMessages.FROSTBITE_GAME_START_TITLE,
                    FrostbiteMessages.FROSTBITE_GAME_START_SUBTITLE,
                    this::begin);
        } catch (RuntimeException failure) {
            logGame(
                    Level.SEVERE,
                    MessageConfig.codeText("frostbite-area.prepare-round-1"),
                    failure.getMessage());
            abortAndReset();
        }
    }

    private void begin() {
        round.seats().keySet().forEach(id -> round.heat(id, getGameConfig().getHeatSeconds() * 20));
        eachGameTick(1L, this::tickRound);
        roundClock()
                .start(
                        getGameConfig().getTimer(),
                        remaining -> {
                            timerBar.show(
                                    FrostbiteMessages.FROSTBITE_BOSS_BAR.replace(
                                            "%time%", CoreMessages.bossBarTime(remaining)),
                                    remaining,
                                    getGameConfig().getTimer());
                        },
                        this::endGame);
    }

    public boolean participant(Player player) {
        return !notAreaPlayer(player) && getGameStageEnum() != GameStageEnum.WAITING;
    }

    public boolean playing(Player player) {
        return getGameStageEnum() == GameStageEnum.PROGRESS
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

    private final Map<UUID, Integer> pendingRespawns = new HashMap<>();
    private static final int DEATH_RESPAWN_TICKS = 30;

    private void tickRound() {
        if (getGameStageEnum() != GameStageEnum.PROGRESS || round == null) return;
        tick++;
        pickups.forEach(point -> point.display().tick(tick));
        if (pendingRespawns != null && !pendingRespawns.isEmpty()) {
            var it = pendingRespawns.entrySet().iterator();
            while (it.hasNext()) {
                var entry = it.next();
                if (entry.getValue() > tick) continue;
                it.remove();
                respawn(entry.getKey());
            }
        }
        for (UUID id : round.expired(tick)) {
            if (!isGameplayParticipant(id)) continue;
            UUID killer = round.die(id);
            handleElimination(killer, id);
        }
        for (UUID id : round.seats().keySet()) {
            if (!round.active(id)) continue;
            if (pendingRespawns != null && pendingRespawns.containsKey(id)) continue;
            Player p = Bukkit.getPlayer(id);
            if (p == null) {
                disconnectPlayer(id);
                continue;
            }
            if (!isGameplayParticipant(p)) continue;
            Location location = p.getLocation();
            if (!getGameConfig().contains(location, arena(id))
                    || triggers().below(location, getGameConfig().getArenaMin().getY() + 1)
                    || p.isInWater()
                    || p.isInLava()) {
                handleElimination(round.die(id), id);
                continue;
            }
            if (invisibleUntil.getOrDefault(id, Integer.MAX_VALUE) <= tick) reveal(p);
            updateHeatState(p);
            if (tick % 5 == 0) {
                var frozen = round.freezeState(id);
                if (frozen != null) {
                    plugin.getMovementAuthority().setVelocity(p, new Vector(), 5);
                    p.setFreezeTicks(130);
                    p.sendActionBar(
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
                                                                    "frostbite-area.tick-round-2")
                                                            : "")));
                } else {
                    abilities().collect(p);
                    if (!supplyHints.refresh(p, tick))
                        p.sendActionBar(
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
                                                                        "frostbite-area.tick-round-1")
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
            if (!entry.getValue().entity().isValid()) it.remove();
        }
        abilities().tickProps();
        for (Zone zone : List.copyOf(zones)) {
            if (zone.until <= tick) {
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
                zone.center
                        .getWorld()
                        .spawnParticle(
                                zone.type == FrostbiteItem.BEACON
                                        ? Particle.FLAME
                                        : Particle.SNOWFLAKE,
                                zone.center,
                                10,
                                1.5,
                                .2,
                                1.5,
                                0);
        }
        if (!isEventRun() && round.seats().keySet().stream().noneMatch(round::active)) endGame();
    }

    void handleElimination(UUID killer, UUID victim) {
        Player victimPlayer = Bukkit.getPlayer(victim);
        Location deathLoc = victimPlayer != null ? victimPlayer.getLocation() : null;
        if (victimPlayer != null && deathLoc != null && deathLoc.getWorld() != null) {
            victimPlayer.playHurtAnimation(0F);
            World w = deathLoc.getWorld();
            w.spawnParticle(
                    Particle.BLOCK,
                    deathLoc.clone().add(0, 1, 0),
                    16,
                    .35,
                    .55,
                    .35,
                    0,
                    Material.PACKED_ICE.createBlockData());
            w.spawnParticle(
                    Particle.SNOWFLAKE, deathLoc.clone().add(0, 1, 0), 18, .45, .6, .45, .04);
            w.playSound(deathLoc, Sound.ENTITY_PLAYER_DEATH, 0.65f, 0.95f);
            w.playSound(deathLoc, Sound.BLOCK_GLASS_BREAK, 0.55f, .75F);
        }
        awardKill(killer, victim);
        if (killer == null && victimPlayer != null) {
            audience()
                    .message(
                            MessageConfig.codeText(
                                    "frostbite-area.environment-death",
                                    CoreMessages.formatPlayerName(plugin, victimPlayer)));
        }
        if (victimPlayer == null) return;
        clearCombat(victimPlayer);
        abilities().removeOwnedProps(victim);
        String killerLabel =
                killer == null
                        ? MessageConfig.codeText("frostbite-area.death-sub-env")
                        : MessageConfig.codeText(
                                "frostbite-area.death-sub-killer",
                                CoreMessages.formatPlayerName(plugin, killer));
        victimPlayer.sendTitle(
                LegacyText.translateColorCodes(
                        MessageConfig.codeText("frostbite-area.death-title")),
                LegacyText.translateColorCodes(killerLabel),
                0,
                30,
                5);
        Location specAt =
                deathLoc != null && getGameConfig().contains(deathLoc, arena(victim))
                        ? deathLoc
                        : getSpectatorSpawnLocation();
        recoveryMechanic().eliminate(victimPlayer, specAt);
        if (pendingRespawns != null) pendingRespawns.put(victim, tick + DEATH_RESPAWN_TICKS);
    }

    private void awardKill(UUID killer, UUID victim) {
        if (killer == null) return;
        addPlayerPoints(killer, getGameConfig().getPointsPerKill());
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
        audience()
                .message(
                        FrostbiteMessages.FROSTBITE_KILL
                                .replace("%killer%", killerName)
                                .replace("%victim%", victimName));
        if (killerPlayer != null)
            killerPlayer.playSound(
                    killerPlayer.getLocation(), Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 1F, 1.2F);
    }

    private void respawn(UUID id) {
        Player p = Bukkit.getPlayer(id);
        if (p == null) return;
        plugin.getGameManager().getSpectatorManager().resumeParticipant(p, this);
        clearCombat(p);
        abilities().removeOwnedProps(id);
        spawn(p, true);
        showRespawnGlow(id);
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.55f, 1.35f);
        p.sendTitle(
                LegacyText.translateColorCodes(FrostbiteMessages.FROSTBITE_RESPAWN_TITLE),
                LegacyText.translateColorCodes(FrostbiteMessages.FROSTBITE_RESPAWN_SUBTITLE),
                0,
                20,
                5);
    }

    /**
     * Shows the respawned player the other active players in their isolated arena for three
     * seconds.
     */
    private void showRespawnGlow(UUID viewerId) {
        Player viewer = Bukkit.getPlayer(viewerId);
        if (viewer == null || round == null || !round.active(viewerId)) return;
        if (respawnGlow == null)
            respawnGlow = new ink.ziip.championshipscore.core.util.glow.TimedPlayerGlow(plugin);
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

    private void spawn(Player p, boolean heat) {
        int a = arena(p.getUniqueId());
        List<Location> candidates = new ArrayList<>(roundSpawns.get(a));
        Collections.shuffle(candidates, random);
        List<Location> enemies =
                round.seats().keySet().stream()
                        .filter(id -> round.enemies(p.getUniqueId(), id))
                        .map(Bukkit::getPlayer)
                        .filter(Objects::nonNull)
                        .filter(other -> getGameConfig().contains(other.getLocation(), a))
                        .map(Player::getLocation)
                        .toList();
        Location selected = null;
        double best = -1;
        for (Location candidate : candidates) {
            if (!safe(candidate)) continue;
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
        if (selected == null)
            throw new IllegalStateException(MessageConfig.codeText("frostbite-area.spawn-1"));
        teleport(p, selected.clone());
        plugin.getMovementAuthority().setVelocity(p, new Vector(), 5);
        p.setFallDistance(0);
        p.setHealth(20);
        p.setFoodLevel(20);
        p.setGameMode(GameMode.ADVENTURE);
        if (heat) round.heat(p.getUniqueId(), tick + getGameConfig().getHeatSeconds() * 20);
        equipTeamArmor(p);
        updateHeatState(p);
    }

    private boolean safe(Location l) {
        return l.getBlock().isPassable()
                && l.clone().add(0, 1, 0).getBlock().isPassable()
                && !l.clone().subtract(0, .15, 0).getBlock().isPassable()
                && !l.getBlock().isLiquid();
    }

    void teleport(Player p, Location l) {
        ownTeleport = true;
        try {
            p.teleport(l);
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
    public synchronized void endGame() {
        if (ending
                || getGameStageEnum() == GameStageEnum.WAITING
                || getGameStageEnum() == GameStageEnum.END) return;
        ending = true;
        if (getGameStageEnum() != GameStageEnum.PROGRESS) {
            stopRuntime();
            beginPostGameSettlement();

            completePostGame(false);
            return;
        }
        for (UUID id : round.expired(tick)) {
            UUID killer = round.die(id);
            awardKill(killer, id);
        }
        stopRuntime();
        if (isSettlementAllowed()) {
            round.rankingRewards(getGameConfig().getRankPointsPerPlayer())
                    .forEach(
                            (id, points) -> {
                                if (points > 0) addPlayerPoints(id, points);
                            });
        }
        beginPostGameSettlement();

        setParticipantMode(GameMode.ADVENTURE);
        resetParticipants();
        finishGameSettlement(
                () -> {
                    announceGameEnd(
                            FrostbiteMessages.FROSTBITE_END_TITLE,
                            FrostbiteMessages.FROSTBITE_END_SUBTITLE);
                    audience().message(getTeamPointsRank());
                });
    }

    private void cleanupPlayer(UUID id) {
        if (pendingRespawns != null) pendingRespawns.remove(id);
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
        meleeCooldown.remove(id);
        useCooldown.remove(id);
        supplyHints.clear(id);
        fullPickupHintAt.remove(id);
        for (Zone zone : List.copyOf(zones))
            if (zone.owner.equals(id)) abilities().removeZone(zone);
        for (AvalancheCloud cloud : List.copyOf(avalancheClouds.values())) {
            if (cloud.owner().equals(id)) {
                cloud.entity().remove();
                avalancheClouds.remove(cloud.entity().getUniqueId());
            }
        }
    }

    private void stopRuntime() {
        roundClock().cancel();
        for (UUID id : List.copyOf(gamePlayers)) cleanupPlayer(id);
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
        if (pendingRespawns != null) pendingRespawns.clear();
        if (respawnGlow != null) respawnGlow.clear();
    }

    @Override
    public void endGameFinally() {
        stopRuntime();
        ownTeleport = true;
        try {
            super.endGameFinally();
        } finally {
            ownTeleport = false;
        }
    }

    @Override
    public void resetArea() {
        stopRuntime();
        round = null;
        ending = false;
        roundClock().reset();
        // Frostbite never changes terrain: stopRuntime removes every temporary prop, projectile,
        // cloud and supply display. Keep the loaded world for the next round; unloading it would
        // evacuate both the held participants and the spectators to the lobby.
        if (!isRoundTransitionPending()) preloadMap();
    }

    @Override
    public void dispose() {
        stopRuntime();
        super.dispose();
    }

    @Override
    public void handlePlayerQuit(@NotNull PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        if (hasPreparedRound()) disconnectPlayer(id);
        else cleanupPlayer(id);
    }

    private void disconnectPlayer(UUID id) {
        if (isEventRun()) {
            boolean frozen = round.freezeState(id) != null;
            awardKill(round.disconnect(id), id);
            // A frozen disconnect pays its death once. The normal protection deadline starts
            // now, so repeated reconnects cannot extend it or refresh existing heat.
            if (frozen) round.heat(id, tick + getGameConfig().getHeatSeconds() * 20);
        } else {
            awardKill(round.leave(id), id);
        }
        cleanupPlayer(id);
    }

    private boolean hasPreparedRound() {
        return round != null
                && (getGameStageEnum() == GameStageEnum.PREPARATION
                        || getGameStageEnum() == GameStageEnum.COUNTDOWN
                        || getGameStageEnum() == GameStageEnum.PROGRESS);
    }

    @Override
    public void handlePlayerJoin(@NotNull Player p) {
        if (!isCurrentParticipantConnection(captureGameGeneration(), p)) return;
        if (hasPreparedRound()) {
            var spectators = plugin.getGameManager().getSpectatorManager();
            spectators.resumeParticipant(p, this);
            disconnectPlayer(p.getUniqueId());
            if (isEventRun() && round.reconnect(p.getUniqueId())) {
                collisionBefore.putIfAbsent(p.getUniqueId(), p.isCollidable());
                p.setCollidable(false);
                spawn(p, false);
            } else {
                spectators.enterParticipantSpectator(p, this, getSpectatorSpawnLocation());
            }
        } else {
            teleport(p, getSpectatorSpawnLocation());
            p.setGameMode(GameMode.ADVENTURE);
        }
    }

    @Override
    public void handlePlayerDeath(@NotNull PlayerDeathEvent e) {
        e.getDrops().clear();
        e.setDroppedExp(0);
        e.setKeepInventory(true);
        e.setKeepLevel(true);
        if (playing(e.getEntity())) {
            awardKill(round.leave(e.getEntity().getUniqueId()), e.getEntity().getUniqueId());
            cleanupPlayer(e.getEntity().getUniqueId());
        }
        // Native death is exceptional (commands/other plugins); respawn as spectator, never a free
        // re-entry.
    }

    public void respawnEvent(PlayerRespawnEvent e) {
        if (!participant(e.getPlayer())) return;
        e.setRespawnLocation(getSpectatorSpawnLocation());
        recoveryMechanic().eliminate(e.getPlayer(), getSpectatorSpawnLocation());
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
    public Location getSpectatorSpawnLocation() {
        Location l = getGameConfig().getSpectatorSpawnPoint();
        if (l != null) {
            l = l.clone();
            l.setWorld(Bukkit.getWorld(getWorldName()));
            return l;
        }
        World world = Bukkit.getWorld(getWorldName());
        return world == null ? CCConfig.lobbyLocation() : world.getSpawnLocation();
    }

    public int getPlayerKills(UUID id) {
        return round == null ? 0 : round.kills(id);
    }

    public String getPlayerStateKey(UUID id) {
        if (getGameStageEnum() == GameStageEnum.END) return "ended";
        if (round != null && !round.active(id)) return "spectator";
        if (getGameStageEnum() != GameStageEnum.PROGRESS || round == null) return "waiting";
        if (round.freezeState(id) != null) return "frozen";
        return round.heated(id, tick) ? "heated" : "active";
    }

    @Override
    public FrostbiteConfig getGameConfig() {
        return (FrostbiteConfig) gameConfig;
    }

    @Override
    public FrostbiteHandler getGameHandler() {
        return (FrostbiteHandler) gameHandler;
    }

    @Override
    public void contributeSidebar(SidebarContribution sidebar) {
        var viewer = sidebar.viewer();
        boolean spectator = sidebar.spectator();
        sidebar.put("frostbite.kills", spectator ? "-" : Integer.toString(getPlayerKills(viewer)));
        String key = spectator ? "spectator" : getPlayerStateKey(viewer);
        sidebar.put("frostbite.state", sidebar.value("frostbite.state." + key, "-"));
    }

    @Override
    public SubArenaPolicy subArenaPolicy() {
        return SubArenaPolicy.PARTITIONED_GRID;
    }

    @Override
    public int subArenaCount() {
        return 4;
    }
}
