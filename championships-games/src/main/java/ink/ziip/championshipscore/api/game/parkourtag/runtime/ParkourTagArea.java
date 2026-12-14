package ink.ziip.championshipscore.api.game.parkourtag.runtime;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.api.game.instance.RoundTasks;
import ink.ziip.championshipscore.api.game.instance.paired.BasePairedGameInstance;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.game.parkourtag.ParkourTagManager;
import ink.ziip.championshipscore.api.game.parkourtag.config.ParkourTagConfig;
import ink.ziip.championshipscore.api.game.parkourtag.geometry.ParkourTagGeometry;
import ink.ziip.championshipscore.api.game.spatial.ReplicatedSpatialLayout;
import ink.ziip.championshipscore.api.game.spatial.TeleportPositions;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.configuration.config.CCConfig;
import ink.ziip.championshipscore.configuration.config.message.GameMessages;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.configuration.config.message.ParkourTagMessages;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.presentation.text.CoreMessages;

import lombok.Getter;

import net.kyori.adventure.text.format.TextDecoration;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
// import org.bukkit.potion.PotionEffect;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
// import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;

/**
 * One independently runnable Parkour Tag instance, permanently bound to one stamped map copy.
 * Chaser rotation remains map/game-wide state in {@link ParkourTagManager}; this object owns one
 * two-team run.
 */
public class ParkourTagArea extends BasePairedGameInstance {

    @Getter private final int copyIndex;
    private ParkourTagMatch match;
    private ChampionshipTeam matchWinner;

    /** Chasers currently revealed by an Ender Eye; each entry owns its expiry task. */
    private final Map<UUID, RoundTasks.Handle> temporaryChaserGlowTasks = new HashMap<>();

    private boolean parkourTagGlowsActive;

    public ParkourTagArea(CorePlugin plugin, ParkourTagConfig parkourTagConfig) {
        this(plugin, parkourTagConfig, 0, true);
    }

    public ParkourTagArea(
            CorePlugin plugin,
            ParkourTagConfig parkourTagConfig,
            int copyIndex,
            boolean initializeConfig) {
        super(plugin, GameTypeEnum.ParkourTag, new ParkourTagHandler(plugin), parkourTagConfig);

        if (initializeConfig) {
            getGameConfig().initializeConfiguration(plugin.getFolder());
        }
        this.copyIndex = copyIndex;
        getGameHandler().setParkourTagArea(this);

        transitionTo(GameStageEnum.WAITING);
    }

    @Override
    public boolean tryStartGame(ChampionshipTeam right, ChampionshipTeam left) {
        if (getGameStageEnum() != GameStageEnum.WAITING) return false;
        ParkourTagGeometry geometry;
        try {
            geometry = configuredGeometry();
        } catch (RuntimeException exception) {
            logGame(
                    Level.WARNING,
                    MessageConfig.codeText("parkour-tag-area.try-start-game-1"),
                    MessageConfig.codeText("parkour-tag-area.try-start-game-2"));
            return false;
        }
        if (getGameConfig().getTimer() <= 0
                || copyIndex >= getGameConfig().getCopyCount()
                || geometry.getRightPrepareSpot() == null
                || geometry.getLeftPrepareSpot() == null
                || geometry.getSpectatorSpawn() == null
                || geometry.getLeftZone().getChaserSpawn() == null
                || geometry.getRightZone().getChaserSpawn() == null
                || geometry.getRightChaserButton() == null
                || geometry.getLeftChaserButton() == null
                || geometry.getLeftZone().getEscapeeSpawns().isEmpty()
                || geometry.getRightZone().getEscapeeSpawns().isEmpty()) {
            logGame(
                    Level.WARNING,
                    MessageConfig.codeText("parkour-tag-area.try-start-game-1"),
                    MessageConfig.codeText("parkour-tag-area.try-start-game-3"));
            return false;
        }
        var rotation =
                roundHistory(
                        ParkourTagRotation.class,
                        () -> new ParkourTagRotation(CCConfig.PARKOUR_TAG_MAX_CHASER_TIMES));
        match = new ParkourTagMatch(copyIndex, right, left, geometry, rotation);
        matchWinner = null;
        return super.tryStartGame(right, left);
    }

    private ParkourTagGeometry configuredGeometry() {
        return configuredGeometry(copyIndex);
    }

    private ParkourTagGeometry configuredGeometry(int index) {
        return new ReplicatedSpatialLayout<>(
                        ParkourTagGeometry.from(getGameConfig()),
                        getGameConfig().getCopyGrid(),
                        getGameConfig().getCopyCount())
                .geometry(index);
    }

    @Override
    protected Vector[] getCountdownBlockDisappearanceBounds() {
        Vector[] bounds = super.getCountdownBlockDisappearanceBounds();
        if (bounds == null) return null;
        Vector delta = getGameConfig().getCopyGrid().delta(copyIndex);
        return new Vector[] {bounds[0].add(delta), bounds[1].add(delta)};
    }

    @Override
    protected Collection<Location> getStartPreloadLocations() {
        if (match == null) return List.of();
        List<Location> locations = new ArrayList<>();
        locations.add(match.getRightPrepareSpot());
        locations.add(match.getLeftPrepareSpot());
        locations.add(match.getRightChaserButton());
        locations.add(match.getLeftChaserButton());
        locations.add(match.getSpectatorSpawn());
        locations.add(match.getLeftAreaChaserSpawn());
        locations.add(match.getRightAreaChaserSpawn());
        locations.addAll(match.getLeftAreaEscapeeSpawns());
        locations.addAll(match.getRightAreaEscapeeSpawns());
        return locations;
    }

