package ink.ziip.championshipscore.api.finale;

import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;

import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** A snapshot of the confirmed online players on both sides of a championship finale. */
public record FinaleRoster(Set<UUID> right, Set<UUID> left, @Nullable String failure) {
    public static FinaleRoster capture(
            GameTypeEnum game, ChampionshipTeam right, ChampionshipTeam left, boolean partial) {
        if (!FinaleGameRegistry.isRegistered(game))
            throw new IllegalArgumentException("Not a championship finale: " + game.name());
        Set<UUID> rightMembers = right.getMembers();
        Set<UUID> leftMembers = left.getMembers();
        Set<UUID> rightOnline = online(right, rightMembers);
        Set<UUID> leftOnline = online(left, leftMembers);
        String failure = null;
        if (partial) {
            if (rightOnline.isEmpty() || leftOnline.isEmpty())
                failure =
                        MessageConfig.codeText(
                                "game-start-rules.finale-partial-online",
                                right.getName(),
                                rightOnline.size(),
                                left.getName(),
                                leftOnline.size());
        } else if (rightOnline.isEmpty()
                || leftOnline.isEmpty()
                || !rightOnline.equals(rightMembers)
                || !leftOnline.equals(leftMembers)) {
            failure =
                    MessageConfig.codeText(
                            "game-start-rules.finale-all-online",
                            right.getName(),
                            rightOnline.size(),
                            rightMembers.size(),
                            left.getName(),
                            leftOnline.size(),
                            leftMembers.size());
        }
        return new FinaleRoster(rightOnline, leftOnline, failure);
    }

    public Set<UUID> participants() {
        Set<UUID> players = new HashSet<>(right);
        players.addAll(left);
        return Set.copyOf(players);
    }

    private static Set<UUID> online(ChampionshipTeam team, Set<UUID> roster) {
        return team.getOnlinePlayers().stream()
                .filter(Player::isOnline)
                .map(Player::getUniqueId)
                .filter(roster::contains)
                .collect(Collectors.toUnmodifiableSet());
    }
}
