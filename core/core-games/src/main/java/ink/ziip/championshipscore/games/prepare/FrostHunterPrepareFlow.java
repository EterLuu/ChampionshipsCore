package ink.ziip.championshipscore.games.prepare;

import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.core.config.message.MapEditorMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.setup.SetupTarget;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.frosthunter.config.FrostHunterConfig;
import ink.ziip.championshipscore.games.frosthunter.config.FrostHunterConfig.GateList;
import ink.ziip.championshipscore.games.frosthunter.config.Gate;
import ink.ziip.championshipscore.games.prepare.step.ListStep;
import ink.ziip.championshipscore.games.prepare.step.StandAndRunStep;
import ink.ziip.championshipscore.games.prepare.step.WeSelectionStep;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import net.kyori.adventure.text.Component;

import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class FrostHunterPrepareFlow extends SnapshotMapPrepareFlow {
    private static final String ITEMS = "map-editor.menus.step-list.games.FrostHunter.items.";

    public FrostHunterPrepareFlow() {
        super(World.Environment.NORMAL);
    }

    private static Component title(String key) {
        return LegacyText.component(GuiConfig.text(ITEMS + key + ".title"));
    }

    private static Component hint(String key) {
        return LegacyText.component(GuiConfig.line(ITEMS + key + ".lore", 0));
    }

    private static FrostHunterConfig config(SetupTarget target) {
        return (FrostHunterConfig) target.config();
    }

    @Override
    public List<PrepareStep> buildSteps(SetupTarget target) {
        return List.of(
                new WeSelectionStep(
                        "area_pos",
                        title("bounds"),
                        hint("bounds"),
                        Material.BEDROCK,
                        t -> config(t).getAreaPos1() != null && config(t).getAreaPos2() != null,
                        (t, v) -> {
                            config(t).setAreaPos1(v[0]);
                            config(t).setAreaPos2(v[1]);
                        },
                        CoreMessages.formatAdminSuccess(
                                MessageConfig.codeText("studio.games.FrostHunter.bounds"))),
                new StandAndRunStep(
                        "boundary_center",
                        title("center"),
                        hint("center"),
                        Material.COMPASS,
                        t -> config(t).getBorderCenter() != null,
                        (t, p) -> config(t).setBorderCenter(p),
                        CoreMessages.formatAdminSuccess(
                                MessageConfig.codeText("studio.games.FrostHunter.center"))),
                new StandAndRunStep(
                        "spectator_spawn",
                        LegacyText.component(
                                GuiConfig.text(
                                        "map-editor.menus.step-list.items.spectator-spawn.title")),
                        LegacyText.component(
                                GuiConfig.line(
                                        "map-editor.menus.step-list.items.spectator-spawn.lore",
                                        0)),
                        Material.ENDER_EYE,
                        t -> config(t).getSpectatorSpawnPoint() != null,
                        (t, p) -> config(t).setSpectatorSpawnPoint(p),
                        CoreMessages.formatAdminSuccess(
                                MapEditorMessages.MAP_EDITOR_STEP_SPECTATOR_SPAWN_POINT_SET)),
                new ListStep(
                        "team_spawn_points",
                        title("teams"),
                        hint("teams"),
                        Material.LIME_WOOL,
                        t -> config(t).templateTeamSpawnPoints(),
                        (t, points) -> config(t).setTeamSpawnPoints(points),
                        t -> config(t).templateTeamSpawnPoints().size() < 2,
                        (t, p) -> {
                            var points = new ArrayList<>(config(t).templateTeamSpawnPoints());
                            points.add(p);
                            config(t).setTeamSpawnPoints(points);
                        },
                        t -> config(t).setTeamSpawnPoints(List.of()),
                        t -> config(t).templateTeamSpawnPoints().size()),
                new Gates("outer", GateList.OUTER),
                new Gates("inner", GateList.CENTER));
    }

    @Override
    public List<String> validate(PrepareSession session) {
        var errors = super.validate(session);
        try {
            config(session.getTarget()).validateMap();
        } catch (IllegalArgumentException invalid) {
            errors.add(
                    MessageConfig.codeText(
                            "studio.games.FrostHunter.invalid", invalid.getMessage()));
        }
        return errors;
    }

    private static final class Gates extends PrepareStep {
        private final GateList group;

        Gates(String name, GateList group) {
            super(
                    name + "_gates",
                    title(name),
                    hint(name),
                    Material.PACKED_ICE,
                    StepCaptureType.LIST);
            this.group = group;
        }

        @Override
        public boolean requiresWorldEdit() {
            return true;
        }

        @Override
        public boolean isSet(PrepareSession session) {
            return session != null;
        }

        @Override
        public Component listAddLabel() {
            return title("add-gate");
        }

        @Override
        public Component listAddHint() {
            return hint("add-gate");
        }

        private List<Gate> gates(PrepareSession session) {
            return config(session.getTarget()).templateGates(group);
        }

        @Override
        public int listCount(PrepareSession session) {
            return gates(session).size();
        }

        private String store(PrepareSession session, List<Gate> gates) {
            config(session.getTarget()).setGates(group, gates);
            session.markDirty();
            return CoreMessages.formatAdminSuccess(
                    MessageConfig.codeText("studio.games.FrostHunter.gate", gates.size()));
        }

        private String captureGate(PrepareSession session, Player player, int index) {
            var values = new ArrayList<>(gates(session));
            Gate gate;
            try {
                var selection =
                        session.getPlugin().getWorldEditManager().getPlayerSelection(player, true);
                gate = new Gate(selection[0], selection[1]);
            } catch (Exception missing) {
                return CoreMessages.formatAdminError(
                        MapEditorMessages.MAP_EDITOR_STEP_SELECT_TWO_WORLDEDIT_ENDPOINTS);
            }
            if (index == values.size()) values.add(gate);
            else values.set(index, gate);
            return store(session, values);
        }

        @Override
        public String listAdd(PrepareSession session, Player player) {
            return captureGate(session, player, listCount(session));
        }

        @Override
        public String listEdit(PrepareSession session, Player player, int index) {
            if (index < 0 || index >= listCount(session)) return null;
            return captureGate(session, player, index);
        }

        @Override
        public String listClear(PrepareSession session, Player player) {
            return store(session, List.of());
        }

        @Override
        public String listRemove(PrepareSession session, Player player, int index) {
            var values = new ArrayList<>(gates(session));
            if (index < 0 || index >= values.size()) return null;
            values.remove(index);
            return store(session, values);
        }

        @Override
        public String listSetOrder(PrepareSession session, Player player, int index, int order) {
            var values = new ArrayList<>(gates(session));
            if (index < 0 || index >= values.size() || order < 1 || order > values.size())
                return CoreMessages.formatAdminError(
                        MapEditorMessages.MAP_EDITOR_STEP_SERIAL_NUMBER_BETWEEN.replace(
                                "%max%", String.valueOf(values.size())));
            values.add(order - 1, values.remove(index));
            return store(session, values);
        }

        @Override
        public List<ListEntry> listEntries(PrepareSession session) {
            var entries = new ArrayList<ListEntry>();
            for (var gate : gates(session)) {
                entries.add(
                        new ListEntry(
                                GuiConfig.text(
                                        ITEMS + "gate.title", Map.of("number", entries.size() + 1)),
                                List.of(gate.min() + " → " + gate.max())));
            }
            return entries;
        }
    }
}
