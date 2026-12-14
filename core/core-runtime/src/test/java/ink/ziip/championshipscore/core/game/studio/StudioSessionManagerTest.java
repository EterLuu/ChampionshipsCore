package ink.ziip.championshipscore.core.game.studio;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.core.game.manager.BaseGameInstanceManager;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.presence.ActorPresenceRegistry;
import ink.ziip.championshipscore.core.game.setup.SetupTarget;
import ink.ziip.championshipscore.core.world.*;
import ink.ziip.championshipscore.core.world.EphemeralWorldClone;
import ink.ziip.championshipscore.core.world.WorldManager;
import ink.ziip.championshipscore.core.world.WorldVirtualizationService;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

class StudioSessionManagerTest {
    @ParameterizedTest
    @ValueSource(strings = {"publish", "abort", "denied", "unload"})
    void lifecycleReleasesPresenceLeaseAndOnlyTheDraft(String action, @TempDir Path folder)
            throws Exception {
        var plugin = mock(RuntimePlugin.class);
        var games = mock(GameManager.class);
        var presence = new ActorPresenceRegistry();
        var worlds = mock(WorldManager.class);
        var server = mock(Server.class);
        var service = mock(WorldVirtualizationService.class);
        var clones = mock(EphemeralWorldClone.class);
        var manager = mock(BaseGameInstanceManager.class);
        var area = mock(BaseGameInstance.class);
        var target = mock(SetupTarget.class);
        var player = mock(Player.class);
        UUID id = UUID.randomUUID();
        var game = GameTypeEnum.AceRace;
        String name = "draft_acerace_course";
        var source = mock(World.class);
        var draft = mock(World.class);
        var spawn = new Location(draft, 0, 80, 0);
        when(plugin.getGameManager()).thenReturn(games);
        when(plugin.getWorldManager()).thenReturn(worlds);
        when(plugin.getServer()).thenReturn(server);
        when(plugin.getFolder()).thenReturn(folder);
        when(games.presence()).thenReturn(presence);
        doReturn(manager).when(games).getAreaManager(game);
        when(manager.getSetupTarget(game, "course")).thenReturn(target);
        when(manager.getArea("course")).thenReturn(area);
        when(area.acquireArenaWorlds()).thenReturn(ArenaLease.empty());
        var scheduler = mock(org.bukkit.scheduler.BukkitScheduler.class);
        when(server.getScheduler()).thenReturn(scheduler);
        doAnswer(
                        call -> {
                            ((Runnable) call.getArgument(1)).run();
                            return null;
                        })
                .when(scheduler)
                .runTask(eq(plugin), any(Runnable.class));
        when(target.worldName()).thenReturn("arena");
        when(target.gameType()).thenReturn(game);
        when(target.name()).thenReturn("course");
        when(player.getUniqueId()).thenReturn(id);
        when(player.getGameMode()).thenReturn(GameMode.ADVENTURE);
        when(player.hasPermission("cc.admin")).thenReturn(true);
        when(player.isOnline()).thenReturn(true);
        when(server.getPlayer(id)).thenReturn(player);
        when(server.getWorld("arena")).thenReturn(source);
        when(server.getWorld(name)).thenReturn(draft);
        when(source.getEnvironment()).thenReturn(World.Environment.NORMAL);
        var template = Files.createDirectories(folder.resolve("maps/arena"));
        var root = Files.createDirectory(folder.resolve(name));
        Files.writeString(root.resolve("level.dat"), "draft");
        when(draft.getWorldFolder()).thenReturn(root.toFile());
        when(worlds.clones()).thenReturn(clones);
        when(worlds.virtualization()).thenReturn(service);
        when(clones.draft(template, game.name(), "course"))
                .thenReturn(CompletableFuture.completedFuture(name));
        when(clones.mount(name, World.Environment.NORMAL)).thenReturn(draft);
        var lease = mock(ArenaLease.class);
        when(lease.ready()).thenReturn(CompletableFuture.completedFuture(null));
        when(service.acquire(Set.of(name))).thenReturn(lease);
        when(draft.getSpawnLocation()).thenReturn(spawn);
        when(player.teleport(spawn)).thenReturn(!action.equals("denied"));
        var studio = new StudioSessionManager(plugin);
        if (action.equals("denied"))
            assertThrows(
                    CompletionException.class, () -> studio.open(player, game, "course").join());
        else {
            var session = studio.open(player, game, "course").join();
            assertSame(session, presence.presenceOf(id).editor());
            assertFalse(session.getTarget().bindWorld(source));
            assertEquals(Set.of(id), studio.activeEditors());
            assertThrows(IOException.class, () -> studio.open(player, game, "course"));
            switch (action) {
                case "publish" -> {
                    var bundle = studio.publish(id).join();
                    assertEquals("draft", Files.readString(bundle.template().resolve("level.dat")));
                    verify(draft).save();
                }
                case "unload" -> studio.unload();
                default -> studio.abort(id);
            }
        }
        assertTrue(studio.activeEditors().isEmpty());
        assertFalse(presence.isOccupied(id));
        verify(clones).disposeEphemeralWorld(name);
        verify(lease).close();
        verify(player).setGameMode(GameMode.ADVENTURE);
        verify(source, never()).save();
    }
}
