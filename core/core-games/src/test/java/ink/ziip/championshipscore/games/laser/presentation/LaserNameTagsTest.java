package ink.ziip.championshipscore.games.laser.presentation;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import net.kyori.adventure.text.format.NamedTextColor;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.ScoreboardManager;
import org.bukkit.scoreboard.Team;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

class LaserNameTagsTest {
    @Test
    void existingTeamMembershipAndPresentationRemainOwnedByTheOriginalTeam() {
        var board = new Board();
        Team original = board.team("rank_001", Team.OptionStatus.ALWAYS, "one", "two");
        var state = new LaserNameTags.BoardState(board.proxy);
        Object game = new Object();
        state.update(game, Set.of("one", "two"));
        assertSame(original, board.proxy.getEntryTeam("one"));
        assertEquals(Set.of("one", "two"), original.getEntries());
        assertEquals("prefix", original.getPrefix());
        assertEquals("suffix", original.getSuffix());
        assertEquals(
                Team.OptionStatus.FOR_OTHER_TEAMS,
                original.getOption(Team.Option.NAME_TAG_VISIBILITY));
        state.release(game);
        assertEquals(Team.OptionStatus.ALWAYS, original.getOption(Team.Option.NAME_TAG_VISIBILITY));
        assertSame(original, board.proxy.getEntryTeam("one"));
    }

    @Test
    void oldGameReleaseDoesNotRestoreNamesStillHiddenByAnotherGame() {
        var board = new Board();
        Team original = board.team("rank_001", Team.OptionStatus.FOR_OTHER_TEAMS, "one");
        var state = new LaserNameTags.BoardState(board.proxy);
        Object oldGame = new Object();
        Object newGame = new Object();
        state.update(oldGame, Set.of("one"));
        state.update(newGame, Set.of("one"));
        state.release(oldGame);
        assertEquals(
                Team.OptionStatus.FOR_OTHER_TEAMS,
                original.getOption(Team.Option.NAME_TAG_VISIBILITY));
        state.release(newGame);
        assertEquals(
                Team.OptionStatus.FOR_OTHER_TEAMS,
                original.getOption(Team.Option.NAME_TAG_VISIBILITY));
        assertTrue(state.empty());
    }

    @Test
    void unassignedEnemiesRemainSeparateUntilTheLastOwnerReleasesThem() {
        var board = new Board();
        var state = new LaserNameTags.BoardState(board.proxy);
        Object first = new Object();
        Object second = new Object();
        state.update(first, Set.of("one"));
        Team hidden = board.proxy.getEntryTeam("one");
        state.update(second, Set.of("one", "two"));
        assertNotSame(hidden, board.proxy.getEntryTeam("two"));
        state.release(first);
        assertSame(hidden, board.proxy.getEntryTeam("one"));
        state.release(second);
        assertNull(board.proxy.getEntryTeam("one"));
        assertTrue(board.teams.isEmpty());
    }

    @Test
    void scoreboardPluginReassignmentIsPreservedAndItsCurrentVisibilityRestored() {
        var board = new Board();
        var state = new LaserNameTags.BoardState(board.proxy);
        Object game = new Object();
        state.update(game, Set.of("one"));
        Team replacement = board.team("rank_009", Team.OptionStatus.FOR_OWN_TEAM, "one");
        state.update(game, Set.of("one"));
        assertSame(replacement, board.proxy.getEntryTeam("one"));
        assertEquals(
                Team.OptionStatus.FOR_OTHER_TEAMS,
                replacement.getOption(Team.Option.NAME_TAG_VISIBILITY));
        assertEquals(1, board.teams.size());
        state.release(game);
        assertEquals(
                Team.OptionStatus.FOR_OWN_TEAM,
                replacement.getOption(Team.Option.NAME_TAG_VISIBILITY));
        assertSame(replacement, board.proxy.getEntryTeam("one"));
    }

