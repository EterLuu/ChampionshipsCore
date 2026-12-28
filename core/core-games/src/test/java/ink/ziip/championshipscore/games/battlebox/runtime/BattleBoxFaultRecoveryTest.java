package ink.ziip.championshipscore.games.battlebox.runtime;

import static ink.ziip.championshipscore.core.config.message.BattleBoxMessages.*;
import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.framework.RespawnAndSpectateTrait;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.spi.game.GameStageEnum;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.*;

class BattleBoxFaultRecoveryTest {
    final Player player = mock(Player.class);
    final UUID id = UUID.randomUUID();
    final ArenaSlot<?> slot = mock(ArenaSlot.class);
    final BattleBoxSession session = mock(BattleBoxSession.class, CALLS_REAL_METHODS);
    final PlayerDeathEvent event = mock(PlayerDeathEvent.class);
    final RuntimePlugin plugin = mock(RuntimePlugin.class, RETURNS_DEEP_STUBS);

    BattleBoxFaultRecoveryTest() throws Exception {
        set(session, "slot", slot);
        set(session, "plugin", plugin);
        when(player.getUniqueId()).thenReturn(id);
        when(event.getEntity()).thenReturn(player);
        doReturn(GameStageEnum.COUNTDOWN).when(session).stage();
    }

    void respawn() {
        session.handlePlayerDeath(event);
        var callback = ArgumentCaptor.forClass(Runnable.class);
        verify(slot).scheduleParticipantRespawn(eq(player), callback.capture());
        callback.getValue().run();
    }

    @Test
    void cageDeathAndLateLoginRestoreWeaponKit() throws Exception {
        var match = mock(BattleBoxMatch.class);
        var team = mock(ink.ziip.championshipscore.api.team.ChampionshipTeam.class);
        when(plugin.getTeamManager().getTeamByPlayer(player)).thenReturn(team);
        when(match.getRight()).thenReturn(team);
        var spawn = new Location(null, 2, 30, 4);
        when(match.getRightSpawn()).thenReturn(spawn);
        set(session, "match", match);
        set(session, "eliminatedPlayers", new HashSet<>());
        set(session, "disconnected", new HashMap<>());
        doReturn(match).when(session).matchOf(player);
        doNothing().when(session).setWeaponKit(player);
        respawn();
        verify(event).setKeepInventory(true);
        doReturn(GameStageEnum.PROGRESS).when(session).stage();
        session.handlePlayerJoin(player);
        verify(player, times(2)).teleport(spawn);
        verify(player, times(2)).setGameMode(GameMode.SURVIVAL);
        verify(session, times(2)).setWeaponKit(player);
    }

    @Test
    void combatLogoutCreditsOnlyOnceAndNeverRestoresAWeapon() throws Exception {
        var enemy = mock(Player.class);
        var attacker = UUID.randomUUID();
        when(enemy.isOnline()).thenReturn(true);
        when(enemy.getUniqueId()).thenReturn(attacker);
        var match = mock(BattleBoxMatch.class, RETURNS_DEEP_STUBS);
        var cfg =
                mock(
                        ink.ziip.championshipscore.games.battlebox.config.BattleBoxConfig.class,
                        RETURNS_DEEP_STUBS);
        when(cfg.games().battleBox().scoring().kill()).thenReturn(15);
        set(session, "config", cfg);
        when(match.getRight().getMembers()).thenReturn(Set.of(id));
        set(session, "match", match);
        set(session, "eliminatedPlayers", new HashSet<>());
        var respawns = mock(RespawnAndSpectateTrait.class);
        set(session, "respawns", respawns);
        set(session, "lastEnemyDamager", new HashMap<>());
        set(
                session,
                "audience",
                mock(ink.ziip.championshipscore.core.game.instance.GameAudience.class));
        doReturn(match).when(session).matchOf(any(Player.class));
        doReturn(true).when(session).isGameplayParticipant(any(Player.class));
        doReturn(GameStageEnum.PROGRESS).when(session).stage();
        doReturn(new Location(null, 1, 2, 3)).when(session).spectatorSpawn();
        doNothing().when(session).addPlayerPoints(any(), anyDouble());
        var quit = mock(org.bukkit.event.player.PlayerQuitEvent.class);
        when(quit.getPlayer()).thenReturn(player);
        String leave = BATTLE_BOX_PLAYER_LEAVE, kill = BATTLE_BOX_KILL_PLAYER;
        try (var server = mockStatic(Bukkit.class);
                var names =
                        mockStatic(
                                ink.ziip.championshipscore.core.presentation.text.CoreMessages
                                        .class)) {
            BATTLE_BOX_PLAYER_LEAVE = "%player%";
            BATTLE_BOX_KILL_PLAYER = "%killer% %player%";
            server.when(() -> Bukkit.getPlayer(attacker)).thenReturn(enemy);
            server.when(Bukkit::getCurrentTick).thenReturn(10, 211);
            names.when(
                            () ->
                                    ink.ziip.championshipscore.core.presentation.text.CoreMessages
                                            .formatPlayerName(eq(plugin), any(Player.class)))
                    .thenReturn("fighter");
            when(player.getHealth()).thenReturn(9d);
            when(player.getMaxHealth()).thenReturn(20d);
            doNothing().when(session).announceKill(player, enemy);
            session.enemyHit(player, enemy);
            session.handlePlayerQuit(quit);
            session.handlePlayerQuit(quit);
            session.handlePlayerJoin(player);
            verify(session).addPlayerPoints(attacker, 15);
            verify(session, never()).setWeaponKit(player);
            verify(respawns)
                    .sideline(eq(player), eq(SidelineReason.ELIMINATED), any(Location.class));
            when(match.isFinished()).thenReturn(true);
            session.handlePlayerJoin(player);
            verify(respawns).sideline(eq(player), eq(SidelineReason.WAITING), any(Location.class));
        } finally {
            BATTLE_BOX_PLAYER_LEAVE = leave;
            BATTLE_BOX_KILL_PLAYER = kill;
        }
    }

    @Test
    void safeDisconnectRestoresSpentLoadoutAndCapsHealth() throws Exception {
        var inventory = mock(org.bukkit.inventory.PlayerInventory.class);
        when(player.getInventory()).thenReturn(inventory);
        when(inventory.getContents()).thenReturn(new org.bukkit.inventory.ItemStack[41]);
        when(player.getHealth()).thenReturn(7d, 20d);
        var match = mock(BattleBoxMatch.class);
        var team = mock(ink.ziip.championshipscore.api.team.ChampionshipTeam.class);
        when(plugin.getTeamManager().getTeamByPlayer(player)).thenReturn(team);
        when(match.getRight()).thenReturn(team);
        set(session, "match", match);
        set(session, "eliminatedPlayers", Set.of());
        set(session, "lastEnemyDamager", new HashMap<>());
        set(session, "disconnected", new HashMap<>());
        doReturn(match).when(session).matchOf(player);
        doReturn(GameStageEnum.PROGRESS).when(session).stage();
        var quit = mock(org.bukkit.event.player.PlayerQuitEvent.class);
        when(quit.getPlayer()).thenReturn(player);
        session.handlePlayerQuit(quit);
        session.handlePlayerJoin(player);
        verify(inventory).setContents(any());
        verify(player).setHealth(7d);
        verify(session, never()).setWeaponKit(player);
    }
}
