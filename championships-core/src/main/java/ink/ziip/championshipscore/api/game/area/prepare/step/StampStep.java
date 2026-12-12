package ink.ziip.championshipscore.api.game.area.prepare.step;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.area.prepare.PrepareSession;
import ink.ziip.championshipscore.api.game.area.prepare.PrepareStep;
import ink.ziip.championshipscore.api.game.area.prepare.StepCaptureType;
import ink.ziip.championshipscore.api.game.arena.ArenaGrid;
import ink.ziip.championshipscore.api.game.arena.ArenaPreparer;
import ink.ziip.championshipscore.api.game.setup.SetupTarget;
import ink.ziip.championshipscore.configuration.config.message.GuiConfig;
import ink.ziip.championshipscore.configuration.config.message.MapEditorMessages;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.presentation.text.CoreMessages;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.io.IOException;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * Stamps {@code count} copies into the editable world. This deliberately does not snapshot/reload
 * the world: publish performs that expensive operation once, after every geometry step validates.
 */
public class StampStep extends PrepareStep {

    private final Function<ChampionshipsCore, File> fileResolver;
    private final BiFunction<SetupTarget, Vector, ArenaGrid> gridResolver;
    private final BiConsumer<SetupTarget, Integer> copyCountWriter;
    private final BiConsumer<SetupTarget, Vector> sizeWriter;
    private final BiConsumer<PrepareSession, World> preStampCleaner;
    private final int maxCount;
    private final boolean keepSourceCopy;

    public StampStep(
            @NotNull Function<ChampionshipsCore, File> fileResolver,
            @NotNull ArenaGrid grid,
            @NotNull BiConsumer<SetupTarget, Integer> copyCountWriter) {
        this(
                fileResolver,
                (target, size) -> grid,
                copyCountWriter,
                null,
                null,
                Integer.MAX_VALUE,
                true);
    }

    public StampStep(
            @NotNull Function<ChampionshipsCore, File> fileResolver,
            @NotNull ArenaGrid grid,
            @NotNull BiConsumer<SetupTarget, Integer> copyCountWriter,
            int maxCount) {
        this(fileResolver, (target, size) -> grid, copyCountWriter, null, null, maxCount, true);
    }

    private StampStep(
            @NotNull Function<ChampionshipsCore, File> fileResolver,
            @NotNull BiFunction<SetupTarget, Vector, ArenaGrid> gridResolver,
            @NotNull BiConsumer<SetupTarget, Integer> copyCountWriter,
            BiConsumer<SetupTarget, Vector> sizeWriter,
            BiConsumer<PrepareSession, World> preStampCleaner,
            int maxCount,
            boolean ignored) {
        this(
                fileResolver,
                gridResolver,
                copyCountWriter,
                sizeWriter,
                preStampCleaner,
                maxCount,
                false,
                ignored);
    }

    private StampStep(
            @NotNull Function<ChampionshipsCore, File> fileResolver,
            @NotNull BiFunction<SetupTarget, Vector, ArenaGrid> gridResolver,
            @NotNull BiConsumer<SetupTarget, Integer> copyCountWriter,
            BiConsumer<SetupTarget, Vector> sizeWriter,
            BiConsumer<PrepareSession, World> preStampCleaner,
            int maxCount,
            boolean keepSourceCopy,
            boolean ignored) {
        super(
                "stamp",
                LegacyText.component(
                        GuiConfig.text("map-editor.menus.step-list.items.stamp.title")),
                LegacyText.component(
                        GuiConfig.line("map-editor.menus.step-list.items.stamp.lore", 0)),
                Material.DISPENSER,
                StepCaptureType.STAMP);
        this.fileResolver = fileResolver;
        this.gridResolver = gridResolver;
        this.copyCountWriter = copyCountWriter;
        this.sizeWriter = sizeWriter;
        this.preStampCleaner = preStampCleaner;
        this.maxCount = maxCount;
        this.keepSourceCopy = keepSourceCopy;
    }

    public StampStep(
            @NotNull Function<ChampionshipsCore, File> fileResolver,
            @NotNull ArenaGrid grid,
            @NotNull BiConsumer<SetupTarget, Integer> copyCountWriter,
            @NotNull BiConsumer<SetupTarget, Vector> sizeWriter) {
        this(
                fileResolver,
                (target, size) -> grid,
                copyCountWriter,
                sizeWriter,
                null,
                Integer.MAX_VALUE,
                true);
    }

    public StampStep(
            @NotNull Function<ChampionshipsCore, File> fileResolver,
            @NotNull ArenaGrid grid,
            @NotNull BiConsumer<SetupTarget, Integer> copyCountWriter,
            @NotNull BiConsumer<SetupTarget, Vector> sizeWriter,
            int maxCount) {
        this(
                fileResolver,
                (target, size) -> grid,
                copyCountWriter,
                sizeWriter,
                null,
                maxCount,
                true);
    }

    public static StampStep adaptive(
            @NotNull Function<ChampionshipsCore, File> fileResolver,
            @NotNull BiFunction<SetupTarget, Vector, ArenaGrid> gridResolver,
            @NotNull BiConsumer<SetupTarget, Integer> copyCountWriter) {
        return new StampStep(
                fileResolver, gridResolver, copyCountWriter, null, null, Integer.MAX_VALUE, true);
    }

