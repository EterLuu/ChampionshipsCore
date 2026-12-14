package ink.ziip.championshipscore.games.frostbiteconquest.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.GameMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.arena.PlayerDecoy;
import ink.ziip.championshipscore.core.game.framework.KitAndEquipmentTrait;
import ink.ziip.championshipscore.core.game.instance.multiteam.BaseMultiTeamGameInstance;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.frostbite.mechanics.FrostbiteFrozenEquipment;
import ink.ziip.championshipscore.games.frostbiteconquest.config.ConquestConfig;
import ink.ziip.championshipscore.games.frostbiteconquest.mechanics.ConquestSupplies;
import ink.ziip.championshipscore.games.frostbiteconquest.mechanics.ConquestWorks;
import ink.ziip.championshipscore.games.frostbiteconquest.model.ConquestRound;
import ink.ziip.championshipscore.games.frostbiteconquest.model.ConquestRound.State;
import ink.ziip.championshipscore.games.frostbiteconquest.model.ConquestSupply;
import ink.ziip.championshipscore.games.frostbiteconquest.presentation.ConquestFloorPlan;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.*;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.*;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.jetbrains.annotations.NotNull;

import java.util.*;
import java.util.logging.Level;

public final class ConquestArea extends BaseMultiTeamGameInstance {
    private ConquestPowerUps powerUps;

    private ConquestPowerUps powerUps() {
        if (powerUps == null) powerUps = new ConquestPowerUps(this, plugin);
        return powerUps;
    }

    final ConquestObjectives objectivesFlow = new ConquestObjectives(this);

    ConquestWorks works;
    ConquestRound round;
    final ConquestFloorPlan floorPlan = new ConquestFloorPlan();
    private List<Location> supplyPads = List.of();
    ConquestSupplies supplies;

    record Decoy(Mannequin entity, UUID owner, int expires) {}

    final Map<UUID, Decoy> decoys = new HashMap<>();
    final Map<UUID, Integer> scoutUntil = new HashMap<>();
    private final Map<UUID, Integer> pendingRespawns = new HashMap<>();
    final int[] previousOwners = new int[13];
    Map<UUID, String> playerSiteActions = Map.of();
    List<Location> spawns = List.of(), objectives = List.of();
    List<ChampionshipTeam> teams = List.of();
    List<List<UUID>> members = List.of();
    final String[] pointLabels = new String[13];
    Map<Integer, String> captureActions = Map.of();
    List<String> rankingRows = List.of();
    int tick;
    private double openingRadius;
    private static final int DEATH_RESPAWN_TICKS = 40;

    public int roundNumber() {
        return isFormalEventRun()
                ? Math.max(
                        1, plugin.getScheduleManager().roundNumber(GameTypeEnum.FrostbiteConquest))
                : 1;
    }

    final Map<Integer, org.bukkit.entity.TextDisplay> markers = new HashMap<>();

    public ConquestArea(RuntimePlugin plugin, ConquestConfig config, boolean draft, String name) {
        super(plugin, GameTypeEnum.FrostbiteConquest, new ConquestHandler(plugin), config);
        config.setAreaName(name);
        getGameHandler().setArea(this);
        if (draft) {
            transitionTo(GameStageEnum.WAITING);
        }
    }

    @Override
    public void onWorldMounted() {
        spawns = List.of();
        objectives = List.of();
        supplyPads = List.of();
    }

    public void preloadMap() {
        loadPublishedMapOrDraft(World.Environment.NORMAL);
    }

    private boolean rosterFits(List<ChampionshipTeam> teams) {
        return teams != null
                && teams.size() >= 2
                && teams.size() <= 16
                && teams.stream().allMatch(t -> t != null && t.getMembers().size() <= 4);
    }

    @Override
    public boolean tryStartGame(List<ChampionshipTeam> teams) {
        return rosterFits(teams) && super.tryStartGame(teams);
    }

    @Override
    public boolean tryStartGame(List<ChampionshipTeam> teams, List<UUID> players) {
        return rosterFits(teams)
                && players != null
                && teams.stream()
                        .noneMatch(team -> Collections.disjoint(team.getMembers(), players))
                && super.tryStartGame(teams, players);
    }

