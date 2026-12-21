package ink.ziip.championshipscore.worker.session;

import ink.ziip.championshipscore.platform.bukkit.gui.BingoTaskItems;
import ink.ziip.championshipscore.platform.bukkit.gui.InventoryItems;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.shared.presentation.PlayerListPresentation;
import ink.ziip.championshipscore.shared.presentation.SpectatorControlsPresentation;
import ink.ziip.championshipscore.worker.presentation.WorkerTheme;
import ink.ziip.championshipscore.worker.runtime.bingo.WorkerBoard;

public final class WorkerManifestValidation {
    private WorkerManifestValidation() {}

    public record Validated(SpectatorControlsPresentation controls, WorkerBoard board) {}

    public static Validated validate(MatchManifest manifest) {
        var board = new WorkerBoard(manifest);
        ink.ziip.championshipscore.shared.presentation.PlayerTextFormat.from(
                manifest.runtimeRules().presentation().messages());
        var controls =
                SpectatorControlsPresentation.from(
                        WorkerTheme.templates(manifest.runtimeRules().presentation()));
        controls.items().values().forEach(InventoryItems::material);
        var cardMenu = board.menu();
        cardMenu.layout(manifest.scoring().cardWidth());
        InventoryItems.material(cardMenu.info());
        BingoTaskItems.validate(board.theme());
        if (manifest.runtimeRules().presentation().messages().keySet().stream()
                .anyMatch(key -> key.startsWith(PlayerListPresentation.SPECTATOR_PREFIX)))
            PlayerListPresentation.spectator(manifest.runtimeRules().presentation())
                    .items()
                    .values()
                    .forEach(InventoryItems::material);
        if (manifest.runtimeRules().presentation().messages().keySet().stream()
                .anyMatch(key -> key.startsWith(PlayerListPresentation.TEAMMATE_PREFIX)))
            PlayerListPresentation.teammates(manifest.runtimeRules().presentation())
                    .items()
                    .values()
                    .forEach(InventoryItems::material);
        return new Validated(controls, board);
    }
}