    @Nullable
    public ParkourTagMatch matchOf(@NotNull Player player) {
        return match != null && match.contains(player) ? match : null;
    }

    /** The match currently hosted by this arena, including for spectator-facing presentation. */
    @Nullable
    public ParkourTagMatch currentMatch() {
        return match;
    }

    @Nullable
    public ParkourTagMatch matchAt(@NotNull Location location) {
        return match != null && match.isInArea(location) ? match : null;
    }

    private int elapsed() {
        return getGameConfig().getTimer() - getTimer();
    }

    @Override
    public void resetArea() {
        clearParkourTagGlows();
        cleanDroppedItems();
        match = null;
        matchWinner = null;
    }

    @Override
    public void dispose() {
        clearParkourTagGlows();
        super.dispose();
    }

    /**
     * Teams choose their chasers at their preparation spots for 20 seconds before cage assignment.
     */
    @Override
    protected void startFormalPreparation() {

        setParticipantMode(GameMode.ADVENTURE);
        if (match != null) {
            match.getRight().teleportAllPlayers(match.getRightPrepareSpot());
            match.getLeft().teleportAllPlayers(match.getLeftPrepareSpot());
        }

        resetParticipants();

        announceGamePreparation(
                ParkourTagMessages.PARKOUR_TAG_START_PREPARATION,
                ParkourTagMessages.PARKOUR_TAG_START_PREPARATION_TITLE,
                ParkourTagMessages.PARKOUR_TAG_START_PREPARATION_SUBTITLE);
        if (match != null) {
            for (Player player : match.getRight().getOnlinePlayers()) remindChaserSelection(player);
            for (Player player : match.getLeft().getOnlinePlayers()) remindChaserSelection(player);
        }

        roundClock().start(20, this::showPreparationCountdown, this::startGameProgress);
    }

    protected void startGameProgress() {
        if (match != null) {
            try {
                assignChasers(match);
            } catch (IllegalStateException failure) {
                failCurrentRun(failure);
                return;
            }
            spawnMatch(match);
        }

        resetParticipants();

        if (match != null) {
            giveItemToMatch(match);
            announceCageRoles(match);
        }

        startFinalCountdown(
                ParkourTagMessages.PARKOUR_TAG_GAME_START_SOON_TITLE,
                ParkourTagMessages.PARKOUR_TAG_GAME_START_TITLE,
                ParkourTagMessages.PARKOUR_TAG_GAME_START_SUBTITLE,
                this::beginGameProgress);
    }

    private void announceCageRoles(ParkourTagMatch match) {
        String chaserHint = MessageConfig.codeText("ux-p3.pkt-role-chaser-sub");
        String escapeeHint = MessageConfig.codeText("ux-p3.pkt-role-escapee-sub");
        Player rightChaser = match.getRightAreaChaserPlayer();
        if (rightChaser != null) CoreMessages.sendActionBar(rightChaser, chaserHint);
        Player leftChaser = match.getLeftAreaChaserPlayer();
        if (leftChaser != null) CoreMessages.sendActionBar(leftChaser, chaserHint);
        for (Player escapee : match.getRightAreaEscapees())
            CoreMessages.sendActionBar(escapee, escapeeHint);
        for (Player escapee : match.getLeftAreaEscapees())
            CoreMessages.sendActionBar(escapee, escapeeHint);
    }

    private void beginGameProgress() {
        if (match != null) updateAndAnnounce(match);
        roundClock()
                .start(
                        getGameConfig().getTimer(),
                        seconds -> {
                            String chasers =
                                    match == null
                                            ? "-"
                                            : formatChaserName(match.getRightAreaChaser())
                                                    + " / "
                                                    + formatChaserName(match.getLeftAreaChaser());
                            timerBar.show(
                                    MessageConfig.codeText(
                                            "parkour-tag-area.begin-game-progress-1",
                                            ParkourTagMessages.PARKOUR_TAG_ACTION_BAR_COUNT_DOWN
                                                    .replace(
                                                            "%time%",
                                                            CoreMessages.bossBarTime(seconds)),
                                            chasers),
                                    seconds,
                                    getGameConfig().getTimer());
                        },
                        () -> {
                            if (match != null) updateAndAnnounce(match);
                            endGame();
                        });
    }

    private String formatChaserName(UUID uuid) {
        return uuid == null
                ? MessageConfig.codeText("parkour-tag-area.format-chaser-name-1")
                : CoreMessages.formatPlayerNameOnly(playerManager.getPlayerName(uuid));
    }

    private void assignChasers(ParkourTagMatch match) {
        boolean automaticRight = match.getRightAreaChaser() == null;
        boolean automaticLeft = match.getLeftAreaChaser() == null;
        match.assignChasers();
        if (automaticRight) announceChaser(match.getRight(), match.getRightAreaChaser());
        if (automaticLeft) announceChaser(match.getLeft(), match.getLeftAreaChaser());

        setSurviveTimeToZero(match, match.getRight(), match.getRightAreaChaser());
        setSurviveTimeToZero(match, match.getLeft(), match.getLeftAreaChaser());
    }

    private void announceChaser(ChampionshipTeam team, UUID id) {
        team.sendMessageToAll(
                chaserAnnouncement(
                        CoreMessages.formatPlayerName(plugin, id),
                        match.getRotation().remaining(id)));
    }

