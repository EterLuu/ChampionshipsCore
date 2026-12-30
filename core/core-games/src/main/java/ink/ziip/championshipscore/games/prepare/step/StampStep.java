package ink.ziip.championshipscore.games.prepare.step;

import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.core.config.message.MapEditorMessages;
import ink.ziip.championshipscore.core.game.arena.ArenaGrid;
import ink.ziip.championshipscore.core.game.arena.ArenaPreparer;
import ink.ziip.championshipscore.core.game.setup.SetupTarget;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.prepare.PrepareSession;
import ink.ziip.championshipscore.games.prepare.PrepareStep;
import ink.ziip.championshipscore.games.prepare.StepCaptureType;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;

/** Stamps additional copies of the hand-built source into the editable world. */
public final class StampStep extends PrepareStep {
    private final File schematic;
    private final BiFunction<SetupTarget, Vector, ArenaGrid> gridResolver;
    private final BiConsumer<SetupTarget, Integer> copyCountWriter;
    private final BiConsumer<PrepareSession, World> preStampCleaner;

    public StampStep(
            File schematic,
            BiFunction<SetupTarget, Vector, ArenaGrid> gridResolver,
            BiConsumer<SetupTarget, Integer> copyCountWriter,
            BiConsumer<PrepareSession, World> preStampCleaner) {
        super(
                "stamp",
                LegacyText.component(
                        GuiConfig.text("map-editor.menus.step-list.items.stamp.title")),
                LegacyText.component(
                        GuiConfig.line("map-editor.menus.step-list.items.stamp.lore", 0)),
                Material.DISPENSER,
                StepCaptureType.STAMP);
        this.schematic = schematic;
        this.gridResolver = gridResolver;
        this.copyCountWriter = copyCountWriter;
        this.preStampCleaner = preStampCleaner;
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
        if (!schematic.isFile()) {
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
        try {
            Vector size =
                    session.getPlugin().getWorldEditManager().getSchematicDimensions(schematic);
            if (preStampCleaner != null) preStampCleaner.accept(session, world);
            var resolvedGrid = gridResolver.apply(session.getTarget(), size);
            ArenaPreparer.stampAdditionalCopies(
                    session.getPlugin(), world, schematic, resolvedGrid, count);
            session.getFlow().afterStamp(session, world);
        } catch (Exception e) {
            return CoreMessages.formatAdminError(
                    MapEditorMessages.MAP_EDITOR_STEP_ARENA_GENERATE_FAILED.replace(
                            "%detail%", e.getMessage()));
        }

        copyCountWriter.accept(session.getTarget(), count);
        if (!session.getTarget().config().markPrepareWorldBuilt())
            return CoreMessages.formatAdminError(MapEditorMessages.MAP_EDITOR_SESSION_SAVE_FAILED);
        session.setStamped(true);
        return CoreMessages.formatAdminSuccess(
                MapEditorMessages.MAP_EDITOR_STEP_ARENA_TOTAL_SET
                        .replace("%count%", String.valueOf(count))
                        .replace("%copies%", String.valueOf(count - 1)));
    }
}
