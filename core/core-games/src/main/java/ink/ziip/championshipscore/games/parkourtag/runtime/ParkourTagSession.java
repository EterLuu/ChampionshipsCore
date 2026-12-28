package ink.ziip.championshipscore.games.parkourtag.runtime;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.message.GameMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.config.message.ParkourTagMessages;
import ink.ziip.championshipscore.core.game.instance.RoundTasks;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;
import ink.ziip.championshipscore.core.game.session.PairedMatchSession;
import ink.ziip.championshipscore.core.game.session.SessionContext;
import ink.ziip.championshipscore.core.game.spatial.ReplicatedSpatialLayout;
import ink.ziip.championshipscore.core.game.spatial.SpawnScatterUtil;
import ink.ziip.championshipscore.core.game.spatial.TeleportPositions;
import ink.ziip.championshipscore.core.game.venue.DualTrackPairedVenue;
import ink.ziip.championshipscore.core.game.venue.SingleArenaVenue;
import ink.ziip.championshipscore.core.presentation.sidebar.SidebarContribution;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.parkourtag.config.ParkourTagConfig;
import ink.ziip.championshipscore.games.parkourtag.geometry.ParkourTagGeometry;
import ink.ziip.championshipscore.games.parkourtag.presentation.ParkourTagSidebar;
import ink.ziip.championshipscore.platform.bukkit.scheduler.ServerTickClock;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.platform.bukkit.world.generation.NearbyParticles;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import net.kyori.adventure.text.format.TextDecoration;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import java.util.stream.Collectors;

/**
 * One independently runnable Parkour Tag instance, permanently bound to one stamped map copy. The
 * schedule shares chaser quotas across copies for the duration of a formal event.
 */
public class ParkourTagSession extends PairedMatchSession<ParkourTagConfig> {
    RoundTasks phaseTasks() {
        return roundTasks();
    }

    final Map<UUID, RoundTasks.Handle> temporaryChaserGlowTasks = new HashMap<>();
    private ParkourTagGlows glows;

    private ParkourTagGlows glows() {
        if (glows == null) glows = new ParkourTagGlows(this, plugin);
        return glows;
    }

    private final int copyIndex;
    ParkourTagMatch match;
    private ChampionshipTeam matchWinner;
    private final Map<UUID, Location> prepareSpawns = new HashMap<>();

    private void prepareTeam(ChampionshipTeam team, Location anchor) {
        var members = team.getMembers().stream().filter(this::contains).toList();
        var positions =
                SpawnScatterUtil.compact(
                        anchor, members, slot.captureGameGeneration(), this::inside);
        prepareSpawns.putAll(positions);
        for (Player player : team.getOnlinePlayers()) {
            var at = positions.get(player.getUniqueId());
            if (at != null)
                respawns.restore(
                        player, () -> player.teleport(at.clone()), GameMode.ADVENTURE, () -> {});
        }
    }

    boolean parkourTagGlowsActive;

    private final ParkourTagEvents bindings = new ParkourTagEvents(this);

    @Override
    protected void onOpen() {
        bindings.open(events);
    }

    public ParkourTagSession(SessionContext<ParkourTagConfig> request) {
        super(request);
        copyIndex = slot.getCopyIndex();
    }

