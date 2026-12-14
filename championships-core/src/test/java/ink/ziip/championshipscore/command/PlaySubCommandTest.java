package ink.ziip.championshipscore.command;

import static ink.ziip.championshipscore.support.TestObjects.allocate;
import static ink.ziip.championshipscore.support.TestObjects.proxy;
import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.daily.DailyManager;
import ink.ziip.championshipscore.api.game.bingo.execution.RemoteBingoInstance;
import ink.ziip.championshipscore.api.game.manager.GameManager;
import ink.ziip.championshipscore.api.game.manager.GameModule;
import ink.ziip.championshipscore.api.game.manager.ParticipantFixture;
import ink.ziip.championshipscore.api.game.model.GameRunMode;
import ink.ziip.championshipscore.api.game.model.ServerMode;
import ink.ziip.championshipscore.configuration.ConfigurationStateExtension;
import ink.ziip.championshipscore.configuration.config.message.DailyMessages;
import ink.ziip.championshipscore.configuration.config.message.GameMessages;

import org.bukkit.entity.Player;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@ExtendWith(ConfigurationStateExtension.class)
class PlaySubCommandTest {
    private final UUID playerId = UUID.randomUUID();
    private final List<String> messages = new ArrayList<>();
    private RecordingGames games;
    private DailyManager daily;
    private PlaySubCommand command;
    private Player player;

    @BeforeEach
    void setUp() throws Exception {
        var plugin = allocate(ChampionshipsCore.class);
        games = allocate(RecordingGames.class);
        daily = new DailyManager(plugin, null);

        set(plugin, "dailyManager", daily);
        set(plugin, "gameManager", games);
        command = allocate(PlaySubCommand.class);
        set(command, "plugin", plugin);
        player =
                proxy(
                        Player.class,
                        (p, method, args) ->
                                switch (method.getName()) {
                                    case "getUniqueId" -> playerId;
                                    case "sendMessage" -> {
                                        messages.add((String) args[0]);
                                        yield null;
                                    }
                                    default -> throw new AssertionError(method.getName());
                                });
        DailyMessages.DAILY_PREFIX = "";
        DailyMessages.DAILY_PREFIXED = "%message%";
        DailyMessages.DAILY_LEAVE_DAILY_ONLY = "daily only";
        GameMessages.SPECTATOR_LEAVING_AREA = "leaving";
    }

    @ParameterizedTest
    @EnumSource(GameRunMode.class)
    void viewerCanUsePlayLeaveOnlyForADailyMatch(GameRunMode mode) throws Exception {
        boolean dailyMatch = mode == GameRunMode.DAILY;
        set(daily, "serverMode", dailyMatch ? ServerMode.CHAMPIONSHIP : ServerMode.DAILY);
        ink.ziip.championshipscore.api.game.spectate.SpectatorFixture.assign(
                games, playerId, match(mode));

        assertTrue(command.onCommand(player, null, "cc", new String[] {"leave"}));

        assertEquals(dailyMatch ? 1 : 0, games.viewerLeaves);
        assertEquals(List.of(dailyMatch ? "leaving" : "daily only"), messages);
    }

    @ParameterizedTest
    @EnumSource(value = GameRunMode.class, names = "DAILY", mode = EnumSource.Mode.EXCLUDE)
    void nonDailyParticipantIsDeniedEvenInADailyLobby(GameRunMode mode) throws Exception {
        set(daily, "serverMode", ServerMode.DAILY);
        new ink.ziip.championshipscore.api.game.spectate.SpectatorFixture(
                        games.getSpectatorManager())
                .clear();
        new ParticipantFixture(games).claim(match(mode), playerId);

        assertTrue(command.onCommand(player, null, "cc", new String[] {"leave"}));

        assertEquals(0, games.viewerLeaves);
        assertEquals(List.of("daily only"), messages);
    }

    private static RemoteBingoInstance match(GameRunMode mode) throws Exception {
        var instance = allocate(RemoteBingoInstance.class);
        ink.ziip.championshipscore.support.TestObjects.gameMode(instance, mode);
        return instance;
    }

    private static final class RecordingGames extends GameManager {
        private int viewerLeaves;

        private RecordingGames(ChampionshipsCore plugin) {
            super(plugin, GameModule::createAll);
        }

        @Override
        public boolean leaveSpectating(Player player) {
            viewerLeaves++;
            return true;
        }
    }
}
