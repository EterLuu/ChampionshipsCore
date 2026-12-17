package ink.ziip.championshipscore.games.frostbiteconquest.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.arena.PlayerDecoy;
import ink.ziip.championshipscore.core.game.framework.KitAndEquipmentTrait;
import ink.ziip.championshipscore.core.game.session.MultiTeamMatchSession;
import ink.ziip.championshipscore.core.game.session.SessionContext;
import ink.ziip.championshipscore.core.game.spectate.SpectatorFocus;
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
import ink.ziip.championshipscore.games.frostbiteconquest.presentation.ConquestSidebar;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorControlAction;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.platform.bukkit.world.NearbyParticles;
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

public final class ConquestSession extends MultiTeamMatchSession<ConquestConfig> {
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

    void milestone(int index, String key, Map<String, ?> args) {
        var pill = CoreMessages.pill(key, args);
        forTeam(
                teams.get(index),
                p -> {
                    CoreMessages.pushToast(p, "conquest", pill);
                    p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, .24f, 1.24f);
                });
    }

    int[] scoreBands;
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
        return slot.isFormalEventRun()
                ? Math.max(
                        1, plugin.getScheduleManager().roundNumber(GameTypeEnum.FrostbiteConquest))
                : 1;
    }

    final Map<Integer, org.bukkit.entity.TextDisplay> markers = new HashMap<>();

    public ConquestSession(SessionContext<ConquestConfig> request) {
        super(request);
    }

    @Override
    protected void onOpen() {
        var bindings = new ConquestEvents(this);
        events.listen(bindings);
        events.onMove(org.bukkit.event.EventPriority.LOW, bindings::handleRoutedPlayerMoveLow);
    }

    @Override
    public Collection<Location> preloadLocations() {
        var c = config;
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
        all.add(spectatorSpawn());
        ConquestFloorPlan.Bounds.from(c, core).addPreloadLocations(core.getWorld(), all);
        return all;
    }

    @Override
    public void prepareBout(int index) {
        teams = teams().stream().sorted(Comparator.comparingInt(ChampionshipTeam::getId)).toList();
        members =
                teams.stream()
                        .map(
                                t ->
                                        t.getMembers().stream()
                                                .filter(participants()::contains)
                                                .sorted()
                                                .toList())
                        .toList();
        try {
            var teamIds = teams.stream().map(ChampionshipTeam::getId).toList();
            round =
                    new ConquestRound(
                            members,
                            teamIds,
                            new ConquestRound.Timing(
                                    config.games().frostbiteConquest().rules(), config.getTimer()));
            objectivesFlow.updateRanking();
            supplies = new ConquestSupplies(plugin, supplyPads, round.timing.fast());
            var core = objectives.get(12);
            works = new ConquestWorks(core);
            works.closePit();
            scoreBands = new int[teams.size()];
            Arrays.fill(previousOwners, -1);
            pendingRespawns.clear();
            playerSiteActions = Map.of();
            floorPlan.prepare(core, ConquestFloorPlan.Bounds.from(config, core), this::mapAllies);
            tick = 0;
            objectivesFlow.initializeMap();
            for (var spectator : slot.getOnlineSpectators()) showSpectatorOverlay(spectator);
            recovery.resetParticipants();
            recovery.setMode(GameMode.ADVENTURE);
            for (UUID id : participants()) {
                Player p = Bukkit.getPlayer(id);
                round.connect(id, p != null, 0);
                if (p != null) spawn(p);
            }
            audience.preparation(
                    MessageConfig.codeText("games.FrostbiteConquest.start-preparation"));
            startFinalCountdown(
                    5,
                    slot.getGameTypeEnum().toString(),
                    MessageConfig.codeText("games.FrostbiteConquest.start"),
                    MessageConfig.codeText("games.FrostbiteConquest.start-subtitle"),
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
        kits.equip(p, team, TEAM_KIT);
        p.getInventory().setHeldItemSlot(0);
        floorPlan.equip(p);
    }

    private void spawn(Player p) {
        pendingRespawns.remove(p.getUniqueId());
        plugin.getGameManager().getSpectatorManager().resumeParticipant(p, slot);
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
            p.sendActionBar(
                    LegacyText.component(
                            MessageConfig.codeText("games.FrostbiteConquest.respawned")));
            p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.55f, 1.35f);
        }
    }

    List<ConquestFloorPlan.AllyMarker> mapAllies(Player holder) {
        if (round == null || holder == null) return List.of();
        var id = holder.getUniqueId();
        var result = new ArrayList<ConquestFloorPlan.AllyMarker>();
        if (slot.isManagedSpectator(holder)) {
            var selected = focus().selected(id);
            var team = selected == null ? null : selected.team();
            if (selected != null && selected.player() != null) {
                var seat = round.seat(selected.player());
                if (seat != null && isGameplayParticipant(selected.player()))
                    team = teams.get(seat.team);
            }
            for (int index = 0; index < members.size(); index++) {
                if (team != null && !team.equals(teams.get(index))) continue;
                appendMarkers(result, index, id, team == null);
            }
        } else {
            var seat = round.seat(id);
            if (seat != null && seat.team >= 0 && seat.team < members.size())
                appendMarkers(result, seat.team, id, false);
        }
        return result;
    }

    private void appendMarkers(
            List<ConquestFloorPlan.AllyMarker> result,
            int index,
            UUID viewer,
            boolean representative) {
        for (var id : members.get(index)) {
            if (id.equals(viewer) || pendingRespawns.containsKey(id)) continue;
            var seat = round.seat(id);
            if (seat == null || (seat.state() != State.ACTIVE && seat.state() != State.FROZEN))
                continue;
            var player = Bukkit.getPlayer(id);
            if (player == null || !player.isOnline() || !isGameplayParticipant(player)) continue;
            result.add(new ConquestFloorPlan.AllyMarker(player, seat.state() == State.FROZEN));
            if (representative) break;
        }
    }

    boolean inProgress() {
        return round != null && stage() == GameStageEnum.PROGRESS;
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
        return round != null && !slot.notAreaPlayer(p);
    }

    boolean eligible(Player p) {
        return inProgress()
                && member(p)
                && isGameplayParticipant(p)
                && p.getWorld().getName().equals(slot.getWorldName());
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
                                        "games.FrostbiteConquest.thawed-ally", to.getName())));
            }
            return;
        }
        if (!acting(to)) return;
        if (round.seat(to.getUniqueId()).heated(tick)) {
            from.playSound(from.getLocation(), Sound.ITEM_SHIELD_BLOCK, 0.55F, 1.2F);
            from.sendActionBar(
                    LegacyText.component(
                            MessageConfig.codeText("games.FrostbiteConquest.heated-immune")));
            return;
        }
        round.freeze(to.getUniqueId(), tick);
        if (supplies.kind(to.getInventory().getItem(0)) == ConquestSupply.EMBER) {
            round.rescue(to.getUniqueId(), tick);
            clearIce(to);
            equipment(to);
            to.playEffect(EntityEffect.TOTEM_RESURRECT);
            new NearbyParticles(to.getWorld(), to.getX(), to.getY(), to.getZ())
                    .emit(Particle.TOTEM_OF_UNDYING, 1, 28, .5, .7, .5, .1);
            to.getWorld().playSound(to.getLocation(), Sound.ITEM_TOTEM_USE, 0.65f, 1.1f);
            to.sendActionBar(
                    LegacyText.component(
                            MessageConfig.codeText("games.FrostbiteConquest.ember-used")));
            from.playSound(from.getLocation(), Sound.ITEM_SHIELD_BLOCK, 0.7f, 1.1f);
            return;
        }
        from.playSound(from.getLocation(), Sound.ENTITY_ARROW_HIT_PLAYER, 0.75f, 1.35f);
        from.sendActionBar(
                LegacyText.component(
                        MessageConfig.codeText(
                                "games.FrostbiteConquest.freeze-hit", to.getName())));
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
        new NearbyParticles(to.getWorld(), to.getX(), to.getY(), to.getZ())
                .emit(Particle.SNOWFLAKE, 1.5, 50, .25, .45, .25, .08);
        iceEffect(to, Sound.BLOCK_AMETHYST_CLUSTER_BREAK);
        to.sendTitle(
                LegacyText.translateColorCodes(
                        MessageConfig.codeText("games.FrostbiteConquest.frozen")),
                LegacyText.translateColorCodes(
                        MessageConfig.codeText("games.FrostbiteConquest.rescue")),
                0,
                20,
                5);
        notifyTeamAllyFrozen(to);
    }

    private void notifyTeamAllyFrozen(Player victim) {
        int victimTeam = team(victim);
        String nearestSite = nearestSiteLabel(victim.getLocation());
        String alert =
                MessageConfig.codeText(
                        "games.FrostbiteConquest.ally-frozen", victim.getName(), nearestSite);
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

    List<Player> onlineParticipants() {
        return participants().stream()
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
        p.sendActionBar(
                LegacyText.component(MessageConfig.codeText("games.FrostbiteConquest.thawed")));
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
        new NearbyParticles(location)
                .emit(Particle.BLOCK, 0, 45, .45, .6, .45, .08, Material.ICE.createBlockData());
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
        works.advance(tick - round.timing.core());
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
        double radius = round.timing.borderRadius(openingRadius, tick);
        List<UUID> losses = new ArrayList<>();
        for (UUID id : participants()) {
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
                        tick >= round.timing.seal() && horizontal(loc, core) > radius * radius;
                if (tick >= round.timing.seal() && tick % 10 == 0)
                    showBoundary(p, core, radius, loc);
                var seat = round.seat(id);
                boolean cooling = seat.cooling();
                round.updateExposure(id, outside, tick);
                if (cooling && !seat.cooling()) p.setFreezeTicks(0);
                if (triggers.below(loc, core.getY() - 4)) {
                    round.lose(id, tick);
                    losses.add(id);
                } else if (seat.cooling()) {
                    updateColdVisual(p, seat);
                    if (tick % 4 == 0) {
                        if (tick % 20 != 0)
                            objectivesFlow.sendStatus(
                                    p, seat, "", captureActions.getOrDefault(seat.team, ""));
                        new NearbyParticles(loc).emit(Particle.SNOWFLAKE, 1.4, 2, .25, .2, .25, 0);
                    }
                    if (state == State.FROZEN)
                        plugin.getMovementAuthority()
                                .setVelocity(p, new org.bukkit.util.Vector(), 5);
                } else if (round.seat(id).heated(tick) && tick % 2 == 0)
                    new NearbyParticles(loc).emit(Particle.FLAME, 1, 1, .3, .5, .3, 0);
            }
        }
        round.advance(tick, losses::add);
        for (UUID id : losses) {
            Player p = Bukkit.getPlayer(id);
            if (p == null || p.isDead() || !eligible(p)) continue;
            Location deathLoc = p.getLocation();
            p.playHurtAnimation(0F);
            World w = deathLoc.getWorld();
            var particles = new NearbyParticles(deathLoc);
            particles.emit(
                    Particle.BLOCK, 1, 16, .35, .55, .35, 0, Material.PACKED_ICE.createBlockData());
            particles.emit(Particle.SNOWFLAKE, 1, 18, .45, .6, .45, .04);
            w.playSound(deathLoc, Sound.ENTITY_PLAYER_DEATH, 0.65f, 0.95f);
            w.playSound(deathLoc, Sound.BLOCK_GLASS_BREAK, 0.55f, 0.75f);
            boolean returning = round.seat(id).state() == State.ACTIVE;
            audience.message(
                    MessageConfig.codeText(
                            returning
                                    ? "games.FrostbiteConquest.downed-chat"
                                    : "games.FrostbiteConquest.eliminated-chat",
                            CoreMessages.formatPlayerName(plugin, p)));
            p.sendTitle(
                    LegacyText.translateColorCodes(
                            MessageConfig.codeText(
                                    returning
                                            ? "games.FrostbiteConquest.downed-title"
                                            : "games.FrostbiteConquest.hypothermia")),
                    LegacyText.translateColorCodes(
                            MessageConfig.codeText(
                                    returning
                                            ? "games.FrostbiteConquest.downed-sub"
                                            : "games.FrostbiteConquest.hypothermia-out-sub")),
                    0,
                    35,
                    10);
            Location core = objectives.get(12);
            Location spectateAt =
                    triggers.below(deathLoc, core.getY() - 4) ? spectatorSpawn() : deathLoc;
            enterDeathBeatOrSpectate(p, spectateAt);
        }
        supplies.refresh(tick);
        if (tick % 4 == 0)
            supplies.collect(
                    tick, onlineParticipants().stream().filter(this::acting).toList(), this::team);
        if (tick % 4 == 0 && tick % 20 != 0) pushMap();
        if (tick % 20 != 0) return;
        var previousActions = captureActions;
        objectivesFlow.scoreObjectives();
        pushMap();
        objectivesFlow.updateRanking();
        boolean prior = round.overtime();
        if (round.finished(tick)) {
            settle();
            return;
        }
        Phase phase = objectivesFlow.phase();
        objectivesFlow.updateActions(
                phase,
                tick == phase.startTick(round.timing) && (phase != Phase.OVERTIME || !prior),
                previousActions);
        showBossBar(phase);
    }

    private void showBossBar(Phase phase) {
        timerBar.show(
                MessageConfig.codeText(
                        "games.FrostbiteConquest.boss-clock",
                        MessageConfig.codeText(phase.boss),
                        CoreMessages.bossBarTime(remainingSeconds())),
                remainingSeconds(),
                (round.overtime() ? round.timing.overtime() : round.timing.limit()) / 20);
    }

    private void updateColdVisual(Player p, ConquestRound.Seat seat) {
        int elapsed = ConquestRound.HYPOTHERMIA_TICKS - seat.coldRemaining(tick);
        p.setFreezeTicks(p.getMaxFreezeTicks() * elapsed / ConquestRound.HYPOTHERMIA_TICKS);
    }

    private static final Particle.DustOptions BOUNDARY_DUST =
            new Particle.DustOptions(Color.RED, 1);

    private void showBoundary(Player player, Location center, double radius, Location pos) {
        if (Math.abs(Math.sqrt(horizontal(pos, center)) - radius) > 32) return;
        double angle = Math.atan2(pos.getZ() - center.getZ(), pos.getX() - center.getX());
        for (int i = -8; i <= 8; i++) {
            double a = angle + i / radius;
            double x = center.getX() + radius * Math.cos(a),
                    z = center.getZ() + radius * Math.sin(a);
            for (int h = -2; h <= 4; h += 2)
                player.spawnParticle(
                        Particle.DUST, x, pos.getY() + h, z, 1, 0, 0, 0, 0, BOUNDARY_DUST);
        }
    }

    void enterDeathBeatOrSpectate(Player p, Location deathLoc) {
        removeDecoys(d -> d.owner().equals(p.getUniqueId()));
        clearScout(p.getUniqueId());
        clearSpeed(p);
        clearIce(p);
        kits.clear(p);
        Location target = deathLoc != null ? deathLoc : spectatorSpawn();
        if (round.seat(p.getUniqueId()).state() == State.ACTIVE) {
            slot.recoveryMechanic().eliminate(p, target);
            pendingRespawns.putIfAbsent(p.getUniqueId(), tick + DEATH_RESPAWN_TICKS);
        } else {
            slot.recoveryMechanic().eliminate(p, target);
        }
    }

    private void spectate(Player p) {
        enterDeathBeatOrSpectate(p, spectatorSpawn());
    }

    private void clearScout(UUID id) {
        Integer until = scoutUntil.remove(id);
        var p = Bukkit.getPlayer(id);
        if (until == null || until <= tick || p == null) return;
        var effect = p.getPotionEffect(PotionEffectType.GLOWING);
        if (effect != null && effect.getAmplifier() == 0 && effect.getDuration() <= 200)
            p.removePotionEffect(PotionEffectType.GLOWING);
    }

    private void pushMap() {
        for (var id : participants()) {
            var p = Bukkit.getPlayer(id);
            if (p != null && (eligible(p) || slot.isManagedSpectator(p))) floorPlan.push(p);
        }
        for (var p : slot.getOnlineSpectators()) floorPlan.push(p);
    }

    @Override
    public void clearSpectatorOverlay(Player player) {
        focus().forget(player.getUniqueId());
        floorPlan.clearSpectator(player);
    }

    @Override
    public void showSpectatorOverlay(@NotNull Player player) {
        if (stage() != GameStageEnum.END && slot.isManagedSpectator(player)) {
            floorPlan.equipSpectator(player);
        }
    }

    enum Phase {
        OUTER(
                "games.FrostbiteConquest.boss-outer",
                "games.FrostbiteConquest.next-seal",
                null,
                null),
        INNER(
                "games.FrostbiteConquest.boss-inner",
                "games.FrostbiteConquest.next-core",
                "games.FrostbiteConquest.seal",
                "games.FrostbiteConquest.phase-seal"),
        CENTRAL(
                "games.FrostbiteConquest.boss-core",
                "games.FrostbiteConquest.next-fast",
                "games.FrostbiteConquest.core-open",
                "games.FrostbiteConquest.phase-core"),
        FAST(
                "games.FrostbiteConquest.boss-fast",
                "games.FrostbiteConquest.next-limit",
                "games.FrostbiteConquest.fast",
                "games.FrostbiteConquest.phase-fast"),
        OVERTIME(
                "games.FrostbiteConquest.boss-overtime",
                "games.FrostbiteConquest.next-end",
                "games.FrostbiteConquest.overtime",
                "games.FrostbiteConquest.phase-overtime");

        int startTick(ConquestRound.Timing timing) {
            return switch (this) {
                case OUTER -> 0;
                case INNER -> timing.seal();
                case CENTRAL -> timing.core();
                case FAST -> timing.fast();
                case OVERTIME -> timing.limit();
            };
        }

        int endTick(ConquestRound.Timing timing) {
            return this == OVERTIME
                    ? timing.limit() + timing.overtime()
                    : Math.min(timing.limit(), values()[ordinal() + 1].startTick(timing));
        }

        final String boss, next, chat, action;

        Phase(String boss, String next, String chat, String action) {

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
        if (seat == null) return MessageConfig.legacyText("games.FrostbiteConquest.state-viewer");
        String key =
                switch (seat.state()) {
                    case FROZEN -> "games.FrostbiteConquest.state-frozen";
                    case ACTIVE ->
                            seat.cooling()
                                    ? "games.FrostbiteConquest.state-cold"
                                    : seat.heated(tick)
                                            ? "games.FrostbiteConquest.state-heated"
                                            : "games.FrostbiteConquest.state-active";
                    case QUEUED -> "games.FrostbiteConquest.state-queued";
                    case OUT -> "games.FrostbiteConquest.state-out";
                };
        return MessageConfig.legacyText(key);
    }

    public boolean hasSeat(UUID id) {
        return round != null && round.seat(id) != null;
    }

    public String teamScore(UUID id) {
        return round == null || round.seat(id) == null
                ? "–"
                : String.valueOf(round.score(round.seat(id).team));
    }

    @Override
    protected void beforeSettlement() {
        if (stage() == GameStageEnum.END || stage() == GameStageEnum.WAITING) return;
        clearArenaEffects();
    }

    @Override
    public void onSettlementStarted() {
        super.onSettlementStarted();
        for (int t = 0; t < members.size(); t++) {
            var ids = members.get(t);
            int total = round.score(t);
            for (UUID id : ids)
                if (total > 0)
                    addPlayerPoints(
                            id,
                            total
                                    * config.games()
                                            .frostbiteConquest()
                                            .scoring()
                                            .capturePointMultiplier()
                                    / ids.size());
        }
    }

    @Override
    protected void publishResult() {
        audience.end(MessageConfig.codeText("games.FrostbiteConquest.title"), "");
        audience.message(slot.getTeamPointsRank());
    }

    private void clearArenaEffects() {
        if (works != null) works.restore();
        works = null;
        captureActions = Map.of();
        playerSiteActions = Map.of();
        pendingRespawns.clear();
        Arrays.fill(previousOwners, -1);
        for (var p : slot.getOnlineSpectators()) clearSpectatorOverlay(p);
        for (UUID id : participants()) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) {
                if (slot.isManagedSpectator(player)) clearSpectatorOverlay(player);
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
    public void resetArena() {
        clearArenaEffects();
        floorPlan.dispose();
        round = null;
        tick = 0;
        rankingRows = List.of();
        Arrays.fill(pointLabels, null);
        if (!slot.isRoundTransitionPending())
            slot.loadPublishedMapOrDraft(World.Environment.NORMAL);
    }

    @Override
    protected void onClose() {
        clearArenaEffects();
        round = null;
        floorPlan.dispose();
    }

    @Override
    public void handlePlayerDeath(@NotNull PlayerDeathEvent e) {
        Player p = e.getEntity();
        if (!member(p)) return;
        e.setKeepInventory(true);
        e.getDrops().clear();
        e.setDroppedExp(0);
        boolean live = inProgress();
        if (live) {
            UUID id = p.getUniqueId();
            round.lose(id, tick);
            // A quit can be delivered before the next-tick respawn callback.
            if (round.seat(id).state() == State.ACTIVE)
                pendingRespawns.putIfAbsent(id, tick + DEATH_RESPAWN_TICKS);
        }
        slot.scheduleParticipantRespawn(
                p,
                () -> {
                    if (!member(p)) return;
                    if (live) spectate(p);
                    else spawn(p);
                });
    }

    void onRespawn(PlayerRespawnEvent e) {
        if (!member(e.getPlayer())) return;
        var seat = round.seat(e.getPlayer().getUniqueId());
        e.setRespawnLocation(inProgress() ? spectatorSpawn() : spawns.get(round.start(seat.team)));
    }

    @Override
    public void handlePlayerQuit(@NotNull PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        floorPlan.forget(id);
        if (round != null && round.seat(id) != null) {
            removeDecoys(d -> d.owner().equals(id));
            floorPlan.remove(e.getPlayer());
            clearScout(id);
            if (pendingRespawns.containsKey(id)) round.connectDuringRespawn(id, false);
            else round.connect(id, false, tick);
            clearIce(e.getPlayer());
            clearSpeed(e.getPlayer());
        }
    }

    @Override
    public void handlePlayerJoin(@NotNull Player p) {
        floorPlan.forget(p.getUniqueId());
        if (round == null
                || !slot.isCurrentParticipantConnection(slot.captureGameGeneration(), p)
                || stage() == GameStageEnum.END) return;
        if (pendingRespawns.containsKey(p.getUniqueId())) {
            round.connectDuringRespawn(p.getUniqueId(), true);
            slot.recoveryMechanic().eliminate(p, spectatorSpawn());
            return;
        }
        round.connect(p.getUniqueId(), true, tick);
        if (round.seat(p.getUniqueId()).state() == State.ACTIVE) spawn(p);
        else spectate(p);
    }

    @Override
    public int remainingSeconds() {
        return round == null ? config.getTimer() : round.remaining(tick);
    }

    @Override
    public Location spectatorSpawn() {
        return config.getSpectatorSpawnPoint();
    }

    @Override
    public void contributeSidebar(SidebarContribution sidebar) {
        ConquestSidebar.contribute(this, sidebar);
    }

    @Override
    public Set<Integer> spectatorToolSlots() {
        return Set.of(4);
    }

    @Override
    public boolean handleSpectatorTool(Player viewer, SpectatorControlAction action) {
        if (action.slot() != 4 || round == null || !slot.isManagedSpectator(viewer)) return false;
        var id = viewer.getUniqueId();
        var selected = focus().selected(id);
        int index =
                selected == null || selected.team() == null
                        ? 0
                        : teams.indexOf(selected.team()) + 1;
        while (index < teams.size()
                && members.get(index).stream().noneMatch(this::isGameplayParticipant)) index++;
        var team = index < teams.size() ? teams.get(index) : null;
        focus().select(id, new SpectatorFocus(-1, team, null));
        floorPlan.push(viewer);
        plugin.getGameManager()
                .getSpectatorManager()
                .switched(
                        viewer,
                        team == null
                                ? LegacyText.component(
                                        MessageConfig.codeText("spectator.focus-overview"))
                                : LegacyText.legacyComponent(team.getColoredName()));
        return true;
    }
}