    @Test
    void recreatedTeamWithTheSameNameDoesNotInheritAStaleOriginalOption() {
        var board = new Board();
        Team old = board.team("rank_001", Team.OptionStatus.ALWAYS, "one");
        var state = new LaserNameTags.BoardState(board.proxy);
        Object game = new Object();
        state.update(game, Set.of("one"));
        old.unregister();
        Team replacement = board.team("rank_001", Team.OptionStatus.FOR_OTHER_TEAMS, "one");
        state.update(game, Set.of("one"));
        state.release(game);
        assertEquals(
                Team.OptionStatus.FOR_OTHER_TEAMS,
                replacement.getOption(Team.Option.NAME_TAG_VISIBILITY));
    }

    @Test
    void cleanupDoesNotOverwriteAThirdPartyVisibilityChange() {
        var board = new Board();
        Team original = board.team("rank_001", Team.OptionStatus.ALWAYS, "one");
        var state = new LaserNameTags.BoardState(board.proxy);
        Object game = new Object();
        state.update(game, Set.of("one"));
        original.setOption(Team.Option.NAME_TAG_VISIBILITY, Team.OptionStatus.FOR_OWN_TEAM);
        state.release(game);
        assertEquals(
                Team.OptionStatus.FOR_OWN_TEAM,
                original.getOption(Team.Option.NAME_TAG_VISIBILITY));
    }

    @Test
    void repeatedRefreshesOnlyWriteActualVisibilityChanges() {
        var board = new Board();
        var visible = board.team("rank_001", Team.OptionStatus.ALWAYS, "one");
        board.team("rank_002", Team.OptionStatus.FOR_OTHER_TEAMS, "two");
        var state = new LaserNameTags.BoardState(board.proxy);
        Object game = new Object();
        for (int i = 0; i < 64; i++) state.update(game, Set.of("one", "two"));
        assertEquals(1, board.optionWrites);
        visible.setOption(Team.Option.NAME_TAG_VISIBILITY, Team.OptionStatus.FOR_OWN_TEAM);
        state.update(game, Set.of("one", "two"));
        assertEquals(3, board.optionWrites);
        state.release(game);
        assertEquals(4, board.optionWrites);
        assertEquals(
                Team.OptionStatus.FOR_OWN_TEAM, visible.getOption(Team.Option.NAME_TAG_VISIBILITY));
    }

    @Test
    void contestantsOnlySeeTheirOwnTeamAndSpectatorMirrorShowsAll() {
        var active = new Board();
        var spectator = new Board();
        for (String name : List.of("a", "b", "enemy")) {
            String team = name.equals("enemy") ? "blue" : "red";
            LaserNameTags.mirrorEntry(active.proxy, team, name, false);
            LaserNameTags.mirrorEntry(spectator.proxy, team, name, true);
        }
        assertSame(active.entries.get("a"), active.entries.get("b"));
        assertNotSame(active.entries.get("a"), active.entries.get("enemy"));
        for (Team team : active.teams.values())
            assertEquals(
                    Team.OptionStatus.FOR_OTHER_TEAMS,
                    team.getOption(Team.Option.NAME_TAG_VISIBILITY));
        for (Team team : spectator.teams.values())
            assertEquals(Team.OptionStatus.ALWAYS, team.getOption(Team.Option.NAME_TAG_VISIBILITY));
    }

