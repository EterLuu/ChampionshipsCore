package ink.ziip.championshipscore.games.prepare;

import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.game.presence.ActorPresenceRegistry;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.MapTemplateId;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.*;

class StudioVisitsTest extends TemplateEditorFixture {
    private PrepareSessionManager editor;
    private PrepareListener events;
    private StudioProtection protection;
    private ActorPresenceRegistry presence;
    private final World world = mock(World.class);
    private final World lobby = mock(World.class);
    private final PrepareSession session = mock(PrepareSession.class);
    private Player guest;

    @BeforeEach
    void setupVisits() throws Exception {
        setupServer(new MapTemplateId(GameTypeEnum.LaserBox, "practice"));
        when(world.getName()).thenReturn(id.editWorldName());
        when(lobby.getName()).thenReturn("lobby");
        var target = mock(TemplateEditorTarget.class);
        when(target.owns(world)).thenReturn(true);
        when(target.canSaveMap()).thenReturn(true);
        when(session.getTarget()).thenReturn(target);
        when(session.getAreaName()).thenReturn(id.map());
        builder = player(UUID.randomUUID());
        guest = player(UUID.randomUUID());
        editor = new PrepareSessionManager(plugin);
        presence = plugin.getGameManager().presence();
        assertTrue(presence.enterEditor(builder.getUniqueId(), session));
        set(editor, "mapLocks", Map.of("practice", builder.getUniqueId()));
        events = new PrepareListener(plugin, editor);
        protection = new StudioProtection(plugin, editor);
    }

    private Player player(UUID uuid) {
        var player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(uuid);
        when(player.isOnline()).thenReturn(true);
        when(player.getServer()).thenReturn(plugin.getServer());
        when(player.hasPermission("cc.admin")).thenReturn(true);
        when(player.getWorld()).thenReturn(world);
        online.add(player);
        return player;
    }

    private boolean allowed(Player player, World destination) {
        var event =
                new PlayerTeleportEvent(
                        player, new Location(lobby, 0, 70, 0), new Location(destination, 0, 70, 0));
        events.onTeleport(event);
        return !event.isCancelled();
    }

    private StudioVisit arrive(Player guest) {
        assertTrue(allowed(guest, world));
        assertFalse(editor.isEditing(guest.getUniqueId()));
        editor.visits().arrived(guest);
        return assertInstanceOf(
                StudioVisit.class, presence.presenceOf(guest.getUniqueId()).editor());
    }

    private boolean blocked(Player player, String command) {
        var event = new PlayerCommandPreprocessEvent(player, command);
        protection.command(event);
        return event.isCancelled();
    }

    @Test
    void onlyAvailableAdminsMayVisitAnActiveInstance() {
        assertTrue(allowed(builder, world));
        assertTrue(allowed(guest, world));
        assertFalse(editor.isEditing(guest.getUniqueId()));
        var stale = mock(World.class);
        when(stale.getName()).thenReturn(id.editWorldName());
        assertFalse(allowed(guest, stale));
        when(guest.hasPermission("cc.admin")).thenReturn(false);
        assertFalse(allowed(guest, world));
        when(guest.hasPermission("cc.admin")).thenReturn(true);
        when(plugin.getGameManager().reservedOutsideMatch(guest.getUniqueId())).thenReturn(true);
        assertFalse(allowed(guest, world));
        when(plugin.getGameManager().reservedOutsideMatch(guest.getUniqueId())).thenReturn(false);
        assertTrue(presence.queue(List.of(guest.getUniqueId()), id.game()));
        assertFalse(allowed(guest, world));
    }

