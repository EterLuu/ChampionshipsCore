package ink.ziip.championshipscore.api.game.acerace.runtime;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.acerace.geometry.RacerProximity;
import ink.ziip.championshipscore.api.game.acerace.model.AceRaceProgress;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.configuration.config.message.AceRaceMessages;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.platform.bukkit.scoreboard.NativeTeamService;
import ink.ziip.championshipscore.platform.bukkit.text.ComponentTemplates;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.presentation.display.DisplayAudience;
import ink.ziip.championshipscore.presentation.display.WorldTextStyles.Profile;
import ink.ziip.championshipscore.presentation.text.CoreMessages;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Per-course visibility policies, displays, collision memberships and personal lap clocks. */
final class AceRacePresentation {
    private final ChampionshipsCore plugin;
    private final AceRaceArea area;
    private final List<UUID> gamePlayers;
    private final AceRaceProgress raceProgress;
    private final Map<UUID, BossBar> timers = new HashMap<>();
    private long revision;
    private boolean active;

    AceRacePresentation(
            ChampionshipsCore plugin,
            AceRaceArea area,
            List<UUID> gamePlayers,
            AceRaceProgress raceProgress) {
        this.plugin = plugin;
        this.area = area;
        this.gamePlayers = gamePlayers;
        this.raceProgress = raceProgress;
    }

    private static final long RACER_VISIBILITY_HIDDEN_AFTER_START_TICKS = 60L * 20L;
    private static final long RACER_VISIBILITY_UPDATE_TICKS = 1L;
    private static final String COLLISION_TEAM_PREFIX = "cc_ar_";
    private final RacerProximity proximity = new RacerProximity(this::updateRacerView);
    private final String visibilityOwner = "game:acerace:" + UUID.randomUUID();
    private final Map<UUID, TextDisplay> racerNameDisplays = new HashMap<>();
    private final Map<UUID, String> originalScoreboardTeams = new HashMap<>();
    private BukkitTask racerVisibilityTask;
    private BukkitTask racerVisibilityUnlockTask;
    private boolean racerVisibilityUnlocked;

    /** Updates a countdown + personal current-lap stopwatch for every online instance viewer. */
    void updateAceRaceTimerBossBars(int remainingSeconds) {
        Set<UUID> viewerIds = new HashSet<>(area.getParticipantUniqueIds());
        viewerIds.addAll(area.getSpectatorUniqueIds());
        timers.entrySet()
                .removeIf(
                        entry -> {
                            if (viewerIds.contains(entry.getKey())) return false;
                            entry.getValue().removeAll();
                            return true;
                        });
        double progress =
                area.getGameConfig().getTimer() <= 0
                        ? 0D
                        : remainingSeconds / (double) area.getGameConfig().getTimer();
        long now = System.nanoTime();
        for (UUID uuid : viewerIds) {
            BossBar bossBar =
                    timers.computeIfAbsent(
                            uuid,
                            ignored -> Bukkit.createBossBar("", BarColor.YELLOW, BarStyle.SOLID));
            bossBar.setTitle(
                    LegacyText.translateColorCodes(
                            AceRaceMessages.ACE_RACE_ACTION_BAR_COUNT_DOWN
                                    .replace("%time%", CoreMessages.bossBarTime(remainingSeconds))
                                    .replace(
                                            "%lap-time%",
                                            CoreMessages.bossBarTime(
                                                    area.currentLapElapsedSeconds(uuid, now)))
                                    .replace("%lap%", String.valueOf(currentLapNumber(uuid)))));
            bossBar.setProgress(Math.max(0D, Math.min(1D, progress)));

            Player player = Bukkit.getPlayer(uuid);
            if (player != null) {
                if (!bossBar.getPlayers().contains(player)) bossBar.addPlayer(player);
            } else {
                for (Player current : new ArrayList<>(bossBar.getPlayers()))
                    bossBar.removePlayer(current);
            }
        }
    }

    private int currentLapNumber(@NotNull UUID uuid) {
        return Math.min(area.getGameConfig().getLaps(), raceProgress.completedLaps(uuid) + 1);
    }

    void rejoin(Player player) {
        proximity.forget(player.getUniqueId());
        hideRacer(player);
        refreshRacerVisibility();
    }

    void close() {
        if (!active) return;
        active = false;
        stopRacerVisibilityUpdates();
        timers.values().forEach(BossBar::removeAll);
        timers.clear();
        restoreAllRacerVisibility();
    }