    @Test
    void spectatorExitRestoresThePreviousBoardAndCloseLeavesThirdPartyChangesAlone() {
        var original = new Board();
        var mirror = new Board();
        var other = new Board();
        var current = new java.util.concurrent.atomic.AtomicReference<>(original.proxy);
        var manager = mock(ScoreboardManager.class);
        when(manager.getNewScoreboard()).thenReturn(mirror.proxy);
        var player = mock(Player.class);
        var id = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        when(player.getScoreboard()).thenAnswer(ignored -> current.get());
        doAnswer(
                        call -> {
                            current.set(call.getArgument(0));
                            return null;
                        })
                .when(player)
                .setScoreboard(any());
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getScoreboardManager).thenReturn(manager);
            bukkit.when(() -> Bukkit.getPlayer(id)).thenReturn(player);
            bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(player)).thenReturn(true);
            var tags =
                    new LaserNameTags(
                            mock(org.bukkit.plugin.Plugin.class),
                            mock(ink.ziip.championshipscore.core.game.slot.ArenaSlot.class),
                            List.of());
            tags.showSpectator(player);
            tags.showSpectator(player);
            assertSame(mirror.proxy, current.get());
            tags.restore(id);
            assertSame(original.proxy, current.get());
            tags.showSpectator(player);
            current.set(other.proxy);
            tags.close();
            tags.close();
            assertSame(other.proxy, current.get());
        }
    }

    @Test
    void privateBoardsCarryTheTeamColourWithoutRepeatingUnchangedWrites() {
        Team team = mock(Team.class);
        LaserNameTags.mirrorColor(team, null);
        verify(team, never()).color(any());
        LaserNameTags.mirrorColor(team, NamedTextColor.RED);
        verify(team).color(NamedTextColor.RED);
        when(team.hasColor()).thenReturn(true);
        when(team.color()).thenReturn(NamedTextColor.RED);
        LaserNameTags.mirrorColor(team, NamedTextColor.RED);
        verify(team, times(1)).color(NamedTextColor.RED);
    }

    private static final class Board {
        int optionWrites;
        final Map<String, Team> teams = new HashMap<>();
        final Map<String, Team> entries = new HashMap<>();
        final Scoreboard proxy =
                (Scoreboard)
                        Proxy.newProxyInstance(
                                Scoreboard.class.getClassLoader(),
                                new Class<?>[] {Scoreboard.class},
                                (object, method, args) ->
                                        switch (method.getName()) {
                                            case "getEntryTeam" -> entries.get((String) args[0]);
                                            case "getTeam" -> teams.get((String) args[0]);
                                            case "registerNewTeam" ->
                                                    team(
                                                            (String) args[0],
                                                            Team.OptionStatus.ALWAYS);
                                            case "hashCode" -> System.identityHashCode(object);
                                            case "equals" -> object == args[0];
                                            default ->
                                                    throw new UnsupportedOperationException(
                                                            method.getName());
                                        });

        Team team(String name, Team.OptionStatus visibility, String... members) {
            var model = new TeamModel(name, visibility);
            Team team = model.proxy;
            teams.put(name, team);
            for (String member : members) team.addEntry(member);
            return team;
        }

        private final class TeamModel {
            final String name;
            final Set<String> members = new HashSet<>();
            Team.OptionStatus visibility;
            boolean registered = true;
            final Team proxy;

            TeamModel(String name, Team.OptionStatus visibility) {
                this.name = name;
                this.visibility = visibility;
                proxy =
                        (Team)
                                Proxy.newProxyInstance(
                                        Team.class.getClassLoader(),
                                        new Class<?>[] {Team.class},
                                        (object, method, args) -> {
                                            switch (method.getName()) {
                                                case "getName":
                                                    return this.name;
                                                case "getScoreboard":
                                                    return registered ? Board.this.proxy : null;
                                                case "getOption":
                                                    return this.visibility;
                                                case "setOption":
                                                    optionWrites++;
                                                    this.visibility = (Team.OptionStatus) args[1];
                                                    return null;
                                                case "getPrefix":
                                                    return "prefix";
                                                case "getSuffix":
                                                    return "suffix";
                                                case "getEntries":
                                                    return Set.copyOf(members);
                                                case "addEntry":
                                                    {
                                                        String entry = (String) args[0];
                                                        Team previous = entries.get(entry);
                                                        if (previous != null && previous != object)
                                                            previous.removeEntry(entry);
                                                        members.add(entry);
                                                        entries.put(entry, (Team) object);
                                                        return null;
                                                    }
                                                case "removeEntry":
                                                    {
                                                        String entry = (String) args[0];
                                                        if (entries.get(entry) == object)
                                                            entries.remove(entry);
                                                        return members.remove(entry);
                                                    }
                                                case "unregister":
                                                    for (String entry : Set.copyOf(members))
                                                        ((Team) object).removeEntry(entry);
                                                    registered = false;
                                                    teams.remove(this.name, object);
                                                    return null;
                                                case "hashCode":
                                                    return System.identityHashCode(object);
                                                case "equals":
                                                    return object == args[0];
                                                default:
                                                    throw new UnsupportedOperationException(
                                                            method.getName());
                                            }
                                        });
            }
        }
    }
}
