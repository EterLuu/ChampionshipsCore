package ink.ziip.championshipscore.worker.presentation;

import static ink.ziip.championshipscore.worker.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.platform.bukkit.scheduler.PlatformScheduler;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.MatchStateMachine;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRemix;
import ink.ziip.championshipscore.worker.session.WorkerMatchSession;
import ink.ziip.championshipscore.worker.session.WorkerRoster;
import ink.ziip.championshipscore.worker.support.WorkerPresentationFixture;

import io.papermc.paper.threadedregions.scheduler.EntityScheduler;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

import org.bukkit.GameMode;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

class WorkerResultDisplayTest {
    @Test
    void lastClaimSurvivesSettlementWithoutOverwritingTheEndBar() throws Exception {
        var manifest =
                WorkerPresentationFixture.manifest(
                        3,
                        BingoRemix.NONE,
                        Map.of(
                                "bingo.task-completed",
                                "%player% %task% +%points%",
                                "bingo.line-completed",
                                "%team% +%points%"));
        var source = manifest.participants().getFirst();
        var session = allocate(WorkerMatchSession.class);
        var lifecycle = new MatchStateMachine();
        var state = field(MatchStateMachine.class, "state");
        var deliveries = new ArrayDeque<Runnable>();
        var chat = new ArrayList<String>();
        var mode = new AtomicReference<>(GameMode.ADVENTURE);
        var entity =
                proxy(
                        EntityScheduler.class,
                        (p, method, args) -> {
                            assertEquals("execute", method.getName());
                            deliveries.add((Runnable) args[1]);
                            return true;
                        });
        var player =
                proxy(
                        Player.class,
                        (p, m, a) ->
                                switch (m.getName()) {
                                    case "getUniqueId" -> source.uuid();
                                    case "getScheduler" -> entity;
                                    case "isOnline" -> true;
                                    case "isDead" -> false;
                                    case "getGameMode" -> mode.get();
                                    case "sendMessage" -> {
                                        chat.add(
                                                PlainTextComponentSerializer.plainText()
                                                        .serialize((Component) a[0]));
                                        yield null;
                                    }
                                    default -> throw new AssertionError(m.getName());
                                });
        var server = proxy(Server.class, (p, m, a) -> source.uuid().equals(a[0]) ? player : null);
        var plugin = proxy(Plugin.class, (p, m, a) -> server);
        set(session, "plugin", plugin);
        set(session, "manifest", manifest);
        set(session, "participants", new WorkerRoster(manifest.participants()));
        set(session, "lifecycle", lifecycle);
        set(session, "scheduler", new PlatformScheduler(plugin));

        for (var phase : List.of(MatchState.SETTLING, MatchState.FINISHED, MatchState.ABORTED)) {
            state.set(lifecycle, MatchState.RUNNING);
            WorkerResultDisplay.completion(session, source, Component.text("Done"), 1, 0);
            assertEquals(1, deliveries.size());
            state.set(lifecycle, phase);
            deliveries.remove().run();
            assertEquals(
                    phase == MatchState.ABORTED ? List.of() : List.of("One Done +1"),
                    chat,
                    phase.name());
            chat.clear();
        }
        state.set(lifecycle, MatchState.RUNNING);
        WorkerResultDisplay.completion(session, source, Component.text("Line"), 5, 4);
        assertEquals(1, deliveries.size());
        state.set(lifecycle, MatchState.SETTLING);
        deliveries.remove().run();
        assertEquals(List.of("One Line +5", "Team1 +4"), chat);
        chat.clear();
        state.set(lifecycle, MatchState.RUNNING);
        WorkerResultDisplay.completion(session, source, Component.text("Watching"), 2, 0);
        mode.set(GameMode.SPECTATOR);
        deliveries.remove().run();
        assertEquals(List.of("One Watching +2"), chat);
        chat.clear();
        mode.set(GameMode.ADVENTURE);
        WorkerResultDisplay.completion(session, source, Component.text("Late"), 1, 0);
        set(session, "released", true);
        state.set(lifecycle, MatchState.FINISHED);
        deliveries.remove().run();
        assertTrue(chat.isEmpty());
    }
}
