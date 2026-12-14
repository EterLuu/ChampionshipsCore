package ink.ziip.championshipscore.presentation.sidebar;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.battlebox.runtime.BattleBoxArea;
import ink.ziip.championshipscore.api.game.bingo.runtime.BingoArea;
import ink.ziip.championshipscore.api.game.manager.GameManager;
import ink.ziip.championshipscore.api.game.manager.ParticipantFixture;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.platform.bukkit.scoreboard.SharedSidebar;

import net.kyori.adventure.text.Component;

import org.bukkit.Server;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

class CoreSidebarManagerTest {
    @Test
    void localBingoWithoutARoundContributesZeroTasksAndOnlyRequestedRankingRows() throws Exception {
        var config = SidebarConfiguration.load(new File("src/main/resources/scoreboards.yml"));
        var values = new HashMap<String, String>();
        var area = allocate(BingoArea.class);
        for (boolean ranking : List.of(true, false)) {
            var lines = ranking ? List.of("{ranking}") : List.of("{viewer.tasks}");
            var sidebar =
                    new SidebarContribution(
                            config,
                            config.game(GameTypeEnum.Bingo),
                            values,
                            UUID.randomUUID(),
                            null,
                            true,
                            lines,
                            lines.size());
            area.contributeSidebar(sidebar);
            assertEquals("0", values.get("viewer.tasks"));
            assertEquals(
                    List.of(ranking ? config.value("ranking.none", "") : "{ranking}"),
                    sidebar.expand("{ranking}"));
        }
    }

    @ParameterizedTest
    @EnumSource(GameTypeEnum.class)
    void eliminatedRosterMemberUsesTheSpectatorViewUntilRestored(GameTypeEnum game)
            throws Exception {
        var plugin = allocate(ChampionshipsCore.class);
        var games = allocate(GameManager.class);
        set(plugin, "gameManager", games);
        var spectators = games.getSpectatorManager();
        set(spectators, "loaded", true);
        var area = allocate(BattleBoxArea.class);
        set(area, "gameTypeEnum", game);
        UUID id = UUID.randomUUID();
        new ParticipantFixture(games).claim(area, id);
        var manager = new CoreSidebarManager(plugin);
        assertFalse(manager.gameView(id).spectator());
        games.presence().participantSpectating(id, area, true);
        assertSame(area, games.getBasePlayerArea(id));
        assertEquals(new CoreSidebarManager.GameView(area, true), manager.gameView(id));

        games.presence().participantSpectating(id, area, false);
        assertEquals(new CoreSidebarManager.GameView(area, false), manager.gameView(id));
    }

    @Test
    void repeatedInvalidationsShareOneScheduledRenderAndUnloadCancelsIt() throws Exception {
        var plugin = allocate(ChampionshipsCore.class);
        var manager = new CoreSidebarManager(plugin);
        var tasks = new ArrayList<Runnable>();
        var renders = new AtomicInteger();
        var cancelled = new AtomicInteger();
        var scheduler =
                proxy(
                        BukkitScheduler.class,
                        (p, m, a) -> {
                            assertEquals("runTask", m.getName());
                            tasks.add((Runnable) a[1]);
                            return proxy(
                                    BukkitTask.class,
                                    (task, method, args) -> {
                                        if (method.getName().equals("cancel"))
                                            cancelled.incrementAndGet();
                                        return null;
                                    });
                        });
        set(
                plugin,
                "server",
                proxy(
                        Server.class,
                        (p, m, a) -> {
                            if (m.getName().equals("getScheduler")) return scheduler;
                            assertEquals("getOnlinePlayers", m.getName());
                            renders.incrementAndGet();
                            return List.of();
                        }));
        set(plugin, "isEnabled", true);
        set(manager, "sidebar", new SharedSidebar("test", Component.empty()));
        for (int i = 0; i < 9; i++) manager.invalidateAll();
        assertEquals(0, renders.get());
        assertEquals(1, tasks.size());
        tasks.removeFirst().run();
        assertEquals(1, renders.get());
        manager.invalidateAll();
        manager.unload();
        assertEquals(1, cancelled.get());
        tasks.removeFirst().run();
        assertEquals(1, renders.get());
    }

    @Test
    void holderListKeepsOnePlayerPerLineAndFitsTheSidebar() {
        List<UUID> holders = IntStream.rangeClosed(1, 6).mapToObj(i -> new UUID(0, i)).toList();
        UUID viewer = holders.getLast();
        var rows =
                CoreSidebarManager.holderRows(
                        holders, viewer, 11, id -> "P" + id.getLeastSignificantBits());
        assertEquals(
                List.of(
                        "P6",
                        "P1",
                        "P2",
                        "P3",
                        MessageConfig.codeText("hoty-items.more-holders", 2)),
                rows);
        assertEquals(
                List.of(MessageConfig.codeText("hoty-items.more-holders", 6)),
                CoreSidebarManager.holderRows(holders, viewer, 15, UUID::toString));
        assertEquals(
                List.of(MessageConfig.codeText("hoty-items.holders-none")),
                CoreSidebarManager.holderRows(List.of(), viewer, 12, UUID::toString));
    }

    @Test
    void selectsTopEightAndAppendsOutOfRangeViewerLikeBingo() {
        List<Integer> ranked = List.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10);

        assertEquals(
                List.of(1, 2, 3, 4, 5, 6, 7, 8, 10),
                CoreSidebarManager.selectRankingRows(ranked, 10));
        assertEquals(
                List.of(1, 2, 3, 4, 5, 6, 7, 8), CoreSidebarManager.selectRankingRows(ranked, 3));
    }
}