    @Override
    protected void onWorldsReady() {
        var geometry = configuredGeometry();
        if (config.getTimer() <= 0
                || copyIndex >= config.getCopyCount()
                || geometry.getRightPrepareSpot() == null
                || geometry.getLeftPrepareSpot() == null
                || geometry.getSpectatorSpawn() == null
                || geometry.getLeftZone().getChaserSpawn() == null
                || geometry.getRightZone().getChaserSpawn() == null
                || geometry.getRightChaserButton() == null
                || geometry.getLeftChaserButton() == null
                || geometry.getLeftZone().getEscapeeSpawns().isEmpty()
                || geometry.getRightZone().getEscapeeSpawns().isEmpty()) {
            slot.log(
                    Level.WARNING,
                    MessageConfig.logText("logs.games.ParkourTag.session.start-tag"),
                    MessageConfig.logText("logs.games.ParkourTag.session.incomplete-map"));
            throw new IllegalArgumentException("Invalid arena geometry");
        }
        var rotation =
                slot.roundHistory(
                        ParkourTagRotation.class,
                        () ->
                                new ParkourTagRotation(
                                        config.games().parkourTag().rules().maxChaserTimes()));
        if (slot.isFormalEventRun()) {
            var plan = plugin.getScheduleManager().selection(GameTypeEnum.ParkourTag);
            int count = plan.roster().teams().size();
            int rounds = plan.rounds().size();
            // When capped, a team may play all nine rounds.
            int active = rounds - (count % 2 == 1 && count == rounds ? 1 : 0);
            rotation.configure(rightTeam(), active);
            rotation.configure(leftTeam(), active);
        }
        match = new ParkourTagMatch(copyIndex, rightTeam(), leftTeam(), geometry, rotation);
        matchWinner = null;
    }

    private ParkourTagGeometry configuredGeometry() {
        return configuredGeometry(copyIndex);
    }

