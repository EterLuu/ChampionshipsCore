package ink.ziip.championshipscore.games.lasershowdown.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.LaserShowdownMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.daily.DailyCombatStats;
import ink.ziip.championshipscore.core.daily.LaserShowdownStats;
import ink.ziip.championshipscore.core.game.framework.KitAndEquipmentTrait;
import ink.ziip.championshipscore.core.game.instance.multiteam.BaseMultiTeamGameInstance;
import ink.ziip.championshipscore.core.game.start.ArenaSelection;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.laser.mechanics.LaserGunMechanics;
import ink.ziip.championshipscore.games.laser.model.LaserGun;
import ink.ziip.championshipscore.games.laser.presentation.LaserCombatMessages;
import ink.ziip.championshipscore.games.laser.presentation.LaserEquipmentItems;
import ink.ziip.championshipscore.games.laser.presentation.LaserGunItems;
import ink.ziip.championshipscore.games.laser.presentation.LaserGunMenu;
import ink.ziip.championshipscore.games.laser.presentation.LaserNameTags;
import ink.ziip.championshipscore.games.laser.presentation.LaserZoom;
import ink.ziip.championshipscore.games.laser.runtime.LaserChoices;
import ink.ziip.championshipscore.games.laser.runtime.LaserWeaponSelection;
import ink.ziip.championshipscore.games.laser.runtime.LaserWeaponState;
import ink.ziip.championshipscore.games.lasershowdown.config.LaserShowdownConfig;
import ink.ziip.championshipscore.games.lasershowdown.mechanics.LaserSpawnSelector;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.game.SubArenaPolicy;

import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

public class LaserShowdownTeamArea extends BaseMultiTeamGameInstance implements DailyCombatStats {
    private ShowdownCombat combat;

    private ShowdownCombat combat() {
        if (combat == null) combat = new ShowdownCombat(this, plugin);
        return combat;
    }

    static final int DAILY_DURATION_SECONDS = 900;
    static final int DAILY_KILL_TARGET = 40;
    private final List<List<Location>> areaLocations = new ArrayList<>();
    LaserWeaponState weapons = new LaserWeaponState();
    private LaserChoices choices;
    final LaserSpawnSelector spawnSelector = new LaserSpawnSelector();
    private volatile List<String> teamRank = List.of();
    LaserArenaAssignments assignments = new LaserArenaAssignments();
    LaserShowdownScores scores = new LaserShowdownScores();
    int laserTick;
    private LaserZoom zoom;
    private LaserNameTags nameTags;
    private boolean firstRoundGunSelectionWindow;
    final NamespacedKey laserItemKey;
    private static final int GUN_SELECTOR_SLOT = 8;
    private static final int AMMO_SLOT = 4;
    private static final String GUN_SELECTOR_TYPE = "gun-selector";

    public LaserShowdownTeamArea(RuntimePlugin plugin, LaserShowdownConfig laserShowdownConfig) {
        super(
                plugin,
                GameTypeEnum.LaserShowdown,
                new LaserShowdownHandler(plugin),
                laserShowdownConfig);

        getGameHandler().setLaserShowdownTeamArea(this);

        laserItemKey = new NamespacedKey(plugin, "lasershowdown-laser-item");

        transitionTo(GameStageEnum.WAITING);

        refreshArenaLocations();
    }

    private void refreshArenaLocations() {
        if (!(gameConfig instanceof LaserShowdownConfig config)) return;
        areaLocations.clear();
        for (List<Location> locations : config.arenaSpawns())
            areaLocations.add(new ArrayList<>(locations));
    }

    public int getArenaCount() {
        refreshArenaLocations();
        return areaLocations.size();
    }

    public void requireSpawns(List<Integer> selected) {
        for (int index : selected)
            if (areaLocations.get(index).isEmpty())
                throw new IllegalArgumentException(
                        MessageConfig.codeText("laser-showdown-config.empty-arena", index + 1));
    }

    /** Empty sub-arenas cannot supply initial or respawn locations. */
    public List<Integer> getPlayableArenaIndices() {
        refreshArenaLocations();
        return java.util.stream.IntStream.range(0, areaLocations.size())
                .filter(index -> !areaLocations.get(index).isEmpty())
                .boxed()
                .toList();
    }

