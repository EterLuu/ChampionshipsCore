package ink.ziip.championshipscore.core.game.config;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.ConfigOption;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.arena.ArenaGrid;
import ink.ziip.championshipscore.core.game.arena.ArenaLayoutPlanner;
import ink.ziip.championshipscore.core.game.arena.ArenaPreparer;

import lombok.Getter;
import lombok.Setter;

import org.bukkit.util.Vector;

/** One source arena and three generated arenas sharing a single match. */
@Getter
@Setter
public abstract class FourArenaConfig extends BaseGameConfig {
    public static final int ARENA_COUNT = 4;

    @ConfigOption(path = "bounds.min", nullable = true)
    private Vector arenaMin;

    @ConfigOption(path = "bounds.max", nullable = true)
    private Vector arenaMax;

    @ConfigOption(path = "replication.origin", nullable = true)
    private Vector copyLayoutOrigin;

    @ConfigOption(path = "replication.step", nullable = true)
    private Vector copyLayoutStep;

    @ConfigOption(path = "replication.size", nullable = true)
    private Vector copySize;

    @ConfigOption(path = "replication.generated", nullable = true)
    private boolean copiesGenerated;

    @ConfigOption(path = "replication.template-captured", nullable = true)
    private boolean templateCaptured;

    protected FourArenaConfig(RuntimePlugin plugin, String name) {
        super(plugin, name);
    }

    @Override
    public void loadFromConfiguration(org.bukkit.configuration.file.YamlConfiguration document) {
        super.loadFromConfiguration(document);
        // Explicit prebuilt flags take precedence over stale generated metadata in a document.
        if (isPrebuilt() && document.isSet("replication.generated")) usePrebuiltArenas();
    }

    public boolean isPrebuilt() {
        return !copiesGenerated && !templateCaptured;
    }

    public void usePrebuiltArenas() {
        copiesGenerated = templateCaptured = false;
        copyLayoutOrigin = copyLayoutStep = copySize = null;
    }

    public boolean hasCopyLayout() {
        return copyLayoutOrigin != null && copyLayoutStep != null && copySize != null;
    }

    public ArenaGrid getCopyGrid() {
        return grid(copyLayoutOrigin, copyLayoutStep);
    }

    /** Plans a two-by-two layout with the same isolation padding as TNT Run. */
    public ArenaGrid planCopyGrid(Vector size) {
        if (arenaMin == null || arenaMax == null)
            throw new IllegalArgumentException(
                    MessageConfig.codeText("studio.four-arena-config.boundary-missing"));
        Vector step =
                new Vector(
                        ArenaLayoutPlanner.rowStep(size).getX(),
                        0,
                        ArenaLayoutPlanner.rowStep(
                                        new Vector(size.getZ(), size.getY(), size.getX()))
                                .getX());
        return grid(Vector.getMinimum(arenaMin, arenaMax), step);
    }

    private static ArenaGrid grid(Vector origin, Vector step) {
        Vector first = origin.clone();
        Vector spacing = step.clone();
        return index -> {
            if (index < 0 || index >= ARENA_COUNT)
                throw new IllegalArgumentException("arena index: " + index);
            return first.clone()
                    .add(new Vector((index % 2) * spacing.getX(), 0, (index / 2) * spacing.getZ()));
        };
    }

    /** Only commit the new layout after all three pastes have succeeded. */
    public void recordCopyLayout(ArenaGrid grid, Vector size) {
        copyLayoutOrigin = grid.origin(0);
        copyLayoutStep = new Vector(grid.delta(1).getX(), 0, grid.delta(2).getZ());
        copySize = size.clone();
        copiesGenerated = true;
        templateCaptured = true;
    }

    public void setTemplateBounds(Vector first, Vector second) {
        arenaMin = Vector.getMinimum(first, second);
        arenaMax = Vector.getMaximum(first, second);
        copiesGenerated = false;
        templateCaptured = true;
        prepareWorldBuilt = false;
    }

    public boolean isCopyLayoutCurrent() {
        return copiesGenerated
                && hasCopyLayout()
                && arenaMin != null
                && arenaMax != null
                && copyLayoutOrigin.equals(Vector.getMinimum(arenaMin, arenaMax))
                && copySize.equals(
                        Vector.getMaximum(arenaMin, arenaMax)
                                .subtract(copyLayoutOrigin)
                                .add(new Vector(1, 1, 1)));
    }

    public void validateCopies() {
        if (!isCopyLayoutCurrent())
            throw new IllegalArgumentException(
                    MessageConfig.codeText("studio.four-arena-config.generate-required"));
        ArenaPreparer.validateNonOverlappingCopies(getCopyGrid(), ARENA_COUNT, copySize);
    }

    @Override
    public boolean isPrepareReady() {
        // Existing prebuilt maps remain usable until an editor captures their first template.
        return super.isPrepareReady() && (isPrebuilt() || isCopyLayoutCurrent());
    }
}