    /** Teleports a match's chasers and escapees into their cages. */
    private void spawnMatch(ParkourTagMatch match) {
        Player rightChaser = match.getRightAreaChaserPlayer();
        if (rightChaser != null) rightChaser.teleport(match.getRightAreaChaserSpawn());
        teleportEscapees(match.getRightAreaEscapees(), match.getRightAreaEscapeeSpawns());

        Player leftChaser = match.getLeftAreaChaserPlayer();
        if (leftChaser != null) leftChaser.teleport(match.getLeftAreaChaserSpawn());
        teleportEscapees(match.getLeftAreaEscapees(), match.getLeftAreaEscapeeSpawns());
    }

    private void teleportEscapees(List<Player> escapees, List<Location> spawns) {
        if (spawns.isEmpty()) return;
        int i = 0;
        for (Player escapee : escapees) {
            Location spawn = spawns.get(i % spawns.size());
            escapee.teleport(
                    TeleportPositions.getCollisionSafeTeleportLocation(spawn, i / spawns.size()));
            i++;
        }
    }

    private void setSurviveTimeToZero(ParkourTagMatch match, ChampionshipTeam team, UUID chaser) {
        for (UUID uuid : team.getOfflineMembers()) {
            if (!uuid.equals(chaser)) {
                match.getPlayerSurviveTimes().put(uuid, 0);
            }
        }
    }

    @Override
    public Location getSpectatorSpawnLocation() {
        if (match != null) {
            return match.getSpectatorSpawn();
        }
        Location configured =
                ThreadLocalRandom.current().nextInt(2) == 0
                        ? getGameConfig().getLeftAreaChaserSpawnPoint()
                        : getGameConfig().getRightAreaChaserSpawnPoint();
        return getGameConfig().getCopyGrid().transform(copyIndex).apply(configured);
    }

    @Override
    public Location getAdminTeleportLocation() {
        Location configured = getGameConfig().getGameSpawnPoint();
        return configured != null ? configured : configuredGeometry(0).getSpectatorSpawn();
    }

    @Override
    public void endGame() {
        if (getGameStageEnum() == GameStageEnum.WAITING || getGameStageEnum() == GameStageEnum.END)
            return;

        roundClock().cancel();

        // A forced stop can happen during preparation or the final countdown, before
        // chasers have been assigned.  That is not a played match and must not score.
        if (isSettlementAllowed()
                && match != null
                && getGameStageEnum() == GameStageEnum.PROGRESS
                && match.getRightAreaChaser() != null
                && match.getLeftAreaChaser() != null) calculatePoints(match);

        clearParkourTagGlows();
        recovery().clearInventories();

        beginPostGameSettlement();

        setParticipantMode(GameMode.ADVENTURE);
        resetParticipants();

        finishGameSettlement(
                () -> {
                    announceGameEnd(
                            ParkourTagMessages.PARKOUR_TAG_GAME_END_TITLE,
                            ParkourTagMessages.PARKOUR_TAG_GAME_END_SUBTITLE);
                });
    }

    /**
     * Settles one match's points (survivors, chaser clears, longest-survival bonus) and announces
     * them.
     */
    private void calculatePoints(ParkourTagMatch match) {
        ChampionshipTeam right = match.getRight();
        ChampionshipTeam left = match.getLeft();

        int rightTeamSurvivor = right.getMembers().size() - 1;
        int leftTeamSurvivor = left.getMembers().size() - 1;
        for (UUID uuid : match.getPlayerSurviveTimes().keySet()) {
            if (match.getRightTeamEscapees().contains(uuid)) rightTeamSurvivor -= 1;
            if (match.getLeftTeamEscapees().contains(uuid)) leftTeamSurvivor -= 1;
        }

        if (match.getRightTeamSurviveTime() == -1)
            match.setRightTeamSurviveTime(getGameConfig().getTimer());
        if (match.getLeftTeamSurviveTime() == -1)
            match.setLeftTeamSurviveTime(getGameConfig().getTimer());

        if (rightTeamSurvivor > 0) {
            addPlayerPointsToTeamEscapees(match, right, 20);
        } else {
            int points = 7 * (getGameConfig().getTimer() - match.getRightTeamSurviveTime()) / 10;
            addPlayerPoints(match.getLeftAreaChaser(), points);
        }
        if (leftTeamSurvivor > 0) {
            addPlayerPointsToTeamEscapees(match, left, 20);
        } else {
            int points = 7 * (getGameConfig().getTimer() - match.getLeftTeamSurviveTime()) / 10;
            addPlayerPoints(match.getRightAreaChaser(), points);
        }

        for (UUID uuid : match.getRightTeamEscapees())
            match.getPlayerSurviveTimes().putIfAbsent(uuid, getGameConfig().getTimer());
        for (UUID uuid : match.getLeftTeamEscapees())
            match.getPlayerSurviveTimes().putIfAbsent(uuid, getGameConfig().getTimer());

        for (Map.Entry<UUID, Integer> entry : match.getPlayerSurviveTimes().entrySet()) {
            addPlayerPoints(entry.getKey(), entry.getValue() / 10 * 2);
        }

        if (match.getRightTeamSurviveTime() > match.getLeftTeamSurviveTime()) {
            matchWinner = right;
            addPlayerPointsToAllTeamMembers(right, 30);
        } else if (match.getRightTeamSurviveTime() < match.getLeftTeamSurviveTime()) {
            matchWinner = left;
            addPlayerPointsToAllTeamMembers(left, 30);
        } else {
            matchWinner = null;
        }

        String message =
                ParkourTagMessages.PARKOUR_TAG_SHOW_POINTS
                        .replace("%team%", right.getColoredName())
                        .replace("%team_points%", LegacyText.formatPoints(getTeamPoints(right)))
                        .replace("%rival%", left.getColoredName())
                        .replace("%rival_points%", LegacyText.formatPoints(getTeamPoints(left)));
        right.sendMessageToAll(message);
        left.sendMessageToAll(message);
        audience().spectatorMessage(message);
    }