    @Override
    protected Collection<Location> getStartPreloadLocations() {
        var c = getGameConfig();
        spawns = new ArrayList<>(c.locations(c.getSpawnPoints(), 16));
        objectives = c.locations(c.getObjectives(), 13);
        var core = objectives.get(12);
        List<Location> all = new ArrayList<>(spawns);
        var bounds = ConquestFloorPlan.Bounds.from(c, core);
        openingRadius =
                Math.max(bounds.maxX() - bounds.minX(), bounds.maxZ() - bounds.minZ()) / 2.0;
        supplyPads = c.supplyLocations();
        all.addAll(supplyPads);
        all.addAll(objectives);
        all.add(getSpectatorSpawnLocation());
        ConquestFloorPlan.Bounds.from(c, core).addPreloadLocations(core.getWorld(), all);
        return all;
    }

    @Override
    protected void startFormalPreparation() {
        teams =
                gameTeams.stream()
                        .sorted(Comparator.comparingInt(ChampionshipTeam::getId))
                        .toList();
        members =
                teams.stream()
                        .map(
                                t ->
                                        t.getMembers().stream()
                                                .filter(gamePlayers::contains)
                                                .sorted()
                                                .toList())
                        .toList();
        try {
            var teamIds = teams.stream().map(ChampionshipTeam::getId).toList();
            round = new ConquestRound(members, teamIds);
            objectivesFlow.updateRanking();
            supplies = new ConquestSupplies(plugin, supplyPads);
            var core = objectives.get(12);
            works = new ConquestWorks(core);
            works.closePit();
            Arrays.fill(previousOwners, -1);
            pendingRespawns.clear();
            playerSiteActions = Map.of();
            floorPlan.prepare(
                    core, ConquestFloorPlan.Bounds.from(getGameConfig(), core), this::mapAllies);
            tick = 0;
            resetParticipants();
            setParticipantMode(GameMode.ADVENTURE);
            for (UUID id : gamePlayers) {
                Player p = Bukkit.getPlayer(id);
                round.connect(id, p != null, 0);
                if (p != null) spawn(p);
            }
            announceGamePreparation(MessageConfig.codeText("conquest.start-preparation"));
            startFinalCountdown(
                    GameMessages.GAME_FROSTBITE_CONQUEST,
                    MessageConfig.codeText("conquest.start"),
                    MessageConfig.codeText("conquest.start-subtitle"),
                    () -> {
                        objectivesFlow.createMarkers();
                        showBossBar(Phase.OUTER);
                        eachGameTick(1L, this::step);
                    });
        } catch (RuntimeException failure) {
            plugin.getLogger().log(Level.SEVERE, "Cannot prepare Frostbite Conquest", failure);
            abortAndReset();
        }
    }

    private static final KitAndEquipmentTrait.Kit TEAM_KIT =
            new KitAndEquipmentTrait.Kit(
                    KitAndEquipmentTrait.Armor.HELMET_AND_LEGGINGS,
                    Map.of(),
                    Set.of(),
                    false,
                    true);

    private void equipment(Player p) {
        var team = teams.get(round.seat(p.getUniqueId()).team);
        kits().equip(p, team, TEAM_KIT);
        p.getInventory().setHeldItemSlot(0);
        floorPlan.equip(p);
    }

