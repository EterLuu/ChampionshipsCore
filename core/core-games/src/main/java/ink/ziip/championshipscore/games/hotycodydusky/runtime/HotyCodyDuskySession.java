package ink.ziip.championshipscore.games.hotycodydusky.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.message.HotyCodyDuskyMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;
import ink.ziip.championshipscore.core.game.session.MultiTeamMatchSession;
import ink.ziip.championshipscore.core.game.session.SessionContext;
import ink.ziip.championshipscore.core.game.spatial.SpawnScatterUtil;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.hotycodydusky.config.HotyCodyDuskyConfig;
import ink.ziip.championshipscore.games.hotycodydusky.mechanics.BasinLoot;
import ink.ziip.championshipscore.games.hotycodydusky.mechanics.CodyWave;
import ink.ziip.championshipscore.games.hotycodydusky.mechanics.HotyCodyDuskyScoring;
import ink.ziip.championshipscore.games.hotycodydusky.presentation.HotyCodyDuskySidebar;
import ink.ziip.championshipscore.platform.bukkit.movement.MovementAuthority;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import lombok.Getter;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.jetbrains.annotations.NotNull;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

public class HotyCodyDuskySession extends MultiTeamMatchSession<HotyCodyDuskyConfig> {
    private CodyFishPass fishPass;

    private CodyFishPass fishPass() {
        if (fishPass == null) fishPass = new CodyFishPass(this, plugin);
        return fishPass;
    }

    private final CodyWaveDisplay waveDisplay = new CodyWaveDisplay(this, plugin, timerBar);

    static final int PASSER_ESCAPE_SPEED_TICKS = 40;
    static final int RECEIVER_SPEED_DELAY_TICKS = 15;

    @Getter final List<UUID> deathPlayer = new ArrayList<>();
    private final Map<UUID, Long> playerDeadTimes = new HashMap<>();
    private long eliminationBatch;
    private int lastEliminationTick = -1;
    CodyWave wave = new CodyWave();
    BasinItemRun items;
    BasinAppearance appearance;
    PurpleArenaRun terrain;
    int runTicks;
    private List<org.bukkit.util.BoundingBox> matchBounds = List.of();
    private final Map<UUID, Integer> outsideSamples = new HashMap<>();
    final Map<UUID, Integer> shieldHintTicks = new HashMap<>();
    final Map<UUID, Integer> pendingHolderSpeedTicks = new HashMap<>();
    private final Map<ChampionshipTeam, Integer> teamDeathPlayers = new ConcurrentHashMap<>();
    final Map<UUID, Integer> playerArenas = new HashMap<>();
    private final Set<UUID> uncontestedHolders = new HashSet<>();
    private long holderGeneration;
    private final HotyCodyDuskyScoring.Settlement settlement =
            new HotyCodyDuskyScoring.Settlement();

    private HotyCodyDuskyScoring.WaveKey waveKey() {
        return new HotyCodyDuskyScoring.WaveKey(holderGeneration, wave.number());
    }

    private HotyCodyDuskyScoring.WaveKey detonated;

    private void stopWaveClock() {
        for (UUID id : wave.holders()) {
            Player holder = Bukkit.getPlayer(id);
            if (holder != null && contains(id)) fishPass().removeFish(holder);
        }
        if (appearance != null) {
            for (UUID id : participants()) {
                Player p = Bukkit.getPlayer(id);
                if (p != null) appearance.clearKit(p);
            }
            appearance.close();
        }
        appearance = null;
        if (terrain != null) terrain.close();
        terrain = null;
        runTicks = 0;
        matchBounds = List.of();
        if (items != null) items.close();
        items = null;
        outsideSamples.clear();
        shieldHintTicks.clear();
        pendingHolderSpeedTicks.clear();
        uncontestedHolders.clear();
        holderGeneration++;
        wave = new CodyWave();
    }

    @Override
    protected void onClose() {
        stopWaveClock();
        playerArenas.clear();
    }

    public int arenaOf(UUID player) {
        return playerArenas.getOrDefault(player, -1);
    }

    /** External spectators use their current physical field; participants retain allocation. */
    public int locatorArenaOf(UUID id) {
        int assigned = arenaOf(id);
        if (assigned >= 0) return assigned;
        Player player = Bukkit.getPlayer(id);
        if (player == null) return -1;
        Location at = player.getLocation();
        for (int arena : activeSubArenas) {
            if (withinArena(arena, at)) return arena;
        }
        return -1;
    }

    @Override
    public int remainingSeconds() {
        return wave.remaining();
    }

    BasinItemRun basinItems() {
        return items;
    }

    PurpleArenaRun terrain() {
        return terrain;
    }

    boolean holdsFish(Player p) {
        return wave.holds(p.getUniqueId());
    }

    boolean shedFish(Player p) {
        if (!canUseBasinItem(p) || !holdsFish(p)) return false;
        wave.remove(p.getUniqueId());
        fishPass().removeFish(p);
        invalidateSidebar();
        return true;
    }

    boolean belowCeiling(int arena, Location location) {
        return arena >= 0
                && config.belowCeiling(config.getCopyGrid().origin(arena).getY(), location.getY());
    }

