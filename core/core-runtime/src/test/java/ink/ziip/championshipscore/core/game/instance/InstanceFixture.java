package ink.ziip.championshipscore.core.game.instance;

import static ink.ziip.championshipscore.support.TestObjects.set;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.manager.ScopedEventRouter;
import ink.ziip.championshipscore.core.game.session.*;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.spi.game.GameRunMode;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import java.util.*;
import java.util.ArrayList;

/** Instance fields used by constructor-free game doubles. */
public final class InstanceFixture {
    private InstanceFixture() {}

    public static void initialize(SlotLifecycle<?> area) throws ReflectiveOperationException {
        set(area, "run", new GameRun(area, GameRunMode.GAME));
        set(area, "recovery", new ParticipantRecovery(area));
        set(area, "audience", new GameAudience(area));
        set(area, "preload", new GamePreload(area));
        set(area, "timerBar", new GameTimerBar(area));
    }

    public static Object preparation(SlotLifecycle<?> area) throws ReflectiveOperationException {
        return ((GameRun)
                        ink.ziip.championshipscore.support.TestObjects.field(area.getClass(), "run")
                                .get(area))
                .preparation;
    }

    public static boolean introductionEnabled(SlotLifecycle<?> area)
            throws ReflectiveOperationException {
        var preparation = preparation(area);
        return ink.ziip.championshipscore.support.TestObjects.field(
                        preparation.getClass(), "introductionEnabled")
                .getBoolean(preparation);
    }

    public static void silenceTimer(SlotLifecycle<?> area) throws ReflectiveOperationException {
        set(
                area,
                "timerBar",
                new GameTimerBar(area) {
                    @Override
                    public void show(String title, int remaining, int duration) {}
                });
    }

    public static void remaining(SlotLifecycle<?> area, int seconds)
            throws ReflectiveOperationException {
        set(area.roundClock(), "remaining", seconds);
    }

    public static void award(SlotLifecycle<?> area, java.util.UUID player, double points) {
        try {
            var run =
                    (GameRun)
                            ink.ziip.championshipscore.support.TestObjects.field(
                                            area.getClass(), "run")
                                    .get(area);
            run.scores.award(player, points);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    public static void enableReset(SlotLifecycle<?> area) throws ReflectiveOperationException {
        set(area, "mapLifecycle", new GameMapLifecycle(area));
        set(
                area,
                "countdownBlockDisappearance",
                new CountdownBlockDisappearance(area.plugin, area));
        set(area, "gamePlayers", new ArrayList<>());
        set(area, "gameTeams", new ArrayList<>());
    }

    public static void enablePairedReset(SlotLifecycle<?> area)
            throws ReflectiveOperationException {
        set(area, "mapLifecycle", new GameMapLifecycle(area));
        set(
                area,
                "countdownBlockDisappearance",
                new CountdownBlockDisappearance(area.plugin, area));
        set(area, "timerBar", new GameTimerBar(area));
    }

    public static void beginSettlement(SlotLifecycle<?> area) {
        area.beginPostGameSettlement();
    }

    public static void restoreMode(SlotLifecycle<?> area, org.bukkit.GameMode mode) {
        area.recovery().setMode(mode);
    }

    public static java.util.Set<java.util.UUID> viewers(SlotLifecycle<?> area) {
        return area.audience().viewers();
    }

    public static <C extends BaseGameConfig> SessionContext<C> request(
            ArenaSlot<C> slot, List<ChampionshipTeam> teams, List<UUID> roster)
            throws ReflectiveOperationException {
        var manager = slot.plugin().getGameManager();
        if (manager.getEventRouter() == null)
            set(manager, "eventRouter", new ScopedEventRouter(slot.plugin(), manager.presence()));
        return new SessionContext<>(
                slot,
                slot.getGameConfig(),
                slot.getExecutionContext(),
                teams,
                roster,
                List.of(),
                false);
    }

    public static void bind(MatchSession<?> session, GameStageEnum phase)
            throws ReflectiveOperationException {
        set(session.slot(), "activeSession", session);
        stage(session.slot(), phase);
    }

    public static void stage(ArenaSlot<?> slot, GameStageEnum phase) {
        var graph = slot.sessionResources().phases();
        graph.reset();
        graph.transitionTo(phase);
    }

    public static void silenceParticipants(SlotLifecycle<?> slot)
            throws ReflectiveOperationException {
        set(
                slot,
                "recovery",
                new ParticipantRecovery(slot) {
                    @Override
                    public void setMode(org.bukkit.GameMode mode) {}

                    @Override
                    public void resetParticipants() {}
                });
    }
}
