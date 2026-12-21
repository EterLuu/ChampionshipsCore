package ink.ziip.championshipscore.worker.support;

import ink.ziip.championshipscore.platform.bukkit.bingo.presentation.FrozenBingoTaskText;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchRunMode;
import ink.ziip.championshipscore.protocol.ProtocolVersion;
import ink.ziip.championshipscore.protocol.bingo.BingoDeck;
import ink.ziip.championshipscore.protocol.bingo.BingoDifficulty;
import ink.ziip.championshipscore.protocol.bingo.BingoTaskSpec;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoIntroductionMode;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoMode;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRemix;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRuntimeRules;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoScoringRules;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoStartRules;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoVariantRules;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.model.TeamSnapshot;
import ink.ziip.championshipscore.protocol.model.WorldMatchPresentation;

import net.kyori.adventure.text.Component;

import java.util.*;

/** Frozen DAILY manifest with two single-player teams and one spectator for presentation tests. */
public final class WorkerPresentationFixture {
    private WorkerPresentationFixture() {}

    public static Map<String, String> stone() {
        var fields =
                new HashMap<>(
                        new FrozenBingoTaskText(Component.text("Stone"), List.of()).attributes());
        fields.put("display.material", "STONE");
        fields.put("display.amount", "1");
        fields.put("display.glow", "false");
        fields.put("material", "STONE");
        fields.put("count", "1");
        return Map.copyOf(fields);
    }

    public static MatchManifest manifest(
            int width, BingoRemix remix, Map<String, String> overrides) {
        var messages = new HashMap<String, String>();
        messages.put("game.name", "Bingo");
        messages.put("board.title", "Legacy title");
        messages.put("board.separator", "---");
        messages.put("board.current_game", "Game {0}");
        messages.put("board.current_status", "State {0}");
        messages.put("board.teams_header", "Teams");
        messages.put("board.team_score", "{0}:{1}:{2}:{3}/{4}");
        messages.put("board.own_team_score", "Own {0}:{1}:{2}:{3}/{4}");
        messages.put("board.footer", "Footer");
        messages.put("card.map_name", "Card {0}");
        messages.put("card.map_hint", "Open card");
        messages.put("card.spectator_map_name", "All teams");
        for (String state :
                List.of(
                        "preparation",
                        "countdown",
                        "progress",
                        "stopping",
                        "end",
                        "loading",
                        "waiting")) messages.put("sidebar.status." + state, state);
        messages.putAll(overrides);
        UUID one = UUID.nameUUIDFromBytes(new byte[] {1}),
                two = UUID.nameUUIDFromBytes(new byte[] {2});
        var teams =
                List.of(
                        new TeamSnapshot(1, "Team1", "RED", "#ff5555", List.of(one)),
                        new TeamSnapshot(2, "Team2", "BLUE", "#5555ff", List.of(two)));
        var players =
                List.of(
                        new PlayerSnapshot(one, "One", ParticipantRole.PLAYER, 1),
                        new PlayerSnapshot(two, "Two", ParticipantRole.PLAYER, 2),
                        new PlayerSnapshot(
                                UUID.nameUUIDFromBytes(new byte[] {3}),
                                "Viewer",
                                ParticipantRole.SPECTATOR,
                                null));
        var tasks = new ArrayList<BingoTaskSpec>();
        for (int i = 0; i < width * width; i++)
            tasks.add(new BingoTaskSpec(i, "stone" + i, "item", Map.of("material", "STONE")));
        return new MatchManifest(
                ProtocolVersion.CURRENT,
                UUID.randomUUID(),
                1,
                1,
                "worker",
                MatchRunMode.DAILY,
                60,
                1,
                "config",
                new BingoScoringRules(
                        width,
                        List.of(1),
                        0,
                        0,
                        0,
                        new BingoVariantRules(BingoMode.POINTS, BingoDifficulty.NORMAL, 1, remix)),
                new BingoRuntimeRules(
                        new BingoStartRules(90, 5, 100, 0, 10, 130, List.of()),
                        false,
                        45,
                        List.of(),
                        BingoIntroductionMode.ADVENTURE,
                        null,
                        null,
                        new WorldMatchPresentation(messages)),
                remix == BingoRemix.DIFFERENTIAL
                        ? new BingoDeck(
                                tasks,
                                Map.of(1, tasks, 2, tasks),
                                Map.of(one, tasks, two, tasks),
                                List.of())
                        : BingoDeck.shared(tasks),
                teams,
                players);
    }
}