    boolean insideBasin(int arena, Location location) {
        if (!withinArena(arena, location)) return false;
        if (!belowCeiling(arena, location)) return false;
        Integer offset = config.getSafeFloorOffset();
        return offset == null
                || location.getWorld()
                                .getBlockAt(
                                        location.getBlockX(),
                                        config.getCopyGrid().origin(arena).getBlockY() + offset,
                                        location.getBlockZ())
                                .getType()
                        == Material.GREEN_TERRACOTTA;
    }

    boolean canUseBasinItem(Player player) {
        UUID id = player.getUniqueId();
        if (stage() != GameStageEnum.PROGRESS
                || deathPlayer.contains(id)
                || !isGameplayParticipant(player)
                || !isInsideAssignedArena(player)) return false;
        return contested(id);
    }

    private boolean contested(UUID id) {
        return playerArenas.entrySet().stream()
                .anyMatch(
                        e ->
                                e.getValue() == arenaOf(id)
                                        && !e.getKey().equals(id)
                                        && !deathPlayer.contains(e.getKey())
                                        && isGameplayParticipant(e.getKey()));
    }

    public List<UUID> getCodyHolders(UUID viewer) {
        int arena = viewer == null ? -1 : arenaOf(viewer);
        return wave.holders().stream().filter(id -> arena < 0 || arenaOf(id) == arena).toList();
    }

    @Override
    public Collection<Location> preloadLocations() {
        List<Location> points = new ArrayList<>();
        for (int arena : activeSubArenas) {
            Location spawn = config.spawn(arena);
            if (spawn != null) {
                points.add(spawn);
                var base = config.getCopyGrid().origin(arena);
                for (var item : config.getItemSpawns())
                    points.add(base.clone().add(item).toLocation(spawn.getWorld()));
                if (config.getElevatorBase() != null)
                    points.add(
                            base.clone()
                                    .add(config.getElevatorBase())
                                    .toLocation(spawn.getWorld()));
            }
        }
        return points;
    }

    public boolean isInsideAssignedArena(Player player) {
        return withinArena(arenaOf(player.getUniqueId()), player.getLocation());
    }

    boolean withinArena(int arena, Location at) {
        var boxes = matchBounds.isEmpty() ? config.getCopyBoxes() : matchBounds;
        return activeSubArenas.contains(arena)
                && at != null
                && arena < boxes.size()
                && at.getWorld() != null
                && at.getWorld().getName().equals(slot.getWorldName())
                && boxes.get(arena).contains(at.toVector());
    }

    private final Map<UUID, Location> personalSpawns = new HashMap<>();

    private Location playerSpawn(UUID id) {
        var assigned = personalSpawns.get(id);
        if (assigned != null) return assigned.clone();
        return arenaSpawn(arenaOf(id));
    }

    Location arenaSpawn(int arena) {
        return config.spawn(arena < 0 ? activeSubArenas.getFirst() : arena);
    }

    @Override
    public Location spectatorSpawn() {
        return config.spawn(activeSubArenas.getFirst());
    }

    @Override
    protected void beforeSettlement() {
        if (wave.active()) {
            settleActiveWaveEscapes(wave.holders());
        }

        stopWaveClock();

        calculatePoints();
    }

    @Override
    protected void publishResult() {
        audience.message(slot.getTeamPointsRank());
        audience.end(
                HotyCodyDuskyMessages.HOTY_CODY_DUSKY_GAME_END_TITLE,
                HotyCodyDuskyMessages.HOTY_CODY_DUSKY_GAME_END_SUBTITLE);
    }

    protected void calculatePoints() {
        List<UUID> alivePlayers = new ArrayList<>(participants());
        alivePlayers.removeAll(deathPlayer);
        HotyCodyDuskyScoring.rankingBonuses(
                        playerDeadTimes,
                        alivePlayers,
                        eliminationBatch + 1,
                        config.games().hotyCodyDusky().scoring().rankingBonuses())
                .forEach(this::addPlayerPoints);
    }

    @Override
    public void resetArena() {
        stopWaveClock();
        deathPlayer.clear();
        playerDeadTimes.clear();
        teamDeathPlayers.clear();
        playerArenas.clear();
        shieldHintTicks.clear();
        pendingHolderSpeedTicks.clear();
        uncontestedHolders.clear();
        eliminationBatch = 0;
        lastEliminationTick = -1;
        detonated = null;
        personalSpawns.clear();
    }

    @Override
    public boolean freezeMovementDuringCountdown() {
        return false;
    }

    @Override
    public void prepareBout(int bout) {
        personalSpawns.clear();
        for (int arena : activeSubArenas) {
            var members = participants().stream().filter(id -> arenaOf(id) == arena).toList();
            personalSpawns.putAll(
                    SpawnScatterUtil.compact(
                            arenaSpawn(arena),
                            members,
                            slot.captureGameGeneration() + bout,
                            at -> withinArena(arena, at) && belowCeiling(arena, at)));
        }

        recovery.setMode(GameMode.ADVENTURE);

        for (UUID id : participants()) {
            Player player = Bukkit.getPlayer(id);
            if (player != null && isGameplayParticipant(player)) player.teleport(playerSpawn(id));
        }
        recovery.setMode(GameMode.ADVENTURE);

        recovery.resetParticipants();

        for (UUID id : participants()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && isGameplayParticipant(p)) prepareKit(p);
        }
        audience.preparation(HotyCodyDuskyMessages.HOTY_CODY_DUSKY_START_PREPARATION);

