package ink.ziip.championshipscore.api.game.hotycodydusky.runtime;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.api.game.hotycodydusky.config.HotyCodyDuskyConfig;
import ink.ziip.championshipscore.api.game.hotycodydusky.mechanics.BasinLoot;
import ink.ziip.championshipscore.api.game.hotycodydusky.mechanics.CodyWave;
import ink.ziip.championshipscore.api.game.instance.multiteam.BaseMultiTeamGameInstance;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.configuration.config.message.HotyCodyDuskyMessages;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.platform.bukkit.movement.MovementAuthority;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.presentation.text.CoreMessages;

import lombok.Getter;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.jetbrains.annotations.NotNull;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

public class HotyCodyDuskyTeamArea extends BaseMultiTeamGameInstance {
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
    private long holderGeneration;

    public HotyCodyDuskyTeamArea(CorePlugin plugin, HotyCodyDuskyConfig hotyCodyDuskyConfig) {
        super(
                plugin,
                GameTypeEnum.HotyCodyDusky,
                new HotyCodyDuskyHandler(plugin),
                hotyCodyDuskyConfig);

        getGameConfig().initializeConfiguration(plugin.getFolder());

        getGameHandler().setHotyCodyDuskyArea(this);

        transitionTo(GameStageEnum.WAITING);
    }

