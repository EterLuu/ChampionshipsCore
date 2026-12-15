package ink.ziip.championshipscore.games.prepare.step;

import static ink.ziip.championshipscore.games.parkourwarrior.config.ParkourCourseLoader.orderedKeys;

import ink.ziip.championshipscore.core.config.location.LocationConfig;
import ink.ziip.championshipscore.core.config.location.VectorConfig;
import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.core.config.message.GuiText;
import ink.ziip.championshipscore.core.config.message.MapEditorMessages;
import ink.ziip.championshipscore.core.game.setup.SetupTarget;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.parkourwarrior.config.ParkourWarriorConfig;
import ink.ziip.championshipscore.games.prepare.PrepareSession;
import ink.ziip.championshipscore.games.prepare.PrepareStep;
import ink.ziip.championshipscore.games.prepare.StepCaptureType;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import net.kyori.adventure.text.Component;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Guided checkpoint editor for Parkour Warrior, including safe per-entry editing and deletion. */
public final class CheckpointListStep extends PrepareStep {
    public CheckpointListStep() {
        super(
                "checkpoints",
                LegacyText.component(
                        GuiConfig.text("map-editor.menus.step-list.items.checkpoints.title")),
                LegacyText.component(
                        GuiConfig.line("map-editor.menus.step-list.items.checkpoints.lore", 0)),
                Material.LIME_CONCRETE,
                StepCaptureType.LIST);
    }

    private static ParkourWarriorConfig cfg(SetupTarget target) {
        return (ParkourWarriorConfig) target.config();
    }

    @Override
    public boolean isSet(PrepareSession session) {
        return session != null
                && !cfg(session.getTarget()).ensureCheckpoints().getKeys(false).isEmpty();
    }

    @Override
    public boolean requiresWorldEdit() {
        return true;
    }

    @Override
    public String listAdd(@NotNull PrepareSession session, @NotNull Player player) {
        Vector[] selection;
        try {
            selection = session.getPlugin().getWorldEditManager().getPlayerSelection(player, false);
        } catch (Exception e) {
            return CoreMessages.formatAdminError(
                    MapEditorMessages.MAP_EDITOR_STEP_CHECKPOINT_SELECT_FIRST);
        }
        ConfigurationSection root = cfg(session.getTarget()).ensureCheckpoints();
        var keys = orderedKeys(root);
        int serial = keys.size() + 1;
        String key = "checkpoint" + serial;
        while (root.contains(key)) key = "checkpoint" + (++serial);
        keys.add(key);
        ConfigurationSection checkpoint = root.createSection(key);
        renumber(root, keys);
        checkpoint.set("name", key);
        checkpoint.set("type", "main");
        session.getTarget().config().writeCoordinate(checkpoint, "spawn", player.getLocation());
        VectorConfig.write(checkpoint, "enter.pos1", selection[0]);
        VectorConfig.write(checkpoint, "enter.pos2", selection[1]);
        checkpoint.createSection("sub-checkpoints");
        session.markDirty();
        return CoreMessages.formatAdminSuccess(
                MapEditorMessages.MAP_EDITOR_STEP_CHECKPOINT_ADDED_CURRENT.replace(
                        "%count%", String.valueOf(root.getKeys(false).size())));
    }

    @Override
    public int listCount(@NotNull PrepareSession session) {
        return cfg(session.getTarget()).ensureCheckpoints().getKeys(false).size();
    }

    @Override
    public @NotNull List<ListEntry> listEntries(@NotNull PrepareSession session) {
        ConfigurationSection root = cfg(session.getTarget()).ensureCheckpoints();
        List<ListEntry> entries = new ArrayList<>();
        for (String key : orderedKeys(root)) {
            ConfigurationSection checkpoint = root.getConfigurationSection(key);
            if (checkpoint == null) continue;
            Map<String, String> placeholders =
                    Map.of(
                            "order", String.valueOf(entries.size() + 1),
                            "name", checkpoint.getString("name", key),
                            "spawn",
                                    format(
                                            LocationConfig.readLocation(
                                                    checkpoint.getConfigurationSection("spawn"))),
                            "pos1", format(VectorConfig.read(checkpoint.get("enter.pos1"))),
                            "pos2", format(VectorConfig.read(checkpoint.get("enter.pos2"))));
            entries.add(
                    new ListEntry(
                            GuiConfig.text(
                                    "map-editor.menus.step-list.items.checkpoint-entry.title",
                                    placeholders),
                            List.of(
                                    GuiConfig.line(
                                            "map-editor.menus.step-list.items.checkpoint-entry.lore",
                                            1,
                                            placeholders),
                                    GuiConfig.line(
                                            "map-editor.menus.step-list.items.checkpoint-entry.lore",
                                            2,
                                            placeholders))));
        }
        return entries;
    }

