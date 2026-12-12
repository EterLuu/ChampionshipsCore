package ink.ziip.championshipscore.api.daily;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.configuration.ConfigurationStateExtension;
import ink.ziip.championshipscore.configuration.config.message.DailyMessages;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@ExtendWith(ConfigurationStateExtension.class)
class DailyTeamAllocationTest {
    @org.junit.jupiter.api.BeforeAll
    static void configureTeamNames() {
        DailyMessages.DAILY_TEAM_NAMES =
                java.util.List.of(
                        "红", "绿", "蓝", "黄", "青", "紫", "橙", "白", "黄绿", "粉红", "淡蓝", "品红", "灰", "黑",
                        "棕", "浅灰");
        DailyMessages.DAILY_TEAM_SUFFIX = "队";
    }

    private static final DailyRules RULES = new DailyRules(2, 16, 4, 4, 5);
    private static final DailyRules SOLO_RULES = new DailyRules(1, 16, 4, 4, 60);

    @Test
    void doesNotCreateAnUnbalancedTwoVersusOneSoloMatch() {
        assertEquals(List.of(1, 1, 1), sizes(DailyTeamAllocator.allocate(solos(3), RULES)));
        assertEquals(List.of(2, 2), sizes(DailyTeamAllocator.allocate(solos(4), RULES)));
        assertEquals(List.of(2, 2, 2), sizes(DailyTeamAllocator.allocate(solos(6), RULES)));
    }

    @Test
    void keepsPartyTogetherAndBalancesOtherGroupsAroundIt() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        Set<UUID> party = Set.of(first, second);
        List<DailyQueue.Group> groups = new ArrayList<>();
        groups.add(group(party));
        groups.addAll(solos(3));

