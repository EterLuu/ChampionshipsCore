package ink.ziip.championshipscore.games.frosthunter.runtime;

import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.game.presence.SidelineReason;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.frosthunter.presentation.*;
import ink.ziip.championshipscore.games.frosthunter.runtime.FrostHunterSessionTest.Match;
import ink.ziip.championshipscore.support.MessageConfigurations;

import org.bukkit.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.*;

@ExtendWith(ConfigurationStateExtension.class)
class HuntFieldTest {
    @BeforeEach
    void messages() throws Exception {
        MessageConfigurations.defaults();
    }

    private static HuntField install(Match m) throws Exception {
        m.server.when(Bukkit::createWorldBorder).thenAnswer(c -> mock(WorldBorder.class));
        when(m.map.getCenterOpenRemaining()).thenReturn(90);
        for (var p : m.online.values()) {
            when(p.getLocation())
                    .thenAnswer(c -> new Location(m.world, p.getX(), p.getY(), p.getZ()));
            when(p.getMaxFreezeTicks()).thenReturn(140);
        }
        var field = new HuntField(m.slot.plugin(), m.map, m.gates);
        set(field, "plan", mock(HuntFloorPlan.class));
        set(field, "ice", m.field.ice);
        set(m.session, "field", field);
        return field;
    }

    @Test
    void changingWorldReappliesTheSameVirtualBorderDuringPlay() throws Exception {
        try (var m = new Match(2, 1);
                var kit = mockStatic(HuntItems.class);
                var bars = mockStatic(CoreMessages.class)) {
            install(m);
            var game = m.hunt();
            var p = m.player(0);
            var otherWorld = mock(World.class);
            when(p.getWorld()).thenReturn(otherWorld);
            new FrostHunterEvents.Viewers(m.session)
                    .world(new org.bukkit.event.player.PlayerChangedWorldEvent(p, m.world));
            m.session.step();
            assertTrue(game.alive(p.getUniqueId()));
            var sent = org.mockito.ArgumentCaptor.forClass(WorldBorder.class);
            verify(p, times(2)).setWorldBorder(sent.capture());
            assertSame(sent.getAllValues().getFirst(), sent.getValue());
        }
    }

    @Test
    void coldUsesOnlyOutsideTimeAndResetsEvenOnSameTickRescue() throws Exception {
        try (var m = new Match(2, 2);
                var kit = mockStatic(HuntItems.class);
                var bars = mockStatic(CoreMessages.class)) {
            install(m);
            var p = m.player(0);
            var id = p.getUniqueId();
            var ally = m.online.get(new UUID(0, 1));
            when(p.getX()).thenReturn(93.65);
            var round = m.hunt();
            advance(m, 102);
            verify(p, never()).setFreezeTicks(intThat(n -> n > 0));
            when(p.getX()).thenReturn(94.01);
            advance(m, 100);
            verify(p).setFreezeTicks(139);
            m.shoot(m.player(1), p);
            kit.when(() -> HuntItems.pick(any())).thenReturn(true);
            m.pick(ally, p);
            assertTrue(round.immune(id));
            advance(m, 100);
            assertTrue(round.alive(id));
            m.session.step();
            assertFalse(round.alive(id));
            verify(m.slot.recoveryMechanic()).sideline(p, SidelineReason.ELIMINATED, m.spawn);
            verify(m.slot, never()).addPlayerPoints(any(), eq(28d), anyString());
        }
    }

    private static void advance(Match m, int ticks) {
        for (int i = 0; i < ticks; i++) m.session.step();
    }

    @Test
    void upperColdFreezesWithoutCreditAndFrozenExposureStopsButAFallStillKills() throws Exception {
        try (var m = new Match(2, 2);
                var kit = mockStatic(HuntItems.class);
                var bars = mockStatic(CoreMessages.class)) {
            var field = install(m);
            var upper = m.player(0);
            var victim = m.online.get(new UUID(0, 1));
            var shooter = m.player(1);
            when(upper.getY()).thenReturn(80d);
            when(m.map.onUpperFloor(80, 168)).thenReturn(true);
            var game = m.hunt();
            advance(m, 199);
            assertFalse(game.frozen(upper.getUniqueId()));
            m.session.step();
            assertTrue(game.frozen(upper.getUniqueId()));
            m.shoot(shooter, victim);
            when(victim.getX()).thenReturn(105d);
            advance(m, 102);
            assertTrue(game.frozen(victim.getUniqueId()));
            when(victim.getY()).thenReturn(49d);
            m.session.step();
            verify(m.slot).addPlayerPoints(eq(shooter.getUniqueId()), eq(28d), anyString());
            assertFalse(game.alive(victim.getUniqueId()));
            advance(m, 97);
            verify(field.ice).remains(upper);
            verify(m.slot, times(1)).addPlayerPoints(any(), eq(28d), anyString());
            assertFalse(game.alive(upper.getUniqueId()));
        }
    }

    @Test
    void onlyAlliesOnMapAndShowdownTracksSuccessorWithoutLeakingHunter() throws Exception {
        try (var m = new Match(5, 2);
                var kit = mockStatic(HuntItems.class);
                var bars = mockStatic(CoreMessages.class)) {
            var field = install(m);
            var viewer = m.player(0);
            var ally = m.online.get(new UUID(0, 1));
            var game = m.hunt();
            var glow = m.slot.plugin().getGlowingEntities();
            var target = m.player(game.ring().prey(0));
            var next = m.player(game.ring().prey(game.ring().prey(0)));
            var hunter = m.player(game.ring().hunter(0));
            var plan =
                    (HuntFloorPlan)
                            ink.ziip.championshipscore.support.TestObjects.field(
                                            HuntField.class, "plan")
                                    .get(field);
            verify(plan)
                    .push(
                            eq(viewer),
                            argThat(group -> Set.copyOf(group).equals(Set.of(viewer, ally))));
            verify(glow).setGlowing(ally, viewer);
            verify(glow, never()).setGlowing(target, viewer);
            m.session.clock().synchronize(90);
            m.session.step();
            verify(m.gates).openCenter();
            m.session.clock().synchronize(60);
            m.session.step();
            verify(glow).setGlowing(target, viewer);
            m.session.removeRuntimePlayers(m.teams.get(game.ring().prey(0)).getMembers());
            m.session.step();
            verify(glow).unsetGlowing(target, viewer);
            verify(glow).setGlowing(next, viewer);
            verify(glow, never()).setGlowing(hunter, viewer);
            m.session.onClose();
            verify(glow).unsetGlowing(next, viewer);
        }
    }
}