    public static StampStep adaptiveKeepingSource(
            @NotNull Function<ChampionshipsCore, File> fileResolver,
            @NotNull BiFunction<SetupTarget, Vector, ArenaGrid> gridResolver,
            @NotNull BiConsumer<SetupTarget, Integer> copyCountWriter) {
        return new StampStep(
                fileResolver,
                gridResolver,
                copyCountWriter,
                null,
                null,
                Integer.MAX_VALUE,
                true,
                true);
    }

    public static StampStep adaptiveKeepingSource(
            @NotNull Function<ChampionshipsCore, File> fileResolver,
            @NotNull BiFunction<SetupTarget, Vector, ArenaGrid> gridResolver,
            @NotNull BiConsumer<SetupTarget, Integer> copyCountWriter,
            @NotNull BiConsumer<PrepareSession, World> preStampCleaner) {
        return new StampStep(
                fileResolver,
                gridResolver,
                copyCountWriter,
                null,
                preStampCleaner,
                Integer.MAX_VALUE,
                true,
                true);
    }

    public static StampStep adaptive(
            @NotNull Function<ChampionshipsCore, File> fileResolver,
            @NotNull BiFunction<SetupTarget, Vector, ArenaGrid> gridResolver,
            @NotNull BiConsumer<SetupTarget, Integer> copyCountWriter,
            @NotNull BiConsumer<PrepareSession, World> preStampCleaner) {
        return new StampStep(
                fileResolver,
                gridResolver,
                copyCountWriter,
                null,
                preStampCleaner,
                Integer.MAX_VALUE,
                true);
    }

    protected void stampCopies(
            ChampionshipsCore plugin, World world, File file, ArenaGrid grid, int count)
            throws IOException {
        if (keepSourceCopy) ArenaPreparer.stampAdditionalCopies(plugin, world, file, grid, count);
        else ArenaPreparer.stampCopies(plugin, world, file, grid, count);
    }

    @Override
    public boolean isSet(PrepareSession session) {
        return session != null && session.isStamped();
    }

    @Override
    public String stamp(@NotNull PrepareSession session, @NotNull Player player, int count) {
        if (count < 1) {
            return CoreMessages.formatAdminError(
                    MapEditorMessages.MAP_EDITOR_STEP_ARENA_COUNT_POSITIVE);
        }
        if (count > maxCount) {
            return CoreMessages.formatAdminError(
                    MapEditorMessages.MAP_EDITOR_STEP_ARENA_MAX_COUNT.replace(
                            "%max%", String.valueOf(maxCount)));
        }
        File file = fileResolver.apply(session.getPlugin());
        if (!file.isFile()) {
            return CoreMessages.formatAdminError(
                    MapEditorMessages.MAP_EDITOR_STEP_ARENA_TEMPLATE_MISSING);
        }
        String worldName = session.getTarget().worldName();
        World world = Bukkit.getWorld(worldName);
        if (world == null) {
            return CoreMessages.formatAdminError(
                    MapEditorMessages.MAP_EDITOR_STEP_WORLD_NOT_LOADED.replace(
                            "%world%", worldName));
        }
        if (!session.getTarget().canSaveMap()) {
            return CoreMessages.formatAdminError(
                    MapEditorMessages.MAP_EDITOR_STEP_ARENA_INSTANCE_RUNNING);
        }
        ArenaGrid resolvedGrid;
        try {
            Vector size = session.getPlugin().getWorldEditManager().getSchematicDimensions(file);
            if (preStampCleaner != null) preStampCleaner.accept(session, world);
            resolvedGrid = gridResolver.apply(session.getTarget(), size);
            stampCopies(session.getPlugin(), world, file, resolvedGrid, count);
            if (sizeWriter != null) sizeWriter.accept(session.getTarget(), size);
        } catch (Exception e) {
            return CoreMessages.formatAdminError(
                    MapEditorMessages.MAP_EDITOR_STEP_ARENA_GENERATE_FAILED.replace(
                            "%detail%", e.getMessage()));
        }

        copyCountWriter.accept(session.getTarget(), count);
        if (!session.getTarget().config().markPrepareWorldBuilt())
            return CoreMessages.formatAdminError(MapEditorMessages.MAP_EDITOR_SESSION_SAVE_FAILED);
        Location dest = resolvedGrid.origin(0).toLocation(world);
        Bukkit.getScheduler()
                .runTask(
                        session.getPlugin(),
                        () -> {
                            if (session.getPlugin()
                                    .getPrepareSessionManager()
                                    .currentConnection(player, session)) player.teleport(dest);
                        });
        session.setWorldConfirmed(true);
        session.setStamped(true);
        return CoreMessages.formatAdminSuccess(
                keepSourceCopy
                        ? MapEditorMessages.MAP_EDITOR_STEP_ARENA_TOTAL_SET
                                .replace("%count%", String.valueOf(count))
                                .replace("%copies%", String.valueOf(Math.max(0, count - 1)))
                        : MapEditorMessages.MAP_EDITOR_STEP_ARENA_GENERATED.replace(
                                "%count%", String.valueOf(count)));
    }
}
