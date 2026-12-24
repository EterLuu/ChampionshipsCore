package ink.ziip.championshipscore.games.riptiderush.runtime;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.venue.ProceduralCourseVenue;
import ink.ziip.championshipscore.core.game.venue.SingleArenaVenue;
import ink.ziip.championshipscore.core.world.ArenaLease;
import ink.ziip.championshipscore.games.registry.GameModule;
import ink.ziip.championshipscore.games.riptiderush.RiptideRushManager;
import ink.ziip.championshipscore.games.riptiderush.config.RiptideRushConfig;
import ink.ziip.championshipscore.spi.game.GameExecutionContext;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.game.RoundPreparer;
import ink.ziip.championshipscore.spi.world.MapTemplateId;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

public final class RiptideRushSlot extends ArenaSlot<RiptideRushConfig> implements RoundPreparer {
    public RiptideRushSlot(RuntimePlugin plugin, RiptideRushConfig config) {
        super(
                plugin,
                GameTypeEnum.RiptideRush,
                config,
                0,
                c -> new ProceduralCourseVenue(List.of(SingleArenaVenue.from(c))),
                RiptideRushSession::new);
    }

    private CourseReservation upcomingCourse;

    @Override
    public boolean hasPendingPreparation() {
        return upcomingCourse != null;
    }

    @Override
    public boolean mayStart(@NotNull GameExecutionContext context) {
        return upcomingCourse == null || upcomingCourse.readyFor(context);
    }

    /** The schedule holds this exact reservation until admission or cancellation. */
    public final class CourseReservation
            implements AutoCloseable, ink.ziip.championshipscore.spi.game.RoundReservation {
        private final GameExecutionContext owner;
        private final RiptideCourseBuild build = new RiptideCourseBuild(RiptideRushSlot.this);
        private final CompletableFuture<Boolean> ready = new CompletableFuture<>();

        CourseReservation(GameExecutionContext owner) {
            if (!owner.formalEvent() || owner.ownerSessionId() == null)
                throw new IllegalArgumentException("A scheduled round is required");
            this.owner = owner;
        }

        public CompletionStage<Boolean> readiness() {
            return ready.minimalCompletionStage();
        }

        boolean readyFor(GameExecutionContext context) {
            return owner.equals(context)
                    && !ready.isCompletedExceptionally()
                    && Boolean.TRUE.equals(ready.getNow(false));
        }

        @Override
        public void close() {
            if (upcomingCourse != this) return;
            upcomingCourse = null;
            try {
                build.close();
            } finally {
                ready.complete(false);
            }
        }
    }

    public @Nullable CourseReservation prepareUpcomingEventRound(GameExecutionContext owner) {
        if (isDisposed()
                || !canSaveMap()
                || !owner.equals(plugin.getScheduleManager().formalRound(GameTypeEnum.RiptideRush))
                || !plugin.getPrepareSessionManager()
                        .canStart(GameTypeEnum.RiptideRush, getGameConfig().getConfigName()))
            return null;
        var mount = plugin.getScheduleManager().matchWorld(this, owner);
        var courseConfig =
                mount == null
                        ? getGameConfig()
                        : (RiptideRushConfig)
                                mount.project(mapDefinition(), templateId(), owner.roundNumber());
        var reservation = new CourseReservation(owner);
        upcomingCourse = reservation;
        reservation
                .build
                .generate(
                        courseConfig,
                        () ->
                                upcomingCourse == reservation
                                        && getGameStageEnum() == GameStageEnum.WAITING)
                .whenComplete(
                        (complete, failure) -> {
                            if (upcomingCourse != reservation) return;
                            if (failure == null) reservation.ready.complete(complete);
                            else reservation.ready.completeExceptionally(failure);
                        });
        return reservation;
    }

    private String lessonName;
    private RiptideIntroductionSession embedded;

    @Override
    public List<MapTemplateId> formalAuxiliaryTemplates() {
        var manager = plugin.getGameManager().manager(GameModule.RIPTIDE_RUSH);
        return manager != null && manager.lessonEnabled()
                ? List.of(RiptideRushManager.INTRODUCTION)
                : List.of();
    }

    RiptideIntroductionSession lesson() {
        return isFormalEventRun()
                ? embedded
                : plugin.getGameManager().manager(GameModule.RIPTIDE_RUSH).getIntroductionArena();
    }

    @Override
    protected CompletableFuture<Void> auxiliaryReadiness() {
        return embedded == null ? super.auxiliaryReadiness() : embedded.readiness();
    }

    @Override
    protected ArenaLease acquireAuxiliaryWorlds() {
        if (!introductionRequested()) return ArenaLease.empty();
        var manager = plugin.getGameManager().manager(GameModule.RIPTIDE_RUSH);
        if (isFormalEventRun() && manager != null && manager.lessonEnabled()) {
            var match =
                    java.util.Objects.requireNonNull(
                            plugin.getScheduleManager().matchWorld(this, getExecutionContext()),
                            "Formal Riptide requires a published race and lesson");
            var cell = match.auxiliaryOrigin(RiptideRushManager.INTRODUCTION);
            var mounted =
                    java.util.Objects.requireNonNull(plugin.getServer().getWorld(getWorldName()));
            embedded = manager.embeddedLesson();
            embedded.bind(mounted, cell);
            return ArenaLease.empty();
        }
        return manager == null
                ? ArenaLease.empty()
                : manager.acquireLesson(name -> lessonName = name);
    }

    @Override
    protected void onWorldReleased() {
        lessonName = null;
        if (embedded != null) {
            embedded.close();
            embedded = null;
        }
    }

    @Override
    public java.util.Set<String> eventWorlds() {
        var manager = plugin.getGameManager().manager(GameModule.RIPTIDE_RUSH);
        String lesson = lessonName;
        if (lesson == null
                && manager != null
                && manager.lessonEnabled()
                && !manager.publishedLesson()) lesson = "riptide_introduction";
        return lesson != null && !lesson.equals(getWorldName())
                ? java.util.Set.of(getWorldName(), lesson)
                : super.eventWorlds();
    }

    @Override
    public java.util.concurrent.CompletableFuture<Boolean> abortAndReset() {
        if (!Bukkit.isPrimaryThread()) return super.abortAndReset();
        if (upcomingCourse != null
                && !isFormalEventRun()
                && upcomingCourse.owner.equals(
                        plugin.getScheduleManager().formalRound(GameTypeEnum.RiptideRush)))
            plugin.getScheduleManager().endGameSchedule(GameTypeEnum.RiptideRush);
        return super.abortAndReset();
    }

    @Override
    public Location getAdminTeleportLocation() {
        Location start = getGameConfig().getStartPoint();
        return start == null ? getSpectatorSpawnLocation() : start;
    }

    /**
     * Transfer the reservation to the admitted session. Late schedule cancellation cannot close it.
     */
    RiptideCourseBuild takeCourse() {
        if (upcomingCourse == null) return new RiptideCourseBuild(this);
        if (!upcomingCourse.readyFor(getExecutionContext()))
            throw new IllegalStateException("Riptide course belongs to another round");
        var build = upcomingCourse.build;
        upcomingCourse = null;
        return build;
    }

    @Override
    protected void onParticipantCleared(Player player) {
        if (activeSession() instanceof RiptideRushSession session)
            session.restoreSpawnCollision(player.getUniqueId());
    }

    @Override
    public void dispose() {
        try {
            super.dispose();
        } finally {
            if (upcomingCourse != null) upcomingCourse.close();
        }
    }

    Location waitingSpawn() {
        return super.resolveIntroductionSpawnPoint();
    }
}
