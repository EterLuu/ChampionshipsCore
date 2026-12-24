package ink.ziip.championshipscore.core.game.start;

import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;

/** Read-only target selection used by command preflight and runtime batch admission. */
public final class StartTargets {
    private final Predicate<ArenaSlot<?>> permitted;

    public StartTargets(Predicate<ArenaSlot<?>> permitted) {
        this.permitted = permitted;
    }

    public static boolean available(ArenaSlot<?> slot) {
        return !slot.isDisposed()
                && slot.getGameStageEnum() == GameStageEnum.WAITING
                && !slot.hasPendingPreparation();
    }

    public <T extends ArenaSlot<?>> List<T> copies(
            List<T> pool, ArenaSelection selection, int needed) {
        if (pool.isEmpty() || needed < 1)
            throw new IllegalArgumentException(
                    MessageConfig.codeText("games.common.start.copies.none-available"));
        List<T> selected = new ArrayList<>();
        if (!selection.isExplicit()) {
            selected.addAll(
                    pool.stream()
                            .filter(StartTargets::available)
                            .filter(permitted)
                            .sorted(Comparator.comparingInt(ArenaSlot<?>::getCopyIndex))
                            .toList());
        } else {
            int count = pool.stream().mapToInt(ArenaSlot<?>::getCopyIndex).max().orElseThrow() + 1;
            for (int index : selection.resolve(count)) {
                T slot =
                        pool.stream()
                                .filter(item -> item.getCopyIndex() == index)
                                .findFirst()
                                .orElseThrow(
                                        () ->
                                                new IllegalArgumentException(
                                                        MessageConfig.codeText(
                                                                "games.common.start.copies.missing",
                                                                (index + 1))));
                if (!permitted.test(slot))
                    throw new IllegalArgumentException(
                            MessageConfig.codeText(
                                    "games.common.start.copies.reserved", index + 1));
                if (!available(slot))
                    throw new IllegalArgumentException(
                            MessageConfig.codeText(
                                    "games.common.start.copies.occupied", (index + 1)));
                selected.add(slot);
            }
        }
        if (selected.size() < needed)
            throw new IllegalArgumentException(
                    MessageConfig.codeText(
                            "games.common.start.copies.insufficient", needed, selected.size()));
        var result = List.copyOf(selected.subList(0, needed));
        for (var instance : result) {
            instance.validateStartTarget();
        }
        return result;
    }

    public List<? extends ArenaSlot<?>> forGame(
            GameTypeEnum game,
            List<? extends ArenaSlot<?>> pool,
            int teams,
            ArenaSelection selection) {
        GameStartRules.validateTeamCount(game, teams);
        return forEvent(game, pool, teams, selection);
    }

    public List<? extends ArenaSlot<?>> forEvent(
            GameTypeEnum game,
            List<? extends ArenaSlot<?>> pool,
            int teams,
            ArenaSelection selection) {
        GameStartRules.validateTeamCount(game, teams, true);
        if (GameStartRules.internalArenas(game)) {
            var target = copies(pool, ArenaSelection.all(), 1);
            var area = target.getFirst();
            var selected = SubArenaSupport.resolve(area, selection, teams);
            SubArenaSupport.validate(
                    area, selected, selection.capacityOverride() ? selected.size() : teams);
            return target;
        }
        if (GameStartRules.topology(game) != GameStartRules.Topology.PAIRED_COPIES
                && selection.isExplicit()
                && selection.indices().size() != 1) {
            throw new IllegalArgumentException(
                    MessageConfig.codeText("games.common.start.copies.single-only"));
        }
        return copies(
                pool,
                selection,
                GameStartRules.topology(game) == GameStartRules.Topology.PAIRED_COPIES
                        ? Math.ceilDiv(teams, 2)
                        : 1);
    }
}