    /** Winner of the most recently settled match; {@code null} means a draw or no result. */
    @Nullable
    @Override
    public ChampionshipTeam getMatchWinner() {
        return matchWinner;
    }

    private void addPlayerPointsToTeamEscapees(
            ParkourTagMatch match, ChampionshipTeam team, int points) {
        for (UUID uuid : team.getMembers()) {
            if (!uuid.equals(match.getRightAreaChaser()) && !uuid.equals(match.getLeftAreaChaser()))
                addPlayerPoints(uuid, points);
        }
    }

    private void giveItemToMatch(ParkourTagMatch match) {
        ItemStack feather = new ItemStack(Material.FEATHER);
        ItemMeta featherMeta = feather.getItemMeta();
        if (featherMeta != null) {
            featherMeta.displayName(
                    LegacyText.component(ParkourTagMessages.PARKOUR_TAG_KITS_FEATHER)
                            .decoration(TextDecoration.ITALIC, false));
            feather.setItemMeta(featherMeta);
        }

        Player rightChaser = match.getRightAreaChaserPlayer();
        if (rightChaser != null) rightChaser.getInventory().setItem(0, feather.clone());
        Player leftChaser = match.getLeftAreaChaserPlayer();
        if (leftChaser != null) leftChaser.getInventory().setItem(0, feather.clone());

        ItemStack enderEye = new ItemStack(Material.ENDER_EYE);
        ItemMeta enderEyeMeta = enderEye.getItemMeta();
        if (enderEyeMeta != null) {
            enderEyeMeta.displayName(
                    LegacyText.component(ParkourTagMessages.PARKOUR_TAG_KITS_ENDER_EYE)
                            .decoration(TextDecoration.ITALIC, false));
            enderEye.setItemMeta(enderEyeMeta);
        }

        for (Player player : match.getRightAreaEscapees()) {
            player.getInventory().setItem(0, enderEye.clone());
            // player.getInventory().setItem(1, windCharge.clone());
        }
        for (Player player : match.getLeftAreaEscapees()) {
            player.getInventory().setItem(0, enderEye.clone());
            // player.getInventory().setItem(1, windCharge.clone());
        }
        parkourTagGlowsActive = true;
        syncAllParkourTagGlows();
    }

    /**
     * Rebuilds every PKT glow relationship for this match. The two simultaneous chase zones are
     * kept deliberately separate: a zone's three escapees (and its temporarily revealed chaser) are
     * visible only to that zone's four players plus spectators attached to this copied match
     * instance.
     */
    private void syncAllParkourTagGlows() {
        ParkourTagMatch current = match;
        if (current == null || !parkourTagGlowsActive) return;

        Set<Player> allViewers = allGlowViewers(current);
        Set<Player> rightViewers = rightAreaGlowViewers(current);
        Set<Player> leftViewers = leftAreaGlowViewers(current);

        for (Player target : current.getRightAreaEscapees()) {
            syncGlowTarget(target, allViewers, rightViewers);
        }
        for (Player target : current.getLeftAreaEscapees()) {
            syncGlowTarget(target, allViewers, leftViewers);
        }

        Player rightChaser = current.getRightAreaChaserPlayer();
        if (rightChaser != null) {
            syncGlowTarget(
                    rightChaser,
                    allViewers,
                    temporaryChaserGlowTasks.containsKey(rightChaser.getUniqueId())
                            ? rightViewers
                            : Set.of());
        }
        Player leftChaser = current.getLeftAreaChaserPlayer();
        if (leftChaser != null) {
            syncGlowTarget(
                    leftChaser,
                    allViewers,
                    temporaryChaserGlowTasks.containsKey(leftChaser.getUniqueId())
                            ? leftViewers
                            : Set.of());
        }
    }

    private void syncGlowForViewer(@NotNull Player viewer) {
        ParkourTagMatch current = match;
        if (current == null || !parkourTagGlowsActive) return;

        boolean spectator = isSpectator(viewer);
        boolean rightViewer = spectator || isRightAreaPlayer(current, viewer);
        boolean leftViewer = spectator || isLeftAreaPlayer(current, viewer);

        for (Player target : current.getRightAreaEscapees()) {
            setViewerGlow(target, viewer, rightViewer);
        }
        for (Player target : current.getLeftAreaEscapees()) {
            setViewerGlow(target, viewer, leftViewer);
        }
        Player rightChaser = current.getRightAreaChaserPlayer();
        if (rightChaser != null) {
            setViewerGlow(
                    rightChaser,
                    viewer,
                    rightViewer && temporaryChaserGlowTasks.containsKey(rightChaser.getUniqueId()));
        }
        Player leftChaser = current.getLeftAreaChaserPlayer();
        if (leftChaser != null) {
            setViewerGlow(
                    leftChaser,
                    viewer,
                    leftViewer && temporaryChaserGlowTasks.containsKey(leftChaser.getUniqueId()));
        }
    }