        startGameProgress();
    }

    protected void startGameProgress() {
        recovery.setMode(GameMode.ADVENTURE);
        startFinalCountdown(
                5,
                HotyCodyDuskyMessages.HOTY_CODY_DUSKY_GAME_START_SOON_TITLE,
                HotyCodyDuskyMessages.HOTY_CODY_DUSKY_GAME_START_TITLE,
                HotyCodyDuskyMessages.HOTY_CODY_DUSKY_GAME_START_SUBTITLE,
                this::beginGameProgress);
    }

    private void beginGameProgress() {
        for (UUID uuid : participants()) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null || !player.isOnline()) {
                excludeBeforeStart(uuid);
                if (plugin.getTeamManager().getTeamByPlayer(uuid) != null) {
                    slot.log(
                            Level.INFO,
                            MessageConfig.logText("logs.games.HotyCodyDusky.session.player-tag"),
                            MessageConfig.logText(
                                    "logs.games.HotyCodyDusky.session.offline-elimination",
                                    plugin.getPlayerManager().getPlayerName(uuid),
                                    uuid));
                }
            }
        }
        long generation = holderGeneration;
        matchBounds = config.getCopyBoxes();
        terrain = new PurpleArenaRun(this, plugin);
        items = new BasinItemRun(this, plugin.getGlowingEntities());
        if (!startScatter()) return;
        roundClock().start(config.getTimer(), ignored -> {}, this::finishBout);
        eachGameTick(
                1L,
                () -> {
                    wave.nextServerTick();
                    runTicks++;
                    tickPendingHolderSpeed();
                    if (items != null) items.tickEffects(runTicks);
                    terrain.tick(runTicks);
                    if (runTicks % 2 == 0) tickBoundaries();
                    if (runTicks % 10 == 0) syncAllPassiveArmor();
                    if (generation == holderGeneration && runTicks % 20 == 0) tickWave();
                });
    }

    private boolean startScatter() {
        var groups = survivorsByArena();
        if (groups.values().stream().noneMatch(group -> group.size() > 1)) {
            finishBout();
            return false;
        }
        wave.beginScatter();
        refreshAllLocatorGates();
        for (var group : groups.values()) {
            for (UUID id : group) {
                Player player = Bukkit.getPlayer(id);
                if (player != null && isGameplayParticipant(player)) {
                    player.addPotionEffect(
                            new PotionEffect(
                                    PotionEffectType.SPEED,
                                    (CodyWave.SCATTER + 1) * 20,
                                    0,
                                    false,
                                    false));
                }
            }
        }
        waveDisplay.displayClock();
        invalidateSidebar();
        return true;
    }

    private void clearScatterSpeed() {
        for (UUID id : participants()) {
            if (deathPlayer.contains(id)) continue;
            Player player = Bukkit.getPlayer(id);
            if (player == null || !isGameplayParticipant(player)) continue;
            PotionEffect effect = player.getPotionEffect(PotionEffectType.SPEED);
            if (effect != null && effect.getAmplifier() == 0 && !effect.isInfinite()) {
                player.removePotionEffect(PotionEffectType.SPEED);
            }
        }
    }

    private Map<Integer, List<UUID>> survivorsByArena() {
        Map<Integer, List<UUID>> groups = new LinkedHashMap<>();
        for (var entry : playerArenas.entrySet()) {
            UUID id = entry.getKey();
            if (activeSubArenas.contains(entry.getValue())
                    && !deathPlayer.contains(id)
                    && isGameplayParticipant(id)) {
                groups.computeIfAbsent(entry.getValue(), ignored -> new ArrayList<>()).add(id);
            }
        }
        return groups;
    }

    private boolean startWave() {
        var groups = survivorsByArena();
        if (groups.values().stream().noneMatch(group -> group.size() > 1)) {
            finishBout();
            return false;
        }
        pendingHolderSpeedTicks.clear();
        uncontestedHolders.clear();
        wave.start(groups.values());
        settlement.begin(waveKey());
        slot.publishTestState();
        if (terrain != null) terrain.startWave();
        for (UUID id : wave.holders()) {
            Player player = Bukkit.getPlayer(id);
            if (player == null) continue;
            fishPass().equipFish(player, false);
        }
        refreshAllLocatorGates();
        waveDisplay.displayClock();
        invalidateSidebar();
        return true;
    }

    private void tickPendingHolderSpeed() {
        if (pendingHolderSpeedTicks.isEmpty()) return;
        for (UUID id : List.copyOf(pendingHolderSpeedTicks.keySet())) {
            if (runTicks < pendingHolderSpeedTicks.get(id)) continue;
            pendingHolderSpeedTicks.remove(id);
            Player player = Bukkit.getPlayer(id);
            if (player != null
                    && activeWave()
                    && !deathPlayer.contains(id)
                    && isGameplayParticipant(player)
                    && holdsFish(player)) {
                applyHolderSpeed(player);
            }
        }
    }

    void applyHolderSpeed(Player player) {
        int amplifier = wave.isFrenzy() ? 2 : 1;
        PotionEffect current = player.getPotionEffect(PotionEffectType.SPEED);
        if (current != null && !current.isInfinite() && current.getAmplifier() > amplifier) return;
        player.addPotionEffect(
                new PotionEffect(
                        PotionEffectType.SPEED,
                        PotionEffect.INFINITE_DURATION,
                        amplifier,
                        false,
                        false));
    }

    private void tickBoundaries() {
        var cfg = config;
        var grid = cfg.getCopyGrid();
        Integer floor = cfg.getSafeFloorOffset();
        for (var entry : playerArenas.entrySet()) {
            UUID id = entry.getKey();
            Player player = Bukkit.getPlayer(id);
            if (player == null || deathPlayer.contains(id) || !isGameplayParticipant(player))
                continue;
            if (!isInsideAssignedArena(player)
                    || !belowCeiling(entry.getValue(), player.getLocation())) {
                player.teleport(playerSpawn(id));
                outsideSamples.remove(id);
                continue;
            }
            if (holdsFish(player) || !activeWave()) {
                outsideSamples.remove(id);
                continue;
            }
            Location at = player.getLocation();
            int baseY = grid.origin(entry.getValue()).getBlockY();
            var world = at.getWorld();
            int x = at.getBlockX(), z = at.getBlockZ();
            boolean outside =
                    floor != null
                            && world.getBlockAt(x, baseY + floor, z).getType()
                                    != Material.GREEN_TERRACOTTA;
            if (!outside) {
                if (outsideSamples.remove(id) != null)
                    CoreMessages.sendActionBar(
                            player,
                            MessageConfig.codeText("games.HotyCodyDusky.items.boundary-safe"));
                continue;
            }
            int layer = floor != null ? baseY + floor : at.getBlockY();
            if (world.getBlockAt(x, layer - 1, z).getType() == Material.TINTED_GLASS) {
                outsideSamples.remove(id);
                if (runTicks % 10 == 0) waveDisplay.showBoundary(player, at, layer);
                continue;
            }
            int samples = outsideSamples.merge(id, 1, Integer::sum);
            if (samples >= 60) {
                infect(player, false);
                outsideSamples.remove(id);
            } else if (samples % 10 == 1) {
                CoreMessages.sendActionBar(
                        player,
                        MessageConfig.codeText(
                                "games.HotyCodyDusky.items.infection-boundary", 6 - samples / 10));
                player.playSound(player, Sound.UI_BUTTON_CLICK, 0.5f, 2);
            }
        }
    }

    private void tickWave() {
        var groups = survivorsByArena();
        if (items != null) items.tick(groups);
        if (groups.values().stream().noneMatch(group -> group.size() > 1)) {
            finishBout();
            return;
        }
        for (UUID id : wave.holders()) {
            if (groups.getOrDefault(arenaOf(id), List.of()).size() <= 1
                    || !isGameplayParticipant(id)) {
                uncontestedHolders.add(id);
                wave.remove(id);
                Player player = Bukkit.getPlayer(id);
                if (player != null && isGameplayParticipant(player)) fishPass().removeFish(player);
            }
        }
        boolean wasImmune = wave.isImmune();
        boolean wasFrenzy = wave.isFrenzy();
        boolean wasFrozen = wave.frozenRemaining() > 0;
        if (wave.tick()) {
            if (wave.scattering()) {
                clearScatterSpeed();
                audience.participantActionBar(
                        MessageConfig.codeText("games.HotyCodyDusky.items.scatter-ended"));
                if (startWave()) audience.countdownNote(0);
                return;
            }
            if (wave.intermission()) {
                startWave();
                return;
            }
            if (waveKey().equals(detonated)) return;
            detonated = waveKey();
            var victims = wave.holders();
            capture(victims, false);
            settleActiveWaveEscapes(victims);
            if (survivorsByArena().values().stream().noneMatch(group -> group.size() > 1)) {
                finishBout();
                return;
            }
            pendingHolderSpeedTicks.clear();
            wave.beginIntermission();
            refreshAllLocatorGates();
            invalidateSidebar();
        } else {
            if (wasImmune && !wave.isImmune()) {
                audience.participantActionBar(
                        MessageConfig.codeText("games.HotyCodyDusky.items.immunity-ended"));
                for (UUID id : participants()) {
                    Player player = Bukkit.getPlayer(id);
                    if (player != null
                            && !deathPlayer.contains(id)
                            && isGameplayParticipant(player)) {
                        player.playSound(
                                player.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.7f, 1.4f);
                    }
                }
                invalidateSidebar();
            }
            if (!wasFrenzy && wave.isFrenzy()) {
                onEnterFrenzy();
            } else if (wasFrozen && wave.frozenRemaining() == 0) {
                invalidateSidebar();
            }
        }
        if (wave.active() && !wave.isImmune()) {
            waveDisplay.tickHunterSense(groups);
        }
        refreshAllLocatorGates();
        waveDisplay.displayClock();
    }

    private void settleActiveWaveEscapes(Collection<UUID> caughtAtBuzzer) {
        var rules = config.games().hotyCodyDusky().scoring();
        var award = settlement.settle(waveKey(), rules.waveSurvive(), rules.teamWipe());
        if (award.isEmpty()) return;
        Set<UUID> excluded = new HashSet<>(caughtAtBuzzer);
        excluded.addAll(uncontestedHolders);
        Set<UUID> touched = wave.waveTouched();
        Set<UUID> frenzyPassers = wave.frenzyPassers();
        List<UUID> waveSurvivors =
                participants().stream()
                        .filter(id -> !deathPlayer.contains(id) && !excluded.contains(id))
                        .toList();
        var scoring = config.games().hotyCodyDusky().scoring();
        if (award.getAsInt() > 0)
            for (UUID survivor : waveSurvivors) addPlayerPoints(survivor, award.getAsInt());
        HotyCodyDuskyScoring.waveEscapeBonuses(
                        waveSurvivors,
                        touched,
                        frenzyPassers,
                        scoring.roundSurvive(),
                        scoring.frenzyEscape())
                .forEach(
                        (id, bonus) -> {
                            addPlayerPoints(id, bonus);
                            Player player = Bukkit.getPlayer(id);
                            if (player != null && isGameplayParticipant(player)) {
                                boolean escaped =
                                        scoring.roundSurvive() > 0 && touched.contains(id);
                                boolean clutch =
                                        scoring.frenzyEscape() > 0 && frenzyPassers.contains(id);
                                String key =
                                        escaped && clutch
                                                ? "games.HotyCodyDusky.items.frenzy-escape-combo"
                                                : clutch
                                                        ? "games.HotyCodyDusky.items.frenzy-escape-bonus"
                                                        : "games.HotyCodyDusky.items.wave-escape-bonus";
                                CoreMessages.sendActionBar(
                                        player, MessageConfig.codeText(key, bonus));
                            }
                        });
    }

    void refreshLocatorForPlayer(Player player) {
        if (player == null) return;
        UUID id = player.getUniqueId();
        if (stage() != GameStageEnum.PROGRESS
                || deathPlayer.contains(id)
                || !isGameplayParticipant(player)) {
            BasinAppearance.setLocatorReceive(player, true);
            return;
        }
        boolean allow =
                wave.locatorActive()
                        || (items != null && items.tools.hasTemporaryLocator(id, arenaOf(id)));
        BasinAppearance.setLocatorReceive(player, allow);
    }

    private void refreshAllLocatorGates() {
        for (UUID id : participants()) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) refreshLocatorForPlayer(player);
        }
    }

    void refreshArenaLocatorGates(int arena) {
        for (UUID id : participants()) {
            if (arenaOf(id) == arena) {
                Player player = Bukkit.getPlayer(id);
                if (player != null) refreshLocatorForPlayer(player);
            }
        }
    }

    void setHolderStealthArmor(Player player, boolean stealth) {
        if (appearance == null || player == null) return;
        if (stealth) {
            appearance.hideHolderArmor(player);
        } else if (holdsFish(player)) {
            appearance.restoreHolderArmor(
                    player, plugin.getTeamManager().getTeamByPlayer(player.getUniqueId()));
        }
    }

    private void onEnterFrenzy() {
        refreshAllLocatorGates();
        audience.participantActionBar(
                MessageConfig.codeText("games.HotyCodyDusky.items.frenzy-start"));
        for (UUID id : participants()) {
            Player player = Bukkit.getPlayer(id);
            if (player == null || deathPlayer.contains(id) || !isGameplayParticipant(player))
                continue;
            player.playSound(player.getLocation(), Sound.BLOCK_BELL_USE, 0.8f, 1.25f);
            if (holdsFish(player) && !pendingHolderSpeedTicks.containsKey(id)) {
                applyHolderSpeed(player);
            }
        }
        invalidateSidebar();
    }

    boolean freezeClock(Player player) {
        if (!canUseBasinItem(player) || !wave.freeze()) return false;
        audience.actionBar(MessageConfig.codeText("games.HotyCodyDusky.items.frozen"));
        waveDisplay.displayClock();
        invalidateSidebar();
        return true;
    }

    boolean activeWave() {
        return wave.active();
    }

    void infect(Player player, boolean blockable) {
        UUID id = player.getUniqueId();
        if (!activeWave()
                || !isGameplayParticipant(player)
                || deathPlayer.contains(id)
                || holdsFish(player)
                || !contested(id)
                || !isInsideAssignedArena(player)
                || (blockable && fishPass().breakVest(player))) return;
        if (wave.infect(id)) {
            fishPass().equipFish(player, false);
            invalidateSidebar();
        } else player.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 40, 1));
    }

    void transferInfection(Player source, Player target) {
        if (!isGameplayParticipant(source)
                || !isGameplayParticipant(target)
                || deathPlayer.contains(target.getUniqueId())
                || !isInsideAssignedArena(target)
                || arenaOf(source.getUniqueId()) != arenaOf(target.getUniqueId())) return;
        if (wave.transferInfection(source.getUniqueId(), target.getUniqueId())) {
            fishPass().removeFish(source);
            fishPass().equipFish(target, false);
            invalidateSidebar();
        }
    }

    void capture(Collection<UUID> candidates, boolean quicksand) {
        List<UUID> victims = new ArrayList<>();
        for (UUID id : candidates) {
            Player player = Bukkit.getPlayer(id);
            if (player == null || !isGameplayParticipant(player) || deathPlayer.contains(id))
                continue;
            if (items != null && items.tools.spendProtection(id)) {
                player.playEffect(EntityEffect.TOTEM_RESURRECT);
                CoreMessages.sendActionBar(
                        player, MessageConfig.codeText("games.HotyCodyDusky.items.totem-saved"));
                if (holdsFish(player)) {
                    wave.remove(id);
                    fishPass().removeFish(player);
                }
                if (quicksand) player.teleport(playerSpawn(id));
                invalidateSidebar();
            } else {
                if (terrain != null && isInsideAssignedArena(player))
                    terrain.splashOnCapture(player);
                victims.add(id);
            }
        }
        if (victims.isEmpty()) return;
        eliminate(victims);
        for (UUID id : victims) {
            Player player = Bukkit.getPlayer(id);
            if (player == null || !isGameplayParticipant(player)) continue;
            player.playHurtAnimation(0F);
            player.getWorld()
                    .spawnParticle(
                            Particle.SPLASH, player.getLocation().add(0, 1, 0), 30, 0.4, 0.5, 0.4);
            player.getWorld().playSound(player.getLocation(), Sound.ENTITY_PLAYER_DEATH, 0.8f, 1f);
            player.sendTitle(
                    LegacyText.translateColorCodes(
                            MessageConfig.codeText("games.common.elimination.out-title")),
                    LegacyText.translateColorCodes(
                            MessageConfig.codeText("games.common.elimination.out-sub")),
                    0,
                    35,
                    10);
            respawns.sideline(player, SidelineReason.ELIMINATED, spectatorSpawn());
            audience.message(
                    HotyCodyDuskyMessages.HOTY_CODY_DUSKY_PLAYER_DEATH.replace(
                            "%player%", CoreMessages.formatPlayerName(plugin, player)));
        }
        if (quicksand
                && survivorsByArena().values().stream().noneMatch(group -> group.size() > 1)) {
            finishBout();
        }
    }

    boolean isStealthed(UUID id) {
        return terrain != null && terrain.isStealthed(id);
    }

    boolean spendTotem(UUID id) {
        if (appearance == null) return false;
        Player player = Bukkit.getPlayer(id);
        return player != null && appearance.hotbar.spendTotem(player, isStealthed(id));
    }

    void syncPassiveArmor(Player player) {
        if (appearance != null && player != null && isGameplayParticipant(player)) {
            appearance.hotbar.syncPassiveArmor(player, isStealthed(player.getUniqueId()));
        }
    }

    private void syncAllPassiveArmor() {
        if (appearance == null) return;
        for (UUID id : participants()) {
            if (deathPlayer.contains(id)) continue;
            Player player = Bukkit.getPlayer(id);
            if (player != null && isGameplayParticipant(player)) {
                appearance.hotbar.syncPassiveArmor(player, isStealthed(id));
            }
        }
    }

    @Override
    public Map<Integer, Location> spectatorArenaLocations() {
        Map<Integer, Location> locations = new LinkedHashMap<>();
        for (int arena : activeSubArenas) {
            Location spawn = config.spawn(arena);
            if (spawn != null) locations.put(arena, spawn.clone());
        }
        return locations;
    }

    public int getWaveNumber() {
        return wave.number();
    }

    public boolean hasActiveProtection(UUID id) {
        if (appearance == null) return false;
        Player player = Bukkit.getPlayer(id);
        return player != null
                && (appearance.hotbar.hasCarried(player, BasinLoot.VEST)
                        || appearance.hotbar.hasCarried(player, BasinLoot.TOTEM));
    }

    public String getSidebarPhaseKey() {
        return waveDisplay.getSidebarPhaseKey();
    }

    public String getSidebarStateKey(UUID viewer, boolean spectator) {
        return waveDisplay.getSidebarStateKey(viewer, spectator);
    }

    public String getSidebarSkillDisplay(UUID viewer, boolean spectator) {
        return waveDisplay.getSidebarSkillDisplay(viewer, spectator);
    }

    void invalidateSidebar() {
        if (plugin != null && plugin.getSidebarManager() != null) {
            plugin.getSidebarManager().invalidateAll();
        }
    }

    void invalidatePlayerSidebar(Player player) {
        if (player != null && plugin != null && plugin.getSidebarManager() != null) {
            plugin.getSidebarManager().invalidate(player);
        }
    }

    public int getSurvivedPlayerNums() {
        return participants().size() - deathPlayer.size();
    }

    public int survivors(int arena) {
        return arena < 0
                ? getSurvivedPlayerNums()
                : (int)
                        participants().stream()
                                .filter(id -> arenaOf(id) == arena && !deathPlayer.contains(id))
                                .count();
    }

    public int getSurvivedTeamNums() {
        return survivingTeams(-1);
    }

    public int survivingTeams(int arena) {
        return (int)
                teams().stream()
                        .filter(
                                team ->
                                        team.getMembers().stream()
                                                .anyMatch(
                                                        id ->
                                                                contains(id)
                                                                        && (arena < 0
                                                                                || arenaOf(id)
                                                                                        == arena)
                                                                        && !deathPlayer.contains(
                                                                                id)))
                        .count();
    }

    static float hurtAnimationYaw(
            double sourceX, double sourceZ, double targetX, double targetZ, float targetYaw) {
        double dx = sourceX - targetX;
        double dz = sourceZ - targetZ;
        return (float) (Math.toDegrees(Math.atan2(dz, dx)) - targetYaw - 90.0);
    }

    void passFish(Player from, Player to) {
        fishPass().passFish(from, to);
    }

    void passFish(Player from, Player to, Location impactOrigin) {
        fishPass().passFish(from, to, impactOrigin, true);
    }

    void passFishFromClone(Player from, Player to, Location impactOrigin) {
        fishPass().passFish(from, to, impactOrigin, false);
    }

    MovementAuthority movement() {
        return plugin.getMovementAuthority();
    }

    void equipTeam(Player player) {
        if (appearance == null) appearance = new BasinAppearance();
        appearance.teamKit(player, plugin.getTeamManager().getTeamByPlayer(player.getUniqueId()));
    }

    private void prepareKit(Player player) {
        equipTeam(player);
        appearance.hotbar.prepare(player);
    }

    boolean hasHotbar(Player player) {
        return appearance != null && appearance.hotbar.installed(player);
    }

    boolean giveLoot(Player player, BasinLoot loot) {
        if (appearance == null) return false;
        boolean given = appearance.hotbar.give(player, loot, isStealthed(player.getUniqueId()));
        if (given && (loot == BasinLoot.VEST || loot == BasinLoot.TOTEM)) {
            invalidatePlayerSidebar(player);
        }
        return given;
    }

    void showSkill(Player player, PurpleArenaRun.Ability skill) {
        waveDisplay.showSkill(player, skill);
    }

    void copyAppearance(Player player, org.bukkit.entity.Mannequin model) {
        BasinAppearance.copy(
                player,
                model,
                plugin.getTeamManager().getTeamByPlayer(player.getUniqueId()),
                holdsFish(player));
    }

    /**
     * An absent countdown participant never enters the survival ranking or earns survivor points.
     */
    private void excludeBeforeStart(UUID uuid) {
        if (deathPlayer.contains(uuid)) return;
        deathPlayer.add(uuid);
        ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(uuid);
        if (team != null) teamDeathPlayers.merge(team, 1, Integer::sum);
    }

    private void eliminate(Collection<UUID> victims) {
        if (runTicks <= 0 || runTicks != lastEliminationTick) {
            eliminationBatch++;
            lastEliminationTick = runTicks;
        }
        long batch = eliminationBatch;
        int eliminatedPlayers = 0;
        int wipedTeams = 0;
        for (UUID id : victims) {
            if (deathPlayer.contains(id)) continue;
            Player previousHolder = Bukkit.getPlayer(id);
            if (wave.holds(id) && previousHolder != null) fishPass().removeFish(previousHolder);
            pendingHolderSpeedTicks.remove(id);
            if (appearance != null && previousHolder != null) appearance.clearKit(previousHolder);
            if (terrain != null) terrain.forget(id);
            if (previousHolder != null && previousHolder.isInsideVehicle())
                previousHolder.leaveVehicle();
            if (items != null) items.forget(id);
            deathPlayer.add(id);
            playerDeadTimes.put(id, batch);
            wave.remove(id);
            eliminatedPlayers++;
            ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(id);
            if (team != null) {
                long teamParticipants = team.getMembers().stream().filter(this::contains).count();
                if (teamParticipants > 0
                        && teamDeathPlayers.merge(team, 1, Integer::sum) == teamParticipants) {
                    wipedTeams++;
                    audience.message(
                            HotyCodyDuskyMessages.HOTY_CODY_DUSKY_WHOLE_TEAM_WAS_KILLED.replace(
                                    "%team%", team.getColoredName()));
                }
            }
        }
        settlement.record(waveKey(), eliminatedPlayers, wipedTeams);
        invalidateSidebar();
    }

    @Override
    public void handlePlayerDeath(@NotNull PlayerDeathEvent event) {
        Player player = event.getEntity();
        if (slot.notAreaPlayer(player)) {
            return;
        }

        event.getDrops().clear();
        event.setDroppedExp(0);

        long generation = holderGeneration;
        UUID id = player.getUniqueId();
        boolean preparation =
                stage() == GameStageEnum.PREPARATION || stage() == GameStageEnum.COUNTDOWN;
        slot.scheduleParticipantRespawn(
                player,
                () -> {
                    if (generation != holderGeneration) return;
                    if (preparation
                            && !deathPlayer.contains(id)
                            && isGameplayParticipant(player)
                            && (stage() == GameStageEnum.PREPARATION
                                    || stage() == GameStageEnum.COUNTDOWN
                                    || stage() == GameStageEnum.PROGRESS)) {
                        prepareKit(player);
                        if (terrain != null && holdsFish(player))
                            fishPass().equipFish(player, false);
                        player.setGameMode(GameMode.ADVENTURE);
                        player.teleport(
                                stage() == GameStageEnum.PREPARATION
                                        ? slot.getPreparationTeleportLocation(playerSpawn(id))
                                        : playerSpawn(id));
                    } else if (deathPlayer.contains(id)) {
                        respawns.sideline(player, SidelineReason.ELIMINATED, spectatorSpawn());
                    }
                });
        if (preparation) return;

        if (stage() != GameStageEnum.PROGRESS) {
            return;
        }

        if (deathPlayer.contains(player.getUniqueId())) return;

        eliminate(List.of(player.getUniqueId()));

        String message = HotyCodyDuskyMessages.HOTY_CODY_DUSKY_PLAYER_DEATH;

        message = message.replace("%player%", CoreMessages.formatPlayerName(plugin, player));
        audience.message(message);
    }

    @Override
    public void handlePlayerQuit(@NotNull PlayerQuitEvent event) {
        Player player = event.getPlayer();

        if (slot.notAreaPlayer(player)) {
            return;
        }

        if (stage() == GameStageEnum.PREPARATION) {
            if (appearance != null) appearance.clearKit(player);
            return;
        }

        if (stage() == GameStageEnum.COUNTDOWN) {

            if (appearance != null) appearance.clearKit(player);
            return;
        }

        if (stage() != GameStageEnum.PROGRESS) {
            return;
        }

        if (deathPlayer.contains(player.getUniqueId())) return;

        audience.message(
                HotyCodyDuskyMessages.HOTY_CODY_DUSKY_PLAYER_LEAVE.replace(
                        "%player%", CoreMessages.formatPlayerName(plugin, player)));
        eliminate(List.of(player.getUniqueId()));
    }

    @Override
    public void handlePlayerJoin(@NotNull Player player) {
        if (slot.notAreaPlayer(player)) {
            return;
        }

        if (stage() == GameStageEnum.PREPARATION) {
            player.teleport(slot.getPreparationTeleportLocation(playerSpawn(player.getUniqueId())));
            player.setGameMode(GameMode.ADVENTURE);
            prepareKit(player);
            return;
        }

        if (stage() == GameStageEnum.COUNTDOWN) {
            if (deathPlayer.contains(player.getUniqueId())) {
                respawns.sideline(player, SidelineReason.ELIMINATED, spectatorSpawn());
                return;
            }
            player.teleport(playerSpawn(player.getUniqueId()));
            player.setGameMode(GameMode.ADVENTURE);
            prepareKit(player);
            return;
        }
        if (stage() == GameStageEnum.END) {
            player.teleport(spectatorSpawn());
            player.setGameMode(GameMode.ADVENTURE);
            return;
        }
        respawns.sideline(
                player,
                deathPlayer.contains(player.getUniqueId())
                        ? SidelineReason.ELIMINATED
                        : SidelineReason.WAITING,
                spectatorSpawn());
    }

    @Override
    public boolean providesLocatorBar() {
        return true;
    }

    @Override
    public void contributeSidebar(SidebarContribution sidebar) {
        HotyCodyDuskySidebar.contribute(this, sidebar);
    }

    private final HotyCodyDuskyEvents bindings = new HotyCodyDuskyEvents(this);

    @Override
    protected void onOpen() {
        bindings.open(events);
    }

    private static Map<UUID, Integer> allocate(SessionContext<HotyCodyDuskyConfig> request) {
        var roster =
                request.teams().stream()
                        .map(
                                team ->
                                        team.getMembers().stream()
                                                .filter(request.participants()::contains)
                                                .sorted()
                                                .toList())
                        .toList();
        return CodyWave.allocate(roster, request.activeSubArenas());
    }

    public HotyCodyDuskySession(SessionContext<HotyCodyDuskyConfig> request) {
        this(request, allocate(request));
    }

    private HotyCodyDuskySession(
            SessionContext<HotyCodyDuskyConfig> request, Map<UUID, Integer> seats) {
        super(
                new SessionContext<>(
                        request.slot(),
                        request.config(),
                        request.context(),
                        request.teams(),
                        request.participants(),
                        request.activeSubArenas().stream().filter(seats::containsValue).toList(),
                        request.introductionEnabled()));
        playerArenas.putAll(seats);
    }

    @Override
    public int focusArena(UUID id) {
        return arenaOf(id);
    }

    @Override
    public boolean focusContains(int index, Location at) {
        return withinArena(index, at);
    }

    @Override
    public Map<Integer, Location> focusLocations() {
        var locations = spectatorArenaLocations();
        if (!playerArenas.isEmpty()) locations.keySet().retainAll(playerArenas.values());
        return locations;
    }

    public List<UUID> holdersIn(int arena) {
        return wave.holders().stream().filter(id -> arenaOf(id) == arena).toList();
    }
}
