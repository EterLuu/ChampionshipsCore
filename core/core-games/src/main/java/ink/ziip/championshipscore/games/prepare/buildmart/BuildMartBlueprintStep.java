package ink.ziip.championshipscore.games.prepare.buildmart;

import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.games.prepare.PrepareSession;
import ink.ziip.championshipscore.games.prepare.PrepareSessionManager;
import ink.ziip.championshipscore.games.prepare.PrepareStep;
import ink.ziip.championshipscore.games.prepare.StepCaptureType;
import ink.ziip.championshipscore.games.prepare.gui.BuildMartBlueprintGui;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;

import org.bukkit.Material;
import org.bukkit.entity.Player;

public final class BuildMartBlueprintStep extends PrepareStep {
    public BuildMartBlueprintStep() {
        super(
                "blueprints",
                LegacyText.component(
                        GuiConfig.text("map-editor.games.build-mart.menus.blueprints.steps.title")),
                LegacyText.component(
                        GuiConfig.line(
                                "map-editor.games.build-mart.menus.blueprints.steps.lore", 0)),
                Material.BRICKS,
                StepCaptureType.SELECT);
    }

    @Override
    public boolean isSet(PrepareSession session) {
        return true;
    }

    @Override
    public void openSelection(
            PrepareSessionManager manager, Player player, PrepareSession session) {
        BuildMartBlueprintGui.open(manager, player, session, 0);
    }
}