    @Override
    public void prepareRunMode(@NotNull GameRunMode mode) {
        GameRunMode previous = getRunMode();
        List<Integer> playable = mode == GameRunMode.DAILY ? getPlayableArenaIndices() : List.of();
        if (mode == GameRunMode.DAILY && playable.isEmpty())
            throw new IllegalStateException("Laser Showdown has no playable sub-arena");
        super.prepareRunMode(mode);
        if (mode == GameRunMode.DAILY) {
            int arena = playable.get(ThreadLocalRandom.current().nextInt(playable.size()));
            prepareArenaSelection(new ArenaSelection(List.of(arena)));
        } else if (mode == GameRunMode.GAME && previous == GameRunMode.DAILY) {
            prepareArenaSelection(ArenaSelection.all());
        }
    }

    private List<List<Location>> selectedArenaLocations() {
        return getSelectedArenaIndices(areaLocations.size()).stream()
                .map(areaLocations::get)
                .toList();
    }

    private List<Location> randomArenaLocations() {
        var selected = selectedArenaLocations();
        return selected.get(ThreadLocalRandom.current().nextInt(selected.size()));
    }

    public boolean notInPlayerArena(Player player, Location location) {
        LaserShowdownConfig config = getGameConfig();
        if (!config.hasCopyLayout() || !isGameplayParticipant(player)) return notInArea(location);
        var seat = assignments.seat(player.getUniqueId());
        if (seat != null) return !config.contains(location, seat.arena());
        return getSelectedArenaIndices(areaLocations.size()).stream()
                .noneMatch(arena -> config.contains(location, arena));
    }

    List<Player> players() {
        return gamePlayers.stream().map(Bukkit::getPlayer).filter(Objects::nonNull).toList();
    }

    @Override
    public boolean freezeMovementDuringCountdown() {
        // Spawn points can be above the floor. Let gravity finish the landing during selection.
        return false;
    }

    private void stopRound() {
        if (respawnGlow != null) respawnGlow.clear();
        roundClock().cancel();
        for (Player player : players()) clearLaserEffects(player);
        if (zoom != null) zoom.close();
        zoom = null;
        restoreNameTags();
        weapons.close();
        firstRoundGunSelectionWindow = false;
        spawnSelector.clear();
    }

    private void discardRound() {
        stopRound();
        choices = null;
        assignments = new LaserArenaAssignments();
        scores = new LaserShowdownScores();
        teamRank = List.of();
    }

    @Override
    public void resetArea() {
        discardRound();
        weapons = new LaserWeaponState();
        cleanDroppedItems();
        World world = getSpectatorSpawnLocation().getWorld();
        Vector pos1 = getGameConfig().getAreaPos1();
        Vector pos2 = getGameConfig().getAreaPos2();
        BoundingBox boundingBox =
                new BoundingBox(
                        pos1.getX(),
                        pos1.getY(),
                        pos1.getZ(),
                        pos2.getX(),
                        pos2.getY(),
                        pos2.getZ());
        if (world != null) {
            for (Entity entity : world.getNearbyEntities(boundingBox)) {
                if (entity instanceof Snowball) {
                    entity.remove();
                }
            }
        }
    }

    @Override
    protected void prepareArena() {
        refreshArenaLocations();
    }

    @Override
    protected void startFormalPreparation() {
        choices = roundHistory(LaserChoices.class, LaserChoices::new);
        assignSpawnLocations();

        announceGamePreparation(LaserShowdownMessages.LASER_SHOWDOWN_START_PREPARATION);

        firstRoundGunSelectionWindow = LaserChoices.showInitialMenu(getExecutionContext());
        startGameProgress();
    }

    void assignSpawnLocations() {
        assignments =
                LaserArenaAssignments.assign(
                        areaLocations,
                        getSelectedArenaIndices(areaLocations.size()),
                        gameTeams,
                        gamePlayers);
    }

    public void startGameProgress() {
        setParticipantMode(GameMode.ADVENTURE);
        resetParticipants();

        giveItemToAllGamePlayersAndTeleport();
        if (firstRoundGunSelectionWindow) {
            for (Player player : players()) openGunMenu(player);
        }

        startFinalCountdown(
                firstRoundGunSelectionWindow ? 15 : 5,
                LaserShowdownMessages.LASER_SHOWDOWN_GAME_START_SOON_TITLE,
                LaserShowdownMessages.LASER_SHOWDOWN_GAME_START_TITLE,
                LaserShowdownMessages.LASER_SHOWDOWN_GAME_START_SUBTITLE,
                this::beginGameProgress);
    }

