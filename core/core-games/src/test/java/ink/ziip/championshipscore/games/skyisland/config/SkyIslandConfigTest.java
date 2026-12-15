package ink.ziip.championshipscore.games.skyisland.config;

import static ink.ziip.championshipscore.support.TestObjects.allocate;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.TestPlugin;

import org.junit.jupiter.api.Test;

import java.util.List;

class SkyIslandConfigTest {
    @Test
    void registrationOwnsMechanicsAndPathRegardlessOfMapName() throws Exception {
        var plugin = allocate(TestPlugin.class);
        for (var game : List.of(GameTypeEnum.SkyWars, GameTypeEnum.SkyBlockle)) {
            var config = new SkyIslandConfig(plugin, game, "renamed");
            assertEquals("games/" + game.commandName() + "/renamed.yml", config.getFileName());
            assertEquals(game.commandName() + "/map.yml", config.getResourceName());
            config.setTimer(240);
            config.setTimeDisableHealthRegain(20);
            config.setBoundaryRadius(90);
            config.setBoundaryDefaultHeight(160);
            config.setBoundaryMiddleHeight(142);
            config.setBoundaryLowestHeight(106);
            config.setShrinkTime(List.of("210:5:0:142"));
            boolean longGame = game == GameTypeEnum.SkyBlockle;
            config.setSpawnHappyGhast(120);
            config.loadCustomFileOptions();
            assertEquals(120, config.getSettings().rules().spawnHappyGhastAtRemainingSeconds());
            config.setSpawnHappyGhast(longGame ? null : 241);
            assertThrows(IllegalArgumentException.class, config::loadCustomFileOptions);
            config.setSpawnHappyGhast(longGame ? 120 : null);
            config.loadCustomFileOptions();
            assertEquals(
                    longGame,
                    config.getSettings().rules().spawnHappyGhastAtRemainingSeconds() != null);
        }
    }
}
