package ink.ziip.championshipscore.games.frostbiteconquest.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.framework.KitAndEquipmentTrait;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;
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
import ink.ziip.championshipscore.games.frostbiteconquest.model.ConquestRound.HighlightKind;
import ink.ziip.championshipscore.games.frostbiteconquest.model.ConquestRound.State;
import ink.ziip.championshipscore.games.frostbiteconquest.model.ConquestSupply;
import ink.ziip.championshipscore.games.frostbiteconquest.presentation.ConquestFloorPlan;
import ink.ziip.championshipscore.games.frostbiteconquest.presentation.ConquestSidebar;
import ink.ziip.championshipscore.platform.bukkit.movement.MovementAuthority;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorControlAction;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.platform.bukkit.world.generation.NearbyParticles;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;

import java.util.*;
import java.util.logging.Level;
import java.util.stream.IntStream;

public final class ConquestSession extends MultiTeamMatchSession<ConquestConfig> {
    private static final double HAZARD_WATER_Y = 65.4;
    private static final double CRAWL_HORIZ_SPEED_CAP = 0.14;

    private record StashedKit(ItemStack slot0, ItemStack slot1) {}

    private ConquestPowerUps powerUps;

    ConquestPowerUps powerUps() {
        if (powerUps == null) powerUps = new ConquestPowerUps(this);
        return powerUps;
    }

    MovementAuthority movement() {
        return plugin.getMovementAuthority();
    }

    boolean dualHarborLayout() {
        return config.dualHarborLayout();
    }

    final ConquestObjectives objectivesFlow = new ConquestObjectives(this);

    ConquestWorks works;
    ConquestRound round;
    final ConquestFloorPlan floorPlan = new ConquestFloorPlan();
    final ConquestFloorPlan[] halfPlans = {new ConquestFloorPlan(), new ConquestFloorPlan()};
    boolean useHalfMaps;

    private List<Location> supplyPads = List.of();
    private List<Location> tacticalPads = List.of();
    ConquestSupplies supplies;

    private final Map<UUID, StashedKit> frozenStash = new HashMap<>();
    private final Map<UUID, Integer> pendingRespawns = new HashMap<>();