    private ParkourTagGeometry configuredGeometry(int index) {
        return new ReplicatedSpatialLayout<>(
                        ParkourTagGeometry.from(config),
                        config.getCopyGrid(),
                        config.getCopyCount())
                .geometry(index);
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

    @Override
    public boolean providesLocatorBar() {
        return stage() == GameStageEnum.PROGRESS && match != null;
    }

    @Override
    public int locatorArenaOf(UUID id) {
        if (!providesLocatorBar() || !contains(id)) return -1;
        if (id.equals(match.getRightAreaChaser())) return 1;
        if (id.equals(match.getLeftAreaChaser())) return 0;
        if (rightTeam().getMembers().contains(id)) return 0;
        if (leftTeam().getMembers().contains(id)) return 1;
        return -1;
    }

    @Override
    public boolean inside(Location at) {
        return at != null
                && at.getWorld() != null
                && at.getWorld().getName().equals(slot.getWorldName())
                && match != null
                && match.getGeometry().contains(at);
    }

    private int elapsed() {
        return config.getTimer() - slot.getTimer();
    }

    @Override
    public void resetArena() {
        glows().clearParkourTagGlows();
        cleanDroppedItems();
        match = null;
        matchWinner = null;
    }

    @Override
    protected void onClose() {
        glows().clearParkourTagGlows();
    }

    /**
     * Teams choose their chasers at their preparation spots for 20 seconds before cage assignment.
     */
    @Override
    public void prepareBout(int index) {
        bindings.preparation(phaseEvents(GameStageEnum.PREPARATION));

        recovery.resetParticipants();
        if (match != null) {
            prepareSpawns.clear();
            prepareTeam(match.getRight(), match.getRightPrepareSpot());
            prepareTeam(match.getLeft(), match.getLeftPrepareSpot());
        }

        audience.preparation(
                ParkourTagMessages.PARKOUR_TAG_START_PREPARATION,
                ParkourTagMessages.PARKOUR_TAG_START_PREPARATION_TITLE,
                ParkourTagMessages.PARKOUR_TAG_START_PREPARATION_SUBTITLE);
        if (match != null) {
            for (Player player : match.getRight().getOnlinePlayers()) remindChaserSelection(player);
            for (Player player : match.getLeft().getOnlinePlayers()) remindChaserSelection(player);
        }

        roundClock().start(20, audience::preparationCountdown, this::startGameProgress);
    }

    protected void startGameProgress() {
        if (match != null) {
            try {
                assignChasers(match);
            } catch (IllegalStateException failure) {
                slot.failCurrentRun(failure);
                return;
            }
            spawnMatch(match);
        }

        recovery.resetParticipants();

        if (match != null) {
            giveItemToMatch(match);
            announceCageRoles(match);
        }

        startFinalCountdown(
                5,
                ParkourTagMessages.PARKOUR_TAG_GAME_START_SOON_TITLE,
                ParkourTagMessages.PARKOUR_TAG_GAME_START_TITLE,
                ParkourTagMessages.PARKOUR_TAG_GAME_START_SUBTITLE,
                this::beginGameProgress);
    }

    private void announceCageRoles(ParkourTagMatch match) {
        String chaserHint = MessageConfig.codeText("games.ParkourTag.role-chaser-sub");
        String escapeeHint = MessageConfig.codeText("games.ParkourTag.role-escapee-sub");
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
        bindings.progress(phaseEvents(GameStageEnum.PROGRESS));
        if (match != null) {
            match.reconcileRunners(id -> Bukkit.getPlayer(id) != null && isGameplayParticipant(id));
            for (var caught : match.updateTeamSurviveTimes(0)) {
                var chaser =
                        caught.equals(match.getRight())
                                ? match.getLeftAreaChaser()
                                : match.getRightAreaChaser();
                creditClear(match, chaser, 0);
                var player = Bukkit.getPlayer(chaser);
                if (player != null)
                    CoreMessages.sendActionBar(
                            player, MessageConfig.codeText("games.ParkourTag.empty-cage"));
            }
            if (match.cleared()) {
                finishBout();
                return;
            }
        }
        roundClock()
                .start(
                        config.getTimer(),
                        seconds -> {
                            String chasers =
                                    match == null
                                            ? "-"
                                            : formatChaserName(match.getRightAreaChaser())
                                                    + " / "
                                                    + formatChaserName(match.getLeftAreaChaser());
                            timerBar.show(
                                    MessageConfig.codeText(
                                            "games.ParkourTag.chaser-suffix",
                                            ParkourTagMessages.PARKOUR_TAG_ACTION_BAR_COUNT_DOWN
                                                    .replace(
                                                            "%time%",
                                                            CoreMessages.bossBarTime(seconds)),
                                            chasers),
                                    seconds,
                                    config.getTimer());
                        },
                        () -> {
                            if (match != null) updateAndAnnounce(match);
                            finishBout();
                        });
    }

    private String formatChaserName(UUID uuid) {
        return uuid == null
                ? MessageConfig.codeText("games.ParkourTag.chaser-pending")
                : CoreMessages.formatPlayerNameOnly(plugin.getPlayerManager().getPlayerName(uuid));
    }

    private void assignChasers(ParkourTagMatch match) {
        UUID requestedRight = match.getRightAreaChaser();
        UUID requestedLeft = match.getLeftAreaChaser();
        match.assignChasers(
                participants().stream()
                        .filter(this::isGameplayParticipant)
                        .filter(id -> Bukkit.getPlayer(id) != null)
                        .collect(Collectors.toUnmodifiableSet()));
        if (!match.getRightAreaChaser().equals(requestedRight))
            announceChaser(match.getRight(), match.getRightAreaChaser());
        if (!match.getLeftAreaChaser().equals(requestedLeft))
            announceChaser(match.getLeft(), match.getLeftAreaChaser());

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
    protected void beforeSettlement() {
        roundClock().cancel();

        // A forced stop can happen during preparation or the final countdown, before
        // chasers have been assigned.  That is not a played match and must not score.
        if (match != null
                && stage() == GameStageEnum.PROGRESS
                && match.getRightAreaChaser() != null
                && match.getLeftAreaChaser() != null) calculatePoints(match);

        glows().clearParkourTagGlows();
        recovery.clearInventories();
    }

    @Override
    protected void publishResult() {
        audience.end(
                ParkourTagMessages.PARKOUR_TAG_GAME_END_TITLE,
                ParkourTagMessages.PARKOUR_TAG_GAME_END_SUBTITLE);
    }

    /**
     * Settles one match's points (survivors, chaser clears, longest-survival bonus) and announces
     * them.
     */
    private void calculatePoints(ParkourTagMatch match) {
        var scoring = config.games().parkourTag().scoring();
        ChampionshipTeam right = match.getRight();
        ChampionshipTeam left = match.getLeft();

        int rightTeamSurvivor = match.survivors(match.getRightTeamEscapees());
        int leftTeamSurvivor = match.survivors(match.getLeftTeamEscapees());
        if (match.getRightTeamSurviveTime() == -1) match.setRightTeamSurviveTime(config.getTimer());
        if (match.getLeftTeamSurviveTime() == -1) match.setLeftTeamSurviveTime(config.getTimer());

        if (rightTeamSurvivor > 0) {
            addPlayerPointsToTeamEscapees(match, right, scoring.surviveBonus());
        } else {
            creditClear(match, match.getLeftAreaChaser(), match.getRightTeamSurviveTime());
        }
        if (leftTeamSurvivor > 0) {
            addPlayerPointsToTeamEscapees(match, left, scoring.surviveBonus());
        } else {
            creditClear(match, match.getRightAreaChaser(), match.getLeftTeamSurviveTime());
        }

        for (UUID uuid : match.getRightTeamEscapees())
            match.getPlayerSurviveTimes().putIfAbsent(uuid, config.getTimer());
        for (UUID uuid : match.getLeftTeamEscapees())
            match.getPlayerSurviveTimes().putIfAbsent(uuid, config.getTimer());

        for (Map.Entry<UUID, Integer> entry : match.getPlayerSurviveTimes().entrySet()) {
            addPlayerPoints(
                    entry.getKey(),
                    entry.getValue()
                            / scoring.survivalIntervalSeconds()
                            * scoring.survivalStepPoints());
        }

        if (match.getRightTeamSurviveTime() > match.getLeftTeamSurviveTime()) {
            matchWinner = right;
            slot.addPlayerPointsToAllTeamMembers(right, scoring.fasterCaptureTeamBonus());
        } else if (match.getRightTeamSurviveTime() < match.getLeftTeamSurviveTime()) {
            matchWinner = left;
            slot.addPlayerPointsToAllTeamMembers(left, scoring.fasterCaptureTeamBonus());
        } else {
            matchWinner = null;
        }

        String message =
                ParkourTagMessages.PARKOUR_TAG_SHOW_POINTS
                        .replace("%team%", right.getColoredName())
                        .replace(
                                "%team_points%", LegacyText.formatPoints(slot.getTeamPoints(right)))
                        .replace("%rival%", left.getColoredName())
                        .replace(
                                "%rival_points%",
                                LegacyText.formatPoints(slot.getTeamPoints(left)));
        right.sendMessageToAll(message);
        left.sendMessageToAll(message);
        audience.spectatorMessage(message);
    }

    /** Winner of the most recently settled match; {@code null} means a draw or no result. */
    @Nullable
    @Override
    public ChampionshipTeam getMatchWinner() {
        return matchWinner;
    }

    private void creditClear(ParkourTagMatch match, UUID chaser, int survival) {
        int points =
                match.clearPoints(
                        chaser,
                        survival,
                        config.getTimer(),
                        config.games().parkourTag().scoring().catchBasePoints());
        if (points > 0) addPlayerPoints(chaser, points);
    }

    private void addPlayerPointsToTeamEscapees(
            ParkourTagMatch match, ChampionshipTeam team, int points) {
        for (UUID id :
                team.equals(match.getRight())
                        ? match.getRightTeamEscapees()
                        : match.getLeftTeamEscapees()) addPlayerPoints(id, points);
    }

    void giveItemToPlayer(Player player) {
        boolean chaser = isChaser(player);
        if (chaser && match.getSpentFeathers().contains(player.getUniqueId())) {
            player.getInventory().setItem(0, null);
            return;
        }
        ItemStack item = new ItemStack(chaser ? Material.FEATHER : Material.ENDER_EYE);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(
                    LegacyText.component(
                                    chaser
                                            ? ParkourTagMessages.PARKOUR_TAG_KITS_FEATHER
                                            : ParkourTagMessages.PARKOUR_TAG_KITS_ENDER_EYE)
                            .decoration(TextDecoration.ITALIC, false));
            item.setItemMeta(meta);
        }
        player.getInventory().setItem(0, item);
    }

    private void giveItemToMatch(ParkourTagMatch match) {
        for (UUID id : participants()) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) giveItemToPlayer(player);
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
        glows().syncAllParkourTagGlows();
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
        if (stage() != GameStageEnum.PREPARATION
                || slot.isIntroductionPhase()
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
        // Pressing again changes nothing, so it must not announce the same chaser twice.
        if (uuid.equals(
                team.equals(match.getRight())
                        ? match.getRightAreaChaser()
                        : match.getLeftAreaChaser())) return;
        player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.35F, 1.3F);
        String message =
                chaserAnnouncement(CoreMessages.formatPlayerName(plugin, player), remaining - 1);
        if (team.equals(match.getRight())) {
            match.setRightAreaChaser(uuid);
            match.getRight().sendMessageToAll(message);
        } else if (team.equals(match.getLeft())) {
            match.setLeftAreaChaser(uuid);
            match.getLeft().sendMessageToAll(message);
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
        if (stage() != GameStageEnum.PROGRESS || !isGameplayParticipant(player)) return;
        ParkourTagMatch match = matchOf(player);
        if (match == null) return;
        ChampionshipTeam team = plugin.getTeamManager().getTeamByPlayer(player);
        if (team == null) return;
        long nowTick = ServerTickClock.currentTick();
        if (!match.getRotation().reveal(team, nowTick)) {
            long cdSeconds = match.getRotation().revealCooldownSeconds(team, nowTick);
            CoreMessages.sendActionBar(
                    player,
                    MessageConfig.codeText(
                            "games.ParkourTag.ender-eye-cd", Math.max(1L, cdSeconds)));
            player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.5F, 0.8F);
            return;
        }

        Player chaser = null;
        if (team.equals(match.getRight())) {
            chaser = match.getLeftAreaChaserPlayer();
            showEnderEye(match.getLeftAreaEscapees());
        } else if (team.equals(match.getLeft())) {
            chaser = match.getRightAreaChaserPlayer();
            showEnderEye(match.getRightAreaEscapees());
        }
        if (chaser != null) glows().revealChaser(chaser);
    }