    @Override
    public String listEdit(@NotNull PrepareSession session, @NotNull Player player, int index) {
        Vector[] selection;
        try {
            selection = session.getPlugin().getWorldEditManager().getPlayerSelection(player, false);
        } catch (Exception e) {
            return CoreMessages.formatAdminError(
                    MapEditorMessages.MAP_EDITOR_STEP_CHECKPOINT_RESELECT);
        }
        ConfigurationSection root = cfg(session.getTarget()).ensureCheckpoints();
        List<String> keys = orderedKeys(root);
        if (index < 0 || index >= keys.size()) return null;
        ConfigurationSection checkpoint = root.getConfigurationSection(keys.get(index));
        session.getTarget().config().writeCoordinate(checkpoint, "spawn", player.getLocation());
        VectorConfig.write(checkpoint, "enter.pos1", selection[0]);
        VectorConfig.write(checkpoint, "enter.pos2", selection[1]);
        session.markDirty();
        return CoreMessages.formatAdminSuccess(
                MapEditorMessages.MAP_EDITOR_STEP_CHECKPOINT_UPDATED.replace(
                        "%order%", String.valueOf(index + 1)));
    }

    @Override
    public String listSetOrder(
            @NotNull PrepareSession session, @NotNull Player player, int index, int newOrder) {
        ConfigurationSection root = cfg(session.getTarget()).ensureCheckpoints();
        List<String> keys = orderedKeys(root);
        if (index < 0 || index >= keys.size() || newOrder < 1 || newOrder > keys.size())
            return CoreMessages.formatAdminError(
                    MapEditorMessages.MAP_EDITOR_STEP_SERIAL_NUMBER_BETWEEN.replace(
                            "%max%", String.valueOf(keys.size())));
        String moved = keys.remove(index);
        keys.add(newOrder - 1, moved);
        renumber(root, keys);
        session.markDirty();
        return CoreMessages.formatAdminSuccess(
                MapEditorMessages.MAP_EDITOR_STEP_CHECKPOINT_ADJUSTED_TO.replace(
                        "%order%", String.valueOf(newOrder)));
    }

    @Override
    public String listClear(PrepareSession session, Player player) {
        var root = cfg(session.getTarget()).ensureCheckpoints();
        for (var key : orderedKeys(root)) root.set(key, null);
        session.markDirty();

        return CoreMessages.formatAdminSuccess(
                MapEditorMessages.MAP_EDITOR_STEP_POINT_LIST_CLEARED);
    }

    @Override
    public String listRemove(@NotNull PrepareSession session, @NotNull Player player, int index) {
        ConfigurationSection root = cfg(session.getTarget()).ensureCheckpoints();
        List<String> keys = orderedKeys(root);
        if (index < 0 || index >= keys.size()) return null;
        root.set(keys.get(index), null);
        keys.remove(index);
        renumber(root, keys);
        session.markDirty();
        return CoreMessages.formatAdminSuccess(
                MapEditorMessages.MAP_EDITOR_STEP_CHECKPOINT_DELETED.replace(
                        "%order%", String.valueOf(index + 1)));
    }

    private static void renumber(ConfigurationSection root, List<String> keys) {
        for (int i = 0; i < keys.size(); i++)
            root.getConfigurationSection(keys.get(i)).set("order", i + 1);
    }

    private static String format(Vector vector) {
        return vector == null
                ? GuiConfig.text("map-editor.menus.step-list.items.status.states.unset.title")
                : GuiText.coordinate(vector.getBlockX(), vector.getBlockY(), vector.getBlockZ());
    }

    private static String format(Location location) {
        return location == null
                ? GuiConfig.text("map-editor.menus.step-list.items.status.states.unset.title")
                : GuiText.coordinate(
                        location.getBlockX(), location.getBlockY(), location.getBlockZ());
    }

    @Override
    public @NotNull Component listAddLabel() {
        return LegacyText.component(
                GuiConfig.text("map-editor.menus.step-list.items.checkpoint-add.title"));
    }

    @Override
    public @NotNull Component listAddHint() {
        return LegacyText.component(
                GuiConfig.line("map-editor.menus.step-list.items.checkpoint-add.lore", 0));
    }
}