    private void beginGameProgress() {
        firstRoundGunSelectionWindow = false;
        for (Player player : players()) player.closeInventory();
        laserTick = 0;
        spawnSelector.clear();
        hideNameTags();
        for (UUID uuid : gamePlayers) {
            assignments.player(uuid).beginLife(laserTick);
            Player player = Bukkit.getPlayer(uuid);
            if (player != null)
                player.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, 60, 0));
        }

        int duration = matchDurationSeconds();
        if (!roundClock()
                .start(
                        duration,
                        seconds -> {
                            timerBar.show(
                                    LaserShowdownMessages.LASER_SHOWDOWN_ACTION_BAR_COUNT_DOWN
                                            .replace("%time%", CoreMessages.bossBarTime(seconds)),
                                    seconds,
                                    duration);
                            calculateCurrentRank();
                        },
                        this::endGame)) return;
        eachGameTick(1L, this::tickLaserCombat);
    }

    @Override
    public Location getSpectatorSpawnLocation() {
        try {
            List<Location> locations = randomArenaLocations();
            return locations.get(ThreadLocalRandom.current().nextInt(locations.size()));
        } catch (Exception ignored) {
            return gameConfig.getSpectatorSpawnPoint();
        }
    }

    public void endGame() {
        if (getGameStageEnum() == GameStageEnum.WAITING || getGameStageEnum() == GameStageEnum.END)
            return;
        stopRound();
        for (UUID id : gamePlayers) finishLife(id);
        if (isSettlementAllowed()) calculatePoints();

        beginPostGameSettlement();

        resetParticipants();

        setParticipantMode(GameMode.ADVENTURE);

        finishGameSettlement(
                () -> {
                    audience().message(getTeamPointsRank());
                    announceGameEnd(
                            LaserShowdownMessages.LASER_SHOWDOWN_GAME_END_TITLE,
                            LaserShowdownMessages.LASER_SHOWDOWN_GAME_END_SUBTITLE);
                });
    }

    protected void calculatePoints() {
        scores.awardRanks(getGameTeams(), this::addPlayerPoints);
    }

    @Override
    public void handlePlayerDeath(@NotNull PlayerDeathEvent event) {
        Player player = event.getEntity();
        if (notAreaPlayer(player)) {
            return;
        }

        if (getGameStageEnum() == GameStageEnum.PROGRESS) {

            event.deathMessage(null);
            ChampionshipTeam playerChampionshipTeam =
                    plugin.getTeamManager().getTeamByPlayer(player);
            if (playerChampionshipTeam != null) {
                String message =
                        LaserShowdownMessages.LASER_SHOWDOWN_PLAYER_DEATH.replace(
                                "%player%", CoreMessages.formatPlayerName(plugin, player));
                audience().message(message);
            }
        }

        UUID id = player.getUniqueId();
        var state = assignments.player(id);
        if (getGameStageEnum() == GameStageEnum.PROGRESS && state != null) {
            player.playHurtAnimation(0F);
            Location deathLoc = player.getLocation();
            if (deathLoc != null && deathLoc.getWorld() != null) {
                deathLoc.getWorld()
                        .spawnParticle(
                                Particle.CLOUD,
                                deathLoc.clone().add(0, 1, 0),
                                10,
                                0.3,
                                0.45,
                                0.3,
                                0.03);
                deathLoc.getWorld().playSound(deathLoc, Sound.ENTITY_PLAYER_DEATH, 0.7F, 1.0F);
            }
            clearLaserEffects(player);
            finishLife(id);
            spawnSelector.died(id, player.getLocation());
            state.die(laserTick);
        }
        scheduleParticipantRespawn(
                player,
                () -> {
                    if (getGameStageEnum() == GameStageEnum.PROGRESS) {
                        if (state != null
                                && state == assignments.player(id)
                                && state.respawnAt() != null) {
                            recoveryMechanic().eliminate(player, null);
                            LaserCombatMessages.showDeathBeat(
                                    player,
                                    null,
                                    false,
                                    Math.max(1, state.respawnAt() - laserTick));
                        } else restoreConnection(player);
                    } else {
                        if (assignments.seat(id) != null && !isIntroductionPhase())
                            givePlayerItem(player);
                        teleportPlayerToSpawnLocation(player);
                    }
                });

        event.getDrops().clear();
        event.setDroppedExp(0);
    }

    @Override
    protected void onRuntimePlayerRemoved(
            UUID id, @org.jetbrains.annotations.Nullable Player player) {
        try {
            if (player != null) clearLaserEffects(player);
        } finally {
            assignments.remove(id);
            scores.remove(id);
            weapons.forget(id);
            spawnSelector.remove(id);
            if (choices != null && !getExecutionContext().formalEvent()) choices.remove(id);
            if (respawnGlow != null) respawnGlow.clearPlayer(id);
            if (nameTags != null) nameTags.remove(id);
        }
    }

    @Override
    public void handlePlayerQuit(@NotNull PlayerQuitEvent event) {
        Player player = event.getPlayer();

        if (notAreaPlayer(player)) {
            return;
        }

        if (getGameStageEnum() != GameStageEnum.PROGRESS) {
            return;
        }

        clearLaserEffects(player);
        if (nameTags != null) nameTags.remove(player.getUniqueId());
        LaserWeaponSelection life = currentLife(player.getUniqueId());
        if (life != null) {
            life.closeMenu(laserTick);
            recordLifeWeapon(player.getUniqueId());
        }

        ChampionshipTeam playerChampionshipTeam = plugin.getTeamManager().getTeamByPlayer(player);

        if (playerChampionshipTeam != null) {
            String message =
                    LaserShowdownMessages.LASER_SHOWDOWN_PLAYER_LEAVE.replace(
                            "%player%", CoreMessages.formatPlayerName(plugin, player));

            audience().message(message);
        }
    }

    @Override
    public void handlePlayerJoin(@NotNull Player player) {
        if (notAreaPlayer(player)) {
            return;
        }

        if (getGameStageEnum() == GameStageEnum.PREPARATION) {
            player.setGameMode(GameMode.ADVENTURE);
            teleportPlayerToSpawnLocation(player);
            return;
        }

        if (getGameStageEnum() == GameStageEnum.COUNTDOWN
                || getGameStageEnum() == GameStageEnum.PROGRESS) {
            restoreConnection(player);
            return;
        }
        recovery().teleportToLobby(player);
        player.setGameMode(GameMode.ADVENTURE);
    }

    public int getPlayerIndividualKills(Player player) {
        return scores.individual(player.getUniqueId());
    }

    public List<String> getCurrentRank() {
        return teamRank;
    }

    /** Authoritative live team score used by the Core-owned sidebar. */
    public int getTeamScore(ChampionshipTeam team) {
        return scores.score(team);
    }

    /** Includes zero-score teams and uses a stable team-id tiebreaker. */
    public List<ChampionshipTeam> getRankedTeams() {
        return scores.ranked(getGameTeams());
    }

    private void calculateCurrentRank() {
        teamRank =
                getRankedTeams().stream()
                        .map(team -> team.getName() + ": " + getTeamScore(team))
                        .toList();
    }

    private void restoreConnection(Player player) {
        if (!isCurrentParticipantConnection(captureGameGeneration(), player)) return;
        UUID id = player.getUniqueId();
        if (getGameStageEnum() != GameStageEnum.PROGRESS) {
            player.setGameMode(GameMode.ADVENTURE);
            givePlayerItem(player);
            teleportPlayerToSpawnLocation(player);
            return;
        }
        var state = assignments.player(id);
        if (state == null) return;
        Integer deadline = state.respawnAt();
        if (deadline != null) {
            if (deadline > laserTick) {
                kits().clear(player);
                player.setLevel(0);
                recoveryMechanic().eliminate(player, null);
            } else respawnPlayer(player);
            return;
        }
        if (!state.alive()) return;
        if (!isGameplayParticipant(player) || player.getGameMode() == GameMode.SPECTATOR) return;
        int ammo = weapons.ammo(id, choices.selected(id));
        givePlayerItem(player);
        weapons.setAmmo(id, ammo);
        syncAmmoItem(player, choices.selected(id));
        syncGunSelection(player);
        if (notInPlayerArena(player, player.getLocation())) returnToArena(player);
    }

    /** Boundary recovery retains this life's health, magazine and original protection deadline. */
    public void returnToArena(Player player) {
        if (!isCurrentParticipantConnection(captureGameGeneration(), player)
                || !isGameplayParticipant(player)
                || player.getGameMode() != GameMode.ADVENTURE
                || !alive(player)) return;
        teleportPlayerToSpawnLocation(player);
        plugin.getMovementAuthority().setVelocity(player, new Vector(), 5);
        player.setFallDistance(0);
    }

    public void respawnPlayer(Player player) {
        long generation = captureGameGeneration();
        UUID id = player.getUniqueId();
        if (!isCurrentParticipantConnection(generation, player)
                || getGameStageEnum() != GameStageEnum.PROGRESS) return;
        var state = assignments.player(id);
        if (state == null) return;
        Integer deadline = state.respawnAt();
        if (deadline == null || deadline > laserTick) return;
        plugin.getGameManager().getSpectatorManager().resumeParticipant(player, this);
        if (!isCurrentParticipantConnection(generation, player)
                || assignments.player(id) != state
                || !isGameplayParticipant(player)) return;
        player.setGameMode(GameMode.ADVENTURE);
        weapons.forget(id);
        finishLife(id);
        state.beginLife(laserTick);
        teleportPlayerToSpawnLocation(player);
        givePlayerItem(player);
        syncGunSelection(player);
        player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.6F, 1.35F);
        LaserCombatMessages.showRespawned(player);
        if (respawnGlow == null)
            respawnGlow = new ink.ziip.championshipscore.core.util.glow.TimedPlayerGlow(plugin);
        respawnGlow.show(
                player,
                players().stream()
                        .filter(
                                target ->
                                        target != player
                                                && active(target)
                                                && sameArena(player, target))
                        .toList(),
                60L);
    }

    private ink.ziip.championshipscore.core.util.glow.TimedPlayerGlow respawnGlow;

    boolean sameArena(Player first, Player second) {
        return assignments.together(first.getUniqueId(), second.getUniqueId());
    }

    public synchronized void teleportPlayerToSpawnLocation(Player player) {
        if (!isGameplayParticipant(player)) return;
        // During the rule-introduction phase everyone roams from the introduction spawn point.
        if (isIntroductionPhase()) {
            player.teleport(getPreparationTeleportLocation(getSpectatorSpawnLocation()));
            return;
        }
        var seat = assignments.seat(player.getUniqueId());
        List<Location> locations = seat == null ? randomArenaLocations() : seat.respawns();
        if (getGameStageEnum() == GameStageEnum.PROGRESS) {
            ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(player);
            List<Location> enemies =
                    players().stream()
                            .filter(
                                    other ->
                                            other != player
                                                    && active(other)
                                                    && sameArena(player, other))
                            .filter(
                                    other ->
                                            !Objects.equals(
                                                    team,
                                                    plugin.getTeamManager().getTeamByPlayer(other)))
                            .map(Player::getEyeLocation)
                            .toList();
            player.teleport(
                    spawnSelector.select(player.getUniqueId(), locations, enemies, laserTick));
        } else
            player.teleport(locations.get(ThreadLocalRandom.current().nextInt(locations.size())));
    }

    private void teleportPlayersToSpawnLocation() {
        for (UUID uuid : List.copyOf(gamePlayers)) {
            Player player = Bukkit.getPlayer(uuid);
            var seat = assignments.seat(uuid);
            if (seat != null && player != null && isGameplayParticipant(player))
                player.teleport(seat.initial());
        }
    }

    private void giveItemToAllGamePlayersAndTeleport() {
        for (UUID uuid : gamePlayers) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) {
                givePlayerItem(player);
            }
        }
        teleportPlayersToSpawnLocation();
    }

    private void givePlayerItem(Player player) {
        PlayerInventory playerInventory = player.getInventory();
        playerInventory.clear();
        player.clearActiveItem();
        player.setGameMode(GameMode.ADVENTURE);
        player.setHealth(20);
        player.setFoodLevel(20);
        player.setFireTicks(0);
        player.setFallDistance(0);
        LaserGun gun = choices.selected(player.getUniqueId());
        equipGun(player, gun);
        playerInventory.setItem(
                GUN_SELECTOR_SLOT, LaserEquipmentItems.showdownSelector(laserItemKey));

        ChampionshipTeam championshipTeam = plugin.getTeamManager().getTeamByPlayer(player);
        if (championshipTeam != null) {
            kits().armor(player, championshipTeam, KitAndEquipmentTrait.Armor.HELMET);
        }
        double initHp = assignments.player(player.getUniqueId()).health();
        player.setLevel((int) Math.ceil(initHp));
        player.setExp((float) Math.clamp(initHp / 100.0, 0.0, 1.0));
        syncAmmoItem(player, gun);
    }

    private void tickLaserCombat() {
        if (getGameStageEnum() != GameStageEnum.PROGRESS) return;
        laserTick++;
        if (laserTick % 5 == 0 && nameTags != null) nameTags.refresh(gamePlayers);
        for (Player player : players()) {
            UUID id = player.getUniqueId();
            var state = assignments.player(id);
            if (state == null) continue;
            if (state.respawnAt() != null) {
                int remaining = state.respawnAt() - laserTick;
                if (remaining <= 0) respawnPlayer(player);
                else if (remaining % 20 == 0 && remaining <= 60) {
                    LaserCombatMessages.showRespawn(player, remaining);
                    player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 0.35F, 1.2F);
                }
                continue;
            }
            if (!active(player)) {
                clearLaserEffects(player);
                continue;
            }
            syncGunSelection(player);
            cancelReloadIfNotHolding(player);
            if (!holdsSniper(player) || weapons.reloading(id) || !aiming(player)) endAiming(player);
            LaserGun gun = gun(player.getInventory().getItemInMainHand());
            if (LaserGunMechanics.automatic(gun)
                    && player.isHandRaised()
                    && player.getActiveItemHand() == EquipmentSlot.HAND
                    && !weapons.reloading(id)) combat().fireGun(player, gun);
            if (getGameStageEnum() != GameStageEnum.PROGRESS) return;
            if (weapons.reloading(id) && weapons.reloadRemaining(id, laserTick) == 0)
                combat().completeReload(player);
            if (gun != null) {
                syncAmmoItem(player, gun);
                if (weapons.reloading(id) && laserTick % 10 == 0) showReload(player, gun);
            }
            syncMovementEffects(player, gun);
            double currentHp = state.health();
            player.setLevel((int) Math.ceil(currentHp));
            player.setExp((float) Math.clamp(currentHp / 100.0, 0.0, 1.0));
            if (laserTick % 10 == 0)
                LaserGunItems.showCombatStatus(
                        player,
                        gun,
                        gun == null ? 0 : weapons.ammo(id, gun),
                        weapons.reloadRemaining(id, laserTick),
                        assignments.player(id).protection(laserTick));
        }
    }

    void clearLaserEffects(Player player) {
        if (respawnGlow != null) respawnGlow.clearPlayer(player.getUniqueId());
        weapons.cancelReload(player.getUniqueId());
        endAiming(player);
        var state = assignments.player(player.getUniqueId());
        if (state != null) state.clearMovement(player);
        for (LaserGun gun : LaserGun.values()) player.setCooldown(gun.material(), 0);
    }

    void syncMovementEffects(Player player, LaserGun gun) {
        UUID id = player.getUniqueId();
        ItemStack held = player.getInventory().getItemInMainHand();
        ItemStack offHand = player.getInventory().getItemInOffHand();
        boolean empty =
                ("ammo".equals(type(held)) || held == null || held.getType().isAir())
                        && (offHand == null || offHand.getType().isAir());
        int speed = LaserGunMechanics.speedAmplifier(gun, empty);
        int slow = LaserGunMechanics.slownessAmplifier(gun, aiming(player));
        var state = assignments.player(id);
        if (state.slowed(laserTick)) {
            speed = LaserGunMechanics.hitSpeedAmplifier(speed);
            slow = LaserGunMechanics.hitSlownessAmplifier(slow);
        }
        state.updateMovement(player, speed, slow);
    }

    private String type(ItemStack stack) {
        return LaserGunItems.type(stack, laserItemKey);
    }

    LaserGun gun(String type) {
        if (type == null) return null;
        return LaserGun.fromId(type);
    }

    LaserGun gun(ItemStack stack) {
        String type = type(stack);
        if (type != null) {
            LaserGun parsed = gun(type);
            if (parsed != null) return parsed;
        }
        return stack == null ? null : LaserGun.fromMaterial(stack.getType());
    }

    private LaserWeaponSelection currentLife(UUID id) {
        var state = assignments.player(id);
        return state == null ? null : state.life();
    }

    void openGunMenu(Player player) {
        long generation = captureGameGeneration();
        if (!isCurrentParticipantConnection(generation, player)
                || !isGameplayParticipant(player)
                || isIntroductionPhase()
                || assignments.seat(player.getUniqueId()) == null
                || LaserGunMenu.isOpen(this, player)) return;
        GameStageEnum stage = getGameStageEnum();
        LaserWeaponSelection life = currentLife(player.getUniqueId());
        if (stage == GameStageEnum.PROGRESS) {
            if (life == null || !life.openMenu(laserTick)) {
                syncGunSelection(player);
                return;
            }
        } else if (stage != GameStageEnum.PREPARATION && stage != GameStageEnum.COUNTDOWN) return;
        LaserGunMenu.open(
                plugin,
                laserItemKey,
                this,
                player,
                choices.selected(player.getUniqueId()),
                () -> canSelectGun(player, generation, life),
                gun -> equipGun(player, gun),
                () -> closeGunMenu(player, generation, life));
    }

    private boolean canSelectGun(Player player, long generation, LaserWeaponSelection life) {
        if (!isCurrentParticipantConnection(generation, player)
                || !isGameplayParticipant(player)
                || isIntroductionPhase()
                || assignments.seat(player.getUniqueId()) == null
                || life != currentLife(player.getUniqueId())) return false;
        return switch (getGameStageEnum()) {
            case PREPARATION, COUNTDOWN -> true;
            case PROGRESS -> life != null && life.canSelect(laserTick);
            default -> false;
        };
    }

    private void closeGunMenu(Player player, long generation, LaserWeaponSelection life) {
        if (!isCurrentParticipantConnection(generation, player)
                || life == null
                || life != currentLife(player.getUniqueId())) return;
        life.closeMenu(laserTick);
        if (isGameplayParticipant(player)) syncGunSelection(player);
    }

    private void syncGunSelection(Player player) {
        LaserWeaponSelection life = currentLife(player.getUniqueId());
        if (life == null) return;
        life.expire(laserTick);
        recordLifeWeapon(player.getUniqueId());
        if (life.locked()
                && GUN_SELECTOR_TYPE.equals(type(player.getInventory().getItem(GUN_SELECTOR_SLOT))))
            player.getInventory().setItem(GUN_SELECTOR_SLOT, null);
    }

    void lockGunSelection(Player player) {
        LaserWeaponSelection life = currentLife(player.getUniqueId());
        if (life == null) return;
        life.lock();
        syncGunSelection(player);
        LaserGunMenu.closeOpen(this, player);
    }

    void finishLife(UUID player) {
        if (respawnGlow != null) respawnGlow.clearPlayer(player);
        LaserWeaponSelection life = currentLife(player);
        if (life == null) return;
        life.lock();
        recordLifeWeapon(player);
    }

    private void recordLifeWeapon(UUID player) {
        LaserWeaponSelection life = currentLife(player);
        if (life == null || !life.takeUsage()) return;
        scores.life(player, choices.selected(player));
    }

    public LaserShowdownStats getPlayerCombatStats(UUID player) {
        return scores.snapshot(player);
    }

    boolean holdsGun(Player player) {
        return gun(player.getInventory().getItemInMainHand()) != null;
    }

    boolean holdsSniper(Player player) {
        return gun(player.getInventory().getItemInMainHand()) == LaserGun.SNIPER;
    }

    boolean holdsRightClickAutomaticGun(Player player) {
        LaserGun gun = gun(player.getInventory().getItemInMainHand());
        return gun == LaserGun.SMG || gun == LaserGun.MACHINE;
    }

    boolean holdsGunSelector(Player player) {
        return GUN_SELECTOR_TYPE.equals(type(player.getInventory().getItemInMainHand()));
    }

    void beginAiming(Player player) {
        if (!active(player) || !holdsSniper(player) || weapons.reloading(player.getUniqueId())) {
            endAiming(player);
            return;
        }
        assignments
                .player(player.getUniqueId())
                .aimUntil(Bukkit.getCurrentTick() + LaserGunMechanics.AIM_INPUT_GRACE_TICKS);
        if (zoom == null) zoom = new LaserZoom(plugin);
        zoom.setAiming(player, true);
    }

    boolean aiming(Player player) {
        var state = assignments.player(player.getUniqueId());
        return state != null && state.aiming(Bukkit.getCurrentTick());
    }

    private void endAiming(Player player) {
        var state = assignments.player(player.getUniqueId());
        if (state != null && state.stopAiming() && zoom != null) zoom.setAiming(player, false);
    }

    void fireFromLeftClick(Player player) {
        if (!active(player)) return;
        LaserGun gun = gun(player.getInventory().getItemInMainHand());
        if (gun == LaserGun.SNIPER) combat().fireGun(player, gun);
    }

    void fireFromRightClick(Player player) {
        if (!active(player)) return;
        LaserGun gun = gun(player.getInventory().getItemInMainHand());
        if (gun != null && gun != LaserGun.SNIPER) combat().fireGun(player, gun);
    }

    void reloadFromSwap(Player player) {
        if (!active(player)) return;
        LaserGun gun = gun(player.getInventory().getItemInMainHand());
        if (gun == null) return;
        cancelReloadIfNotHolding(player);
        UUID id = player.getUniqueId();
        if (weapons.reloading(id)) showReload(player, gun);
        else if (weapons.requestReload(id, gun, laserTick, active(player)))
            showReloadStarted(player, gun);
    }

    void showReloadStarted(Player player, LaserGun gun) {
        endAiming(player);
        World world = player.getWorld();
        if (world != null)
            world.playSound(player.getLocation(), Sound.ITEM_CROSSBOW_LOADING_START, 0.85F, 0.9F);
        showReload(player, gun);
    }

    void showReload(Player player, LaserGun gun) {
        endAiming(player);
        int remaining = weapons.reloadRemaining(player.getUniqueId(), laserTick);
        player.setCooldown(gun.material(), remaining);
        LaserGunItems.showCombatStatus(
                player,
                gun,
                weapons.ammo(player.getUniqueId(), gun),
                remaining,
                assignments.player(player.getUniqueId()).protection(laserTick));
    }

    private void cancelReload(Player player) {
        LaserGun gun = weapons.cancelReload(player.getUniqueId());
        if (gun != null) {
            player.setCooldown(gun.material(), 0);
            CoreMessages.sendActionBar(
                    player, MessageConfig.codeText("ux-p2.laser-reload-cancelled"));
            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.45F, 0.75F);
        }
    }

    void cancelReloadIfNotHolding(Player player) {
        LaserGun gun = weapons.reloadGun(player.getUniqueId());
        if (gun != null && gun != gun(player.getInventory().getItemInMainHand()))
            cancelReload(player);
    }

    void heldItemChanged(Player player, int newSlot) {
        LaserGun next = gun(player.getInventory().getItem(newSlot));
        LaserGun reload = weapons.reloadGun(player.getUniqueId());
        if (reload != null && reload != next) cancelReload(player);
        if (next != LaserGun.SNIPER) endAiming(player);
    }

    private boolean alive(Player player) {
        var state = assignments.player(player.getUniqueId());
        return state != null && state.alive();
    }

    boolean active(Player player) {
        return getGameStageEnum() == GameStageEnum.PROGRESS
                && isGameplayParticipant(player)
                && alive(player)
                && player.getGameMode() == GameMode.ADVENTURE
                && !notInPlayerArena(player, player.getLocation())
                && !isManagedSpectator(player);
    }

    private void equipGun(Player player, LaserGun gun) {
        player.clearActiveItem();
        endAiming(player);
        cancelReload(player);
        player.setCooldown(gun.material(), 0);
        choices.select(player.getUniqueId(), gun);
        player.getInventory().setItem(0, LaserGunItems.gunItem(plugin, laserItemKey, gun, null));
        player.getInventory().setItemInOffHand(null);
        player.getInventory().setHeldItemSlot(0);
        weapons.equip(player.getUniqueId(), gun);
        syncAmmoItem(player, gun);
    }

    void syncAmmoItem(Player player, LaserGun gun) {
        LaserGunItems.syncAmmo(
                player, laserItemKey, AMMO_SLOT, weapons.ammo(player.getUniqueId(), gun));
    }

    /** The decisive kill's four notes may finish in settlement, but never in a later run. */
    boolean isKillFeedbackCurrent(long generation, UUID player) {
        return combat().isKillFeedbackCurrent(generation, player);
    }

    int matchDurationSeconds() {
        return getRunMode() == GameRunMode.DAILY
                ? DAILY_DURATION_SECONDS
                : getGameConfig().getTimer();
    }

    boolean reachedKillTarget(int individualKills, int teamKills) {
        return combat().reachedKillTarget(individualKills, teamKills);
    }

    private void hideNameTags() {
        restoreNameTags();
        nameTags = new LaserNameTags(plugin);
        nameTags.refresh(gamePlayers);
    }

    private void restoreNameTags() {
        if (nameTags != null) nameTags.close();
        nameTags = null;
    }

    @Override
    public LaserShowdownConfig getGameConfig() {
        return (LaserShowdownConfig) gameConfig;
    }

    @Override
    public void dispose() {
        discardRound();
        super.dispose();
    }

    @Override
    public LaserShowdownHandler getGameHandler() {
        return (LaserShowdownHandler) gameHandler;
    }

    @Override
    public void contributeSidebar(SidebarContribution sidebar) {
        if (sidebar.hasSlot("{ranking}")) sidebar.ranking(getRankedTeams(), this::getTeamScore);
    }

    @Override
    public SubArenaPolicy subArenaPolicy() {
        return SubArenaPolicy.PARTITIONED_GRID;
    }

    @Override
    public List<Integer> playableSubArenaIndices() {
        return getPlayableArenaIndices();
    }

    @Override
    public int subArenaCount() {
        return getArenaCount();
    }

    @Override
    public void validateSubArenas(List<Integer> selected, int teams) {
        requireSpawns(selected);
    }

    @Override
    public boolean hasDailyCapacity() {
        return !getPlayableArenaIndices().isEmpty();
    }

    @Override
    public Map<String, Location> namedSpectatorLocations() {
        var section = getGameConfig().getPlayerSpawnPoints();
        if (section == null) return Map.of();
        List<String> names = new ArrayList<>(section.getKeys(false));
        names.sort(String.CASE_INSENSITIVE_ORDER);
        Map<String, Location> result = new LinkedHashMap<>();
        for (String name : names)
            section.getStringList(name).stream()
                    .map(getGameConfig()::runtimePoint)
                    .filter(Objects::nonNull)
                    .findFirst()
                    .ifPresent(location -> result.put(name, location));
        return result;
    }
}
