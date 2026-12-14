package ink.ziip.championshipscore.api.team;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.team.entry.FormalTeamSnapshot;

import org.junit.jupiter.api.Test;

import java.util.*;

class FormalRosterUpdateTest {
    private static ChampionshipTeam current(int id, String name, String color, UUID member) {
        return new ChampionshipTeam(id, name, color, "&c", Set.of(member), null);
    }

    private static FormalTeamSnapshot incoming(int id, String name, String color, UUID member) {
        return new FormalTeamSnapshot(
                id, name, color, "&c", Map.of(member, "player" + id), Set.of());
    }

    @Test
    void activeTeamsBlockBothPassesEvenForAnotherIdUsingTheNameOrNativeColor() {
        UUID player = UUID.randomUUID();
        var active = current(1, "alpha", "red", player);
        var unrelated = incoming(4, "delta", "yellow", UUID.randomUUID());
        for (var target :
                List.of(
                        incoming(1, "bravo", "blue", UUID.randomUUID()),
                        incoming(2, "ALPHA", "blue", UUID.randomUUID()),
                        incoming(2, "bravo", "RED", UUID.randomUUID()),
                        incoming(2, "bravo", "blue", player))) {
            var update =
                    FormalRosterUpdate.plan(
                            List.of(active),
                            List.of(target, unrelated),
                            t -> true,
                            Set.of(),
                            Set.of());
            assertTrue(update.remove().isEmpty());
            assertEquals(List.of(unrelated), update.apply());
        }
    }

    @Test
    void aTransferChainMovesTogetherAfterTheOriginalOwnerReleasesIt() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID();
        var alpha = current(1, "alpha", "red", a);
        var bravo = current(2, "bravo", "blue", b);
        var charlie = current(3, "charlie", "green", c);
        var old = List.of(charlie, bravo, alpha);
        var next =
                List.of(
                        incoming(3, "charlie", "green", b),
                        incoming(2, "bravo", "blue", a),
                        incoming(1, "alpha", "red", c));
        var held = FormalRosterUpdate.plan(old, next, t -> t == alpha, Set.of(), Set.of());
        assertTrue(held.remove().isEmpty());
        assertTrue(held.apply().isEmpty());
        var ready = FormalRosterUpdate.plan(old, next, t -> false, Set.of(), Set.of());
        assertTrue(ready.remove().isEmpty());
        assertEquals(next, ready.apply());
    }

    @Test
    void nameAndColorBeingCreatedAreHeldWhileIndependentChangesProceed() {
        var remove = current(1, "former", "red", UUID.randomUUID());
        var rename = incoming(1, "renamed", "red", UUID.randomUUID());
        var next =
                List.of(
                        rename,
                        incoming(2, "bravo", "blue", UUID.randomUUID()),
                        incoming(3, "charlie", "green", UUID.randomUUID()));
        var update =
                FormalRosterUpdate.plan(
                        List.of(remove), next, t -> false, Set.of("bravo"), Set.of("green"));
        assertEquals(List.of(remove), update.remove());
        assertEquals(List.of(rename), update.apply());
    }
}