    private void syncGlowTarget(
            @NotNull Player target,
            @NotNull Set<Player> allViewers,
            @NotNull Set<Player> allowedViewers) {
        for (Player viewer : allViewers) {
            setViewerGlow(target, viewer, allowedViewers.contains(viewer));
        }
    }

    private void setViewerGlow(@NotNull Player target, @NotNull Player viewer, boolean glowing) {
        if (glowing) plugin.getGlowingEntities().setGlowing(target, viewer);
        else plugin.getGlowingEntities().unsetGlowing(target, viewer);
    }

    private Set<Player> rightAreaGlowViewers(@NotNull ParkourTagMatch current) {
        Set<Player> viewers = new LinkedHashSet<>(getOnlineSpectators());
        Player chaser = current.getRightAreaChaserPlayer();
        if (chaser != null) viewers.add(chaser);
        viewers.addAll(current.getRightAreaEscapees());
        return viewers;
    }

    private Set<Player> leftAreaGlowViewers(@NotNull ParkourTagMatch current) {
        Set<Player> viewers = new LinkedHashSet<>(getOnlineSpectators());
        Player chaser = current.getLeftAreaChaserPlayer();
        if (chaser != null) viewers.add(chaser);
        viewers.addAll(current.getLeftAreaEscapees());
        return viewers;
    }

    private Set<Player> allGlowViewers(@NotNull ParkourTagMatch current) {
        Set<Player> viewers = rightAreaGlowViewers(current);
        viewers.addAll(leftAreaGlowViewers(current));
        return viewers;
    }

    private boolean isRightAreaPlayer(@NotNull ParkourTagMatch current, @NotNull Player player) {
        return player.getUniqueId().equals(current.getRightAreaChaser())
                || current.getRightAreaEscapees().contains(player);
    }

    private boolean isLeftAreaPlayer(@NotNull ParkourTagMatch current, @NotNull Player player) {
        return player.getUniqueId().equals(current.getLeftAreaChaser())
                || current.getLeftAreaEscapees().contains(player);
    }

    private void revealChaser(@NotNull Player chaser) {
        UUID uuid = chaser.getUniqueId();
        RoundTasks.Handle previous = temporaryChaserGlowTasks.remove(uuid);
        if (previous != null) previous.cancel();

        RoundTasks.Handle task =
                roundTasks()
                        .later(
                                GameStageEnum.PROGRESS,
                                60L,
                                () -> {
                                    temporaryChaserGlowTasks.remove(uuid);
                                    syncAllParkourTagGlows();
                                });
        temporaryChaserGlowTasks.put(uuid, task);
        syncAllParkourTagGlows();
    }

    private void clearParkourTagGlows() {
        parkourTagGlowsActive = false;
        for (RoundTasks.Handle task : temporaryChaserGlowTasks.values()) task.cancel();
        temporaryChaserGlowTasks.clear();

        ParkourTagMatch current = match;
        if (current == null) return;
        Set<Player> viewers = allGlowViewers(current);
        Set<Player> targets = new LinkedHashSet<>();
        targets.addAll(current.getRightAreaEscapees());
        targets.addAll(current.getLeftAreaEscapees());
        Player rightChaser = current.getRightAreaChaserPlayer();
        Player leftChaser = current.getLeftAreaChaserPlayer();
        if (rightChaser != null) targets.add(rightChaser);
        if (leftChaser != null) targets.add(leftChaser);
        for (Player target : targets) {
            clearGlowTarget(target, viewers);
        }
    }

    private void clearGlowTarget(@NotNull Player target, @NotNull Collection<Player> viewers) {
        for (Player viewer : viewers) {
            plugin.getGlowingEntities().unsetGlowing(target, viewer);
        }
    }

    // ── handler-facing logic (routed to the player's match) ──────────────────────────────────────

    /**
     * Whether this is the configured selection button for the player's own team in this arena copy.
     */
    public boolean isChaserButton(@NotNull Player player, @NotNull Block block) {
        ParkourTagMatch match = matchOf(player);
        if (match == null) return false;
        ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(player);
        if (team == null) return false;
        Location expected =
                team.equals(match.getRight())
                        ? match.getRightChaserButton()
                        : team.equals(match.getLeft()) ? match.getLeftChaserButton() : null;
        if (expected == null
                || expected.getWorld() == null
                || !expected.getWorld().equals(block.getWorld())) return false;
        return expected.getBlockX() == block.getX()
                && expected.getBlockY() == block.getY()
                && expected.getBlockZ() == block.getZ();
    }

