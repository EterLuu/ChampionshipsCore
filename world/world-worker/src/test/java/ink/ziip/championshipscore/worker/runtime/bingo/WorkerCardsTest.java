package ink.ziip.championshipscore.worker.runtime.bingo;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRemix;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.worker.support.WorkerPresentationFixture;

import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.*;

class WorkerCardsTest {
    @Test
    void rejoiningAndLatePreparation() {
        var f = new Fixture(3, BingoRemix.DIFFERENTIAL);
        f.cards.createViews();
        var player = mock(Player.class);
        var role = f.manifest.participants().getFirst();
        when(player.getUniqueId()).thenReturn(role.uuid());
        f.cards.push(player, role);
        f.cards.push(player, role);
        f.cards.forget(role.uuid());
        f.cards.push(player, role);
        assertEquals(2, f.ids.size());
        assertEquals(f.ids.getFirst(), f.ids.getLast());
        f.cards.closeViews();
        f.cards.closeViews();
        f.cards.createViews();
        f.cards.push(player, role);
        assertEquals(2, f.ids.size());
        assertEquals(5, f.targets.size());
    }

    @Test
    void spectatorsSeeOnlyTheSelectedSharedCard() {
        var f = new Fixture(3, BingoRemix.NONE);
        f.cards.createViews();
        var p = mock(Player.class);
        var id = UUID.randomUUID();
        when(p.getUniqueId()).thenReturn(id);
        var role = new PlayerSnapshot(id, "viewer", ParticipantRole.SPECTATOR, null);
        f.cards.push(p, role);
        f.cards.cycle(id);
        assertEquals(1, f.cards.selectedTeam(id));
        f.cards.push(p, role);
        f.cards.cycle(id);
        f.cards.push(p, role);
        f.cards.cycle(id);
        f.cards.push(p, role);
        assertEquals(WorkerCards.SPECTATOR_CARD_TEAM, f.cards.selectedTeam(id));
        assertEquals(3, new HashSet<>(f.ids).size());
        assertEquals(3, f.ids.size());
        f.cards.closeViews();
    }

    @ParameterizedTest
    @ValueSource(ints = {3, 4, 5})
    void normalCardsCreateOneViewPerTeamAndOneAggregateView(int width) {
        var f = new Fixture(width, BingoRemix.NONE);
        f.cards.createViews();
        assertEquals(Arrays.asList("1:null", "2:null", "null:null"), f.targets);

        f.cards.createViews();
        assertEquals(3, f.targets.size());
    }

    @Test
    void differentialViewsAreOnlyCreatedForPlayingParticipants() {
        var f = new Fixture(3, BingoRemix.DIFFERENTIAL);
        f.cards.createViews();
        assertEquals(5, f.targets.size());
        for (int i = 0; i < 2; i++)
            assertEquals(
                    (i + 1) + ":" + f.manifest.participants().get(i).uuid(), f.targets.get(i + 3));
    }

    @ParameterizedTest
    @ValueSource(ints = {2, 3, 5})
    void partiallyCreatedViewsAreRolledBackAndRetryBuildsTheWholeCardSet(int failureAt) {
        var f = new Fixture(3, BingoRemix.DIFFERENTIAL);
        f.failAt = failureAt;
        assertThrows(IllegalStateException.class, () -> f.cards.createViews());
        f.targets.clear();
        f.failAt = -1;
        f.cards.createViews();
        assertEquals(5, f.targets.size());
        f.cards.closeViews();
    }

    @Test
    void titlesUseTheFrozenTeamAndTemplate() {
        var f = new Fixture(3, BingoRemix.NONE);
        assertEquals(
                "Card Team1",
                PlainTextComponentSerializer.plainText().serialize(f.cards.cardTitle(1)));
    }

    final class Fixture {
        final MatchManifest manifest;
        final WorkerCards cards;
        final List<Integer> ids = new ArrayList<>();
        final List<String> targets = new ArrayList<>();
        int failAt = -1;

        Fixture(int width, BingoRemix remix) {
            manifest = WorkerPresentationFixture.manifest(width, remix, Map.of());
            cards =
                    new WorkerCards(
                            new NamespacedKey("test", "bingo_card"),
                            manifest,
                            (team, player) -> {
                                if (targets.size() + 1 == failAt)
                                    throw new IllegalStateException("renderer failure");
                                targets.add(team + ":" + player);
                                return mock(WorkerCardMapRenderer.class);
                            },
                            (p, id, scale, icons, patch) -> ids.add(id));
        }
    }
}
