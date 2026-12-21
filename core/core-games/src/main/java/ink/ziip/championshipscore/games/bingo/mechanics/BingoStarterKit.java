package ink.ziip.championshipscore.games.bingo.mechanics;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.presentation.bingo.MessageService;
import ink.ziip.championshipscore.games.bingo.task.AdvancementTask;
import ink.ziip.championshipscore.games.bingo.task.AllOfTask;
import ink.ziip.championshipscore.games.bingo.task.ItemTask;
import ink.ziip.championshipscore.games.bingo.task.OneOfTask;
import ink.ziip.championshipscore.games.bingo.task.TaskData;
import ink.ziip.championshipscore.platform.bukkit.bingo.kit.BingoStarterKitService;
import ink.ziip.championshipscore.platform.bukkit.movement.MovementAuthority;
import ink.ziip.championshipscore.platform.bukkit.scoreboard.TeamColors;

import org.bukkit.entity.Player;

import java.util.List;
import java.util.Set;

/** Core adapter around the shared local/worker Bingo starter-kit implementation. */
public final class BingoStarterKit {
    private BingoStarterKit() {}

    public static void give(MovementAuthority movement, Player player, ChampionshipTeam team) {
        give(
                movement,
                player,
                team,
                ink.ziip.championshipscore.protocol.bingo.rules.BingoRemix.NONE);
    }

    public static void give(
            MovementAuthority movement,
            Player player,
            ChampionshipTeam team,
            ink.ziip.championshipscore.protocol.bingo.rules.BingoRemix remix) {
        give(movement, player, team, remix, false);
    }

    public static void give(
            MovementAuthority movement,
            Player player,
            ChampionshipTeam team,
            ink.ziip.championshipscore.protocol.bingo.rules.BingoRemix remix,
            boolean daily) {
        if (player != null && team != null) {
            MessageService messages = MessageService.global();
            BingoStarterKitService.give(
                    movement,
                    player,
                    TeamColors.fromHex(team.getColorCode()),
                    messages.component("compass.item_name", team.getName()),
                    List.of(messages.component("compass.item_hint")),
                    remix,
                    daily);
        }
    }

    public static boolean hasKit(Player player) {
        return BingoStarterKitService.hasKit(player);
    }

    public static boolean trivialises(TaskData task) {
        if (task instanceof ItemTask item) {
            return BingoStarterKitService.providedAmount(item.itemType()) >= item.count();
        }
        if (task instanceof OneOfTask set) {
            return set.items().stream()
                    .anyMatch(
                            material ->
                                    BingoStarterKitService.providedAmount(material) >= set.count());
        }
        if (task instanceof AllOfTask set) {
            // Auto-completable when the kit supplies every member of the complete set.
            return set.items().stream()
                    .allMatch(
                            material ->
                                    BingoStarterKitService.providedAmount(material) >= set.count());
        }
        if (task instanceof AdvancementTask advancement && advancement.advancement() != null) {
            return conflictingAdvancementKeys()
                    .contains(advancement.advancement().getKey().getKey());
        }
        return false;
    }

    public static Set<String> conflictingAdvancementKeys() {
        return BingoStarterKitService.conflictingAdvancementKeys();
    }
}
