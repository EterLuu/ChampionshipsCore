package ink.ziip.championshipscore.api.game.frostbite.runtime;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.api.game.arena.GamePickup;
import ink.ziip.championshipscore.api.game.frostbite.config.FrostbiteConfig;
import ink.ziip.championshipscore.api.game.frostbite.mechanics.FrostbiteFrozenEquipment;
import ink.ziip.championshipscore.api.game.frostbite.model.FrostbiteItem;
import ink.ziip.championshipscore.api.game.frostbite.presentation.FrostbiteItemPresentation;
import ink.ziip.championshipscore.api.game.instance.multiteam.BaseMultiTeamGameInstance;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.configuration.config.CCConfig;
import ink.ziip.championshipscore.configuration.config.message.FrostbiteMessages;
import ink.ziip.championshipscore.configuration.config.message.GameMessages;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.presentation.text.CoreMessages;

import org.bukkit.*;
import org.bukkit.block.data.type.Snow;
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
    private final Map<Integer, Integer> pickupArenaOffsets = new HashMap<>();
    private static final int AVALANCHE_ZONE_TICKS = 400;
    private static final int AVALANCHE_SLOWNESS_TICKS = 10;

    private record Shot(UUID owner, FrostbiteItem item, int arena, int expires) {}

    private record AvalancheCloud(UUID owner, int arena, AreaEffectCloud entity) {}

    private static final class Prop {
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

    private record Zone(
            UUID owner,
            FrostbiteItem type,
            int arena,
            Location center,
            int start,
            int until,
            List<BlockDisplay> displays) {}

    private final Map<UUID, Shot> shots = new HashMap<>();
    private final List<Prop> props = new ArrayList<>();
    private final List<Zone> zones = new ArrayList<>();
    private final Map<UUID, AvalancheCloud> avalancheClouds = new HashMap<>();
    private final Map<UUID, Location> freezeLocations = new HashMap<>();
    private final Map<UUID, Integer> meleeCooldown = new HashMap<>();
    private final Map<UUID, Integer> useCooldown = new HashMap<>();
    private final Map<UUID, Integer> invisibleUntil = new HashMap<>();

    /**
     * Viewer UUID -> players in the same arena currently highlighted after that viewer respawned.
     */
    private ink.ziip.championshipscore.util.glow.TimedPlayerGlow respawnGlow;

    private final GamePickup.Hints supplyHints = new GamePickup.Hints();
    private final Map<UUID, Boolean> collisionBefore = new HashMap<>();

    private record SupplyPoint(Location location, GamePickup display) {}

    private final List<SupplyPoint> pickups = new ArrayList<>();
    private final Map<UUID, Integer> fullPickupHintAt = new HashMap<>();
    private final Random random = new Random();
    private final NamespacedKey itemKey;
    private Map<Integer, List<Location>> roundSpawns = Map.of();
    private FrostbiteRound round;
    private int tick;
    private boolean ending;
    private boolean ownTeleport;

    public FrostbiteArea(
            CorePlugin plugin, FrostbiteConfig config, boolean firstTime, String name) {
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
            createPickups();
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

    private boolean acting(Player player) {
        return playing(player) && round.canAct(player.getUniqueId());
    }

    private int arena(UUID id) {
        return round.seats().get(id).arena();
    }

    private List<Player> opponents(UUID id, Location point, double radius) {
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
                    || location.getY() < getGameConfig().getArenaMin().getY() + 1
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
                                                    camp(id) != null
                                                            ? MessageConfig.codeText(
                                                                    "frostbite-area.tick-round-2")
                                                            : "")));
                } else {
                    collect(p);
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
        tickProps();
        for (Zone zone : List.copyOf(zones)) {
            if (zone.until <= tick) {
                removeZone(zone);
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

    private void handleElimination(UUID killer, UUID victim) {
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
        removeOwnedProps(victim);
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
        plugin.getGameManager()
                .getSpectatorManager()
                .enterParticipantSpectator(victimPlayer, this, specAt);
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
        removeOwnedProps(id);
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
            respawnGlow = new ink.ziip.championshipscore.util.glow.TimedPlayerGlow(plugin);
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

    private void teleport(Player p, Location l) {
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
        if (!acting(attacker)
                || !playing(victim)
                || !round.enemies(attacker.getUniqueId(), victim.getUniqueId())) return;
        UUID id = attacker.getUniqueId();
        if (meleeCooldown.getOrDefault(id, 0) > tick) return;
        FrostbiteItem item = item(attacker.getInventory().getItemInMainHand());
        if (item == FrostbiteItem.AXE && attacker.getAttackCooldown() < .9F) {
            attacker.sendActionBar(
                    LegacyText.component(MessageConfig.codeText("ux-p2.frostbite-axe-charge")));
            return;
        }
        meleeCooldown.put(id, tick + 8);
        reveal(attacker);
        if (item == FrostbiteItem.AXE) {
            UUID killer = round.instantKill(id, victim.getUniqueId(), tick);
            if (killer != null) {
                consume(attacker);
                handleElimination(killer, victim.getUniqueId());
            }
        } else if (freeze(id, victim) && item == FrostbiteItem.ICICLE) {
            consume(attacker);
            giveRandom(attacker, null);
            giveRandom(attacker, item(attacker.getInventory().getItem(0)));
        }
    }

    private boolean freeze(UUID attacker, Player victim) {
        if (!playing(victim)
                || !round.freeze(
                        attacker,
                        victim.getUniqueId(),
                        tick,
                        getGameConfig().getFreezeSeconds() * 20)) return false;
        boolean phoenix = has(victim, FrostbiteItem.PHOENIX);
        Prop camp = camp(victim.getUniqueId());
        Location frozenAt = victim.getLocation().clone();
        clearCombat(victim);
        if (phoenix) {
            playPhoenixEffect(victim);
            round.thaw(victim.getUniqueId());
            equipTeamArmor(victim);
            updateHeatState(victim);
            victim.sendActionBar(
                    LegacyText.component(FrostbiteMessages.FROSTBITE_PHOENIX_CONSUMED));
            return true;
        }
        applyFrozenState(victim);
        if (camp != null) {
            frozenAt.getWorld()
                    .spawnParticle(
                            Particle.FLAME, frozenAt.clone().add(0, 1, 0), 40, .45, .7, .45, .03);
            frozenAt.getWorld()
                    .spawnParticle(
                            Particle.LAVA, frozenAt.clone().add(0, 1, 0), 8, .35, .5, .35, .02);
            remove(camp);
            Location returnLocation = camp.location.clone();
            thaw(victim);
            teleport(victim, returnLocation);
            victim.setFallDistance(0);
            victim.sendActionBar(
                    LegacyText.component(FrostbiteMessages.FROSTBITE_CAMPFIRE_RETURNED));
            return true;
        }
        Player attackerPlayer = Bukkit.getPlayer(attacker);
        if (attackerPlayer != null) {
            attackerPlayer.playSound(
                    attackerPlayer.getLocation(), Sound.ENTITY_PLAYER_ATTACK_CRIT, 1F, 1.25F);
            attackerPlayer.sendActionBar(
                    LegacyText.component(
                            FrostbiteMessages.FROSTBITE_FREEZE_SUCCESS.replace(
                                    "%player%", CoreMessages.formatPlayerName(plugin, victim))));
        }
        audience()
                .message(
                        FrostbiteMessages.FROSTBITE_FREEZE
                                .replace(
                                        "%attacker%",
                                        CoreMessages.formatPlayerName(plugin, attacker))
                                .replace(
                                        "%victim%", CoreMessages.formatPlayerName(plugin, victim)));
        return true;
    }

    private void playPhoenixEffect(Player player) {
        player.playEffect(EntityEffect.TOTEM_RESURRECT);
        player.getWorld()
                .spawnParticle(
                        Particle.TOTEM_OF_UNDYING,
                        player.getLocation().add(0, 1, 0),
                        80,
                        .7,
                        1,
                        .7,
                        .1);
        player.playSound(player.getLocation(), Sound.ITEM_TOTEM_USE, 1F, 1F);
    }

    private void applyFrozenState(Player victim) {
        FrostbiteFrozenEquipment.apply(victim.getInventory());
        freezeLocations.put(victim.getUniqueId(), victim.getLocation());
        victim.addPotionEffect(
                new PotionEffect(
                        PotionEffectType.SLOWNESS,
                        PotionEffect.INFINITE_DURATION,
                        255,
                        true,
                        false));
        victim.addPotionEffect(
                new PotionEffect(
                        PotionEffectType.WEAKNESS,
                        PotionEffect.INFINITE_DURATION,
                        255,
                        true,
                        false));
        plugin.getMovementAuthority().setVelocity(victim, new Vector(), 5);
        victim.setFreezeTicks(130);
        victim.getWorld()
                .spawnParticle(
                        Particle.SNOWFLAKE, victim.getLocation().add(0, 1, 0), 25, .4, .7, .4, .02);
        victim.playSound(victim.getLocation(), Sound.BLOCK_GLASS_BREAK, 1, .7F);
        victim.sendActionBar(LegacyText.component(FrostbiteMessages.FROSTBITE_FROZEN));
    }

    private void thaw(Player p) {
        round.thaw(p.getUniqueId());
        freezeLocations.remove(p.getUniqueId());
        p.setFreezeTicks(0);
        FrostbiteFrozenEquipment.clear(p.getInventory());
        equipTeamArmor(p);
        updateHeatState(p);
        p.removePotionEffect(PotionEffectType.SLOWNESS);
        p.removePotionEffect(PotionEffectType.WEAKNESS);
    }

    private void clearCombat(Player p) {
        freezeLocations.remove(p.getUniqueId());
        p.setFreezeTicks(0);
        FrostbiteFrozenEquipment.clear(p.getInventory());
        p.setFireTicks(0);
        supplyHints.clear(p.getUniqueId());
        for (PotionEffect effect : p.getActivePotionEffects())
            p.removePotionEffect(effect.getType());
        reveal(p);
    }

    private void reveal(Player p) {
        invisibleUntil.remove(p.getUniqueId());
        p.removePotionEffect(PotionEffectType.INVISIBILITY);
    }

    private List<ChampionshipTeam> roundTeams = List.of();

    private void equipTeamArmor(Player p) {
        ChampionshipTeam team = roundTeams.get(round.seats().get(p.getUniqueId()).team());
        p.getInventory().setHelmet(team.getHelmet());
        p.getInventory().setChestplate(null);
        p.getInventory().setLeggings(team.getLeggings());
        p.getInventory().setBoots(null);
    }

    private void updateHeatState(Player p) {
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

    private boolean has(Player p, FrostbiteItem item) {
        for (ItemStack s : p.getInventory().getStorageContents()) if (item(s) == item) return true;
        return false;
    }

    private int itemCount(Player p) {
        int n = 0;
        for (ItemStack s : p.getInventory().getStorageContents()) if (item(s) != null) n++;
        return n;
    }

    private void consume(Player p) {
        p.getInventory().setItemInMainHand(null);
    }

    private void giveRandom(Player p, FrostbiteItem exclude) {
        if (itemCount(p) >= 2) return;
        List<FrostbiteItem> pool =
                Arrays.stream(FrostbiteItem.values())
                        .filter(
                                i ->
                                        i != exclude
                                                && i != FrostbiteItem.ICICLE
                                                && (exclude == null || i != FrostbiteItem.MYSTERY))
                        .toList();
        FrostbiteItem type = pool.get(random.nextInt(pool.size()));
        // Icicles cannot recursively generate themselves or boxes; regular pickups add them
        // separately.
        give(p, type);
    }

    private void give(Player p, FrostbiteItem type) {
        int slot = p.getInventory().getItem(0) == null ? 0 : 1;
        p.getInventory().setItem(slot, FrostbiteItemPresentation.create(type, itemKey));
        if (type == FrostbiteItem.BOW)
            p.getInventory().setItem(8, new ItemStack(Material.ARROW, 3));
        supplyHints.announce(
                p, LegacyText.component(FrostbiteItemPresentation.pickupHint(type)), tick);
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, .5F, 1.5F);
    }

    public void use(Player p) {
        if (!acting(p) || useCooldown.getOrDefault(p.getUniqueId(), 0) > tick) return;
        FrostbiteItem type = item(p.getInventory().getItemInMainHand());
        if (type == null) return;
        if (type == FrostbiteItem.PHOENIX) {
            p.sendActionBar(
                    LegacyText.component(MessageConfig.codeText("ux-p2.conquest-passive-item")));
            return;
        }
        if (type == FrostbiteItem.BOW || type == FrostbiteItem.AXE || type == FrostbiteItem.ICICLE)
            return;
        if ((type == FrostbiteItem.BLAZE
                        || type == FrostbiteItem.BEACON
                        || type == FrostbiteItem.FROST_TRAP)
                && !p.isOnGround()) {
            p.sendActionBar(
                    LegacyText.component(MessageConfig.codeText("ux-p2.frostbite-ground-only")));
            return;
        }
        useCooldown.put(p.getUniqueId(), tick + 5);
        consume(p);
        switch (type) {
            case HOT_ROD -> {
                round.heat(p.getUniqueId(), tick + 70);
                updateHeatState(p);
                p.getWorld().playSound(p.getLocation(), Sound.ENTITY_BLAZE_SHOOT, 0.9f, 0.8f);
            }
            case SPEED -> {
                p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 240, 2, true, false));
                p.playSound(p.getLocation(), Sound.ENTITY_PHANTOM_FLAP, 0.8f, 1.4f);
            }
            case INVIS -> {
                p.addPotionEffect(
                        new PotionEffect(PotionEffectType.INVISIBILITY, 200, 0, true, false));
                invisibleUntil.put(p.getUniqueId(), tick + 200);
                p.playSound(p.getLocation(), Sound.ENTITY_ILLUSIONER_CAST_SPELL, 0.8f, 1.25f);
            }
            case GLOW -> {
                p.playSound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.9f, 1.25f);
                opponents(p.getUniqueId(), p.getLocation(), 512).stream()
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
                p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.8f, 1.4f);
            }
            case BEACON, FROST_TRAP -> {
                createZone(
                        p.getUniqueId(),
                        type,
                        arena(p.getUniqueId()),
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
                p.getWorld()
                        .spawnParticle(
                                Particle.EXPLOSION, p.getLocation().add(0, 1, 0), 2, .5, .3, .5, 0);
                p.getWorld()
                        .spawnParticle(
                                Particle.SNOWFLAKE,
                                p.getLocation().add(0, 1, 0),
                                45,
                                2.5,
                                .6,
                                2.5,
                                .05);
                for (Player enemy : opponents(p.getUniqueId(), p.getLocation(), 6))
                    freeze(p.getUniqueId(), enemy);
                round.selfFreeze(p.getUniqueId(), tick, getGameConfig().getFreezeSeconds() * 20);
                clearCombat(p);
                applyFrozenState(p);
            }
            default -> {}
        }
    }

    private void launch(Player p, FrostbiteItem type, Vector velocity) {
        Snowball ball = p.launchProjectile(Snowball.class, velocity);
        shots.put(
                ball.getUniqueId(),
                new Shot(p.getUniqueId(), type, arena(p.getUniqueId()), tick + 100));
    }

    public void shoot(EntityShootBowEvent e) {
        if (!(e.getEntity() instanceof Player p) || !participant(p)) return;
        if (!acting(p) || item(e.getBow()) != FrostbiteItem.BOW) {
            e.setCancelled(true);
            return;
        }
        shots.put(
                e.getProjectile().getUniqueId(),
                new Shot(p.getUniqueId(), FrostbiteItem.BOW, arena(p.getUniqueId()), tick + 100));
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
            scheduleGameplayAction(
                    p,
                    () -> {
                        if (!acting(p) || !firedBow.isSimilar(p.getInventory().getItem(bowSlot)))
                            return;
                        ItemStack arrows = p.getInventory().getItem(8);
                        if (arrows == null
                                || arrows.getType() != Material.ARROW
                                || arrows.getAmount() <= 0) p.getInventory().setItem(bowSlot, null);
                    },
                    1L);
        }
        reveal(p);
    }

    public boolean ownedProjectile(Entity entity) {
        return shots.containsKey(entity.getUniqueId());
    }

    public void hit(ProjectileHitEvent e) {
        Shot shot = shots.remove(e.getEntity().getUniqueId());
        if (shot == null) return;
        e.setCancelled(true);
        Location l = e.getEntity().getLocation();
        e.getEntity().remove();
        if (getGameStageEnum() != GameStageEnum.PROGRESS
                || !round.active(shot.owner)
                || !isGameplayParticipant(shot.owner)
                || !getGameConfig().contains(l, shot.arena)) return;
        switch (shot.item) {
            case BOW -> {
                if (e.getHitEntity() instanceof Player p) freeze(shot.owner, p);
            }
            case WHOABALL -> {
                l.getWorld().spawnParticle(Particle.SNOWFLAKE, l, 100, 2.5, .5, 2.5, .05);
                for (Player p : opponents(shot.owner, l, 5)) freeze(shot.owner, p);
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
                createAvalancheCloud(shot.owner, shot.arena, ground);
            }
            default -> {}
        }
        l.getWorld().spawnParticle(Particle.SNOWFLAKE, l, 15, .5, .5, .5, .02);
    }

    private void place(Player p, FrostbiteItem type) {
        if (type == FrostbiteItem.BLAZE) {
            Prop old = camp(p.getUniqueId());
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
        props.add(
                new Prop(
                        p.getUniqueId(),
                        type,
                        arena(p.getUniqueId()),
                        location,
                        stand,
                        display,
                        tick + 600));
    }

    private Prop camp(UUID owner) {
        return props.stream()
                .filter(p -> p.owner.equals(owner) && p.type == FrostbiteItem.BLAZE)
                .findFirst()
                .orElse(null);
    }

    private void remove(Prop p) {
        p.entity.remove();
        p.display.remove();
        props.remove(p);
    }

    private void removeOwnedProps(UUID id) {
        for (Prop p : List.copyOf(props)) if (p.owner.equals(id)) remove(p);
    }

    public boolean prop(Entity entity) {
        return props.stream().anyMatch(p -> p.entity.getUniqueId().equals(entity.getUniqueId()));
    }

    public void strikeProp(Player player, Entity entity) {
        if (!acting(player)) return;
        for (Prop p : List.copyOf(props))
            if (p.entity.getUniqueId().equals(entity.getUniqueId())
                    && round.enemies(player.getUniqueId(), p.owner)) {
                remove(p);
            }
    }

    private void tickProps() {
        for (Prop p : List.copyOf(props)) {
            if (tick >= p.expires || !p.entity.isValid() || !p.display.isValid()) {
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
        avalancheClouds.put(cloud.getUniqueId(), new AvalancheCloud(owner, arena, cloud));
    }

    public void areaEffectCloud(AreaEffectCloudApplyEvent event) {
        AvalancheCloud cloud = avalancheClouds.get(event.getEntity().getUniqueId());
        if (cloud == null || round == null) return;
        event.getAffectedEntities()
                .removeIf(
                        entity ->
                                !(entity instanceof Player player)
                                        || !playing(player)
                                        || !round.enemies(cloud.owner(), player.getUniqueId())
                                        || arena(player.getUniqueId()) != cloud.arena()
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
        zones.add(new Zone(owner, type, arena, center.clone(), tick, tick + duration, displays));
    }

    private void removeZone(Zone zone) {
        zone.displays.forEach(Entity::remove);
        zones.remove(zone);
    }

    private void createPickups() {
        ItemStack mask = new ItemStack(Material.GOLD_BLOCK);
        for (int arena : getSelectedArenaIndices(4)) {
            pickupArenaOffsets.put(arena, pickups.size());
            for (String text : getGameConfig().getItemPoints()) {
                Location point = getGameConfig().point(text, arena);
                var display =
                        new GamePickup(
                                point.clone().add(0, .8, 0),
                                mask,
                                GamePickup.Motion.FLOAT_AND_SPIN,
                                false);
                pickups.add(new SupplyPoint(point, display));
            }
        }
    }

    private void collect(Player p) {
        int a = arena(p.getUniqueId()), count = getGameConfig().getItemPoints().size();
        Integer offset = pickupArenaOffsets.get(a);
        if (offset == null) return;
        for (int i = offset; i < offset + count; i++) {
            var point = pickups.get(i);
            if (point.display().available()
                    && p.getLocation().distanceSquared(point.location()) <= 2.25) {
                if (itemCount(p) > 0) {
                    if (fullPickupHintAt.getOrDefault(p.getUniqueId(), -100) + 100 <= tick) {
                        fullPickupHintAt.put(p.getUniqueId(), tick);
                        supplyHints.announce(
                                p,
                                LegacyText.component(
                                        MessageConfig.codeText("frostbite-area.collect-1")),
                                tick);
                    }
                    return;
                }
                point.display().hideUntil(tick + getGameConfig().getItemRespawnSeconds() * 20);
                if (random.nextInt(15) == 0) give(p, FrostbiteItem.ICICLE);
                else giveRandom(p, null);
                return;
            }
        }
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
        removeOwnedProps(id);
        meleeCooldown.remove(id);
        useCooldown.remove(id);
        supplyHints.clear(id);
        fullPickupHintAt.remove(id);
        for (Zone zone : List.copyOf(zones)) if (zone.owner.equals(id)) removeZone(zone);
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
        for (Zone zone : List.copyOf(zones)) removeZone(zone);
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
        plugin.getGameManager()
                .getSpectatorManager()
                .enterParticipantSpectator(e.getPlayer(), this, getSpectatorSpawnLocation());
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
        return world == null ? CCConfig.LOBBY_LOCATION : world.getSpawnLocation();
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
    public String getWorldName() {
        return gameConfig.getConfiguredWorld();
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
    public int subArenaCount() {
        return 4;
    }
}
