package ink.ziip.championshipscore.api.event;

import static ink.ziip.championshipscore.support.TestObjects.allocate;
import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

class EventStateStoreTest {
    private static final List<GameTypeEnum> POOL =
            List.of(
                    GameTypeEnum.Bingo,
                    GameTypeEnum.ParkourTag,
                    GameTypeEnum.BattleBox,
                    GameTypeEnum.TNTRun,
                    GameTypeEnum.SkyWars,
                    GameTypeEnum.TGTTOS,
                    GameTypeEnum.AceRace,
                    GameTypeEnum.LaserBox);

    @TempDir Path directory;

    @Test
    void activeEventAllowsOnlyItsConfiguredGames() {
        EventStateStore.ActiveEvent event =
                new EventStateStore.ActiveEvent(
                        "id",
                        "s4cc",
                        "赛事",
                        false,
                        List.of(
                                new EventStateStore.EventGame(GameTypeEnum.Bingo, "default", "宾果"),
                                new EventStateStore.EventGame(
                                        GameTypeEnum.BuildMart, "default", "建造市场")),
                        List.of(1D, 1.5D));

        assertTrue(event.allows(GameTypeEnum.Bingo));
        assertTrue(event.allows(GameTypeEnum.BuildMart));
        assertFalse(event.allows(GameTypeEnum.TGTTOS));
    }

    @Test
    void loadsAPoolWithFewerRoundsThanGamesAndOneFinale() throws Exception {
        EventStateStore store = store();
        store.save(
                event(Stream.concat(POOL.stream(), Stream.of(GameTypeEnum.Dodgebolt)).toList(), 6));

        EventStateStore.ActiveEvent loaded = store.load();
        assertNotNull(loaded);
        assertEquals(9, loaded.games().size());
        assertEquals(6, loaded.roundMultipliers().size());
    }

    @Test
    void rejectsMoreRoundsThanScoringGamesOrSeveralFinales() throws Exception {
        EventStateStore store = store();
        store.save(event(POOL.subList(0, 5), 6));
        assertNull(store.load());
        store.save(event(List.of(GameTypeEnum.Bingo), 0));
        assertNull(store.load());
        store.save(
                event(
                        List.of(
                                GameTypeEnum.Bingo,
                                GameTypeEnum.Dodgebolt,
                                GameTypeEnum.SulfurSoccer),
                        1));
        assertNull(store.load());
    }

    private EventStateStore store() throws Exception {
        ChampionshipsCore plugin = allocate(ChampionshipsCore.class);
        set(plugin, "dataFolder", directory.toFile());
        return new EventStateStore(plugin);
    }

    private static EventTeamImport.Event event(List<GameTypeEnum> games, int rounds) {
        return new EventTeamImport.Event(
                UUID.randomUUID().toString(),
                "s4cc",
                "赛事",
                "READY",
                games.stream()
                        .map(game -> new EventTeamImport.Game(game.name(), "s4cc", game.name()))
                        .toList(),
                Collections.nCopies(rounds, 1D));
    }
}