    /**
     * Prep-time chaser pick from the configured wall button; validates quota and records the
     * choice.
     */
    public void chooseChaser(@NotNull Player player) {
        if (getGameStageEnum() != GameStageEnum.PREPARATION
                || isIntroductionPhase()
                || !isGameplayParticipant(player)) return;
        UUID uuid = player.getUniqueId();
        ParkourTagMatch match = matchOf(player);
        if (match == null) return;
        int remaining = match.getRotation().remaining(uuid);
        if (remaining == 0) {
            player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.55F, 0.75F);
            player.sendMessage(
                    LegacyText.translateColorCodes(
                            ParkourTagMessages.PARKOUR_TAG_BECOME_CHASER_FAILED));
            return;
        }
        ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(uuid);
        if (team == null) return;
        player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.7F, 1.3F);
        String message =
                chaserAnnouncement(CoreMessages.formatPlayerName(plugin, player), remaining - 1);
        String bar =
                MessageConfig.codeText(
                        "ux-p3.pkt-chaser-selected-bar",
                        CoreMessages.formatPlayerName(plugin, player));
        if (team.equals(match.getRight())) {
            match.setRightAreaChaser(uuid);
            match.getRight().sendMessageToAll(message);
            for (Player mate : match.getRight().getOnlinePlayers())
                CoreMessages.sendActionBar(mate, bar);
        } else if (team.equals(match.getLeft())) {
            match.setLeftAreaChaser(uuid);
            match.getLeft().sendMessageToAll(message);
            for (Player mate : match.getLeft().getOnlinePlayers())
                CoreMessages.sendActionBar(mate, bar);
        }
    }

    private void remindChaserSelection(Player player) {
        int remaining = match.getRotation().remaining(player.getUniqueId());
        String message =
                remaining <= 0
                        ? ParkourTagMessages.PARKOUR_TAG_BECOME_CHASER_FAILED
                        : remaining == 1
                                ? ParkourTagMessages.PARKOUR_TAG_CHASER_SELECTION_LAST
                                : ParkourTagMessages.PARKOUR_TAG_CHASER_SELECTION_REMAINING.replace(
                                        "%times%", String.valueOf(remaining));
        player.sendMessage(LegacyText.translateColorCodes(message));
    }

    private String chaserAnnouncement(String playerName, int remaining) {
        String message =
                remaining == 0
                        ? ParkourTagMessages.PARKOUR_TAG_BECOME_CHASER_LAST
                        : ParkourTagMessages.PARKOUR_TAG_BECOME_CHASER;
        return message.replace("%player%", playerName)
                .replace("%times%", String.valueOf(remaining));
    }

    /**
     * Ender eye use: glows the opposing chaser and cooldowns the user's team's escapee ender eyes.
     */
    public void useEnderEye(@NotNull Player player) {
        if (getGameStageEnum() != GameStageEnum.PROGRESS || !isGameplayParticipant(player)) return;
        ParkourTagMatch match = matchOf(player);
        if (match == null) return;
        ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(player);
        if (team == null) return;
        long nowNanos = System.nanoTime();
        if (!match.getRotation().reveal(team, nowNanos)) {
            long cdSeconds = match.getRotation().revealCooldownSeconds(team, nowNanos);
            CoreMessages.sendActionBar(
                    player,
                    MessageConfig.codeText("ux-p3.pkt-ender-eye-cd", Math.max(1L, cdSeconds)));
            player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.5F, 0.8F);
            return;
        }

        Player chaser = null;
        if (team.equals(match.getRight())) {
            chaser = match.getLeftAreaChaserPlayer();
            for (Player escapee : match.getLeftAreaEscapees()) {
                escapee.sendMessage(ParkourTagMessages.PARKOUR_TAG_KITS_USE_ENDER_EYE);
                escapee.setCooldown(Material.ENDER_EYE, 200);
                escapee.playSound(
                        escapee.getLocation(), Sound.ENTITY_ENDER_EYE_LAUNCH, 0.8F, 1.15F);
            }
        } else if (team.equals(match.getLeft())) {
            chaser = match.getRightAreaChaserPlayer();
            for (Player escapee : match.getRightAreaEscapees()) {
                escapee.sendMessage(ParkourTagMessages.PARKOUR_TAG_KITS_USE_ENDER_EYE);
                escapee.setCooldown(Material.ENDER_EYE, 200);
                escapee.playSound(
                        escapee.getLocation(), Sound.ENTITY_ENDER_EYE_LAUNCH, 0.8F, 1.15F);
            }
        }
        if (chaser != null) revealChaser(chaser);
    }

    /** Resolves player-vs-player damage. Returns true if the event should be cancelled. */
    public boolean handleChaserDamage(@NotNull Player victim, @NotNull Player assailant) {
        if (getGameStageEnum() != GameStageEnum.PROGRESS
                || !isGameplayParticipant(victim)
                || !isGameplayParticipant(assailant)) return true;
        ParkourTagMatch match = matchOf(victim);
        if (match == null) return false;
        if (match.getRightAreaEscapees().contains(assailant)
                || match.getLeftAreaEscapees().contains(assailant)) return true;

        ChampionshipTeam victimTeam = plugin.getTeamManager().getTeamByPlayer(victim);
        ChampionshipTeam assailantTeam = plugin.getTeamManager().getTeamByPlayer(assailant);
        if (victimTeam == null || assailantTeam == null) return false;
        if (victimTeam.equals(assailantTeam)) return false;

        if (assailant.getUniqueId().equals(match.getLeftAreaChaser())
                || assailant.getUniqueId().equals(match.getRightAreaChaser())) {
            if (!match.recordElimination(victim.getUniqueId(), elapsed())) return true;
            victim.playHurtAnimation(0F);
            Location loc = victim.getLocation();
            if (loc != null && loc.getWorld() != null) {
                loc.getWorld()
                        .spawnParticle(
                                Particle.CRIT, loc.clone().add(0, 1, 0), 25, 0.4, 0.6, 0.4, 0.15);
                loc.getWorld()
                        .spawnParticle(
                                Particle.SMOKE, loc.clone().add(0, 1, 0), 15, 0.3, 0.5, 0.3, 0.04);
                loc.getWorld().playSound(loc, Sound.ENTITY_PLAYER_DEATH, 0.85F, 1.0F);
            }
            victim.sendTitle(
                    LegacyText.translateColorCodes(
                            MessageConfig.codeText("elimination.caught-title")),
                    LegacyText.translateColorCodes(
                            MessageConfig.codeText(
                                    "elimination.caught-sub",
                                    CoreMessages.formatPlayerName(plugin, assailant))),
                    0,
                    35,
                    10);
            plugin.getGameManager()
                    .getSpectatorManager()
                    .scheduleParticipantSpectator(victim, this, getSpectatorSpawnLocation(), false);
            assailant.playSound(assailant, Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 1, 1F);
            addPlayerPoints(assailant.getUniqueId(), 6);

            String message =
                    ParkourTagMessages.PARKOUR_TAG_CATCH_PLAYER
                            .replace("%player%", CoreMessages.formatPlayerName(plugin, victim))
                            .replace("%chaser%", CoreMessages.formatPlayerName(plugin, assailant));
            sendMessageToChaserArea(match, assailant.getUniqueId(), message);

            updateAndAnnounce(match);
            return false;
        }
        return true;
    }

    /** A non-chaser leaving counts as caught; record their survive time and re-check the team. */
    public void handleEscapeeQuit(@NotNull Player player) {
        ParkourTagMatch match = matchOf(player);
        if (match == null || match.isChaser(player)) return;
        if (!match.recordElimination(player.getUniqueId(), elapsed())) return;
        updateAndAnnounce(match);
    }

    /** Recomputes a match's team survival and announces any team that was just fully caught. */
    private void updateAndAnnounce(ParkourTagMatch match) {
        for (ChampionshipTeam caught : match.updateTeamSurviveTimes(elapsed())) {
            String message =
                    ParkourTagMessages.PARKOUR_TAG_WHOLE_TEAM_WAS_KILLED.replace(
                            "%team%", caught.getColoredName());
            // A team's escapees play in the OPPOSITE cage, so announce there.
            if (caught.equals(match.getRight())) sendMessageToLeftArea(match, message);
            else sendMessageToRightArea(match, message);
        }
    }

    private void sendMessageToChaserArea(ParkourTagMatch match, UUID chaser, String message) {
        if (chaser.equals(match.getRightAreaChaser())) sendMessageToRightArea(match, message);
        if (chaser.equals(match.getLeftAreaChaser())) sendMessageToLeftArea(match, message);
    }

    private void sendMessageToRightArea(ParkourTagMatch match, String message) {
        for (Player player : match.getRightAreaEscapees()) player.sendMessage(message);
        Player chaser = match.getRightAreaChaserPlayer();
        if (chaser != null) chaser.sendMessage(message);
        audience().spectatorMessage(message);
    }

    private void sendMessageToLeftArea(ParkourTagMatch match, String message) {
        for (Player player : match.getLeftAreaEscapees()) player.sendMessage(message);
        Player chaser = match.getLeftAreaChaserPlayer();
        if (chaser != null) chaser.sendMessage(message);
        audience().spectatorMessage(message);
    }

    /** True when {@code player} is a chaser in their match (for placeholders / role display). */
    public boolean isChaser(@NotNull Player player) {
        ParkourTagMatch match = matchOf(player);
        return match != null && match.isChaser(player);
    }

    /** True when {@code player} is an escapee in their match (handler friendly-fire check). */
    public boolean isEscapee(@NotNull Player player) {
        ParkourTagMatch match = matchOf(player);
        return match != null && match.isEscapee(player);
    }

    public int getAreaEscapeesNums(@NotNull Location location) {
        ParkourTagMatch match = matchAt(location);
        return match == null ? 0 : match.getAreaEscapeesNums(location);
    }

    public int getAreaSurvivedEscapeesNums(@NotNull Location location) {
        ParkourTagMatch match = matchAt(location);
        return match == null ? 0 : match.getAreaSurvivedEscapeesNums(location);
    }

    @Override
    public void cleanDroppedItems() {
        if (match == null) return;
        World world =
                match.getSpectatorSpawn() != null ? match.getSpectatorSpawn().getWorld() : null;
        if (world == null) return;
        world.getNearbyEntities(match.getLeftAreaBox())
                .forEach(
                        e -> {
                            if (e instanceof Item) e.remove();
                        });
        world.getNearbyEntities(match.getRightAreaBox())
                .forEach(
                        e -> {
                            if (e instanceof Item) e.remove();
                        });
    }

    @Override
    public boolean notInArea(Location location) {
        if (location == null
                || location.getWorld() == null
                || !location.getWorld().getName().equals(getWorldName())) return true;
        ParkourTagGeometry geometry = match == null ? configuredGeometry() : match.getGeometry();
        return !geometry.contains(location);
    }

    @Override
    public boolean isSpectatorLocationAllowed(@NotNull Location location) {
        if (location.getWorld() == null || !location.getWorld().getName().equals(getWorldName()))
            return false;
        for (int index = 0; index < getGameConfig().getCopyCount(); index++) {
            if (configuredGeometry(index).contains(location)) return true;
        }
        return false;
    }

    @Override
    public void handlePlayerDeath(@NotNull PlayerDeathEvent event) {}

    @Override
    public void handlePlayerQuit(@NotNull PlayerQuitEvent event) {
        Player player = event.getPlayer();
        if (notAreaPlayer(player)) return;

        // Remove the departing entity id immediately; Bukkit may reuse it before this round is
        // reset.
        if (match != null) clearGlowTarget(player, allGlowViewers(match));

        if (getGameStageEnum() != GameStageEnum.PROGRESS) return;
        if (!isChaser(player)) {
            audience()
                    .message(
                            ParkourTagMessages.PARKOUR_TAG_PLAYER_LEAVE.replace(
                                    "%player%", CoreMessages.formatPlayerName(plugin, player)));
            handleEscapeeQuit(player);
        }
    }

    @Override
    public void handlePlayerJoin(@NotNull Player player) {
        if (notAreaPlayer(player)) return;

        // Recreate target/viewer entity-id relationships after the reconnecting client has spawned.
        if (parkourTagGlowsActive)
            scheduleParticipantRecovery(player, this::syncAllParkourTagGlows, 2L);

        if (getGameStageEnum() == GameStageEnum.PREPARATION) {
            teleportPlayerToPrepareSpotLocation(player);
            return;
        }

        if (getGameStageEnum() == GameStageEnum.COUNTDOWN && match != null) {
            if (match.isChaser(player)) {
                player.teleport(
                        player.getUniqueId().equals(match.getRightAreaChaser())
                                ? match.getRightAreaChaserSpawn()
                                : match.getLeftAreaChaserSpawn());
            } else if (match.getRight().getMembers().contains(player.getUniqueId())) {
                List<Location> spawns = match.getLeftAreaEscapeeSpawns();
                if (!spawns.isEmpty()) player.teleport(spawns.get(0));
            } else {
                List<Location> spawns = match.getRightAreaEscapeeSpawns();
                if (!spawns.isEmpty()) player.teleport(spawns.get(0));
            }
            player.setGameMode(GameMode.ADVENTURE);
            return;
        }
        if (getGameStageEnum() == GameStageEnum.PROGRESS && isChaser(player)) {
            player.teleport(
                    player.getUniqueId().equals(match.getRightAreaChaser())
                            ? match.getRightAreaChaserSpawn()
                            : match.getLeftAreaChaserSpawn());
            scheduleGameplayAction(
                    player,
                    () -> {
                        if (getGameStageEnum() == GameStageEnum.PROGRESS && isChaser(player))
                            player.setGameMode(GameMode.ADVENTURE);
                    },
                    1L);
            return;
        }

        if (getGameStageEnum() == GameStageEnum.END) {
            player.teleport(getSpectatorSpawnLocation());
            player.setGameMode(GameMode.ADVENTURE);
            return;
        }
        plugin.getGameManager()
                .getSpectatorManager()
                .scheduleParticipantSpectator(player, this, getSpectatorSpawnLocation(), false);
    }

    @Override
    protected void applySpectatorGameMode(@NotNull Player player) {
        super.applySpectatorGameMode(player);
        roundTasks()
                .later(
                        getGameStageEnum(),
                        1L,
                        () -> {
                            if (player.isOnline()
                                    && Bukkit.getPlayer(player.getUniqueId()) == player
                                    && isSpectator(player)) syncGlowForViewer(player);
                        });
    }

    @Override
    protected void clearSpectatorGameMode(@NotNull Player player) {
        ParkourTagMatch current = match;
        if (current != null) {
            Set<Player> targets = new LinkedHashSet<>();
            targets.addAll(current.getRightAreaEscapees());
            targets.addAll(current.getLeftAreaEscapees());
            Player rightChaser = current.getRightAreaChaserPlayer();
            Player leftChaser = current.getLeftAreaChaserPlayer();
            if (rightChaser != null) targets.add(rightChaser);
            if (leftChaser != null) targets.add(leftChaser);
            for (Player target : targets) {
                plugin.getGlowingEntities().unsetGlowing(target, player);
            }
        }
        super.clearSpectatorGameMode(player);
    }

    @Override
    public ParkourTagConfig getGameConfig() {
        return (ParkourTagConfig) gameConfig;
    }

    private void teleportPlayerToPrepareSpotLocation(Player player) {
        if (isIntroductionPhase()) {
            player.teleport(getPreparationTeleportLocation(getSpectatorSpawnLocation()));
            return;
        }
        ParkourTagMatch current = matchOf(player);
        if (current != null) {
            Location target =
                    current.getRight().getMembers().contains(player.getUniqueId())
                            ? current.getRightPrepareSpot()
                            : current.getLeftPrepareSpot();
            if (target != null) {
                player.teleport(target);
                player.setGameMode(GameMode.ADVENTURE);
                return;
            }
        }
        if (getGameStageEnum() == GameStageEnum.END) {
            player.teleport(getSpectatorSpawnLocation());
            player.setGameMode(GameMode.ADVENTURE);
            return;
        }
        plugin.getGameManager()
                .getSpectatorManager()
                .enterParticipantSpectator(player, this, getSpectatorSpawnLocation());
    }

    @Override
    public ParkourTagHandler getGameHandler() {
        return (ParkourTagHandler) gameHandler;
    }

    @Override
    public String getWorldName() {
        return getGameConfig().getConfiguredWorld();
    }

    @Override
    public void contributeSidebar(SidebarContribution sidebar) {
        var match = currentMatch();
        sidebar.matchup(
                match == null ? null : match.getRight(), match == null ? null : match.getLeft());
    }

    @Override
    public String spectatorDisplayName(String area, String token) {
        return GameMessages.SPECTATOR_DISPLAY_COPY
                .replace("%area%", area)
                .replace("%token%", token);
    }
}