    /** Caught escapees already watch the round, so the shared use no longer concerns them. */
    void showEnderEye(List<Player> escapees) {
        for (Player escapee : escapees) {
            if (!isGameplayParticipant(escapee)) continue;
            CoreMessages.sendActionBar(escapee, ParkourTagMessages.PARKOUR_TAG_KITS_USE_ENDER_EYE);
            escapee.setCooldown(Material.ENDER_EYE, 200);
            escapee.playSound(escapee.getLocation(), Sound.ENTITY_ENDER_EYE_LAUNCH, 0.4F, 1.15F);
        }
    }

    /** Resolves player-vs-player damage. Returns true if the event should be cancelled. */
    public boolean handleChaserDamage(@NotNull Player victim, @NotNull Player assailant) {
        if (stage() != GameStageEnum.PROGRESS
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
                new NearbyParticles(loc).emit(Particle.CRIT, 1, 10, .4, .6, .4, .05);
            }
            CoreMessages.pushToast(
                    victim,
                    "caught",
                    LegacyText.component(
                            MessageConfig.codeText(
                                    "games.common.elimination.caught-sub",
                                    CoreMessages.formatPlayerName(plugin, assailant))));
            respawns.deferSideline(victim, SidelineReason.ELIMINATED, spectatorSpawn(), false);
            CoreMessages.killCue(assailant);
            addPlayerPoints(
                    assailant.getUniqueId(), config.games().parkourTag().scoring().tagKill());

            String message =
                    ParkourTagMessages.PARKOUR_TAG_CATCH_PLAYER
                            .replace("%player%", CoreMessages.formatPlayerName(plugin, victim))
                            .replace("%chaser%", CoreMessages.formatPlayerName(plugin, assailant));
            sendMessageToChaserArea(match, assailant.getUniqueId(), message);

            updateAndAnnounce(match, true);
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
        updateAndAnnounce(match, false);
    }

