package ink.ziip.championshipscore.api.game.manager;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.area.prepare.PrepareSession;
import ink.ziip.championshipscore.api.game.area.prepare.PrepareSessionManager;
import ink.ziip.championshipscore.api.game.model.GameRunMode;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.game.riptiderush.editor.RiptideCourseTrial;
import ink.ziip.championshipscore.api.game.riptiderush.runtime.RiptideRushArea;
import ink.ziip.championshipscore.api.game.spectate.SpectatorFixture;

import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.util.*;

class EditorOwnershipTest {
    @Test
    void liveSeatRoundHoldAndExternalViewerAllPreventEditorEntryAndLateTrialRestore()
            throws Exception {
        var core = allocate(ChampionshipsCore.class);
        var manager = allocate(GameManager.class);
        var registry = new ParticipantRegistry();
        set(manager, "participants", registry);
        set(manager, "plugin", core);
        set(core, "gameManager", manager);
        var editor = allocate(PrepareSessionManager.class);
        set(editor, "plugin", core);
        set(core, "prepareSessionManager", editor);
        var id = UUID.randomUUID();
        var area = allocate(RiptideRushArea.class);
        gameMode(area, GameRunMode.EVENT);
        set(area, "gameTypeEnum", GameTypeEnum.RiptideRush);
        var session = allocate(PrepareSession.class);
        var trial = allocate(RiptideCourseTrial.class);
        List<String> messages = new ArrayList<>();
        Player player =
                proxy(
                        Player.class,
                        (p, m, args) ->
                                switch (m.getName()) {
                                    case "getUniqueId" -> id;
                                    case "isOnline" -> true;
                                    case "sendMessage" -> {
                                        messages.add(args[0].toString());
                                        yield null;
                                    }
                                    default ->
                                            throw new AssertionError(
                                                    "A stale editor changed the player: "
                                                            + m.getName());
                                });
        set(trial, "player", player);
        set(trial, "manager", editor);
        set(trial, "session", session);
        var restore = RiptideCourseTrial.class.getDeclaredMethod("restorePlayer", String.class);
        restore.setAccessible(true);
        var bukkit = field(Bukkit.class, "server");
        var original = bukkit.get(null);
        bukkit.set(
                null,
                proxy(
                        Server.class,
                        (p, m, args) -> m.getName().equals("getPlayer") ? player : null));
        try {

            manager.presence().enterEditor(id, session);
            assertTrue(editor.currentConnection(player, session));
            assertFalse(manager.canJoinSpectatorArea(player, area));
            manager.presence().exitEditor(id, session);
            var seat = registry.claim(area, List.of(), List.of(id), true);
            editor.enterSession(player, GameTypeEnum.SkyWars, "other");
            editor.createAndEnter(player, GameTypeEnum.SkyWars, "other");
            assertFalse(editor.isEditing(id));
            assertFalse(manager.presence().enterEditor(id, session));
            assertFalse(editor.currentConnection(player, session));
            restore.invoke(trial, "trial ended");
            registry.release(seat, ParticipantRegistry.Exit.NEXT_ROUND);
            assertTrue(manager.hasGameAssignment(id));
            restore.invoke(trial, "round hold");

            editor.enterSession(player, GameTypeEnum.SkyWars, "other");
            registry.endEvent(GameTypeEnum.RiptideRush);
            assertFalse(manager.hasGameAssignment(id));
            var daily = allocate(ink.ziip.championshipscore.api.daily.DailyManager.class);
            manager.presence().queue(Set.of(id), GameTypeEnum.AceRace);
            set(core, "dailyManager", daily);
            editor.enterSession(player, GameTypeEnum.SkyWars, "other");
            editor.createAndEnter(player, GameTypeEnum.SkyWars, "other");
            assertFalse(editor.isEditing(id));
            set(core, "dailyManager", null);
            manager.presence().leaveQueue(id, GameTypeEnum.AceRace);
            SpectatorFixture.assign(manager, id, area);
            editor.enterSession(player, GameTypeEnum.SkyWars, "other");
            assertEquals(6, messages.size());
            assertFalse(editor.isEditing(id));
        } finally {
            bukkit.set(null, original);
        }
    }
}