    private void spawn(Player p) {
        pendingRespawns.remove(p.getUniqueId());
        plugin.getGameManager().getSpectatorManager().resumeParticipant(p, this);
        p.setGameMode(GameMode.ADVENTURE);
        if (!isGameplayParticipant(p)) return;
        var team = round.seat(p.getUniqueId()).team;
        Location dest = spawns.get(round.start(team));
        int member = members.get(team).indexOf(p.getUniqueId());
        Location pad = dest.clone().add(member % 2, 0, member / 2);
        if (!pad.getBlock().isPassable()
                || !pad.clone().add(0, 1, 0).getBlock().isPassable()
                || !pad.clone().subtract(0, 1, 0).getBlock().getType().isSolid()) pad = dest;
        removeDecoys(d -> d.owner().equals(p.getUniqueId()));
        p.teleport(pad);
        p.setFallDistance(0);
        clearIce(p);
        clearSpeed(p);
        equipment(p);
        if (round.seat(p.getUniqueId()).returns() > 0) {
            p.sendActionBar(LegacyText.component(MessageConfig.codeText("conquest.respawned")));
            p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.55f, 1.35f);
        }
    }

    private List<ConquestFloorPlan.AllyMarker> mapAllies(Player holder) {
        if (round == null || holder == null) return List.of();
        var seat = round.seat(holder.getUniqueId());
        if (seat == null || seat.team < 0 || seat.team >= members.size()) return List.of();
        List<ConquestFloorPlan.AllyMarker> allies = new ArrayList<>();
        for (UUID allyId : members.get(seat.team)) {
            if (allyId.equals(holder.getUniqueId()) || pendingRespawns.containsKey(allyId))
                continue;
            var allySeat = round.seat(allyId);
            if (allySeat == null
                    || (allySeat.state() != State.ACTIVE && allySeat.state() != State.FROZEN))
                continue;
            Player ally = Bukkit.getPlayer(allyId);
            if (ally != null && ally.isOnline() && isGameplayParticipant(ally)) {
                allies.add(
                        new ConquestFloorPlan.AllyMarker(ally, allySeat.state() == State.FROZEN));
            }
        }
        return allies;
    }

    boolean inProgress() {
        return round != null && getGameStageEnum() == GameStageEnum.PROGRESS;
    }

    boolean dropLocked(Player p) {
        return member(p)
                && isGameplayParticipant(p)
                && !TEAM_KIT.canDrop(p.getInventory().getHeldItemSlot());
    }

    boolean inventoryLocked(Player p) {
        return TEAM_KIT.lockInventory() && member(p) && isGameplayParticipant(p);
    }

    boolean member(Player p) {
        return round != null && !notAreaPlayer(p);
    }

    boolean eligible(Player p) {
        return inProgress()
                && member(p)
                && isGameplayParticipant(p)
                && p.getWorld().getName().equals(getWorldName());
    }

    boolean acting(Player p) {
        return eligible(p) && round.seat(p.getUniqueId()).canAct(tick);
    }

    void hit(Player from, Player to) {
        if (!acting(from) || !eligible(to) || from == to) return;
        if (team(from) == team(to)) {
            if (thaw(to)) {
                from.playSound(from.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.7F, 1.35F);
                from.sendActionBar(
                        LegacyText.component(
                                MessageConfig.codeText(
                                        "ux-p2.conquest-thawed-ally", to.getName())));
            }
            return;
        }
        if (!acting(to)) return;
        if (round.seat(to.getUniqueId()).heated(tick)) {
            from.playSound(from.getLocation(), Sound.ITEM_SHIELD_BLOCK, 0.55F, 1.2F);
            from.sendActionBar(
                    LegacyText.component(MessageConfig.codeText("ux-p2.conquest-heated-immune")));
            return;
        }
        round.freeze(to.getUniqueId(), tick);
        if (supplies.kind(to.getInventory().getItem(0)) == ConquestSupply.EMBER) {
            round.rescue(to.getUniqueId(), tick);
            clearIce(to);
            equipment(to);
            to.playEffect(EntityEffect.TOTEM_RESURRECT);
            to.getWorld()
                    .spawnParticle(
                            Particle.TOTEM_OF_UNDYING,
                            to.getLocation().add(0, 1, 0),
                            28,
                            .5,
                            .7,
                            .5,
                            .1);
            to.getWorld().playSound(to.getLocation(), Sound.ITEM_TOTEM_USE, 0.65f, 1.1f);
            to.sendActionBar(LegacyText.component(MessageConfig.codeText("conquest.ember-used")));
            from.playSound(from.getLocation(), Sound.ITEM_SHIELD_BLOCK, 0.7f, 1.1f);
            return;
        }
        from.playSound(from.getLocation(), Sound.ENTITY_ARROW_HIT_PLAYER, 0.75f, 1.35f);
        from.sendActionBar(
                LegacyText.component(MessageConfig.codeText("conquest.freeze-hit", to.getName())));
        removeDecoys(d -> d.owner().equals(to.getUniqueId()));
        clearSpeed(to);
        FrostbiteFrozenEquipment.apply(to.getInventory());
        plugin.getMovementAuthority().setVelocity(to, new org.bukkit.util.Vector(), 5);
        updateColdVisual(to, round.seat(to.getUniqueId()));
        to.addPotionEffect(
                new PotionEffect(
                        PotionEffectType.SLOWNESS,
                        ConquestRound.HYPOTHERMIA_TICKS,
                        255,
                        false,
                        false));
        to.addPotionEffect(
                new PotionEffect(
                        PotionEffectType.WEAKNESS,
                        ConquestRound.HYPOTHERMIA_TICKS,
                        255,
                        false,
                        false));
        to.getWorld()
                .spawnParticle(
                        Particle.SNOWFLAKE,
                        to.getLocation().add(0, 1.5, 0),
                        50,
                        .25,
                        .45,
                        .25,
                        .08);
        iceEffect(to, Sound.BLOCK_AMETHYST_CLUSTER_BREAK);
        to.sendTitle(
                LegacyText.translateColorCodes(MessageConfig.codeText("conquest.frozen")),
                LegacyText.translateColorCodes(MessageConfig.codeText("conquest.rescue")),
                0,
                20,
                5);
        notifyTeamAllyFrozen(to);
    }

    private void notifyTeamAllyFrozen(Player victim) {
        int victimTeam = team(victim);
        String nearestSite = nearestSiteLabel(victim.getLocation());
        String alert =
                MessageConfig.codeText("ux-p2.conquest-ally-frozen", victim.getName(), nearestSite);
        var component = LegacyText.component(alert);
        if (victimTeam < 0 || victimTeam >= members.size()) return;
        for (UUID allyId : members.get(victimTeam)) {
            if (allyId.equals(victim.getUniqueId())) continue;
            Player ally = Bukkit.getPlayer(allyId);
            if (ally != null && ally.isOnline()) {
                ally.sendMessage(component);
                ally.playSound(ally.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, 0.6F, 1.35F);
            }
        }
    }

    private String nearestSiteLabel(Location pos) {
        int nearest = -1;
        double best = Double.POSITIVE_INFINITY;
        for (int i = 0; i < objectives.size(); i++) {
            double d = horizontal(pos, objectives.get(i));
            if (d < best) {
                best = d;
                nearest = i;
            }
        }
        return nearest >= 0 && pointLabels[nearest] != null ? pointLabels[nearest] : "-";
    }

    int team(Player p) {
        return round.seat(p.getUniqueId()).team;
    }

    List<Player> participants() {
        return gamePlayers.stream()
                .map(Bukkit::getPlayer)
                .filter(Objects::nonNull)
                .filter(this::eligible)
                .toList();
    }

    boolean thaw(Player p) {
        if (!eligible(p)) return false;
        boolean frozen = round.seat(p.getUniqueId()).state() == State.FROZEN;
        if (!round.rescue(p.getUniqueId(), tick)) return false;
        p.setFreezeTicks(0);
        if (frozen) {
            clearIce(p);
            equipment(p);
        }
        iceEffect(p, Sound.BLOCK_AMETHYST_CLUSTER_PLACE);
        p.sendActionBar(LegacyText.component(MessageConfig.codeText("conquest.thawed")));
        return true;
    }

    private void clearSpeed(Player p) {
        var speed = p.getPotionEffect(PotionEffectType.SPEED);
        if (speed != null && speed.getAmplifier() == 2 && speed.getDuration() <= 240)
            p.removePotionEffect(PotionEffectType.SPEED);
    }

    private void clearIce(Player p) {
        p.setFreezeTicks(0);
        p.removePotionEffect(PotionEffectType.SLOWNESS);
        p.removePotionEffect(PotionEffectType.WEAKNESS);
    }

    private void iceEffect(Player p, Sound sound) {
        Location location = p.getLocation().add(0, 1.3, 0);
        p.getWorld()
                .spawnParticle(
                        Particle.BLOCK,
                        location,
                        45,
                        .45,
                        .6,
                        .45,
                        .08,
                        Material.ICE.createBlockData());
        p.getWorld().playSound(location, sound, 1, 1);
    }

    void use(Player p) {
        powerUps().use(p);
    }

    final Map<UUID, UUID> shots = new HashMap<>();

    boolean useRangedSupply(Player p) {
        return powerUps().useRangedSupply(p);
    }

    void bowShot(EntityShootBowEvent event, Player p) {
        powerUps().bowShot(event, p);
    }

    boolean ownsShot(Entity projectile) {
        return powerUps().ownsShot(projectile);
    }

    void impact(Entity projectile, Entity target) {
        powerUps().impact(projectile, target);
    }

    boolean decoy(Entity entity) {
        return decoys.containsKey(entity.getUniqueId());
    }

    void hitDecoy(Player p, Entity target) {
        var decoy = decoys.get(target.getUniqueId());
        if (decoy == null || !acting(p) || tick >= decoy.expires()) return;
        var owner = Bukkit.getPlayer(decoy.owner());
        if (owner == null || !acting(owner) || team(p) == team(owner)) return;
        PlayerDecoy.mislead(p);
        decoys.remove(target.getUniqueId());
        target.remove();
    }

    private void removeDecoys(java.util.function.Predicate<Decoy> expired) {
        decoys.values()
                .removeIf(
                        d -> {
                            if (!expired.test(d)) return false;
                            d.entity().remove();
                            return true;
                        });
    }

    boolean blockedMove(Player p, Location from, Location to) {
        if (!eligible(p)) return false;
        if (round.seat(p.getUniqueId()).state() == State.FROZEN)
            return from.getWorld() != to.getWorld() || from.distanceSquared(to) > 0;
        return false;
    }

    static double horizontal(Location a, Location b) {
        double x = a.getX() - b.getX(), z = a.getZ() - b.getZ();
        return x * x + z * z;
    }

    private void step() {
        tick++;
        removeDecoys(d -> tick >= d.expires() || !d.entity().isValid());
        works.advance(tick - ConquestRound.CORE);
        if (!pendingRespawns.isEmpty()) {
            var it = pendingRespawns.entrySet().iterator();
            while (it.hasNext()) {
                var entry = it.next();
                if (entry.getValue() > tick) continue;
                it.remove();
                Player p = Bukkit.getPlayer(entry.getKey());
                if (p != null && round.seat(entry.getKey()).state() == State.ACTIVE) spawn(p);
            }
        }
        double radius = ConquestRound.borderRadius(openingRadius, tick);
        List<UUID> losses = new ArrayList<>();
        for (UUID id : gamePlayers) {
            if (pendingRespawns.containsKey(id)) continue;
            State state = round.seat(id).state();
            Player p = Bukkit.getPlayer(id);
            if (p == null) continue;
            if ((state == State.ACTIVE || state == State.FROZEN) && !isGameplayParticipant(p)) {
                round.forfeit(id);
                continue;
            }
            if (!eligible(p)) continue;
            if (state == State.ACTIVE || state == State.FROZEN) {
                Location loc = p.getLocation(), core = objectives.get(12);
                boolean outside =
                        tick >= ConquestRound.SEAL && horizontal(loc, core) > radius * radius;
                if (tick >= ConquestRound.SEAL && tick % 10 == 0) showBoundary(p, core, radius);
                var seat = round.seat(id);
                boolean cooling = seat.cooling();
                round.updateExposure(id, outside, tick);
                if (cooling && !seat.cooling()) p.setFreezeTicks(0);
                if (triggers().below(loc, core.getY() - 4)) {
                    round.lose(id, tick);
                    losses.add(id);
                } else if (seat.cooling()) {
                    updateColdVisual(p, seat);
                    if (tick % 4 == 0) {
                        if (tick % 20 != 0)
                            objectivesFlow.sendStatus(
                                    p, seat, "", captureActions.getOrDefault(seat.team, ""));
                        p.getWorld()
                                .spawnParticle(
                                        Particle.SNOWFLAKE, loc.add(0, 1.4, 0), 2, .25, .2, .25, 0);
                    }
                    if (state == State.FROZEN)
                        plugin.getMovementAuthority()
                                .setVelocity(p, new org.bukkit.util.Vector(), 5);
                } else if (round.seat(id).heated(tick) && tick % 2 == 0)
                    p.getWorld().spawnParticle(Particle.FLAME, loc.add(0, 1, 0), 1, .3, .5, .3, 0);
            }
        }
        round.advance(tick, losses::add);
        for (UUID id : losses) {
            Player p = Bukkit.getPlayer(id);
            if (p == null || p.isDead() || !eligible(p)) continue;
            Location deathLoc = p.getLocation();
            p.playHurtAnimation(0F);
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
            w.playSound(deathLoc, Sound.BLOCK_GLASS_BREAK, 0.55f, 0.75f);
            boolean returning = round.seat(id).state() == State.ACTIVE;
            audience()
                    .message(
                            MessageConfig.codeText(
                                    returning ? "conquest.downed-chat" : "conquest.eliminated-chat",
                                    CoreMessages.formatPlayerName(plugin, p)));
            p.sendTitle(
                    LegacyText.translateColorCodes(
                            MessageConfig.codeText(
                                    returning ? "conquest.downed-title" : "conquest.hypothermia")),
                    LegacyText.translateColorCodes(
                            MessageConfig.codeText(
                                    returning
                                            ? "conquest.downed-sub"
                                            : "conquest.hypothermia-out-sub")),
                    0,
                    35,
                    10);
            Location core = objectives.get(12);
            Location spectateAt =
                    triggers().below(deathLoc, core.getY() - 4)
                            ? getSpectatorSpawnLocation()
                            : deathLoc;
            enterDeathBeatOrSpectate(p, spectateAt);
        }
        supplies.refresh(tick);
        if (tick % 4 == 0)
            supplies.collect(
                    tick, participants().stream().filter(this::acting).toList(), this::team);
        if (tick % 20 != 0) return;
        var previousActions = captureActions;
        objectivesFlow.scoreObjectives();
        objectivesFlow.updateRanking();
        boolean prior = round.overtime();
        if (round.finished(tick)) {
            endGame();
            return;
        }
        Phase phase = objectivesFlow.phase();
        objectivesFlow.updateActions(
                phase,
                tick == phase.startTick && (phase != Phase.OVERTIME || !prior),
                previousActions);
        showBossBar(phase);
    }

    private void showBossBar(Phase phase) {
        timerBar.show(
                MessageConfig.codeText(
                        "conquest.boss-clock",
                        MessageConfig.codeText(phase.boss),
                        CoreMessages.bossBarTime(getTimer())),
                getTimer(),
                (round != null && round.overtime() ? ConquestRound.OVERTIME : ConquestRound.LIMIT)
                        / 20);
    }

    private void updateColdVisual(Player p, ConquestRound.Seat seat) {
        int elapsed = ConquestRound.HYPOTHERMIA_TICKS - seat.coldRemaining(tick);
        p.setFreezeTicks(p.getMaxFreezeTicks() * elapsed / ConquestRound.HYPOTHERMIA_TICKS);
    }

    private void showBoundary(Player player, Location center, double radius) {
        Location pos = player.getLocation();
        if (Math.abs(Math.sqrt(horizontal(pos, center)) - radius) > 32) return;
        double angle = Math.atan2(pos.getZ() - center.getZ(), pos.getX() - center.getX());
        for (int i = -8; i <= 8; i++) {
            double a = angle + i / radius;
            for (int h = -2; h <= 4; h += 2)
                player.spawnParticle(
                        Particle.DUST,
                        center.getX() + radius * Math.cos(a),
                        pos.getY() + h,
                        center.getZ() + radius * Math.sin(a),
                        1,
                        0,
                        0,
                        0,
                        0,
                        new Particle.DustOptions(Color.RED, 1));
        }
    }

    void enterDeathBeatOrSpectate(Player p, Location deathLoc) {
        removeDecoys(d -> d.owner().equals(p.getUniqueId()));
        clearScout(p.getUniqueId());
        clearSpeed(p);
        clearIce(p);
        kits().clear(p);
        Location target = deathLoc != null ? deathLoc : getSpectatorSpawnLocation();
        if (round.seat(p.getUniqueId()).state() == State.ACTIVE) {
            recoveryMechanic().eliminate(p, target);
            pendingRespawns.put(p.getUniqueId(), tick + DEATH_RESPAWN_TICKS);
        } else {
            recoveryMechanic().eliminate(p, target);
        }
    }

    private void spectate(Player p) {
        enterDeathBeatOrSpectate(p, getSpectatorSpawnLocation());
    }

    private void clearScout(UUID id) {
        Integer until = scoutUntil.remove(id);
        var p = Bukkit.getPlayer(id);
        if (until == null || until <= tick || p == null) return;
        var effect = p.getPotionEffect(PotionEffectType.GLOWING);
        if (effect != null && effect.getAmplifier() == 0 && effect.getDuration() <= 200)
            p.removePotionEffect(PotionEffectType.GLOWING);
    }

    @Override
    protected void applySpectatorGameMode(@NotNull Player player) {
        if (getGameStageEnum() != GameStageEnum.END && member(player)) floorPlan.equip(player);
    }

    enum Phase {
        OUTER(0, ConquestRound.SEAL, "conquest.boss-outer", "conquest.next-seal", null, null),
        INNER(
                ConquestRound.SEAL,
                ConquestRound.CORE,
                "conquest.boss-inner",
                "conquest.next-core",
                "conquest.seal",
                "conquest.phase-seal"),
        CENTRAL(
                ConquestRound.CORE,
                ConquestRound.FAST,
                "conquest.boss-core",
                "conquest.next-fast",
                "conquest.core-open",
                "conquest.phase-core"),
        FAST(
                ConquestRound.FAST,
                ConquestRound.LIMIT,
                "conquest.boss-fast",
                "conquest.next-limit",
                "conquest.fast",
                "conquest.phase-fast"),
        OVERTIME(
                ConquestRound.LIMIT,
                ConquestRound.LIMIT + ConquestRound.OVERTIME,
                "conquest.boss-overtime",
                "conquest.next-end",
                "conquest.overtime",
                "conquest.phase-overtime");
        final int startTick, endTick;
        final String boss, next, chat, action;

        Phase(int startTick, int endTick, String boss, String next, String chat, String action) {
            this.startTick = startTick;
            this.endTick = endTick;
            this.boss = boss;
            this.next = next;
            this.chat = chat;
            this.action = action;
        }
    }

    public String nextEventLine() {
        return objectivesFlow.nextEventLine();
    }

    public List<String> rankingRows() {
        return rankingRows;
    }

    public List<ChampionshipTeam> rankedTeams() {
        if (round == null || teams.isEmpty()) return List.of();
        return java.util.stream.IntStream.range(0, teams.size())
                .boxed()
                .sorted(Comparator.comparingInt(round::score).reversed())
                .map(teams::get)
                .toList();
    }

    public int scoreOf(ChampionshipTeam team) {
        if (round == null || team == null) return 0;
        int index = teams.indexOf(team);
        return index < 0 ? 0 : round.score(index);
    }

    public String playerState(UUID id) {
        var seat = round == null ? null : round.seat(id);
        if (seat == null) return MessageConfig.codeText("conquest.state-viewer");
        String key =
                switch (seat.state()) {
                    case FROZEN -> "conquest.state-frozen";
                    case ACTIVE ->
                            seat.cooling()
                                    ? "conquest.state-cold"
                                    : seat.heated(tick)
                                            ? "conquest.state-heated"
                                            : "conquest.state-active";
                    case QUEUED -> "conquest.state-queued";
                    case OUT -> "conquest.state-out";
                };
        return MessageConfig.codeText(key);
    }

    public String teamScore(UUID id) {
        return round == null || round.seat(id) == null
                ? "–"
                : String.valueOf(round.score(round.seat(id).team));
    }

    @Override
    public synchronized void endGame() {
        if (getGameStageEnum() == GameStageEnum.END || getGameStageEnum() == GameStageEnum.WAITING)
            return;
        if (!inProgress()) {
            clearArenaEffects();
            beginPostGameSettlement();

            completePostGame(false);
            return;
        }
        clearArenaEffects();
        beginPostGameSettlement();
        setParticipantMode(GameMode.ADVENTURE);
        resetParticipants();
        if (isSettlementAllowed()) {
            for (int t = 0; t < members.size(); t++) {
                var ids = members.get(t);
                int total = round.score(t);
                for (UUID id : ids) if (total > 0) addPlayerPoints(id, (double) total / ids.size());
            }
        }

        finishGameSettlement(
                () -> {
                    announceGameEnd(MessageConfig.codeText("conquest.title"), "");
                    audience().message(getTeamPointsRank());
                });
    }

    private void clearArenaEffects() {
        if (works != null) works.restore();
        works = null;
        captureActions = Map.of();
        playerSiteActions = Map.of();
        pendingRespawns.clear();
        Arrays.fill(previousOwners, -1);
        floorPlan.clearFlags();
        for (UUID id : gamePlayers) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) {
                floorPlan.remove(player);
                clearSpeed(player);
                if (round != null && round.seat(id).cooling()) player.setFreezeTicks(0);
                if (round != null && round.seat(id).state() == State.FROZEN) {
                    clearIce(player);
                    FrostbiteFrozenEquipment.clear(player.getInventory());
                }
            }
        }
        for (UUID id : shots.keySet()) {
            var projectile = Bukkit.getEntity(id);
            if (projectile != null) projectile.remove();
        }
        shots.clear();
        if (supplies != null) supplies.clear();
        decoys.values().forEach(d -> d.entity.remove());
        decoys.clear();
        for (var id : List.copyOf(scoutUntil.keySet())) clearScout(id);
        markers.values().forEach(org.bukkit.entity.Entity::remove);
        markers.clear();
    }

    @Override
    public void resetArea() {
        clearArenaEffects();
        round = null;
        tick = 0;
        rankingRows = List.of();
        Arrays.fill(pointLabels, null);
        if (!isRoundTransitionPending()) preloadMap();
    }

    @Override
    public void dispose() {
        clearArenaEffects();
        round = null;
        floorPlan.dispose();
        super.dispose();
    }

    @Override
    public void handlePlayerDeath(@NotNull PlayerDeathEvent e) {
        if (!eligible(e.getEntity())) return;
        UUID id = e.getEntity().getUniqueId();
        round.lose(id, tick);
        e.getDrops().clear();
        e.setDroppedExp(0);
    }

    void onRespawn(PlayerRespawnEvent e) {
        if (!inProgress() || !member(e.getPlayer())) return;
        var seat = round.seat(e.getPlayer().getUniqueId());
        e.setRespawnLocation(
                seat.state() == State.ACTIVE
                        ? spawns.get(round.start(seat.team))
                        : getSpectatorSpawnLocation());
        Player p = e.getPlayer();
        scheduleParticipantRecovery(
                p,
                () -> {
                    if (!inProgress()) return;
                    if (round.seat(p.getUniqueId()).state() == State.ACTIVE) spawn(p);
                    else spectate(p);
                },
                1L);
    }

    @Override
    public void handlePlayerQuit(@NotNull PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        if (round != null && round.seat(id) != null) {
            pendingRespawns.remove(id);
            removeDecoys(d -> d.owner().equals(id));
            floorPlan.remove(e.getPlayer());
            clearScout(id);
            round.connect(id, false, tick);
            clearIce(e.getPlayer());
            clearSpeed(e.getPlayer());
        }
    }

    @Override
    public void handlePlayerJoin(@NotNull Player p) {
        if (round == null
                || !isCurrentParticipantConnection(captureGameGeneration(), p)
                || getGameStageEnum() == GameStageEnum.END) return;
        round.connect(p.getUniqueId(), true, tick);
        if (round.seat(p.getUniqueId()).state() == State.ACTIVE) spawn(p);
        else spectate(p);
    }

    @Override
    public int getTimer() {
        return round == null ? 300 : round.remaining(tick);
    }

    @Override
    public Location getSpectatorSpawnLocation() {
        return getGameConfig().getSpectatorSpawnPoint();
    }

    @Override
    public ConquestHandler getGameHandler() {
        return (ConquestHandler) gameHandler;
    }

    @Override
    public ConquestConfig getGameConfig() {
        return (ConquestConfig) gameConfig;
    }

    @Override
    public String getWorldName() {
        return gameConfig.getConfiguredWorld();
    }

    @Override
    public void contributeSidebar(SidebarContribution sidebar) {
        var viewer = sidebar.viewer();
        sidebar.put("conquest.score", teamScore(viewer));
        sidebar.put("conquest.state", playerState(viewer));
        sidebar.put("conquest.round", Integer.toString(roundNumber()));
        sidebar.put("conquest.rounds", isFormalEventRun() ? "3" : "1");
        sidebar.put("conquest.next", nextEventLine());
        if (sidebar.hasSlot("{ranking}")) sidebar.ranking(rankedTeams(), this::scoreOf);
    }
}
