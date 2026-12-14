package ink.ziip.championshipscore.games.prepare.buildmart;

import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.core.game.setup.SetupTarget;
import ink.ziip.championshipscore.games.buildmart.config.BuildMartConfig;
import ink.ziip.championshipscore.games.prepare.PrepareSession;
import ink.ziip.championshipscore.games.prepare.PrepareSessionManager;
import ink.ziip.championshipscore.games.prepare.PrepareStep;
import ink.ziip.championshipscore.games.prepare.StepCaptureType;
import ink.ziip.championshipscore.games.prepare.gui.BuildMartMaterialZoneGui;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.Map;

/**
 * Repeated Build Mart resource-area editor: each WorldEdit cuboid retains its original block
 * snapshot.
 */
public final class BuildMartMaterialZoneStep extends PrepareStep {
    public BuildMartMaterialZoneStep() {
        super(
                "material_zones",
                LegacyText.component(
                        GuiConfig.text("map-editor.menus.step-list.items.material-zone.title")),
                LegacyText.component(
                        GuiConfig.line(
                                "map-editor.menus.step-list.games.build-mart.items.material-zone-step.lore",
                                0)),
                Material.CHEST,
                StepCaptureType.SELECT);
    }

    @Override
    public boolean isSet(PrepareSession session) {
        // Material areas are optional: maps without them retain their existing resource layout.
        return session != null;
    }

    @Override
    public String stateText(PrepareSession session) {
        if (session == null) return null;
        int count = config(session.getTarget()).getMaterialZones().size();
        return count == 0
                ? GuiConfig.text("map-editor.menus.step-list.items.status.states.unset.title")
                : GuiConfig.text(
                        "map-editor.menus.step-list.games.build-mart.items.material-zone-step.states.set.title",
                        Map.of("count", count));
    }

    @Override
    public void openSelection(
            @NotNull PrepareSessionManager manager,
            @NotNull Player player,
            @NotNull PrepareSession session) {
        BuildMartMaterialZoneGui.open(manager, player, session, this);
    }

    private static BuildMartConfig config(SetupTarget target) {
        return (BuildMartConfig) target.config();
    }
}