    @ParameterizedTest
    @EnumSource(GameMode.class)
    void onlyAnExplicitAnswerEnablesConstructionAndNeverGivesOwnership(GameMode mode) {
        when(guest.getGameMode()).thenReturn(mode);
        var visit = arrive(guest);
        assertFalse(presence.queue(List.of(guest.getUniqueId()), id.game()));
        assertNull(editor.getSession(guest));
        assertFalse(visit.building());
        var block = mock(Block.class);
        when(block.getWorld()).thenReturn(world);
        var location = new Location(world, 1, 2, 3);
        when(block.getLocation()).thenReturn(location);
        var event = new BlockBreakEvent(block, guest);
        protection.destroy(event);
        assertTrue(event.isCancelled());
        assertTrue(blocked(guest, "//set stone"));
        assertTrue(blocked(guest, "/minecraft:fill 0 0 0 1 1 1 air"));
        assertFalse(blocked(guest, "/cc map"));
        assertFalse(blocked(guest, "/cc map exit"));
        assertFalse(blocked(guest, "/gamemode creative"));
        var old = visit.prompt();
        var token = visit.prompt();
        editor.visits().choose(guest, old, true);
        assertNull(editor.visits().builder(guest));
        editor.visits().choose(guest, token, true);
        assertSame(session, editor.visits().builder(guest));
        assertFalse(blocked(guest, "//set stone"));
        assertNull(editor.getSession(guest));
        assertSame(session, editor.getSession(builder));
        event.setCancelled(false);
        protection.destroy(event);
        assertFalse(event.isCancelled());
        events.onSourceBreak(event);
        verify(session).sourceChanged(location.toVector());
        editor.visits().choose(guest, token, false);
        assertTrue(visit.building());
        editor.visits().choose(guest, visit.prompt(), false);
        assertNull(editor.visits().builder(guest));
        verify(guest, never()).setGameMode(any());
        verify(guest, never()).getInventory();
    }

    @Test
    void departureAndReconnectionNeverReuseAnAnswerOrReleaseTheOwner() {
        var first = arrive(guest);
        var token = first.prompt();
        when(guest.getWorld()).thenReturn(lobby);
        editor.visits().arrived(guest);
        assertFalse(editor.isEditing(guest.getUniqueId()));
        assertFalse(blocked(guest, "//set stone"));
        deferred.run();
        when(guest.getWorld()).thenReturn(world);
        var second = arrive(guest);
        editor.visits().choose(guest, token, true);
        assertFalse(second.building());
        var original = guest;
        var pending = second.prompt();
        editor.disconnect(original);
        online.remove(original);
        guest = player(original.getUniqueId());
        var current = arrive(guest);
        editor.disconnect(original);
        editor.visits().choose(original, pending, true);
        editor.visits().choose(guest, pending, true);
        assertFalse(current.building());
        assertTrue(editor.isEditing(guest.getUniqueId()));
        assertSame(session, editor.getSession(builder));
    }

    @Test
    void visitorExitOnlyLeavesTheSandboxAndAVetoKeepsTheVisit() {
        var visit = arrive(guest);
        var home = new Location(lobby, 1, 70, 3);
        try (var config = mockStatic(CCConfig.class)) {
            config.when(CCConfig::lobbyLocation).thenReturn(home);
            when(guest.teleport(home))
                    .thenReturn(false)
                    .thenAnswer(
                            invocation -> {
                                when(guest.getWorld()).thenReturn(lobby);
                                editor.visits().arrived(guest);
                                return true;
                            });
            editor.exitSession(guest);
            assertSame(visit, presence.presenceOf(guest.getUniqueId()).editor());
            editor.exitSession(guest);
            assertFalse(editor.isEditing(guest.getUniqueId()));
            assertSame(session, editor.getSession(builder));
            assertTrue(editor.hasActiveSessions());
        }
    }

    @Test
    void independentVisitorsLoseAccessOnPermissionLossAndRetirement() {
        var first = arrive(guest);
        var other = player(UUID.randomUUID());
        var second = arrive(other);
        editor.visits().choose(guest, first.prompt(), true);
        assertSame(session, editor.visits().builder(guest));
        assertNull(editor.visits().builder(other));
        when(guest.hasPermission("cc.admin")).thenReturn(false);
        assertNull(editor.visits().builder(guest));
        var pending = second.prompt();
        editor.visits().end(session);
        editor.visits().choose(other, pending, true);
        assertFalse(editor.isEditing(guest.getUniqueId()));
        assertFalse(editor.isEditing(other.getUniqueId()));
        assertNull(editor.visits().builder(other));
    }
}
