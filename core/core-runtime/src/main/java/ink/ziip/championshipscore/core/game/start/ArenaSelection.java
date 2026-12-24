package ink.ziip.championshipscore.core.game.start;

import ink.ziip.championshipscore.core.config.message.MessageConfig;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.stream.IntStream;

/** Human-facing arena numbers are one-based; runtime geometry always uses zero-based indices. */
public record ArenaSelection(Mode mode, List<Integer> indices, boolean capacityOverride) {
    public ArenaSelection(Mode mode, List<Integer> indices) {
        this(mode, indices, false);
    }

    ArenaSelection withCapacityOverride() {
        return new ArenaSelection(mode, indices, true);
    }

    public enum Mode {
        AUTO,
        ALL,
        EXPLICIT
    }

    public ArenaSelection(List<Integer> indices) {
        this(indices.isEmpty() ? Mode.ALL : Mode.EXPLICIT, indices);
    }

    public static ArenaSelection auto() {
        return new ArenaSelection(Mode.AUTO, List.of());
    }

    public static ArenaSelection explicit(List<Integer> indices) {
        return new ArenaSelection(Mode.EXPLICIT, indices);
    }

    public boolean isAuto() {
        return mode == Mode.AUTO;
    }

    public boolean isAll() {
        return mode == Mode.ALL;
    }

    public boolean isExplicit() {
        return mode == Mode.EXPLICIT;
    }

    public ArenaSelection {
        indices = List.copyOf(indices);
        if (mode == null
                || (capacityOverride && mode != Mode.EXPLICIT)
                || (mode == Mode.EXPLICIT) == indices.isEmpty()
                || indices.stream().anyMatch(index -> index < 0)
                || new HashSet<>(indices).size() != indices.size()) {
            throw new IllegalArgumentException(
                    MessageConfig.codeText("games.common.start.arena-selection.invalid-indices"));
        }
    }

    public static ArenaSelection all() {
        return new ArenaSelection(List.of());
    }

    public static ArenaSelection parse(String value) {
        if (value.equalsIgnoreCase("auto")) return auto();
        if (value.equalsIgnoreCase("all")) return all();
        List<Integer> result = new ArrayList<>();
        try {
            for (String token : value.split(",", -1)) {
                if (!token.matches("[1-9][0-9]*")) throw new NumberFormatException();
                result.add(Integer.parseInt(token) - 1);
            }
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(
                    MessageConfig.codeText("games.common.start.arena-selection.syntax"), exception);
        }
        return new ArenaSelection(result);
    }

    public boolean automatic() {
        return isAuto();
    }

    public List<Integer> resolve(int count) {
        if (count < 1)
            throw new IllegalArgumentException(
                    MessageConfig.codeText("games.common.start.arena-selection.none-available"));
        if (indices.stream().anyMatch(index -> index >= count)) {
            throw new IllegalArgumentException(
                    MessageConfig.codeText(
                            "games.common.start.arena-selection.out-of-range", count));
        }
        return !isExplicit() ? IntStream.range(0, count).boxed().toList() : indices;
    }
}
