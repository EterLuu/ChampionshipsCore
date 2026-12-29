package ink.ziip.championshipscore.games.lasershowdown.runtime;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.api.team.TeamManager;
import ink.ziip.championshipscore.games.laser.model.LaserGun;
import ink.ziip.championshipscore.games.laser.presentation.LaserGunItems;
import ink.ziip.championshipscore.games.laser.runtime.LaserWeaponState;
import ink.ziip.championshipscore.support.TestPlugin;

import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.List;
import java.util.Set;
import java.util.UUID;

class ShowdownReloadAndMeleeTest {
    private final Player red = player();
    private final Player redMate = player();
    private final Player blue = player();
    private LaserShowdownSession session;
    private ShowdownCombat combat;
    private MockedStatic<LaserGunItems> items;

    @BeforeEach
    void open() throws Exception {
        items = mockStatic(LaserGunItems.class);
        session = mock(LaserShowdownSession.class, CALLS_REAL_METHODS);
        var reds = team(1, "red", red, redMate);
        var blues = team(2, "blue", blue);
        var teams = mock(TeamManager.class);
        when(teams.getTeamByPlayer(red)).thenReturn(reds);
        when(teams.getTeamByPlayer(redMate)).thenReturn(reds);
        when(teams.getTeamByPlayer(blue)).thenReturn(blues);
        var plugin = allocate(TestPlugin.class);
        set(plugin, "teamManager", teams);
        combat = new ShowdownCombat(session, plugin);
        session.weapons = new LaserWeaponState();
        session.scores = new LaserShowdownScores();
        session.assignments =
                LaserArenaAssignments.assign(
                        List.of(
                                List.of(
                                        new Location(null, 1, 2, 3),
                                        new Location(null, 2, 2, 3),
                                        new Location(null, 3, 2, 3))),
                        List.of(0),
                        List.of(reds, blues),
                        Set.of(red.getUniqueId(), redMate.getUniqueId(), blue.getUniqueId()));
        for (Player player : List.of(red, redMate, blue))
            session.assignments.player(player.getUniqueId()).beginLife(0);
        session.laserTick = 100;
        doReturn(true).when(session).active(any());
        doReturn(true).when(session).sameArena(any(), any());
        doReturn(false).when(session).aiming(any());
        doNothing().when(session).lockGunSelection(any());
        doNothing().when(session).syncMovementEffects(any(), any());
        set(session, "combat", combat);
    }

    @AfterEach
    void close() {
        items.close();
    }

    @Test
    void oneReloadSendsOneOverlayAndOneClearHoweverOftenTheTriggerIsPulled() {
        session.weapons.setAmmo(red.getUniqueId(), 0);
        for (int step = 0; step <= LaserGun.RIFLE.reloadTicks(); step++) {
            session.syncReload(red, LaserGun.RIFLE);
            if (step < LaserGun.RIFLE.reloadTicks()) combat.fireGun(red, LaserGun.RIFLE);
            session.laserTick++;
        }
        var order = inOrder(red);
        order.verify(red).setCooldown(Material.COPPER_HOE, LaserGun.RIFLE.reloadTicks());
        order.verify(red).setCooldown(Material.COPPER_HOE, 0);
        verify(red, times(2)).setCooldown(any(Material.class), anyInt());
        assertEquals(12, session.weapons.ammo(red.getUniqueId(), LaserGun.RIFLE));
    }

    @Test
    void anEmptyGunResumesItsRemainingOverlayAfterASwordSwap() {
        session.weapons.setAmmo(red.getUniqueId(), 0);
        session.syncReload(red, LaserGun.SNIPER);
        session.laserTick += 25;
        session.syncReload(red, null);
        session.laserTick += 200;
        session.syncReload(red, LaserGun.SNIPER);
        var order = inOrder(red);
        order.verify(red).setCooldown(Material.GOLDEN_SHOVEL, 60);
        order.verify(red).setCooldown(Material.GOLDEN_SHOVEL, 0);
        order.verify(red).setCooldown(Material.GOLDEN_SHOVEL, 35);
    }

    @Test
    void swordDealsHalfHealthWithoutPushingOrSlowingAndSparesTeammates() {
        combat.melee(red, redMate);
        combat.melee(red, blue);
        combat.melee(red, blue);
        var victim = session.assignments.player(blue.getUniqueId());
        assertEquals(66D, victim.health());
        assertFalse(victim.slowed(session.laserTick));
        assertEquals(100D, session.assignments.player(redMate.getUniqueId()).health());
        verify(blue, never()).setVelocity(any());
        verify(blue, never()).damage(anyDouble(), any(org.bukkit.entity.Entity.class));
        verify(session).lockGunSelection(red);
        assertEquals(0, session.scores.snapshot(red.getUniqueId()).enemyHits());
    }

    @Test
    void respawnProtectionStopsTheSword() {
        session.laserTick = 40;
        combat.melee(red, blue);
        assertEquals(100D, session.assignments.player(blue.getUniqueId()).health());
    }

    @Test
    void onlyASwordInHandCancelsTheVanillaAttack() {
        var slot = mock(ink.ziip.championshipscore.core.game.slot.ArenaSlot.class);
        doReturn(slot).when(session).slot();
        when(slot.notAreaPlayer(red)).thenReturn(false);
        when(slot.notAreaPlayer(blue)).thenReturn(true);
        var events = new LaserShowdownEvents(session);
        var withGun = new PrePlayerAttackEntityEvent(red, blue, true);
        events.melee(withGun);
        assertFalse(withGun.isCancelled());
        items.when(() -> LaserGunItems.holdsMelee(any(), any())).thenReturn(true);
        var withSword = new PrePlayerAttackEntityEvent(red, blue, true);
        events.melee(withSword);
        assertTrue(withSword.isCancelled());
        assertEquals(66D, session.assignments.player(blue.getUniqueId()).health());
        var outsider = new PrePlayerAttackEntityEvent(blue, red, true);
        events.melee(outsider);
        assertFalse(outsider.isCancelled());
        assertEquals(100D, session.assignments.player(red.getUniqueId()).health());
    }

    private static ChampionshipTeam team(int id, String name, Player... members) {
        var ids = new java.util.HashSet<UUID>();
        for (Player member : members) ids.add(member.getUniqueId());
        return new ChampionshipTeam(id, name, name, "#ff0000", ids, null) {};
    }

    private static Player player() {
        var player = mock(Player.class);
        var inventory = mock(PlayerInventory.class);
        var world = mock(World.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.getInventory()).thenReturn(inventory);
        when(inventory.getItemInMainHand()).thenReturn(mock(ItemStack.class));
        when(player.getWorld()).thenReturn(world);
        when(player.getLocation()).thenReturn(new Location(world, 0, 64, 0));
        return player;
    }
}
