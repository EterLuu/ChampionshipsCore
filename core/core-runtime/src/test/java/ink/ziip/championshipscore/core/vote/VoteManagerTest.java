package ink.ziip.championshipscore.core.vote;

import static ink.ziip.championshipscore.support.TestObjects.allocate;
import static ink.ziip.championshipscore.support.TestObjects.set;

import static org.junit.jupiter.api.Assertions.*;

import ink.ziip.championshipscore.core.finale.FinaleGameRegistry;
import ink.ziip.championshipscore.core.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.core.game.manager.BaseGameInstanceManager;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.manager.GameManagerFixture;
import ink.ziip.championshipscore.core.rank.RankManager;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.support.TestPlugin;

import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.List;

class VoteManagerTest {
    @Test
    void allEnabledScoringGamesRemainVisibleWithoutPublishedMaps() throws Exception {
        var fixture = new Fixture();
        var games =
                List.of(GameTypeEnum.values()).stream().filter(fixture.vote::isBallotGame).toList();
        assertEquals(18, games.size());
        assertTrue(games.containsAll(List.of(GameTypeEnum.SkyWars, GameTypeEnum.SkyBlockle)));
        assertTrue(games.contains(GameTypeEnum.FrostbiteConquest));
        assertTrue(games.contains(GameTypeEnum.IAmNotARobot));
        assertTrue(games.contains(GameTypeEnum.CraftingFeast));
        assertTrue(
                games.containsAll(
                        List.of(
                                GameTypeEnum.AceRace,
                                GameTypeEnum.RiptideRush,
                                GameTypeEnum.FrostbiteFrenzy,
                                GameTypeEnum.LaserBox)));
        assertTrue(games.stream().noneMatch(FinaleGameRegistry::isRegistered));
        assertTrue(games.stream().noneMatch(fixture.vote::canVoteFor));
        assertFalse(fixture.vote.isBallotGame(null));
    }

    @Test
    void playedGamesStayVisibleAndDisabledGamesStayExcluded() throws Exception {
        var fixture = new Fixture();
        fixture.rank.played = GameTypeEnum.RiptideRush;
        fixture.games.enabled.remove(GameTypeEnum.BattleBox);
        assertTrue(fixture.vote.isBallotGame(GameTypeEnum.RiptideRush));
        assertFalse(fixture.vote.canVoteFor(GameTypeEnum.RiptideRush));
        assertFalse(fixture.vote.isBallotGame(GameTypeEnum.BattleBox));
    }

    private static final class Fixture {
        final TestPlugin plugin = allocate(TestPlugin.class);
        final EnabledGames games = allocate(EnabledGames.class);
        final PlayedRank rank = allocate(PlayedRank.class);
        final VoteManager vote = allocate(VoteManager.class);

        Fixture() throws Exception {
            games.enabled = EnumSet.allOf(GameTypeEnum.class);
            set(plugin, "gameManager", games);
            set(vote, "plugin", plugin);
            set(vote, "rankManager", rank);
        }
    }

    private static class EnabledGames extends GameManager {
        EnumSet<GameTypeEnum> enabled;

        EnabledGames() {
            super(null, GameManagerFixture::unusedRegistry);
        }

        @Override
        public boolean isGameEnabled(GameTypeEnum game) {
            return enabled.contains(game);
        }

        @Override
        public BaseGameInstanceManager<? extends BaseGameInstance> getAreaManager(
                GameTypeEnum game) {
            return null;
        }
    }

    private static class PlayedRank extends RankManager {
        GameTypeEnum played;

        PlayedRank() {
            super(null);
        }

        @Override
        public int getGameOrder(GameTypeEnum game) {
            return game == played ? 1 : -1;
        }
    }
}
