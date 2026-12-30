package ink.ziip.championshipscore.games.prepare.buildmart;

import ink.ziip.championshipscore.core.config.location.BlockBox;
import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.core.config.message.MapEditorMessages;
import ink.ziip.championshipscore.core.game.setup.SetupTarget;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.buildmart.config.BuildMartConfig;
import ink.ziip.championshipscore.games.prepare.PrepareSession;
import ink.ziip.championshipscore.games.prepare.PrepareStep;
import ink.ziip.championshipscore.games.prepare.StepCaptureType;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import net.kyori.adventure.text.Component;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** List editor for the WorldEdit selections that act as Build Mart jump pads. */
public final class BuildMartJumpPadListStep extends PrepareStep {
    public BuildMartJumpPadListStep() {
        super(
                "jump_pads",
                LegacyText.component(
                        GuiConfig.text(
                                "map-editor.menus.step-list.games.BuildMart.items.jump-pads.title")),
                LegacyText.component(
                        GuiConfig.line(
                                "map-editor.menus.step-list.games.BuildMart.items.jump-pads.lore",
                                0)),
                Material.ORANGE_WOOL,
                StepCaptureType.LIST);
    }

    private static BuildMartConfig cfg(SetupTarget target) {
        return (BuildMartConfig) target.config();
    }

    @Override
    public boolean requiresWorldEdit() {
        return true;
    }

    @Override
    public boolean isSet(PrepareSession session) {
        return session != null && !cfg(session.getTarget()).getJumpPads().isEmpty();
    }

    @Override
    public String listAdd(@NotNull PrepareSession session, @NotNull Player player) {
        BlockBox zone = selection(session, player);
        if (zone == null)
            return CoreMessages.formatAdminError(
                    MapEditorMessages.MAP_EDITOR_BUILD_JUMP_PAD_SELECT_FIRST);
        BuildMartConfig config = cfg(session.getTarget());
        List<BlockBox> zones = new ArrayList<>(config.getJumpPads());
        zones.add(zone);
        config.setJumpPads(zones);
        session.markDirty();
        return CoreMessages.formatAdminSuccess(
                MapEditorMessages.MAP_EDITOR_BUILD_JUMP_PAD_ADDED.replace(
                        "%count%", String.valueOf(zones.size())));
    }

    @Override
    public String listClear(@NotNull PrepareSession session, @NotNull Player player) {
        cfg(session.getTarget()).setJumpPads(List.of());
        session.markDirty();
        return CoreMessages.formatAdminSuccess(MapEditorMessages.MAP_EDITOR_BUILD_JUMP_PAD_CLEARED);
    }

    @Override
    public int listCount(@NotNull PrepareSession session) {
        return cfg(session.getTarget()).getJumpPads().size();
    }

    @Override
    public @NotNull List<ListEntry> listEntries(@NotNull PrepareSession session) {
        var config = cfg(session.getTarget());
        var zones = config.getJumpPads();
        var target = config.getJumpPadTargetY();
        List<ListEntry> entries = new ArrayList<>(zones.size());
        for (int i = 0; i < zones.size(); i++) {
            BlockBox zone = zones.get(i);
            Vector min = zone.min();
            Vector max = zone.max();
            entries.add(
                    new ListEntry(
                            GuiConfig.text(
                                    "map-editor.menus.step-list.games.BuildMart.items.jump-pad-entry.title",
                                    Map.of("number", i + 1)),
                            GuiConfig.lines(
                                    "map-editor.menus.step-list.games.BuildMart.items.jump-pad-entry.lore",
                                    Map.of(
                                            "range", format(min) + " → " + format(max),
                                            "top", max.getBlockY() + 1,
                                            "target", target == null ? "—" : target))));
        }
        return entries;
    }

    @Override
    public String listEdit(@NotNull PrepareSession session, @NotNull Player player, int index) {
        BlockBox zone = selection(session, player);
        if (zone == null)
            return CoreMessages.formatAdminError(
                    MapEditorMessages.MAP_EDITOR_BUILD_JUMP_PAD_SELECT_FIRST);
        List<BlockBox> zones = new ArrayList<>(cfg(session.getTarget()).getJumpPads());
        if (index < 0 || index >= zones.size()) return null;
        zones.set(index, zone);
        cfg(session.getTarget()).setJumpPads(zones);
        session.markDirty();
        return CoreMessages.formatAdminSuccess(
                MapEditorMessages.MAP_EDITOR_BUILD_JUMP_PAD_UPDATED.replace(
                        "%index%", String.valueOf(index + 1)));
    }

    @Override
    public String listSetOrder(
            @NotNull PrepareSession session, @NotNull Player player, int index, int newOrder) {
        List<BlockBox> zones = new ArrayList<>(cfg(session.getTarget()).getJumpPads());
        if (index < 0 || index >= zones.size() || newOrder < 1 || newOrder > zones.size())
            return CoreMessages.formatAdminError(
                    MapEditorMessages.MAP_EDITOR_STEP_SERIAL_NUMBER_BETWEEN.replace(
                            "%max%", String.valueOf(zones.size())));
        BlockBox moved = zones.remove(index);
        zones.add(newOrder - 1, moved);
        cfg(session.getTarget()).setJumpPads(zones);
        session.markDirty();
        return CoreMessages.formatAdminSuccess(
                MapEditorMessages.MAP_EDITOR_BUILD_JUMP_PAD_ADJUSTED.replace(
                        "%order%", String.valueOf(newOrder)));
    }

    @Override
    public String listRemove(@NotNull PrepareSession session, @NotNull Player player, int index) {
        List<BlockBox> zones = new ArrayList<>(cfg(session.getTarget()).getJumpPads());
        if (index < 0 || index >= zones.size()) return null;
        zones.remove(index);
        cfg(session.getTarget()).setJumpPads(zones);
        session.markDirty();
        return CoreMessages.formatAdminSuccess(
                MapEditorMessages.MAP_EDITOR_BUILD_JUMP_PAD_ADJUSTED.replace(
                        "%order%", String.valueOf(index + 1)));
    }

    @Override
    public @NotNull Component listAddLabel() {
        return LegacyText.component(
                GuiConfig.text(
                        "map-editor.menus.step-list.games.BuildMart.items.jump-pad-add.title"));
    }

    @Override
    public @NotNull Component listAddHint() {
        return LegacyText.component(
                GuiConfig.line(
                        "map-editor.menus.step-list.games.BuildMart.items.jump-pad-add.lore", 0));
    }

    private static BlockBox selection(@NotNull PrepareSession session, @NotNull Player player) {
        try {
            Vector[] selection =
                    session.getPlugin().getWorldEditManager().getPlayerSelection(player, true);
            return BlockBox.between(selection[0], selection[1]);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String format(Vector vector) {
        return vector.getBlockX() + ", " + vector.getBlockY() + ", " + vector.getBlockZ();
    }
}