        List<Set<UUID>> teams = DailyTeamAllocator.allocate(groups, RULES);
        assertEquals(List.of(1, 2, 2), sizes(teams));
        assertTrue(teams.stream().anyMatch(team -> team.containsAll(party)));
    }

    @Test
    void choosesBalancedTeamsWhenPartiesMakeThePreferredCountUneven() {
        List<DailyQueue.Group> groups = new ArrayList<>();
        groups.add(group(sizedPlayers(3)));
        groups.add(group(sizedPlayers(3)));

        List<Set<UUID>> teams = DailyTeamAllocator.allocate(groups, RULES);
        assertEquals(List.of(3, 3), sizes(teams));
        assertTrue(
                teams.stream()
                        .anyMatch(
                                team ->
                                        team.size() == 3
                                                && groups.get(0).players().stream()
                                                        .allMatch(team::contains)));
        assertTrue(
                teams.stream()
                        .anyMatch(
                                team ->
                                        team.size() == 3
                                                && groups.get(1).players().stream()
                                                        .allMatch(team::contains)));
    }

    @Test
    void refusesToCreateAWinBearingMatchFromOnlyOneQueueGroup() {
        assertTrue(
                DailyTeamAllocator.allocate(
                                List.of(group(Set.of(UUID.randomUUID(), UUID.randomUUID()))), RULES)
                        .isEmpty());
    }

    @Test
    void allowsSinglePlayerAllocationWhenRulesPermitSoloMatches() {
        assertEquals(
                List.of(1),
                sizes(
                        DailyTeamAllocator.allocate(
                                List.of(group(Set.of(UUID.randomUUID()))), SOLO_RULES)));
    }

    private static final DailyRules LASER_RULES = new DailyRules(2, 16, 1, 16, 60);

    @Test
    void laserUsesEveryAvailableTeamBeforeAddingSecondPlayers() {
        for (int count = 2; count <= 16; count++) {
            List<DailyQueue.Group> groups = solos(count);
            List<Set<UUID>> teams =
                    DailyTeamAllocator.allocate(groups, LASER_RULES, GameTypeEnum.LaserShowdown);
            assertEquals(Collections.nCopies(count, 1), sizes(teams), "players=" + count);
            assertEquals(
                    count,
                    teams.stream().flatMap(Set::stream).distinct().count(),
                    "players=" + count);
        }
    }

    @Test
    void laserSplitsOnePartyButQueueStillMovesAndRemovesItAsAWhole() {
        Set<UUID> party = sizedPlayers(4);
        DailyQueue queue = new DailyQueue(GameTypeEnum.LaserShowdown);
        assertTrue(queue.add(UUID.randomUUID(), party, LASER_RULES));
        assertTrue(DailyManager.hasEnoughQueueGroups(queue.game(), queue.groupCount()));
        List<DailyQueue.Group> selected = queue.take(16);
        assertEquals(
                List.of(1, 1, 1, 1),
                sizes(DailyTeamAllocator.allocate(selected, LASER_RULES, queue.game())));
        assertEquals(0, queue.size());
        queue.restore(selected, LASER_RULES);
        assertEquals(party, queue.removePlayer(party.iterator().next()));
        assertEquals(0, queue.size());
    }

    @Test
    void laserSpreadsMixedPartiesWhileOtherGamesKeepTheirExistingRules() {
        List<DailyQueue.Group> groups = new ArrayList<>();
        groups.add(group(sizedPlayers(4)));
        groups.add(group(sizedPlayers(3)));
        groups.addAll(solos(9));
        assertEquals(
                List.of(1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1),
                sizes(
                        DailyTeamAllocator.allocate(
                                groups, LASER_RULES, GameTypeEnum.LaserShowdown)));
        assertEquals(
                List.of(2, 2),
                sizes(DailyTeamAllocator.allocate(solos(4), RULES, GameTypeEnum.Bingo)));
        assertFalse(DailyManager.hasEnoughQueueGroups(GameTypeEnum.Bingo, 1));
        assertFalse(DailyManager.hasEnoughQueueGroups(GameTypeEnum.LaserShowdown, 0));
        assertTrue(
                DailyTeamAllocator.allocate(solos(1), LASER_RULES, GameTypeEnum.LaserShowdown)
                        .isEmpty());
        assertTrue(
                DailyTeamAllocator.allocate(solos(17), LASER_RULES, GameTypeEnum.LaserShowdown)
                        .isEmpty());
    }

    @Test
    void craftingFeastUsesTheExistingMultiTeamRulesWithoutFullTeams() {
        var rules = new DailyRules(2, 16, 4, 4, 30);
        assertFalse(DailyManager.allowsSoloQueue(GameTypeEnum.CraftingFeast));
        assertFalse(DailyManager.hasEnoughQueueGroups(GameTypeEnum.CraftingFeast, 1));
        assertTrue(DailyManager.hasEnoughQueueGroups(GameTypeEnum.CraftingFeast, 2));
        assertTrue(
                DailyTeamAllocator.allocate(
                                List.of(group(sizedPlayers(4))), rules, GameTypeEnum.CraftingFeast)
                        .isEmpty());
        assertEquals(
                List.of(1, 1),
                sizes(DailyTeamAllocator.allocate(solos(2), rules, GameTypeEnum.CraftingFeast)));
        assertEquals(
                List.of(1, 1, 1),
                sizes(DailyTeamAllocator.allocate(solos(3), rules, GameTypeEnum.CraftingFeast)));
        assertEquals(
                List.of(2, 2),
                sizes(DailyTeamAllocator.allocate(solos(4), rules, GameTypeEnum.CraftingFeast)));
        var party = sizedPlayers(3);
        var otherParty = sizedPlayers(2);
        var teams =
                DailyTeamAllocator.allocate(
                        List.of(group(party), group(otherParty)),
                        rules,
                        GameTypeEnum.CraftingFeast);
        assertEquals(List.of(2, 3), sizes(teams));
        assertTrue(teams.contains(party));
        assertTrue(teams.contains(otherParty));
    }

    @Test
    void presentsDailyTeamsByMinecraftColorOnly() {
        assertEquals("青队", DailyManager.teamNameForColor("CYAN"));
        assertEquals("淡蓝队", DailyManager.teamNameForColor("LIGHT_BLUE"));
        assertEquals("蓝队", DailyManager.teamNameForColor("blue"));
    }

    @Test
    void reconstructedPlanPreservesTheRosterAndRejectsDuplicates() {
        var a = sizedPlayers(4);
        var b = sizedPlayers(3);
        var c = sizedPlayers(2);
        var groups =
                List.of(
                        group(a),
                        group(b),
                        group(c),
                        group(sizedPlayers(2)),
                        group(sizedPlayers(1)));
        var teams = DailyTeamAllocator.allocate(groups, RULES);
        assertEquals(List.of(4, 4, 4), sizes(teams));
        for (var group : groups)
            assertEquals(
                    1, teams.stream().filter(team -> team.containsAll(group.players())).count());
        assertTrue(DailyTeamAllocator.allocate(List.of(group(a), group(a)), RULES).isEmpty());
    }

    private static List<DailyQueue.Group> solos(int count) {
        List<DailyQueue.Group> groups = new ArrayList<>();
        for (int index = 0; index < count; index++) groups.add(group(Set.of(UUID.randomUUID())));
        return groups;
    }

    private static DailyQueue.Group group(Set<UUID> players) {
        return new DailyQueue.Group(UUID.randomUUID(), new LinkedHashSet<>(players));
    }

    private static Set<UUID> sizedPlayers(int count) {
        Set<UUID> players = new LinkedHashSet<>();
        for (int index = 0; index < count; index++) players.add(UUID.randomUUID());
        return players;
    }

    private static List<Integer> sizes(List<Set<UUID>> teams) {
        return teams.stream().map(Set::size).sorted(Comparator.naturalOrder()).toList();
    }
}
