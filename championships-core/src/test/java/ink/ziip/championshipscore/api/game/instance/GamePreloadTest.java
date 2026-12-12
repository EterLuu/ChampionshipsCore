package ink.ziip.championshipscore.api.game.instance;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.battlebox.runtime.BattleBoxArea;
import ink.ziip.championshipscore.api.game.model.GameStageEnum;

import org.bukkit.Location;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.Test;

import java.util.*;

class GamePreloadTest {
    @Test
    void queuedCompletionOfCancelledRequestCannotStartTheSameSlotAgain() throws Exception {
        var callbacks = new ArrayList<Runnable>();
        var area = allocate(Area.class);
        var plugin = allocate(ChampionshipsCore.class);
        set(plugin, "loaded", true);
        set(area, "plugin", plugin);
        set(
                area,
                "scheduler",
                proxy(
                        BukkitScheduler.class,
                        (p, m, a) -> {
                            if (!m.getName().equals("runTask")) throw new AssertionError(m);
                            callbacks.add((Runnable) a[1]);
                            return null;
                        }));
        set(area, "gameStageEnum", GameStageEnum.LOADING);
        area.preload().begin();
        area.preload().close();
        area.preload().begin();
        assertEquals(2, callbacks.size());
        callbacks.getFirst().run();
        assertEquals(0, area.starts);
        callbacks.getLast().run();
        assertEquals(1, area.starts);
    }

    private static final class Area extends BattleBoxArea {
        private int starts;

        Area() {
            super(null, null);
        }

        @Override
        protected Collection<Location> getStartPreloadLocations() {
            return List.of();
        }

        @Override
        protected Location resolveIntroductionSpawnPoint() {
            return null;
        }

        @Override
        public void resetPlayerHealthFoodEffectLevelInventory() {}

        @Override
        protected void prepareArena() {
            starts++;
            transitionTo(GameStageEnum.END);
        }
    }
}
