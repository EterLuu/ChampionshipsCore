package ink.ziip.championshipscore.worker;

import ink.ziip.championshipscore.platform.bukkit.bingo.BingoStarterKitService;
import ink.ziip.championshipscore.platform.bukkit.movement.MovementAuthority;
import ink.ziip.championshipscore.protocol.BingoPresentation;
import ink.ziip.championshipscore.protocol.TeamSnapshot;

import net.kyori.adventure.text.format.TextDecoration;

import org.bukkit.Color;
import org.bukkit.entity.Player;

/** Worker adapter that supplies the frozen team's colour to the shared starter-kit service. */
final class WorkerStarterKit {
    private WorkerStarterKit() {}

    static void give(
            MovementAuthority movement,
            Player player,
            TeamSnapshot team,
            BingoPresentation presentation,
            ink.ziip.championshipscore.protocol.BingoRemix remix) {
        give(movement, player, team, presentation, remix, false);
    }

    static void give(
            MovementAuthority movement,
            Player player,
            TeamSnapshot team,
            BingoPresentation presentation,
            ink.ziip.championshipscore.protocol.BingoRemix remix,
            boolean daily) {
        BingoStarterKitService.give(
                movement,
                player,
                color(team.colorCode()),
                WorkerPresentationService.message(
                                presentation, "compass.item_name", "{0}", team.name())
                        .decoration(TextDecoration.ITALIC, false),
                java.util.List.of(
                        WorkerPresentationService.message(presentation, "compass.item_hint")
                                .decoration(TextDecoration.ITALIC, false)),
                remix,
                daily);
    }

    private static Color color(String hex) {
        try {
            String value = hex.startsWith("#") ? hex.substring(1) : hex;
            return Color.fromRGB(Integer.parseInt(value, 16));
        } catch (RuntimeException ignored) {
            return Color.WHITE;
        }
    }
}
