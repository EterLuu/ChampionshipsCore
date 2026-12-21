package ink.ziip.championshipscore.worker.runtime.bingo;

import ink.ziip.championshipscore.platform.bukkit.bingo.kit.BingoStarterKitService;
import ink.ziip.championshipscore.platform.bukkit.movement.MovementAuthority;
import ink.ziip.championshipscore.platform.bukkit.scoreboard.TeamColors;
import ink.ziip.championshipscore.protocol.model.TeamSnapshot;
import ink.ziip.championshipscore.protocol.model.WorldMatchPresentation;
import ink.ziip.championshipscore.worker.presentation.WorkerPresentationService;

import net.kyori.adventure.text.format.TextDecoration;

import org.bukkit.entity.Player;

/** Worker adapter that supplies the frozen team's colour to the shared starter-kit service. */
public final class WorkerStarterKit {
    private WorkerStarterKit() {}

    static void give(
            MovementAuthority movement,
            Player player,
            TeamSnapshot team,
            WorldMatchPresentation presentation,
            ink.ziip.championshipscore.protocol.bingo.rules.BingoRemix remix) {
        give(movement, player, team, presentation, remix, false);
    }

    public static void give(
            MovementAuthority movement,
            Player player,
            TeamSnapshot team,
            WorldMatchPresentation presentation,
            ink.ziip.championshipscore.protocol.bingo.rules.BingoRemix remix,
            boolean daily) {
        BingoStarterKitService.give(
                movement,
                player,
                TeamColors.fromHex(team.colorCode()),
                WorkerPresentationService.message(
                                presentation, "compass.item_name", "{0}", team.name())
                        .decoration(TextDecoration.ITALIC, false),
                java.util.List.of(
                        WorkerPresentationService.message(presentation, "compass.item_hint")
                                .decoration(TextDecoration.ITALIC, false)),
                remix,
                daily);
    }
}
