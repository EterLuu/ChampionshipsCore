package ink.ziip.championshipscore.spi.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

class GameTypeEnumTest {
    @Test
    void guideUsesCanonicalCommandAndConfigurationNames() throws IOException {
        var root = Path.of("").toAbsolutePath();
        if (!Files.isDirectory(root.resolve("docs"))) root = root.getParent().getParent();
        var guide = Files.readString(root.resolve("docs/02-games/01-games.md"));
        var row = Pattern.compile("(?m)^\\| \\[.+?\\]\\(#.+?\\) \\| `([^`]+)` \\| `([^`]+)` \\|$");
        var documented =
                row.matcher(guide)
                        .results()
                        .collect(Collectors.toMap(m -> m.group(1), m -> m.group(2)));
        var games =
                Arrays.stream(GameTypeEnum.values())
                        .collect(
                                Collectors.toMap(
                                        GameTypeEnum::commandName,
                                        GameTypeEnum::configurationName));
        assertEquals(games, documented);
        for (var game : GameTypeEnum.values()) assertEquals(game.name(), game.configurationName());
    }

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource(
            nullValues = "null",
            value = {
                "mine-hunt, MineHunt",
                "minehunt, MineHunt",
                "frosthunter, FrostHunter",
                "battle-box, BattleBox",
                "FrostbiteShowdown, FrostbiteShowdown",
                "frostbite-showdown, FrostbiteShowdown",
                "FrostbiteFrenzy, FrostbiteShowdown",
                "frostbite-frenzy, FrostbiteShowdown",
                "frostbite, FrostbiteShowdown",
                "FrostbiteConquest, FrostbiteConquest",
                "frostbite-conquest, FrostbiteConquest",
                "PARKOUR_WARRIOR, ParkourWarrior",
                "lasershowdown, LaserShowdown",
                "LaserShowdown, LaserShowdown",
                "riptide, RiptideRush",
                "riptide-rush, RiptideRush",
                // Removed games and their old aliases must not resolve to a current game.
                "snowball, null",
                "SnowballShowdown, null",
                "raft, null",
                "RaftSurvival, null",
                "not-a-game, null"
            })
    void parsesCanonicalNamesCaseInsensitively(String command, GameTypeEnum expected) {
        assertEquals(expected, GameTypeEnum.fromCommand(command), command);
    }

    @Test
    void persistedNamesAreExactExceptForTheFormerFrostbiteName() {
        for (var game : GameTypeEnum.values())
            assertEquals(game, GameTypeEnum.fromStored(game.name()));
        assertEquals(GameTypeEnum.FrostbiteShowdown, GameTypeEnum.fromStored("FrostbiteFrenzy"));
        for (var name : new String[] {"", "frostbite-showdown", "frostbitefrenzy", "Frostbite"})
            assertThrows(IllegalArgumentException.class, () -> GameTypeEnum.fromStored(name));
    }

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource({
        "MineHunt, minehunt",
        "FrostHunter, frosthunter",
        "LaserShowdown, lasershowdown",
        "AceRace, acerace",
        "DragonEggCarnival, dragoneggcarnival",
        "RiptideRush, riptide"
    })
    void exposesTheSameTokensUsedByStartCommands(GameTypeEnum game, String token) {
        assertEquals(token, game.commandName());
    }
}