    void milestone(int index, String key, Map<String, ?> args) {
        var pill = CoreMessages.pill(key, args);
        forTeam(
                teams.get(index),
                p -> {
                    CoreMessages.pushToast(p, "conquest", pill);
                    p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.24f, 1.24f);
                });
    }

    int[] scoreBands;
    final int[] previousOwners = new int[ConquestRound.SITE_COUNT];
    final boolean[] previousProducing = new boolean[ConquestRound.SITE_COUNT];
    Map<UUID, String> playerSiteActions = Map.of();
    List<Location> spawns = List.of(), objectives = List.of();
    List<ChampionshipTeam> teams = List.of();
    List<List<UUID>> members = List.of();
    final String[] pointLabels = new String[ConquestRound.SITE_COUNT];
    Map<Integer, String> captureActions = Map.of();
    List<String> rankingRows = List.of();
    int tick;

    public int roundNumber() {
        return slot.isFormalEventRun()
                ? Math.max(
                        1, plugin.getScheduleManager().roundNumber(GameTypeEnum.FrostbiteConquest))
                : 1;
    }

    final Map<Integer, TextDisplay> markers = new HashMap<>();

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
        spawns = new ArrayList<>(c.locations(c.getSpawnPoints(), ConquestConfig.SPAWN_COUNT));
        objectives = c.objectiveLocations();
        var ref = objectives.get(12);
        List<Location> all = new ArrayList<>(spawns);
        supplyPads = c.supplyLocations();
        tacticalPads = c.tacticalLocations();
        all.addAll(supplyPads);
        all.addAll(tacticalPads);
        all.addAll(objectives);
        all.add(spectatorSpawn());
        ConquestFloorPlan.Bounds.from(c, ref).addPreloadLocations(ref.getWorld(), all);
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
            int boutIdx = slot.isFormalEventRun() ? Math.max(0, roundNumber() - 1) : index;
            round =
                    new ConquestRound(
                            members,
                            teamIds,
                            new ConquestRound.Timing(
                                    config.games().frostbiteConquest().rules(), config.getTimer()),
                            boutIdx,
                            config.dualHarborLayout());
            objectivesFlow.resetDwell();
            objectivesFlow.updateRanking();
            supplies = new ConquestSupplies(plugin, supplyPads, tacticalPads, round.timing.fast());
            var ref = objectives.get(12);
            works = new ConquestWorks(ref, config.flagshipHarbor(), config.runtimeOffset());
            scoreBands = new int[teams.size()];
            Arrays.fill(previousOwners, -1);
            Arrays.fill(previousProducing, false);
            Arrays.fill(pointLabels, null);
            frozenStash.clear();
            pendingRespawns.clear();
            playerSiteActions = Map.of();
            captureActions = Map.of();

            var fullBounds = ConquestFloorPlan.Bounds.from(config, ref);
            useHalfMaps = config.dualHarborLayout() && round.dualHalfActive();
            floorPlan.prepare(ref, fullBounds, this::mapAllies, useHalfMaps);
            if (useHalfMaps) {
                halfPlans[0].prepare(ref, fullBounds.halfHarbor(0), this::mapAllies, false);
                halfPlans[1].prepare(ref, fullBounds.halfHarbor(1), this::mapAllies, false);
            }
            // The plans are drawn once, so retract the spans only after they are on the map.
            works.syncHarborGates(round.bridgesOpen(0), round.gangwaysOpen(0), false);

            tick = 0;
            objectivesFlow.initializeMap();
            for (var spectator : slot.getOnlineSpectators()) showSpectatorOverlay(spectator);
            recovery.resetParticipants();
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
                        showBossBar(Phase.ROLLOUT);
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

    private ConquestFloorPlan planForParticipant(int teamIndex) {
        if (useHalfMaps && round != null) {
            return halfPlans[round.halfOfTeam(teamIndex)];
        }
        return floorPlan;
    }

    boolean isQueuedCompetitor(UUID id) {
        return round != null && round.seat(id) != null && round.seat(id).state() == State.QUEUED;
    }

    void forgetAndPushMap(Player p) {
        UUID id = p.getUniqueId();
        floorPlan.forget(id);
        halfPlans[0].forget(id);
        halfPlans[1].forget(id);
        if (slot.isManagedSpectator(p) && !isQueuedCompetitor(id)) {
            floorPlan.push(p);
            return;
        }
        if (round != null && round.seat(id) != null) {
            planForParticipant(round.seat(id).team).push(p);
        }
    }

    private void equipment(Player p, StashedKit restored) {
        int teamIdx = round.seat(p.getUniqueId()).team;
        var team = teams.get(teamIdx);
        kits.equip(p, team, TEAM_KIT);
        if (restored != null) {
            if (restored.slot0() != null) p.getInventory().setItem(0, restored.slot0());
            if (restored.slot1() != null) p.getInventory().setItem(1, restored.slot1());
            if (supplies != null) supplies.syncAmmo(p);
        }
        p.getInventory().setHeldItemSlot(0);
        planForParticipant(teamIdx).equip(p);
        p.updateInventory();
    }

    private void spawn(Player p) {
        var expected = round;
        var id = p.getUniqueId();
        boolean wave = expected.seat(id).state() == State.QUEUED;
        var equipped = new java.util.concurrent.atomic.AtomicBoolean();
        respawns.restore(
                p,
                () -> moveToTeamPad(p) && round == expected,
                GameMode.ADVENTURE,
                () -> {
                    equipSpawn(p);
                    equipped.set(true);
                });
        if (wave
                && equipped.get()
                && round == expected
                && !slot.isManagedSpectator(p)
                && isGameplayParticipant(p)
                && p.getGameMode() == GameMode.ADVENTURE
                && expected.completeWaveRespawn(id, tick)) pendingRespawns.remove(id);
    }

    private boolean moveToTeamPad(Player p) {
        var team = round.seat(p.getUniqueId()).team;
        Location dest = spawns.get(round.start(team));
        int member = members.get(team).indexOf(p.getUniqueId());
        Location pad = dest.clone().add(member % 2, 0, member / 2);
        if (!pad.getBlock().isPassable()
                || !pad.clone().add(0, 1, 0).getBlock().isPassable()
                || !pad.clone().subtract(0, 1, 0).getBlock().getType().isSolid()) {
            pad = dest;
        }
        return p.teleport(pad);
    }

    private void equipSpawn(Player p) {
        if (round.seat(p.getUniqueId()).state() != State.QUEUED)
            pendingRespawns.remove(p.getUniqueId());
        frozenStash.remove(p.getUniqueId());
        objectivesFlow.clearPlayerDwell(p.getUniqueId());
        clearIce(p);
        clearSpeed(p);
        equipment(p, null);
        if (round.seat(p.getUniqueId()).returns() > 0) {
            CoreMessages.sendActionBar(
                    p,
                    LegacyText.component(
                            MessageConfig.codeText("games.FrostbiteConquest.respawned")));
            p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.55f, 1.35f);
        }
    }

    List<ConquestFloorPlan.AllyMarker> mapAllies(Player holder) {
        if (round == null || holder == null) return List.of();
        var id = holder.getUniqueId();
        var seat = round.seat(id);
        var result = new ArrayList<ConquestFloorPlan.AllyMarker>();
        if (slot.isManagedSpectator(holder) && (seat == null || seat.state() == State.OUT)) {
            var selected = focus().selected(id);
            var team = selected == null ? null : selected.team();
            if (selected != null && selected.player() != null) {
                var focusSeat = round.seat(selected.player());
                if (focusSeat != null && isGameplayParticipant(selected.player()))
                    team = teams.get(focusSeat.team);
            }
            for (int index = 0; index < members.size(); index++) {
                if (team != null && !team.equals(teams.get(index))) continue;
                appendMarkers(result, index, id, team == null);
            }
        } else if (seat != null && seat.team >= 0 && seat.team < members.size()) {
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
            if (seat == null
                    || (seat.state() != State.ACTIVE
                            && seat.state() != State.FROZEN
                            && seat.state() != State.CRAWLING)) continue;
            var player = Bukkit.getPlayer(id);
            if (player == null || !player.isOnline() || !isGameplayParticipant(player)) continue;
            result.add(new ConquestFloorPlan.AllyMarker(player, seat.cooling()));
            if (representative) break;
        }
    }

    boolean inProgress() {
        return round != null && stage() == GameStageEnum.PROGRESS;
    }

    boolean handleDrop(Player p, ItemStack dropped) {
        if (!acting(p) || supplies == null) return false;
        ConquestSupply kind = supplies.kind(dropped);
        if (kind == null || !kind.collectible) return false;
        supplies.syncAmmo(p);
        CoreMessages.sendActionBar(
                p,
                LegacyText.component(
                        MessageConfig.codeText(
                                "games.FrostbiteConquest.supply-discarded", kind.title())));
        p.playSound(p.getLocation(), Sound.ENTITY_ITEM_BREAK, 0.55f, 1.25f);
        return true;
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

    boolean samePlayableHalf(Location a, Location b) {
        if (!config.dualHarborLayout() || round == null || !round.dualHalfActive()) return true;
        return works.sameHalf(a.getX(), b.getX());
    }

    boolean hasActiveSpawnfire(UUID player) {
        return powerUps != null && powerUps.hasActiveSpawnfire(player);
    }

    boolean tryCrawlInteract(Player p) {
        return eligible(p) && powerUps().tryCrawlWarp(p);
    }

    private boolean nearOpenSiteInHalf(Location loc, int half, double maxRange) {
        if (loc == null) return false;
        double maxSq = maxRange * maxRange;
        for (int site = 0; site < ConquestRound.SITE_COUNT; site++) {
            if (!round.open(site, tick)) continue;
            if (config.dualHarborLayout()
                    && round.dualHalfActive()
                    && ConquestRound.siteHalf(site) != half) continue;
            if (horizontal(loc, objectives.get(site)) <= maxSq) return true;
        }
        return false;
    }

    boolean grantHighlight(Player actor, UUID target, Location eventLoc, HighlightKind kind) {
        int half = round.halfOfTeam(team(actor));
        double range =
                kind == HighlightKind.SPAWNFIRE_BREAK
                        ? ConquestRound.HIGHLIGHT_SABOTAGE_RANGE
                        : ConquestRound.HIGHLIGHT_SITE_RANGE;
        if (!nearOpenSiteInHalf(eventLoc, half, range)
                && !nearOpenSiteInHalf(actor.getLocation(), half, range)) {
            return false;
        }
        int granted = round.recordHighlight(actor.getUniqueId(), target, kind, tick);
        if (granted <= 0) return false;
        String key =
                switch (kind) {
                    case FREEZE -> "games.FrostbiteConquest.highlight-freeze";
                    case RESCUE -> "games.FrostbiteConquest.highlight-rescue";
                    case SPAWNFIRE_BREAK, SNOWMAN_BREAK ->
                            "games.FrostbiteConquest.highlight-sabotage";
                };
        CoreMessages.pushToast(
                actor, "highlight", LegacyText.component(MessageConfig.codeText(key, granted)));
        // Freezing and rescuing already have a confirmation of their own.
        if (kind != HighlightKind.FREEZE && kind != HighlightKind.RESCUE)
            actor.playSound(actor.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.35f, 1.45f);
        return true;
    }

    void hit(Player from, Player to) {
        if (!acting(from) || !eligible(to) || from == to) return;
        if (!samePlayableHalf(from.getLocation(), to.getLocation())) return;
        if (team(from) == team(to)) {
            thawBy(from, to);
            return;
        }
        if (!round.canMeleeEnemy(from.getUniqueId(), tick)) return;
        if (supplies.held(from) == ConquestSupply.ICE_PICK && powerUps().isIcePickCharged(from)) {
            var victimSeat = round.seat(to.getUniqueId());
            round.recordEnemyAttack(from.getUniqueId(), tick);
            powerUps().consumeIcePickCharge(from);
            if (victimSeat.cooling()) {
                shatterTarget(from, to);
            } else if (acting(to)) {
                freezeTarget(from, to);
            }
            return;
        }
        if (!acting(to)) return;
        round.recordEnemyAttack(from.getUniqueId(), tick);
        freezeTarget(from, to);
    }

    private void shatterTarget(Player attacker, Player victim) {
        UUID victimId = victim.getUniqueId();
        if (!round.queueWaveRespawn(victimId, tick)) return;
        frozenStash.remove(victimId);
        objectivesFlow.clearPlayerDwell(victimId);
        Location loc = victim.getLocation();
        grantHighlight(attacker, victimId, loc, HighlightKind.FREEZE);
        var particles = new NearbyParticles(loc);
        particles.emit(
                Particle.BLOCK, 1.0, 32, 0.4, 0.65, 0.4, 0.08, Material.BLUE_ICE.createBlockData());
        particles.emit(Particle.SNOWFLAKE, 1.2, 28, 0.5, 0.6, 0.5, 0.06);
        loc.getWorld().playSound(loc, Sound.BLOCK_GLASS_BREAK, 1.1f, 0.7f);
        loc.getWorld().playSound(loc, Sound.ENTITY_IRON_GOLEM_DAMAGE, 0.9f, 1.25f);
        audience.message(
                MessageConfig.codeText(
                        "games.FrostbiteConquest.shattered-chat",
                        CoreMessages.formatPlayerName(plugin, attacker),
                        CoreMessages.formatPlayerName(plugin, victim)));
        victim.sendTitle(
                LegacyText.translateColorCodes(
                        MessageConfig.codeText("games.FrostbiteConquest.shattered-title")),
                LegacyText.translateColorCodes(
                        MessageConfig.codeText("games.FrostbiteConquest.downed-sub")),
                0,
                35,
                10);
        enterWaveSpectator(victim, loc);
    }

    void freezeTarget(Player from, Player to) {
        if (!acting(to)) return;
        if (round.seat(to.getUniqueId()).heated(tick)) {
            from.playSound(from.getLocation(), Sound.ITEM_SHIELD_BLOCK, 0.55F, 1.2F);
            CoreMessages.sendActionBar(
                    from,
                    LegacyText.component(
                            MessageConfig.codeText("games.FrostbiteConquest.heated-immune")));
            return;
        }
        if (supplies.inSlot(to, ConquestSupply.EMBER.slot) == ConquestSupply.EMBER) {
            supplies.consumeSlot(to, ConquestSupply.EMBER.slot);
            round.warm(to.getUniqueId(), tick + ConquestRound.EMBER_HEAT_TICKS);
            to.playEffect(EntityEffect.TOTEM_RESURRECT);
            CoreMessages.sendActionBar(
                    to,
                    LegacyText.component(
                            MessageConfig.codeText("games.FrostbiteConquest.ember-used")));
            from.playSound(from.getLocation(), Sound.ITEM_SHIELD_BLOCK, 0.7f, 1.1f);
            return;
        }
        if (!round.freeze(to.getUniqueId(), tick)) return;

        objectivesFlow.clearPlayerDwell(to.getUniqueId());
        ItemStack s0 = to.getInventory().getItem(0);
        ItemStack s1 = to.getInventory().getItem(1);
        frozenStash.put(
                to.getUniqueId(),
                new StashedKit(s0 == null ? null : s0.clone(), s1 == null ? null : s1.clone()));

        from.playSound(from.getLocation(), Sound.ENTITY_ARROW_HIT_PLAYER, 0.75f, 1.35f);
        // A scoring freeze shows its contribution instead of the plain confirmation.
        if (!grantHighlight(from, to.getUniqueId(), to.getLocation(), HighlightKind.FREEZE))
            CoreMessages.sendActionBar(
                    from,
                    LegacyText.component(
                            MessageConfig.codeText(
                                    "games.FrostbiteConquest.freeze-hit", to.getName())));

        clearSpeed(to);
        FrostbiteFrozenEquipment.apply(to.getInventory());
        movement().setVelocity(to, new Vector(), 5);
        updateColdVisual(to, round.seat(to.getUniqueId()));
        to.addPotionEffect(
                new PotionEffect(
                        PotionEffectType.SLOWNESS,
                        ConquestRound.SOLID_FREEZE_TICKS + 4,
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
                .emit(Particle.SNOWFLAKE, 1.5, 50, 0.25, 0.45, 0.25, 0.08);
        iceEffect(to, Sound.BLOCK_AMETHYST_CLUSTER_BREAK);
        to.sendTitle(
                LegacyText.translateColorCodes(
                        MessageConfig.codeText("games.FrostbiteConquest.frozen")),
                LegacyText.translateColorCodes(
                        MessageConfig.codeText("games.FrostbiteConquest.rescue")),
                0,
                22,
                5);
        notifyTeamAllyFrozen(to);
    }

    private void onEnterCrawl(UUID id) {
        Player p = Bukkit.getPlayer(id);
        if (p == null || !eligible(p)) return;
        p.removePotionEffect(PotionEffectType.SLOWNESS);
        p.addPotionEffect(
                new PotionEffect(
                        PotionEffectType.SLOWNESS,
                        ConquestRound.FROST_CRAWL_TICKS + 10,
                        4,
                        false,
                        false));
        if (hasActiveSpawnfire(id)) {
            p.getInventory().setItem(1, supplies.item(ConquestSupply.SPAWNFIRE_RETURN));
            p.getInventory().setHeldItemSlot(1);
        }
        p.playSound(p.getLocation(), Sound.BLOCK_GLASS_HIT, 0.8f, 1.25f);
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
                if (isGameplayParticipant(ally))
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
        return nearest >= 0 ? objectivesFlow.siteName(nearest) : "-";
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

    boolean thawBy(Player rescuer, Player victim) {
        if (!thaw(victim)) return false;
        rescuer.playSound(rescuer.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.7F, 1.35F);
        CoreMessages.sendActionBar(
                rescuer,
                LegacyText.component(
                        MessageConfig.codeText(
                                "games.FrostbiteConquest.thawed-ally", victim.getName())));
        grantHighlight(rescuer, victim.getUniqueId(), victim.getLocation(), HighlightKind.RESCUE);
        return true;
    }

    boolean thaw(Player p) {
        if (!eligible(p)) return false;
        if (!round.rescue(p.getUniqueId(), tick)) return false;
        restoreAfterThaw(p);
        CoreMessages.sendActionBar(
                p, LegacyText.component(MessageConfig.codeText("games.FrostbiteConquest.thawed")));
        return true;
    }

    void restoreAfterThaw(Player p) {
        clearIce(p);
        StashedKit stashed = frozenStash.remove(p.getUniqueId());
        equipment(p, stashed);
        iceEffect(p, Sound.BLOCK_AMETHYST_CLUSTER_PLACE);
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
                .emit(Particle.BLOCK, 0, 45, 0.45, 0.6, 0.45, 0.08, Material.ICE.createBlockData());
        p.getWorld().playSound(location, sound, 1, 1);
    }

    void use(Player p) {
        powerUps().use(p);
    }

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

    boolean tacticalEntity(Entity entity) {
        return powerUps != null && powerUps.tacticalEntity(entity);
    }

    void hitTacticalEntity(Player attacker, Entity target) {
        powerUps().hitTacticalEntity(attacker, target);
    }

    boolean tryHitSpawnfireBlock(Player attacker, Block block) {
        return powerUps != null && powerUps.tryHitSpawnfireBlock(attacker, block);
    }

    boolean blockedMove(Player p, Location from, Location to) {
        if (!eligible(p)) return false;
        if (round.seat(p.getUniqueId()).state() == State.FROZEN) {
            return from.getWorld() != to.getWorld() || from.distanceSquared(to) > 0;
        }
        return false;
    }

    static double horizontal(Location a, Location b) {
        double x = a.getX() - b.getX(), z = a.getZ() - b.getZ();
        return x * x + z * z;
    }

    private void step() {
        tick++;
        works.syncHarborGates(round.bridgesOpen(tick), round.gangwaysOpen(tick), true);
        powerUps().tick();

        List<UUID> downedLosses = new ArrayList<>();
        double hazardY =
                config.flagshipHarbor()
                        ? HAZARD_WATER_Y
                        : config.dualHarborLayout()
                                ? Double.NEGATIVE_INFINITY
                                : objectives.get(12).getY() - 4.0;

        for (UUID id : participants()) {
            var seat = round.seat(id);
            State state = seat.state();
            Player p = Bukkit.getPlayer(id);
            if (p == null) continue;
            if (state == State.QUEUED) {
                if (tick % 20 == 0 && p.isOnline()) {
                    int sec = Math.max(1, (seat.waveRemaining(tick) + 19) / 20);
                    CoreMessages.sendActionBar(
                            p,
                            LegacyText.component(
                                    MessageConfig.codeText(
                                            "games.FrostbiteConquest.wave-countdown", sec)));
                }
                continue;
            }
            if ((state == State.ACTIVE || state == State.FROZEN || state == State.CRAWLING)
                    && !isGameplayParticipant(p)) {
                round.forfeit(id);
                continue;
            }
            if (!eligible(p)) continue;

            Location loc = p.getLocation();
            if (triggers.below(loc, hazardY) || loc.getBlock().getType() == Material.WATER) {
                if (round.queueWaveRespawn(id, tick)) {
                    downedLosses.add(id);
                }
                continue;
            }

            if (seat.cooling()) {
                updateColdVisual(p, seat);
                if (tick % 4 == 0) {
                    if (tick % 20 != 0) {
                        objectivesFlow.sendStatus(
                                p, seat, "", captureActions.getOrDefault(seat.team, ""));
                    }
                    new NearbyParticles(loc).emit(Particle.SNOWFLAKE, 1.3, 2, 0.25, 0.2, 0.25, 0);
                }
                if (state == State.FROZEN) {
                    movement().setVelocity(p, new Vector(), 5);
                } else if (state == State.CRAWLING) {
                    Vector vel = p.getVelocity();
                    double horiz = Math.hypot(vel.getX(), vel.getZ());
                    if (horiz > CRAWL_HORIZ_SPEED_CAP || vel.getY() > 0.05) {
                        double scale =
                                horiz > CRAWL_HORIZ_SPEED_CAP ? CRAWL_HORIZ_SPEED_CAP / horiz : 1.0;
                        movement()
                                .setVelocity(
                                        p,
                                        new Vector(
                                                vel.getX() * scale,
                                                Math.min(0.0, vel.getY()),
                                                vel.getZ() * scale),
                                        1);
                    }
                }
            } else if (seat.heated(tick) && tick % 3 == 0) {
                new NearbyParticles(loc).emit(Particle.FLAME, 1.0, 1, 0.3, 0.5, 0.3, 0);
            }
        }

        List<UUID> waveRespawns = new ArrayList<>();
        round.advance(tick, this::onEnterCrawl, downedLosses::add, waveRespawns::add);

        for (UUID id : downedLosses) {
            Player p = Bukkit.getPlayer(id);
            if (p == null || p.isDead() || !p.isOnline()) continue;
            frozenStash.remove(id);
            objectivesFlow.clearPlayerDwell(id);
            Location deathLoc = p.getLocation();
            p.playHurtAnimation(0F);
            World w = deathLoc.getWorld();
            var particles = new NearbyParticles(deathLoc);
            particles.emit(
                    Particle.BLOCK,
                    1,
                    16,
                    0.35,
                    0.55,
                    0.35,
                    0,
                    Material.PACKED_ICE.createBlockData());
            particles.emit(Particle.SNOWFLAKE, 1, 18, 0.45, 0.6, 0.45, 0.04);
            w.playSound(deathLoc, Sound.ENTITY_PLAYER_DEATH, 0.65f, 0.95f);
            w.playSound(deathLoc, Sound.BLOCK_GLASS_BREAK, 0.55f, 0.75f);
            int side = team(p);
            var downed =
                    LegacyText.component(
                            MessageConfig.codeText(
                                    "games.FrostbiteConquest.downed-chat",
                                    CoreMessages.formatPlayerName(plugin, p)));
            // The other half and the spectators cannot act on it.
            if (side >= 0) forTeam(teams.get(side), ally -> ally.sendMessage(downed));
            p.sendTitle(
                    LegacyText.translateColorCodes(
                            MessageConfig.codeText("games.FrostbiteConquest.downed-title")),
                    LegacyText.translateColorCodes(
                            MessageConfig.codeText("games.FrostbiteConquest.downed-sub")),
                    0,
                    35,
                    10);
            Location spectateAt = triggers.below(deathLoc, hazardY) ? spectatorSpawn() : deathLoc;
            enterWaveSpectator(p, spectateAt);
        }

        for (UUID id : waveRespawns) {
            Player p = Bukkit.getPlayer(id);
            if (p != null
                    && p.isOnline()
                    && !p.isDead()
                    && round.seat(id).state() == State.QUEUED) {
                spawn(p);
            }
        }

        List<Player> actingPlayers = onlineParticipants().stream().filter(this::acting).toList();
        supplies.refresh(tick, actingPlayers);
        if (tick % 4 == 0) {
            supplies.collect(tick, actingPlayers, this::team);
        }

        var previousActions = captureActions;
        objectivesFlow.tickObjectives();

        if (tick % 4 == 0 && tick % 20 != 0) pushMap();
        if (tick % 20 != 0) return;

        pushMap();
        objectivesFlow.updateRanking();
        if (round.finished(tick)) {
            settle();
            return;
        }
        Phase phase = objectivesFlow.phase();
        objectivesFlow.updateActions(phase, previousActions);
        showBossBar(phase);
    }

    private void showBossBar(Phase phase) {
        timerBar.show(
                MessageConfig.codeText(
                        "games.FrostbiteConquest.boss-clock",
                        MessageConfig.codeText(phase.boss),
                        CoreMessages.bossBarTime(remainingSeconds())),
                remainingSeconds(),
                round.timing.limit() / 20);
    }

    private void updateColdVisual(Player p, ConquestRound.Seat seat) {
        int elapsed = ConquestRound.HYPOTHERMIA_TICKS - seat.coldRemaining(tick);
        p.setFreezeTicks(
                Math.clamp(
                        p.getMaxFreezeTicks() * elapsed / ConquestRound.HYPOTHERMIA_TICKS,
                        0,
                        p.getMaxFreezeTicks()));
    }

    void enterWaveSpectator(Player p, Location deathLoc) {
        frozenStash.remove(p.getUniqueId());
        clearSpeed(p);
        clearIce(p);
        kits.clear(p);
        Location target = deathLoc != null ? deathLoc : spectatorSpawn();
        var seat = round.seat(p.getUniqueId());
        pendingRespawns.put(p.getUniqueId(), seat.waveRespawnAt());
        respawns.sideline(
                p,
                seat.state() == State.OUT ? SidelineReason.ELIMINATED : SidelineReason.RESPAWNING,
                target);
    }

    private void spectate(Player p) {
        enterWaveSpectator(p, spectatorSpawn());
    }

    private void pushMap() {
        for (var id : participants()) {
            var p = Bukkit.getPlayer(id);
            if (p == null) continue;
            if (slot.isManagedSpectator(p)) {
                if (!isQueuedCompetitor(id)) {
                    floorPlan.push(p);
                }
            } else if (eligible(p)) {
                planForParticipant(round.seat(id).team).push(p);
            }
        }
        for (var p : slot.getOnlineSpectators()) {
            if (!isQueuedCompetitor(p.getUniqueId())) {
                floorPlan.push(p);
            }
        }
    }

    @Override
    public void clearSpectatorOverlay(Player player) {
        focus().forget(player.getUniqueId());
        floorPlan.clearSpectator(player);
    }

    @Override
    public void showSpectatorOverlay(@NotNull Player player) {
        if (stage() != GameStageEnum.END
                && slot.isManagedSpectator(player)
                && !isQueuedCompetitor(player.getUniqueId())) {
            floorPlan.equipSpectator(player);
        }
    }

    enum Phase {
        ROLLOUT("games.FrostbiteConquest.boss-rollout"),
        SECTOR("games.FrostbiteConquest.boss-sector"),
        HARBOR("games.FrostbiteConquest.boss-harbor"),
        OVERDRIVE("games.FrostbiteConquest.boss-overdrive");

        final String boss;

        Phase(String boss) {
            this.boss = boss;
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
        return IntStream.range(0, teams.size())
                .boxed()
                .sorted(Comparator.comparingInt(round::score).reversed())
                .map(teams::get)
                .toList();
    }

    public List<ChampionshipTeam> rankedTeamsForViewer(
            UUID viewer, boolean spectator, ChampionshipTeam viewerTeam) {
        if (round == null || teams.isEmpty()) return List.of();
        if (!round.dualHalfActive()) return rankedTeams();
        int targetHalf = -1;
        var seat = round.seat(viewer);
        if (seat != null && seat.state() != State.OUT) {
            targetHalf = round.halfOfTeam(seat.team);
        } else if (spectator && viewerTeam != null) {
            int idx = teams.indexOf(viewerTeam);
            if (idx >= 0) targetHalf = round.halfOfTeam(idx);
        }
        if (targetHalf < 0) return rankedTeams();
        int half = targetHalf;
        return IntStream.range(0, teams.size())
                .filter(t -> round.halfOfTeam(t) == half)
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
                    case CRAWLING -> "games.FrostbiteConquest.state-crawl";
                    case ACTIVE ->
                            seat.heated(tick)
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
                ? "-"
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
        if (round == null) return;
        var settlement = round.settleScores(config.games().frostbiteConquest().scoring());
        settlement
                .totalPlayerPoints()
                .forEach(
                        (id, points) -> {
                            if (points > 0.0) {
                                addPlayerPoints(id, points);
                            }
                        });
    }

    @Override
    protected void publishResult() {
        audience.end(MessageConfig.codeText("games.FrostbiteConquest.title"), "");
        audience.message(slot.getTeamPointsRank());
    }

    private void clearArenaEffects() {
        if (powerUps != null) powerUps.clear();
        if (works != null) works.restore();
        works = null;
        captureActions = Map.of();
        playerSiteActions = Map.of();
        frozenStash.clear();
        pendingRespawns.clear();
        objectivesFlow.resetDwell();
        Arrays.fill(previousOwners, -1);
        Arrays.fill(previousProducing, false);
        for (var p : slot.getOnlineSpectators()) clearSpectatorOverlay(p);
        for (UUID id : participants()) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) {
                if (slot.isManagedSpectator(player)) clearSpectatorOverlay(player);
                floorPlan.remove(player);
                halfPlans[0].remove(player);
                halfPlans[1].remove(player);
                clearSpeed(player);
                clearIce(player);
                if (round != null && round.seat(id).cooling()) {
                    FrostbiteFrozenEquipment.clear(player.getInventory());
                }
            }
        }
        if (supplies != null) supplies.clear();
        markers.values().forEach(Entity::remove);
        markers.clear();
    }

    @Override
    public void resetArena() {
        clearArenaEffects();
        floorPlan.dispose();
        halfPlans[0].dispose();
        halfPlans[1].dispose();
        useHalfMaps = false;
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
        halfPlans[0].dispose();
        halfPlans[1].dispose();
    }

    @Override
    public void handlePlayerDeath(@NotNull PlayerDeathEvent e) {
        Player p = e.getEntity();
        if (!member(p)) return;
        e.setKeepInventory(true);
        e.getDrops().clear();
        e.setDroppedExp(0);
        ConquestRound capturedRound = round;
        boolean live = inProgress();
        if (live) {
            UUID id = p.getUniqueId();
            if (capturedRound.queueWaveRespawn(id, tick))
                pendingRespawns.put(id, capturedRound.seat(id).waveRespawnAt());
        }
        slot.scheduleParticipantRespawn(
                p,
                () -> {
                    if (!member(p) || round != capturedRound || stage() == GameStageEnum.END)
                        return;
                    var seat = round.seat(p.getUniqueId());
                    if (seat == null) return;
                    if (inProgress() && seat.state() == State.QUEUED) {
                        spectate(p);
                    } else if (seat.state() == State.ACTIVE) {
                        spawn(p);
                    }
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
        halfPlans[0].forget(id);
        halfPlans[1].forget(id);
        if (round != null && round.seat(id) != null) {
            frozenStash.remove(id);
            objectivesFlow.clearPlayerDwell(id);
            if (powerUps != null) powerUps.removeSpawnfire(id);
            floorPlan.remove(e.getPlayer());
            halfPlans[0].remove(e.getPlayer());
            halfPlans[1].remove(e.getPlayer());
            round.connect(id, false, tick);
            clearIce(e.getPlayer());
            clearSpeed(e.getPlayer());
        }
    }

    @Override
    public void handlePlayerJoin(@NotNull Player p) {
        UUID id = p.getUniqueId();
        floorPlan.forget(id);
        halfPlans[0].forget(id);
        halfPlans[1].forget(id);
        if (round == null
                || !slot.isCurrentParticipantConnection(slot.captureGameGeneration(), p)
                || stage() == GameStageEnum.END) return;
        var seat = round.seat(id);
        if (seat == null) return;
        boolean waiting = seat.state() == State.QUEUED;
        round.connect(id, true, tick);
        if (seat.state() == State.ACTIVE) {
            if (waiting && inProgress()) respawns.sideline(p, SidelineReason.RESPAWNING, null);
            spawn(p);
        } else spectate(p);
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
        if (action.slot() != 4
                || round == null
                || !slot.isManagedSpectator(viewer)
                || isQueuedCompetitor(viewer.getUniqueId())) {
            return false;
        }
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
