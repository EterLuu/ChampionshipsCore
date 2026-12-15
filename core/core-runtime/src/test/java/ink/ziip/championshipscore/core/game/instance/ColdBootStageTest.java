package ink.ziip.championshipscore.core.game.instance;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.TestArena;
import ink.ziip.championshipscore.support.TestPlugin;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

class ColdBootStageTest {
    @Test
    void onlyTheInitialEndIsPresentedAsInitialization() throws Exception {
        var plugin = allocate(TestPlugin.class);
        var messages = new ArrayList<String>();
        var logger = Logger.getAnonymousLogger();
        logger.setFilter(
                record -> {
                    messages.add(record.getMessage());
                    return false;
                });
        set(plugin, "logger", logger);
        ArenaSlot<?> area = allocate(TestArena.class);
        set(area, "plugin", plugin);
        set(area, "gameTypeEnum", GameTypeEnum.SkyWars);
        set(area, "gameStageEnum", GameStageEnum.END);

        area.logGame(Level.INFO, "world", "load");
        assertEquals(GameStageEnum.END, area.getGameStageEnum());
        assertTrue(
                messages.getFirst()
                        .contains(
                                MessageConfig.codeText("base-game-instance.initializing")
                                        + " · world"));
        assertFalse(messages.getFirst().contains("END ·"));

        for (var stage :
                List.of(
                        GameStageEnum.WAITING,
                        GameStageEnum.PREPARATION,
                        GameStageEnum.COUNTDOWN,
                        GameStageEnum.PROGRESS,
                        GameStageEnum.END)) area.transitionTo(stage);
        area.logGame(Level.INFO, "world", "reset");
        assertTrue(messages.getLast().contains("END · world | reset"));
    }
}
