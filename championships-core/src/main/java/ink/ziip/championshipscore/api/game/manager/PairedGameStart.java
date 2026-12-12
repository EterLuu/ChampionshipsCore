package ink.ziip.championshipscore.api.game.manager;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.api.game.instance.paired.BasePairedGameInstance;
import ink.ziip.championshipscore.api.game.laserbox.runtime.LaserBoxArea;
import ink.ziip.championshipscore.api.game.model.GameRunMode;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.game.start.ArenaSelection;
import ink.ziip.championshipscore.api.game.start.StartReadiness;
import ink.ziip.championshipscore.api.schedule.model.TwoVTwoVector;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.concurrent.CompletableFuture;

/** Batch start orchestration; registrations continue to belong to GameManager. */
final class PairedGameStart {
    interface Slot {
        void arm(CompletableFuture<Void> gate);

        boolean start();

        void claim();

        void rollback();

        CompletableFuture<Void> ready();

        boolean awaiting(CompletableFuture<Void> gate);
    }

    private final ChampionshipsCore plugin;
    private final GameManager manager;

    PairedGameStart(ChampionshipsCore plugin, GameManager manager) {
        this.plugin = plugin;
        this.manager = manager;
    }

    /** All acquired slots are released even if an earlier rollback itself fails. */
    static boolean execute(List<Slot> slots, java.util.function.Consumer<Runnable> dispatch) {
        CompletableFuture<Void> gate = new CompletableFuture<>();
        List<Slot> armed = new ArrayList<>();
        List<Slot> attempted = new ArrayList<>();
        try {
            for (Slot slot : slots) {
                armed.add(slot);
                slot.arm(gate);
            }
            for (Slot slot : slots) {
                attempted.add(slot);
                if (!slot.start()) {
                    RuntimeException cleanup = rollback(attempted, armed, gate, null);
                    if (cleanup != null) throw cleanup;
                    return false;
                }
                slot.claim();
            }
            awaitPreloads(slots, gate, dispatch);
            return true;
        } catch (RuntimeException failure) {
            throw rollback(attempted, armed, gate, failure);
        }
    }

    /**
     * Fail fast even when another copy has not finished loading. Only the server thread can confirm
     * that every reservation still belongs to this batch.
     */
    private static void awaitPreloads(
            List<Slot> slots,
            CompletableFuture<Void> gate,
            java.util.function.Consumer<Runnable> dispatch) {
        StartReadiness.all(slots.stream().map(Slot::ready).toList())
                .thenRunAsync(
                        () -> {
                            if (slots.stream().allMatch(member -> member.awaiting(gate)))
                                gate.complete(null);
                            else gate.cancel(false);
                        },
                        dispatch::accept)
                .whenComplete(
                        (unused, failure) -> {
                            if (failure != null) gate.completeExceptionally(failure);
                        });
    }

    private static RuntimeException rollback(
            List<Slot> attempted,
            List<Slot> armed,
            CompletableFuture<Void> gate,
            RuntimeException failure) {
        for (Slot slot : List.copyOf(attempted)) {
            try {
                slot.rollback();
            } catch (RuntimeException cleanup) {
                if (failure == null) failure = cleanup;
                else if (cleanup != failure) failure.addSuppressed(cleanup);
            }
        }
        attempted.clear();
        for (Slot slot : List.copyOf(armed)) {
            try {
                slot.arm(null);
            } catch (RuntimeException cleanup) {
                if (failure == null) failure = cleanup;
                else if (cleanup != failure) failure.addSuppressed(cleanup);
            }
        }
        armed.clear();
        gate.cancel(false);
        return failure;
    }

    /** Starts copy-based pairings through one validation, ownership and rollback contract. */
    @Nullable
    List<BasePairedGameInstance> start(
            @NotNull GameTypeEnum game,
            @NotNull String map,
            @NotNull List<TwoVTwoVector> pairs,
            @NotNull ArenaSelection arenaSelection,
            boolean introduction,
            @NotNull GameRunMode mode) {
        if (mode == GameRunMode.EVENT && arenaSelection.automatic()) {
            arenaSelection = plugin.getScheduleManager().selectedArenas(game);
        }
        if (!manager.registrationReady(game, mode)
                || !manager.isGameEnabled(game)
                || !plugin.getPrepareSessionManager().canStart(game, map)
                || pairs.isEmpty()) return null;
        Set<ChampionshipTeam> teams = new LinkedHashSet<>();
        for (var pair : pairs) {
            if (pair == null
                    || pair.getTeamOne() == null
                    || pair.getTeamTwo() == null
                    || !teams.add(pair.getTeamOne())
                    || !teams.add(pair.getTeamTwo())) return null;
        }
        if (manager.validateStartTeams(game, List.copyOf(teams), introduction, mode) != null)
            return null;
        BaseGameInstanceManager<?> areas = manager.getAreaManager(game);
        if (areas == null) return null;
        List<BasePairedGameInstance> pool =
                areas.getMapInstances(map).stream()
                        .filter(BasePairedGameInstance.class::isInstance)
                        .map(BasePairedGameInstance.class::cast)
                        .sorted(Comparator.comparingInt(BaseGameInstance::getCopyIndex))
                        .toList();
        if (pool.isEmpty()) return null;
        List<BasePairedGameInstance> selected;
        try {
            selected =
                    ink.ziip.championshipscore.api.game.start.StartTargets.copies(
                            pool, arenaSelection, pairs.size());
            for (var instance : selected)
                if (instance instanceof LaserBoxArea laser) laser.getGameConfig().validate();
        } catch (IllegalArgumentException failure) {
            return null;
        }
        List<Slot> slots = new ArrayList<>();
        for (int i = 0; i < selected.size(); i++) {
            BasePairedGameInstance instance = selected.get(i);
            TwoVTwoVector pair = pairs.get(i);
            slots.add(
                    new Slot() {
                        private ParticipantRegistry.Admission admission;
                        private boolean withdrawn;

                        @Override
                        public void arm(CompletableFuture<Void> gate) {
                            instance.coordinateStartWith(gate);
                        }

                        @Override
                        public boolean start() {
                            instance.prepareRunMode(mode);
                            instance.setIntroductionEnabledForNextStart(introduction);
                            return instance.tryStartGame(pair.getTeamOne(), pair.getTeamTwo());
                        }

                        @Override
                        public void claim() {
                            admission =
                                    manager.claimStart(
                                            instance,
                                            List.of(pair.getTeamOne(), pair.getTeamTwo()),
                                            introduction);
                        }

                        @Override
                        public void rollback() {
                            manager.rollbackStart(instance, admission);
                        }

                        @Override
                        public boolean awaiting(CompletableFuture<Void> gate) {
                            return withdrawn || instance.awaitingStart(gate);
                        }

                        @Override
                        public CompletableFuture<Void> ready() {
                            var readiness = instance.getStartPreloadFuture().copy();
                            instance.onPreloadWithdrawal(
                                    () -> {
                                        withdrawn = true;
                                        readiness.complete(null);
                                    });
                            return readiness;
                        }
                    });
        }
        if (!execute(slots, action -> plugin.getServer().getScheduler().runTask(plugin, action)))
            return null;
        manager.getSpectatorManager().routes().focusOn(selected.getFirst());
        return selected;
    }
}