    private void updateAndAnnounce(ParkourTagMatch match, boolean tagged) {
        for (ChampionshipTeam caught : match.updateTeamSurviveTimes(elapsed())) {
            String message =
                    ParkourTagMessages.PARKOUR_TAG_WHOLE_TEAM_WAS_KILLED.replace(
                            "%team%", caught.getColoredName());
            // A team's escapees play in the OPPOSITE cage, so announce there.
            if (caught.equals(match.getRight())) sendMessageToLeftArea(match, message);
            else sendMessageToRightArea(match, message);
            if (!tagged) continue;
            var survivors =
                    match.mirrorSurvivors(caught).stream()
                            .filter(this::isGameplayParticipant)
                            .map(Bukkit::getPlayer)
                            .filter(java.util.Objects::nonNull)
                            .toList();
            if (survivors.isEmpty()) continue;
            int court = caught.equals(match.getRight()) ? 1 : 0;
            var pill =
                    LegacyText.component(MessageConfig.codeText("games.ParkourTag.mirror-clear"));
            java.util.function.Consumer<Player> send =
                    player -> {
                        CoreMessages.pushToast(player, "mirror-clear", pill);
                        player.playSound(
                                player.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, .26f, 1.26f);
                    };
            survivors.forEach(send);
            forFocused(focus -> focus.arena() == court, send);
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
        audience.spectatorMessage(message);
    }

    private void sendMessageToLeftArea(ParkourTagMatch match, String message) {
        for (Player player : match.getLeftAreaEscapees()) player.sendMessage(message);
        Player chaser = match.getLeftAreaChaserPlayer();
        if (chaser != null) chaser.sendMessage(message);
        audience.spectatorMessage(message);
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

    private void cleanDroppedItems() {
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
    public boolean allowsSpectator(@NotNull Location location) {
        if (location.getWorld() == null
                || !location.getWorld().getName().equals(slot.getWorldName())) return false;
        for (int index = 0; index < config.getCopyCount(); index++) {
            if (configuredGeometry(index).contains(location)) return true;
        }
        return false;
    }

    @Override
    public void handlePlayerDeath(@NotNull PlayerDeathEvent event) {
        Player player = event.getEntity();
        if (slot.notAreaPlayer(player)) return;
        event.setKeepInventory(true);
        event.getDrops().clear();
        event.setDroppedExp(0);
        if (stage() == GameStageEnum.PROGRESS && !isChaser(player)) handleEscapeeQuit(player);
        slot.scheduleParticipantRespawn(player, () -> handlePlayerJoin(player));
    }

    @Override
    public void handlePlayerQuit(@NotNull PlayerQuitEvent event) {
        Player player = event.getPlayer();
        if (slot.notAreaPlayer(player)) return;

        // Remove the departing entity id immediately; Bukkit may reuse it before this round is
        // reset.
        if (match != null) glows().clearGlowTarget(player, glows().allGlowViewers(match));

        if (stage() != GameStageEnum.PROGRESS) return;
        if (!isChaser(player)
                && match != null
                && !match.getPlayerSurviveTimes().containsKey(player.getUniqueId())) {
            audience.message(
                    ParkourTagMessages.PARKOUR_TAG_PLAYER_LEAVE.replace(
                            "%player%", CoreMessages.formatPlayerName(plugin, player)));
            handleEscapeeQuit(player);
        }
    }

    @Override
    public void handlePlayerJoin(@NotNull Player player) {
        if (slot.notAreaPlayer(player)) return;

        // Recreate target/viewer entity-id relationships after the reconnecting client has spawned.
        if (parkourTagGlowsActive)
            slot.scheduleParticipantRecovery(player, this::syncAllParkourTagGlows, 2L);

        if (stage() == GameStageEnum.PREPARATION) {
            teleportPlayerToPrepareSpotLocation(player);
            if (match != null) remindChaserSelection(player);
            return;
        }

        if (stage() == GameStageEnum.COUNTDOWN && match != null) {
            Location spawn = match.cageSpawn(player.getUniqueId());
            if (spawn != null) player.teleport(spawn);
            player.setGameMode(GameMode.ADVENTURE);
            giveItemToPlayer(player);
            return;
        }
        if (stage() == GameStageEnum.PROGRESS && isChaser(player)) {
            player.teleport(
                    player.getUniqueId().equals(match.getRightAreaChaser())
                            ? match.getRightAreaChaserSpawn()
                            : match.getLeftAreaChaserSpawn());
            player.setGameMode(GameMode.ADVENTURE);
            giveItemToPlayer(player);
            return;
        }

        if (stage() == GameStageEnum.END) {
            player.teleport(spectatorSpawn());
            player.setGameMode(GameMode.ADVENTURE);
            return;
        }
        if (stage() == GameStageEnum.PROGRESS
                && match != null
                && match.recordElimination(player.getUniqueId(), 0)) {
            updateAndAnnounce(match);
            if (match.cleared()) {
                finishBout();
                return;
            }
        }
        respawns.sideline(
                player,
                stage() == GameStageEnum.PROGRESS
                        ? SidelineReason.ELIMINATED
                        : SidelineReason.WAITING,
                spectatorSpawn());
    }

    @Override
    public void showSpectatorOverlay(@NotNull Player player) {
        roundTasks()
                .later(
                        stage(),
                        1L,
                        () -> {
                            if (player.isOnline()
                                    && Bukkit.getPlayer(player.getUniqueId()) == player
                                    && slot.isSpectator(player)) glows().syncGlowForViewer(player);
                        });
    }

    @Override
    public void clearSpectatorOverlay(@NotNull Player player) {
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
    }

    private void teleportPlayerToPrepareSpotLocation(Player player) {
        if (slot.isIntroductionPhase()) {
            player.teleport(slot.getPreparationTeleportLocation(spectatorSpawn()));
            return;
        }
        ParkourTagMatch current = matchOf(player);
        if (current != null) {
            Location target =
                    current.getRight().getMembers().contains(player.getUniqueId())
                            ? current.getRightPrepareSpot()
                            : current.getLeftPrepareSpot();
            if (target != null) {
                player.teleport(prepareSpawns.getOrDefault(player.getUniqueId(), target).clone());
                player.setGameMode(GameMode.ADVENTURE);
                return;
            }
        }
        if (stage() == GameStageEnum.END) {
            player.teleport(spectatorSpawn());
            player.setGameMode(GameMode.ADVENTURE);
            return;
        }
        respawns.sideline(player, SidelineReason.WAITING, spectatorSpawn());
    }

    @Override
    public String spectatorDisplayName(String area, String token) {
        return GameMessages.SPECTATOR_DISPLAY_COPY
                .replace("%area%", area)
                .replace("%token%", token);
    }

    @Override
    public void contributeSidebar(SidebarContribution sidebar) {
        ParkourTagSidebar.contribute(this, sidebar);
    }

    public static DualTrackPairedVenue venue(ParkourTagConfig config, int index) {
        var geometry = ParkourTagGeometry.from(config);
        return new DualTrackPairedVenue(
                track(
                        config,
                        geometry.getLeftZone(),
                        geometry.getLeftPrepareSpot(),
                        geometry.getLeftChaserButton()),
                track(
                        config,
                        geometry.getRightZone(),
                        geometry.getRightPrepareSpot(),
                        geometry.getRightChaserButton()),
                config.getCopyGrid(),
                index);
    }

    private static SingleArenaVenue track(
            ParkourTagConfig config,
            ParkourTagGeometry.ChaseZone zone,
            Location prepare,
            Location button) {
        List<Location> spawns = new ArrayList<>(zone.getEscapeeSpawns());
        spawns.add(zone.getChaserSpawn());
        spawns.add(prepare);
        spawns.add(button);
        return new SingleArenaVenue(
                spawns,
                config.getSpectatorSpawnPoint(),
                at ->
                        at.getWorld() != null
                                && at.getWorld().getName().equals(config.runtimeWorldName())
                                && zone.contains(at));
    }

    @Override
    public int focusArena(UUID id) {
        return locatorArenaOf(id);
    }

    @Override
    public boolean focusContains(int index, Location at) {
        return match != null && (index == 0 ? match.isInLeftArea(at) : match.isInRightArea(at));
    }

    @Override
    public java.util.Map<Integer, Location> focusLocations() {
        if (match == null) return java.util.Map.of();
        var result = new java.util.LinkedHashMap<Integer, Location>();
        result.put(0, match.getLeftAreaEscapeeSpawns().getFirst());
        result.put(1, match.getRightAreaEscapeeSpawns().getFirst());
        return result;
    }
}