    private void stopWaveClock() {
        for (UUID id : wave.holders()) {
            Player holder = Bukkit.getPlayer(id);
            if (holder != null && !notAreaPlayer(holder)) fishPass().removeFish(holder);
        }
        if (appearance != null) {
            for (UUID id : getParticipantUniqueIds()) {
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
        holderGeneration++;
        wave = new CodyWave();
    }

    @Override
    public void dispose() {
        stopWaveClock();
        playerArenas.clear();
        super.dispose();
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
        for (int arena : getSelectedArenaIndices(getGameConfig().getCopies())) {
            if (withinArena(arena, at)) return arena;
        }
        return -1;
    }

    @Override
    public int getTimer() {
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

    boolean insideBasin(int arena, Location location) {
        if (!withinArena(arena, location)) return false;
        Integer ceiling = getGameConfig().getCeilingOffset();
        if (ceiling != null
                && location.getY() >= getGameConfig().getCopyGrid().origin(arena).getY() + ceiling)
            return false;
        Integer offset = getGameConfig().getSafeFloorOffset();
        return offset == null
                || location.getWorld()
                                .getBlockAt(
                                        location.getBlockX(),
                                        getGameConfig().getCopyGrid().origin(arena).getBlockY()
                                                + offset,
                                        location.getBlockZ())
                                .getType()
                        == Material.GREEN_TERRACOTTA;
    }

    boolean canUseBasinItem(Player player) {
        UUID id = player.getUniqueId();
        if (getGameStageEnum() != GameStageEnum.PROGRESS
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
    protected Collection<Location> getStartPreloadLocations() {
        List<Location> points = new ArrayList<>();
        for (int arena : getSelectedArenaIndices(getGameConfig().getCopies())) {
            Location spawn = getGameConfig().spawn(arena);
            if (spawn != null) {
                points.add(spawn);
                var base = getGameConfig().getCopyGrid().origin(arena);
                for (var item : getGameConfig().getItemSpawns())
                    points.add(base.clone().add(item).toLocation(spawn.getWorld()));
                if (getGameConfig().getElevatorBase() != null)
                    points.add(
                            base.clone()
                                    .add(getGameConfig().getElevatorBase())
                                    .toLocation(spawn.getWorld()));
            }
        }
        return points;
    }

    @Override
    public boolean notInArea(Location location) {
        if (location == null
                || location.getWorld() == null
                || !location.getWorld().getName().equals(getWorldName())) return true;
        var boxes = getGameConfig().getCopyBoxes();
        if (boxes.isEmpty()) return true;
        return getSelectedArenaIndices(boxes.size()).stream()
                .noneMatch(index -> boxes.get(index).contains(location.toVector()));
    }

    public boolean isInsideAssignedArena(Player player) {
        return withinArena(arenaOf(player.getUniqueId()), player.getLocation());
    }

    boolean withinArena(int arena, Location at) {
        var boxes = matchBounds.isEmpty() ? getGameConfig().getCopyBoxes() : matchBounds;
        return arena >= 0
                && arena < boxes.size()
                && at.getWorld() != null
                && at.getWorld().getName().equals(getWorldName())
                && boxes.get(arena).contains(at.toVector());
    }

    private Location playerSpawn(UUID id) {
        int arena = arenaOf(id);
        return getGameConfig()
                .spawn(
                        arena < 0
                                ? getSelectedArenaIndices(getGameConfig().getCopies()).getFirst()
                                : arena);
    }

    @Override
    public Location getSpectatorSpawnLocation() {
        return getGameConfig().getSpectatorSpawnPoint();
    }

    @Override
    public void endGame() {
        if (getGameStageEnum() == GameStageEnum.WAITING || getGameStageEnum() == GameStageEnum.END)
            return;

        stopWaveClock();

        if (isSettlementAllowed()) calculatePoints();

        beginPostGameSettlement();

        setParticipantMode(GameMode.ADVENTURE);

        resetParticipants();

        finishGameSettlement(
                () -> {
                    audience().message(getTeamPointsRank());
                    announceGameEnd(
                            HotyCodyDuskyMessages.HOTY_CODY_DUSKY_GAME_END_TITLE,
                            HotyCodyDuskyMessages.HOTY_CODY_DUSKY_GAME_END_SUBTITLE);
                });
    }

    protected void calculatePoints() {
        List<UUID> alivePlayers = new ArrayList<>(gamePlayers);
        alivePlayers.removeAll(deathPlayer);
        ink.ziip.championshipscore.api.game.hotycodydusky.mechanics.HotyCodyDuskyScoring
                .rankingBonuses(playerDeadTimes, alivePlayers, eliminationBatch + 1)
                .forEach(this::addPlayerPoints);
    }

    @Override
    public void resetArea() {
        stopWaveClock();
        deathPlayer.clear();
        playerDeadTimes.clear();
        teamDeathPlayers.clear();
        playerArenas.clear();
        shieldHintTicks.clear();
        pendingHolderSpeedTicks.clear();
        eliminationBatch = 0;
    }

    @Override
    public HotyCodyDuskyConfig getGameConfig() {
        return (HotyCodyDuskyConfig) gameConfig;
    }

    @Override
    public HotyCodyDuskyHandler getGameHandler() {
        return (HotyCodyDuskyHandler) gameHandler;
    }

    @Override
    public String getWorldName() {
        return gameConfig.getConfiguredWorld();
    }

    @Override
    public boolean freezeMovementDuringCountdown() {
        return false;
    }

    @Override
    protected void startFormalPreparation() {

        setParticipantMode(GameMode.ADVENTURE);

        playerArenas.clear();
        var roster =
                gameTeams.stream()
                        .map(
                                team ->
                                        team.getMembers().stream()
                                                .filter(gamePlayers::contains)
                                                .sorted()
                                                .toList())
                        .toList();
        playerArenas.putAll(
                CodyWave.allocate(roster, getSelectedArenaIndices(getGameConfig().getCopies())));
        for (UUID id : gamePlayers) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) player.teleport(playerSpawn(id));
        }
        setParticipantMode(GameMode.ADVENTURE);

        resetParticipants();

        for (UUID id : gamePlayers) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && isGameplayParticipant(p)) prepareKit(p);
        }
        announceGamePreparation(HotyCodyDuskyMessages.HOTY_CODY_DUSKY_START_PREPARATION);

        startGameProgress();
    }

    protected void startGameProgress() {
        setParticipantMode(GameMode.ADVENTURE);
        startFinalCountdown(
                HotyCodyDuskyMessages.HOTY_CODY_DUSKY_GAME_START_SOON_TITLE,
                HotyCodyDuskyMessages.HOTY_CODY_DUSKY_GAME_START_TITLE,
                HotyCodyDuskyMessages.HOTY_CODY_DUSKY_GAME_START_SUBTITLE,
                this::beginGameProgress);
    }

    private void beginGameProgress() {
        for (UUID uuid : gamePlayers) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null || !player.isOnline()) {
                excludeBeforeStart(uuid);
                if (plugin.getTeamManager().getTeamByPlayer(uuid) != null) {
                    logGame(
                            Level.INFO,
                            MessageConfig.codeText(
                                    "hoty-cody-dusky-team-area.start-game-progress-1"),
                            MessageConfig.codeText(
                                    "hoty-cody-dusky-team-area.start-game-progress-2",
                                    playerManager.getPlayerName(uuid),
                                    uuid));
                }
            }
        }
        long generation = holderGeneration;
        matchBounds = getGameConfig().getCopyBoxes();
        terrain = new PurpleArenaRun(this, plugin);
        items = new BasinItemRun(this, plugin.getGlowingEntities());
        if (!startScatter()) return;
        eachGameTick(
                1L,
                () -> {
                    wave.nextServerTick();
                    runTicks++;
                    tickPendingHolderSpeed();
                    if (items != null) items.tickEffects(runTicks);
                    terrain.tick(runTicks);
                    if (runTicks % 2 == 0) tickBoundaries();
                    if (generation == holderGeneration && runTicks % 20 == 0) tickWave();
                });
    }

    private boolean startScatter() {
        var groups = survivorsByArena();
        if (groups.values().stream().noneMatch(group -> group.size() > 1)) {
            endGame();
            return false;
        }
        wave.beginScatter();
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
        for (UUID id : gamePlayers) {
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
            if (!deathPlayer.contains(id) && isGameplayParticipant(id)) {
                groups.computeIfAbsent(entry.getValue(), ignored -> new ArrayList<>()).add(id);
            }
        }
        return groups;
    }

    private boolean startWave() {
        var groups = survivorsByArena();
        if (groups.values().stream().noneMatch(group -> group.size() > 1)) {
            endGame();
            return false;
        }
        pendingHolderSpeedTicks.clear();
        wave.start(groups.values());
        publishTestState();
        if (terrain != null) terrain.startWave();
        for (UUID id : wave.holders()) {
            Player player = Bukkit.getPlayer(id);
            if (player == null) continue;
            fishPass().equipFish(player, false);
            addPlayerPoints(id, 10);
        }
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
        var cfg = getGameConfig();
        var grid = cfg.getCopyGrid();
        Integer floor = cfg.getSafeFloorOffset(), ceiling = cfg.getCeilingOffset();
        for (var entry : playerArenas.entrySet()) {
            UUID id = entry.getKey();
            Player player = Bukkit.getPlayer(id);
            if (player == null || deathPlayer.contains(id) || !isGameplayParticipant(player))
                continue;
            if (!isInsideAssignedArena(player)) {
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
                                            != Material.GREEN_TERRACOTTA
                            || ceiling != null
                                    && player.getBoundingBox().getMaxY() > baseY + ceiling;
            if (!outside) {
                if (outsideSamples.remove(id) != null)
                    CoreMessages.sendActionBar(
                            player, MessageConfig.codeText("hoty-items.boundary-safe"));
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
                        MessageConfig.codeText("hoty-items.infection-boundary", 6 - samples / 10));
                player.playSound(player, Sound.UI_BUTTON_CLICK, 0.5f, 2);
            }
        }
    }

    private void tickWave() {
        var groups = survivorsByArena();
        if (items != null) items.tick(groups);
        if (groups.values().stream().noneMatch(group -> group.size() > 1)) {
            endGame();
            return;
        }
        for (UUID id : wave.holders()) {
            if (groups.getOrDefault(arenaOf(id), List.of()).size() <= 1
                    || !isGameplayParticipant(id)) {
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
                sendActionBarToActiveGamePlayers(
                        MessageConfig.codeText("hoty-items.scatter-ended"));
                startWave();
                return;
            }
            if (wave.intermission()) {
                startWave();
                return;
            }
            var victims = wave.holders();
            capture(victims, false);
            if (survivorsByArena().values().stream().noneMatch(group -> group.size() > 1)) {
                endGame();
                return;
            }
            pendingHolderSpeedTicks.clear();
            wave.beginIntermission();
            invalidateSidebar();
        } else {
            if (wasImmune && !wave.isImmune()) {
                sendActionBarToActiveGamePlayers(
                        MessageConfig.codeText("hoty-items.immunity-ended"));
                for (UUID id : gamePlayers) {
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
        waveDisplay.displayClock();
    }

    private void onEnterFrenzy() {
        sendActionBarToActiveGamePlayers(MessageConfig.codeText("hoty-items.frenzy-start"));
        for (UUID id : gamePlayers) {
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
        audience().actionBar(MessageConfig.codeText("hoty-items.frozen"));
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
            player.getWorld()
                    .playSound(player.getLocation(), Sound.ENTITY_FISHING_BOBBER_SPLASH, 1, 0.85f);
            player.getWorld().playSound(player.getLocation(), Sound.ENTITY_PLAYER_DEATH, 0.8f, 1f);
            player.sendTitle(
                    LegacyText.translateColorCodes(MessageConfig.codeText("elimination.out-title")),
                    LegacyText.translateColorCodes(MessageConfig.codeText("elimination.out-sub")),
                    0,
                    35,
                    10);
            recoveryMechanic().eliminate(player, getSpectatorSpawnLocation());
            audience()
                    .message(
                            HotyCodyDuskyMessages.HOTY_CODY_DUSKY_PLAYER_DEATH.replace(
                                    "%player%", CoreMessages.formatPlayerName(plugin, player)));
        }
        if (quicksand
                && survivorsByArena().values().stream().noneMatch(group -> group.size() > 1)) {
            endGame();
        }
    }

    boolean isWornVest(ItemStack item) {
        return appearance != null && appearance.hotbar.isWornVest(item);
    }

    void wearVest(Player player) {
        if (appearance != null) {
            appearance.hotbar.wearVest(player);
            invalidatePlayerSidebar(player);
        }
    }

    @Override
    public Map<Integer, Location> spectatorArenaLocations() {
        Map<Integer, Location> locations = new LinkedHashMap<>();
        for (int arena : getSelectedArenaIndices(getGameConfig().getCopies())) {
            Location spawn = getGameConfig().spawn(arena);
            if (spawn != null) locations.put(arena, spawn.clone());
        }
        return locations;
    }

    @Override
    protected int telemetryRound() {
        return Math.max(super.telemetryRound(), getWaveNumber());
    }

    public int getWaveNumber() {
        return wave.number();
    }

    public boolean hasActiveProtection(UUID id) {
        if (items != null && items.tools.hasArmedTotem(id)) return true;
        if (appearance == null) return false;
        Player player = Bukkit.getPlayer(id);
        return player != null && appearance.hotbar.hasWornVest(player);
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
        return gamePlayers.size() - deathPlayer.size();
    }

    public int getSurvivedTeamNums() {
        return (int)
                gameTeams.stream()
                        .filter(
                                team ->
                                        team.getMembers().stream()
                                                .anyMatch(
                                                        id ->
                                                                gamePlayers.contains(id)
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
        fishPass().passFish(from, to, impactOrigin);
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
        return appearance != null && appearance.hotbar.give(player, loot);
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
        long batch = ++eliminationBatch;
        int awards = 0;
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
            awards++;
            ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(id);
            if (team != null
                    && teamDeathPlayers.merge(team, 1, Integer::sum)
                            == team.getMembers().stream().filter(gamePlayers::contains).count()) {
                awards++;
                audience()
                        .message(
                                HotyCodyDuskyMessages.HOTY_CODY_DUSKY_WHOLE_TEAM_WAS_KILLED.replace(
                                        "%team%", team.getColoredName()));
            }
        }
        for (UUID id : gamePlayers) {
            if (awards > 0 && !deathPlayer.contains(id)) addPlayerPoints(id, 15 * awards);
        }
        invalidateSidebar();
    }

    @Override
    public void handlePlayerDeath(@NotNull PlayerDeathEvent event) {
        Player player = event.getEntity();
        if (notAreaPlayer(player)) {
            return;
        }

        event.getDrops().clear();
        event.setDroppedExp(0);

        long generation = holderGeneration;
        UUID id = player.getUniqueId();
        boolean preparation =
                getGameStageEnum() == GameStageEnum.PREPARATION
                        || getGameStageEnum() == GameStageEnum.COUNTDOWN;
        scheduleParticipantRespawn(
                player,
                () -> {
                    if (generation != holderGeneration) return;
                    if (preparation
                            && !deathPlayer.contains(id)
                            && isGameplayParticipant(player)
                            && (getGameStageEnum() == GameStageEnum.PREPARATION
                                    || getGameStageEnum() == GameStageEnum.COUNTDOWN
                                    || getGameStageEnum() == GameStageEnum.PROGRESS)) {
                        prepareKit(player);
                        if (terrain != null && holdsFish(player))
                            fishPass().equipFish(player, false);
                        player.teleport(getPreparationTeleportLocation(playerSpawn(id)));
                    } else if (deathPlayer.contains(id)) {
                        recoveryMechanic().eliminate(player, getSpectatorSpawnLocation());
                    }
                });
        if (preparation) return;

        if (getGameStageEnum() != GameStageEnum.PROGRESS) {
            return;
        }

        if (deathPlayer.contains(player.getUniqueId())) return;

        eliminate(List.of(player.getUniqueId()));

        String message = HotyCodyDuskyMessages.HOTY_CODY_DUSKY_PLAYER_DEATH;

        message = message.replace("%player%", CoreMessages.formatPlayerName(plugin, player));
        audience().message(message);
    }

    @Override
    public void handlePlayerQuit(@NotNull PlayerQuitEvent event) {
        Player player = event.getPlayer();

        if (notAreaPlayer(player)) {
            return;
        }

        if (getGameStageEnum() == GameStageEnum.PREPARATION) {
            if (appearance != null) appearance.clearKit(player);
            return;
        }

        if (getGameStageEnum() == GameStageEnum.COUNTDOWN) {
            excludeBeforeStart(player.getUniqueId());
            if (appearance != null) appearance.clearKit(player);
            return;
        }

        if (getGameStageEnum() != GameStageEnum.PROGRESS) {
            return;
        }

        if (deathPlayer.contains(player.getUniqueId())) return;

        audience()
                .message(
                        HotyCodyDuskyMessages.HOTY_CODY_DUSKY_PLAYER_LEAVE.replace(
                                "%player%", CoreMessages.formatPlayerName(plugin, player)));
        eliminate(List.of(player.getUniqueId()));
    }

    @Override
    public void handlePlayerJoin(@NotNull Player player) {
        if (notAreaPlayer(player)) {
            return;
        }

        if (getGameStageEnum() == GameStageEnum.PREPARATION) {
            player.teleport(getPreparationTeleportLocation(playerSpawn(player.getUniqueId())));
            player.setGameMode(GameMode.ADVENTURE);
            prepareKit(player);
            return;
        }

        if (getGameStageEnum() == GameStageEnum.COUNTDOWN) {
            if (deathPlayer.contains(player.getUniqueId())) {
                recoveryMechanic().eliminate(player, getSpectatorSpawnLocation());
                return;
            }
            player.teleport(playerSpawn(player.getUniqueId()));
            player.setGameMode(GameMode.ADVENTURE);
            prepareKit(player);
            return;
        }
        if (getGameStageEnum() == GameStageEnum.END) {
            player.teleport(getSpectatorSpawnLocation());
            player.setGameMode(GameMode.ADVENTURE);
            return;
        }
        recoveryMechanic().eliminate(player, getSpectatorSpawnLocation());
    }

    @Override
    public void contributeSidebar(SidebarContribution sidebar) {
        waveDisplay.contributeSidebar(sidebar);
    }

    @Override
    public int subArenaCount() {
        return getGameConfig().getCopies();
    }

    @Override
    public boolean providesLocatorBar() {
        return true;
    }
}
