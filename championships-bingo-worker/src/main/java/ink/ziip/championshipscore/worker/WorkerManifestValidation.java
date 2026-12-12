package ink.ziip.championshipscore.worker;

import ink.ziip.championshipscore.platform.bukkit.bingo.FrozenBingoTaskText;
import ink.ziip.championshipscore.platform.bukkit.gui.BingoTaskItems;
import ink.ziip.championshipscore.platform.bukkit.gui.InventoryItems;
import ink.ziip.championshipscore.protocol.BingoContentCatalog;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.shared.presentation.BingoCardPresentation;
import ink.ziip.championshipscore.shared.presentation.BingoTaskPresentation;
import ink.ziip.championshipscore.shared.presentation.PlayerListPresentation;
import ink.ziip.championshipscore.shared.presentation.SpectatorControlsPresentation;

import java.util.List;

final class WorkerManifestValidation {
    private WorkerManifestValidation() {}

    static SpectatorControlsPresentation validate(MatchManifest manifest) {
        manifest.deck()
                .layouts()
                .flatMap(List::stream)
                .forEach(
                        task -> {
                            BingoContentCatalog.worker().requireSupported(task);
                            FrozenBingoTaskText.from(task.attributes());
                        });
        ink.ziip.championshipscore.shared.presentation.PlayerTextFormat.from(
                manifest.runtimeRules().presentation().messages());
        var controls = SpectatorControlsPresentation.from(manifest.runtimeRules().presentation());
        controls.items().values().forEach(InventoryItems::material);
        var cardMenu = BingoCardPresentation.from(manifest.runtimeRules().presentation());
        cardMenu.layout(manifest.scoring().cardWidth());
        InventoryItems.material(cardMenu.info());
        BingoTaskItems.validate(BingoTaskPresentation.from(manifest.runtimeRules().presentation()));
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
        return controls;
    }
}