    private void stopRacerVisibilityUpdates() {
        revision++;
        if (racerVisibilityUnlockTask != null) {
            racerVisibilityUnlockTask.cancel();
            racerVisibilityUnlockTask = null;
        }
        if (racerVisibilityTask != null) {
            racerVisibilityTask.cancel();
            racerVisibilityTask = null;
        }
        racerVisibilityUnlocked = false;
        removeAllRacerNameDisplays();
        proximity.clear();
    }

    /** Preparation keeps all racers fully hidden, regardless of distance. */
    void hideAllRacersForPreparation() {
        stopRacerVisibilityUpdates();
        active = true;
        for (UUID uuid : gamePlayers) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) hideRacer(player);
        }
        long current = revision;
        racerVisibilityTask =
                plugin.getServer()
                        .getScheduler()
                        .runTaskTimer(
                                plugin,
                                () -> {
                                    if (current == revision && !area.isDisposed())
                                        refreshRacerVisibility();
                                },
                                RACER_VISIBILITY_UPDATE_TICKS,
                                RACER_VISIBILITY_UPDATE_TICKS);
    }

    /**
     * Keeps active racers hidden until the first minute has elapsed, then enables proximity
     * visibility.
     */
    void scheduleRacerVisibilityUnlock() {
        if (racerVisibilityUnlockTask != null) racerVisibilityUnlockTask.cancel();
        racerVisibilityUnlocked = false;
        long current = revision;
        racerVisibilityUnlockTask =
                plugin.getServer()
                        .getScheduler()
                        .runTaskLater(
                                plugin,
                                () -> {
                                    if (current != revision || area.isDisposed()) return;
                                    racerVisibilityUnlockTask = null;
                                    if (area.getGameStageEnum() != GameStageEnum.PROGRESS) return;
                                    racerVisibilityUnlocked = true;
                                    refreshRacerVisibility();
                                },
                                RACER_VISIBILITY_HIDDEN_AFTER_START_TICKS);
    }

    /**
     * Keeps active racers mutually visible only while they are within eight blocks after the grace
     * period.
     */
    private void refreshRacerVisibility() {
        GameStageEnum stage = area.getGameStageEnum();
        if (stage == GameStageEnum.WAITING || stage == GameStageEnum.END) return;
        boolean unlocked = stage == GameStageEnum.PROGRESS && racerVisibilityUnlocked;
        List<RacerProximity.Position> positions = new ArrayList<>(gamePlayers.size());
        for (UUID id : gamePlayers) {
            if (raceProgress.isFinished(id)) continue;
            Player racer = Bukkit.getPlayer(id);
            if (racer == null || !area.isGameplayParticipant(racer)) continue;
            disableRacerCollisions(racer);
            if (!unlocked) continue;
            Location at = racer.getLocation();
            positions.add(
                    new RacerProximity.Position(
                            id,
                            at.getWorld().getUID(),
                            at.getX(),
                            at.getY(),
                            at.getZ(),
                            racer.isRiptiding()));
            TextDisplay display = ensureRacerNameDisplay(racer);
            at.add(0, racer.getHeight() + 0.35D, 0);
            if (!at.equals(display.getLocation())) display.teleport(at);
        }
        if (unlocked) proximity.update(positions);
    }

    private void updateRacerView(
            UUID viewerId, UUID targetId, boolean nameVisible, boolean playerVisible) {
        Player viewer = Bukkit.getPlayer(viewerId), target = Bukkit.getPlayer(targetId);
        if (viewer == null || target == null) return;
        if (nameVisible) showRacerNameDisplay(target, viewer);
        else hideRacerNameDisplay(target, viewer);
        if (playerVisible) {
            setRacerVisible(viewer, target, true);
            plugin.getGlowingEntities().setInvisibleGlowing(target, viewer);
        } else {
            plugin.getGlowingEntities().unsetInvisibleGlowing(target, viewer);
            setRacerVisible(viewer, target, false);
        }
    }

    private void hideRacer(@NotNull Player player) {
        disableRacerCollisions(player);
        plugin.getVisibilityManager()
                .seeSelf(
                        player.getUniqueId(),
                        visibilityOwner,
                        MessageConfig.codeText("ace-race-area.hide-racer-1"));
        for (Player other : Bukkit.getOnlinePlayers()) {
            if (other.equals(player)) continue;
            if (gamePlayers.contains(other.getUniqueId())
                    && !raceProgress.isFinished(other.getUniqueId())) {
                setRacerVisible(other, player, false);
                disableRacerCollisions(other);
            }
        }
    }

    void restoreRacerVisibility(@NotNull Player player) {
        clearRacerOutlines(player);
        removeRacerNameDisplay(player.getUniqueId());
        proximity.forget(player.getUniqueId());
        restoreRacerCollisions(player);
        plugin.getVisibilityManager().release(player.getUniqueId(), visibilityOwner);
        for (Player other : Bukkit.getOnlinePlayers()) {
            if (other.equals(player)) continue;
            if (gamePlayers.contains(other.getUniqueId())
                    && !raceProgress.isFinished(other.getUniqueId()))
                setRacerVisible(other, player, false);
        }
    }

    private void restoreAllRacerVisibility() {
        for (UUID uuid : gamePlayers) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null) clearRacerOutlines(player);
        }
        plugin.getVisibilityManager().releaseAll(gamePlayers, visibilityOwner);
        for (UUID uuid : gamePlayers) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null) continue;
            restoreRacerCollisions(player);
        }
    }

    /**
     * Cleans transient visuals on disconnect; the UUID policy intentionally survives reconnects.
     */
    void releaseRacerVisibility(@NotNull Player player) {
        clearPresentation(player.getUniqueId(), player);
    }

    void leave(UUID id, @org.jetbrains.annotations.Nullable Player player) {
        try {
            clearPresentation(id, player);
        } finally {
            plugin.getVisibilityManager().release(id, visibilityOwner);
        }
    }

    private void clearPresentation(UUID id, @org.jetbrains.annotations.Nullable Player player) {
        var bar = timers.remove(id);
        if (bar != null) bar.removeAll();
        removeRacerNameDisplay(id);
        proximity.forget(id);
        if (player == null) originalScoreboardTeams.remove(id);
        else {
            clearRacerOutlines(player);
            restoreRacerCollisions(player);
        }
    }

    /**
     * Keeps a newly joined observer hidden from active racers without hiding racers from observers.
     */
    void handleVisibilityJoin(@NotNull Player joining) {
        if (!active) return;
        // GameManagerHandler separately restores reconnecting participants. Do not overwrite its
        // distance-based result if this MONITOR join hook happens to run afterwards.
        if (gamePlayers.contains(joining.getUniqueId())
                && !raceProgress.isFinished(joining.getUniqueId())) return;
        for (UUID uuid : gamePlayers) {
            Player racer = Bukkit.getPlayer(uuid);
            if (racer != null && !racer.equals(joining) && !raceProgress.isFinished(uuid))
                setRacerVisible(racer, joining, false);
        }
    }

    /** Removes both directions of every Ace Race-only invisible glow involving this racer. */
    private void clearRacerOutlines(@NotNull Player player) {
        for (UUID uuid : gamePlayers) {
            Player other = Bukkit.getPlayer(uuid);
            if (other == null || other.equals(player)) continue;
            plugin.getGlowingEntities().unsetInvisibleGlowing(other, player);
            plugin.getGlowingEntities().unsetInvisibleGlowing(player, other);
        }
    }

    /**
     * Removes real racer entities from a riptiding player's client before client-side spin contact
     * can occur.
     */
    void handleRiptideStart(@NotNull Player player) {
        proximity.startRiptide(player.getUniqueId());
        area.scheduleGameplayAction(player, () -> restoreAuthoritativeRiptideState(player), 1L);
    }

    private void restoreAuthoritativeRiptideState(@NotNull Player player) {
        if (area.getGameStageEnum() != GameStageEnum.PROGRESS
                || !player.isOnline()
                || !player.isRiptiding()) return;
        Vector velocity = player.getVelocity();
        // Mark the riptide metadata dirty again and resend the unchanged authoritative velocity.
        // This repairs the local player's state if it began the spin while already overlapping
        // another client
        // entity.
        player.setRiptiding(false);
        player.setRiptiding(true);
        player.setVelocity(velocity);
    }

    /** Delegates the directional decision to the UUID-backed global lifecycle manager. */
    private void setRacerVisible(@NotNull Player viewer, @NotNull Player target, boolean visible) {
        plugin.getVisibilityManager()
                .setPlayerVisible(
                        viewer.getUniqueId(),
                        target.getUniqueId(),
                        visible,
                        visibilityOwner,
                        visible
                                ? MessageConfig.codeText("ace-race-area.set-racer-visible-2")
                                : MessageConfig.codeText("ace-race-area.set-racer-visible-1"));
    }

    private @NotNull TextDisplay ensureRacerNameDisplay(@NotNull Player racer) {
        TextDisplay existing = racerNameDisplays.get(racer.getUniqueId());
        if (existing != null && existing.isValid()) return existing;

        ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(racer.getUniqueId());
        TextDisplay display =
                racer.getWorld()
                        .spawn(
                                racerNameDisplayLocation(racer),
                                TextDisplay.class,
                                spawned -> {
                                    spawned.text(
                                            ComponentTemplates.render(
                                                    MessageConfig.codeText(
                                                            "ace-race-area.racer-name"),
                                                    Map.of(
                                                            "%player%",
                                                            net.kyori.adventure.text.Component.text(
                                                                    racer.getName(),
                                                                    team == null
                                                                            ? null
                                                                            : team.getTeam()
                                                                                    .color()))));
                                    MessageConfig.worldTextStyle(Profile.ACE_RACE_NAME)
                                            .apply(spawned);
                                    spawned.setTeleportDuration(1);
                                    spawned.setInterpolationDuration(1);
                                    spawned.setVisibleByDefault(false);
                                    spawned.setPersistent(false);
                                    spawned.setInvulnerable(true);
                                    spawned.setGravity(false);
                                });
        racerNameDisplays.put(racer.getUniqueId(), display);
        return display;
    }

    private @NotNull Location racerNameDisplayLocation(@NotNull Player racer) {
        return racer.getLocation().add(0D, racer.getHeight() + 0.35D, 0D);
    }

    private void showRacerNameDisplay(@NotNull Player target, @NotNull Player viewer) {
        DisplayAudience.show(plugin, viewer, ensureRacerNameDisplay(target));
    }

    private void hideRacerNameDisplay(@NotNull Player target, @NotNull Player viewer) {
        TextDisplay display = racerNameDisplays.get(target.getUniqueId());
        if (display != null) DisplayAudience.hide(plugin, viewer, display);
    }

    private void removeRacerNameDisplay(@NotNull UUID uuid) {
        TextDisplay display = racerNameDisplays.remove(uuid);
        if (display != null) display.remove();
    }

    private void removeAllRacerNameDisplays() {
        for (TextDisplay display : racerNameDisplays.values()) display.remove();
        racerNameDisplays.clear();
    }

    /**
     * Disables both server-side entity pushing and the client-predicted collision driven by
     * scoreboard teams. A separate temporary team is kept for each original colour so glowing
     * outlines retain their team colour.
     */
    private void disableRacerCollisions(@NotNull Player player) {
        if (player.isCollidable()) player.setCollidable(false);
        Scoreboard scoreboard = Bukkit.getScoreboardManager().getMainScoreboard();
        Team current = scoreboard.getEntryTeam(player.getName());
        if (current != null && !current.getName().startsWith(COLLISION_TEAM_PREFIX))
            originalScoreboardTeams.putIfAbsent(player.getUniqueId(), current.getName());

        ChampionshipTeam championshipTeam =
                plugin.getTeamManager().getTeamByPlayer(player.getUniqueId());
        String colorName =
                championshipTeam == null ? "white" : championshipTeam.getColorName().toLowerCase();
        String collisionTeamName = COLLISION_TEAM_PREFIX + colorName;
        Team collisionTeam = scoreboard.getTeam(collisionTeamName);
        if (collisionTeam == null) collisionTeam = scoreboard.registerNewTeam(collisionTeamName);
        var collisionColor = NativeTeamService.resolveNamedColor(colorName);
        if (!collisionTeam.hasColor() || !collisionColor.equals(collisionTeam.color()))
            collisionTeam.color(collisionColor);
        if (collisionTeam.getOption(Team.Option.COLLISION_RULE) != Team.OptionStatus.NEVER)
            collisionTeam.setOption(Team.Option.COLLISION_RULE, Team.OptionStatus.NEVER);
        if (!collisionTeam.hasEntry(player.getName())) collisionTeam.addEntry(player.getName());
    }

    /**
     * Restores the exact scoreboard team occupied before Ace Race and removes empty temporary
     * teams.
     */
    private void restoreRacerCollisions(@NotNull Player player) {
        player.setCollidable(true);
        Scoreboard scoreboard = Bukkit.getScoreboardManager().getMainScoreboard();
        String originalName = originalScoreboardTeams.remove(player.getUniqueId());
        Team original = originalName == null ? null : scoreboard.getTeam(originalName);
        if (original == null) {
            ChampionshipTeam championshipTeam =
                    plugin.getTeamManager().getTeamByPlayer(player.getUniqueId());
            if (championshipTeam != null) original = championshipTeam.getTeam();
        }
        if (original != null) {
            original.addEntry(player.getName());
        } else {
            Team current = scoreboard.getEntryTeam(player.getName());
            if (current != null && current.getName().startsWith(COLLISION_TEAM_PREFIX))
                current.removeEntry(player.getName());
        }
        removeEmptyCollisionTeams(scoreboard);
    }

    private void removeEmptyCollisionTeams(@NotNull Scoreboard scoreboard) {
        for (Team team : new ArrayList<>(scoreboard.getTeams())) {
            if (team.getName().startsWith(COLLISION_TEAM_PREFIX) && team.getEntries().isEmpty())
                team.unregister();
        }
    }
}
