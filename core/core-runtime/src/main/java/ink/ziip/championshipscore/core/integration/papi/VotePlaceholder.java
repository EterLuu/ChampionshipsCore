package ink.ziip.championshipscore.core.integration.papi;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.ScoreMessages;
import ink.ziip.championshipscore.core.vote.VoteManager;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

public class VotePlaceholder extends BasePlaceholder {
    public VotePlaceholder(RuntimePlugin championshipsCore) {
        super(championshipsCore);
    }

    @Override
    public @NotNull String getIdentifier() {
        return "vote";
    }

    @Override
    public String onRequest(OfflinePlayer offlinePlayer, String params) {
        VoteManager voteManager = plugin.getVoteManager();

        /* Non-Player required placeholders */

        if (params.startsWith("can_vote_")) {
            GameTypeEnum gameTypeEnum =
                    GameTypeEnum.fromCommand(params.substring("can_vote_".length()));
            if (gameTypeEnum == null) return null;

            return String.valueOf(voteManager.canVoteFor(gameTypeEnum));
        }
        if (params.startsWith("vote_nums_")) {
            GameTypeEnum gameTypeEnum =
                    GameTypeEnum.fromCommand(params.substring("vote_nums_".length()));
            if (gameTypeEnum == null) return null;

            return voteManager.displayedVotes(voteManager.getVoteNums(gameTypeEnum));
        }
        if (params.startsWith("vote_count_")) {
            GameTypeEnum gameTypeEnum =
                    GameTypeEnum.fromCommand(params.substring("vote_count_".length()));
            if (gameTypeEnum == null) return null;
            return voteManager.displayedVotes(voteManager.getVoteNums(gameTypeEnum));
        }

        /* Player required placeholders */

        Player player = offlinePlayer.getPlayer();
        if (player == null) return ScoreMessages.PLACEHOLDER_NONE;

        if (params.startsWith("player_vote")) {
            GameTypeEnum gameTypeEnum = voteManager.getPlayerVote(player);
            if (gameTypeEnum == null) return ScoreMessages.PLACEHOLDER_NONE;
            return gameTypeEnum.configurationName();
        }

        // Placeholder is unknown by the Expansion
        return null;
    }
}
