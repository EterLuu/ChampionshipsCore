package ink.ziip.championshipscore.api.team;

import static ink.ziip.championshipscore.support.TestObjects.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.ConfigurationStateExtension;
import ink.ziip.championshipscore.core.database.team.TeamDaoImpl;
import ink.ziip.championshipscore.core.game.manager.GameManager;
import ink.ziip.championshipscore.core.game.manager.GameManagerFixture;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.core.game.start.EventRoster;
import ink.ziip.championshipscore.core.player.PlayerManager;
import ink.ziip.championshipscore.core.player.entry.PlayerIdentityMigrationResult;
import ink.ziip.championshipscore.core.player.identity.PlayerUuidLookupException;
import ink.ziip.championshipscore.core.redis.RedisManager;
import ink.ziip.championshipscore.core.team.entry.FormalTeamSnapshot;
import ink.ziip.championshipscore.core.team.entry.TeamImportEntry;
import ink.ziip.championshipscore.core.team.entry.TeamMemberEntry;
import ink.ziip.championshipscore.core.util.concurrent.LifecycleTasks;
import ink.ziip.championshipscore.core.visibility.PlayerVisibilityManager;
import ink.ziip.championshipscore.platform.bukkit.scoreboard.NativeTeamService;
import ink.ziip.championshipscore.support.TestArena;
import ink.ziip.championshipscore.support.TestPlugin;

import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scoreboard.Team;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

@ExtendWith(ConfigurationStateExtension.class)
class TeamManagerMemberIdentityTest {
    private static class Players extends PlayerManager {
        CompletableFuture<UUID> result;
        UUID expected;
        int calls;
        RuntimeException rejected;

        Players() {
            super(null);
        }

        @Override
        public CompletionStage<UUID> resolvePlayerUUID(String name, UUID selected) {
            calls++;
            if (rejected != null) throw rejected;
            expected = selected;
            return result;
        }
    }

    private static class Games extends GameManager {
        ChampionshipTeam busy;
        ArenaSlot<?> area;

        Games() {
            super(null, GameManagerFixture::unusedRegistry);
        }

        @Override
        public ArenaSlot<?> getTeamCurrentArea(ChampionshipTeam team) {
            return team == busy ? area : null;
        }

        @Override
        public boolean leaveSpectating(Player player) {
            return false;
        }

        @Override
        public void removeSpectator(UUID player) {}
    }

    private static class Dao extends TeamDaoImpl {
        Dao() {
            super(
                    () -> {
                        throw new AssertionError("Unexpected database access");
                    },
                    java.util.logging.Logger.getAnonymousLogger());
        }

        final CountDownLatch deleting = new CountDownLatch(1);
        final CompletableFuture<Boolean> deleted = new CompletableFuture<>();

        @Override
        public boolean deleteTeamCascade(int id) {
            deleting.countDown();
            return deleted.orTimeout(4, TimeUnit.SECONDS).join();
        }

        UUID written;
        int teamId;
        int writes;
        boolean succeeds = true;

        @Override
        public Set<TeamMemberEntry> getTeamMembers(String name) {
            return Set.of();
        }

        private boolean write(int team, UUID uuid) {
            writes++;
            teamId = team;
            written = uuid;
            return succeeds;
        }

        @Override
        public boolean addTeamMember(int team, UUID uuid, String name) {
            return write(team, uuid);
        }

        @Override
        public boolean deleteTeamMember(int team, UUID uuid) {
            return write(team, uuid);
        }

        @Override
        public boolean moveTeamMember(int source, int team, UUID uuid, String name) {
            return write(team, uuid);
        }
    }

    private static final class Fixture implements AutoCloseable {
        final Object previous = field(Bukkit.class, "server").get(null);
        final TeamManager manager = allocate(TeamManager.class);
        final Players players = allocate(Players.class);
        final Games games = allocate(Games.class);
        final Dao dao = new Dao();
        final Map<String, ChampionshipTeam> teams = new ConcurrentHashMap<>();
        final ConcurrentHashMap<UUID, ChampionshipTeam> formal = new ConcurrentHashMap<>();
        final Map<UUID, Player> online = new ConcurrentHashMap<>();
        final Map<Integer, Set<String>> entries = new HashMap<>();
        final LifecycleTasks tasks = new LifecycleTasks("team-identity-test", 16);

        Fixture() throws Exception {
            CCConfig.TEAM_MAX_MEMBERS = 10;
            players.result = new CompletableFuture<>();
            var scheduler =
                    proxy(
                            BukkitScheduler.class,
                            (p, m, a) -> {
                                if (!m.getName().equals("runTask"))
                                    throw new AssertionError(m.getName());
                                ((Runnable) a[1]).run();
                                return null;
                            });
            var server =
                    proxy(
                            Server.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "getPlayer" -> online.get(a[0]);
                                        case "getOnlinePlayers" -> online.values();
                                        default -> throw new AssertionError(m.getName());
                                    });
            field(Bukkit.class, "server").set(null, server);
            var core = allocate(TestPlugin.class);
            set(core, "server", server);
            set(core, "playerManager", players);
            set(core, "gameManager", games);
            set(games, "plugin", core);
            set(core, "visibilityManager", allocate(PlayerVisibilityManager.class));
            var redis = allocate(RedisManager.class);
            set(redis, "stopping", new AtomicBoolean(true));
            set(core, "redisManager", redis);
            set(manager, "plugin", core);
            set(manager, "cachedTeams", teams);
            set(manager, "formalTeamByPlayer", formal);
            set(manager, "transientTeamByPlayer", new ConcurrentHashMap<>());
            set(manager, "pendingTeamNames", ConcurrentHashMap.newKeySet());
            set(manager, "pendingTeamColors", ConcurrentHashMap.newKeySet());
            set(manager, "pendingMemberNames", ConcurrentHashMap.newKeySet());
            set(manager, "pendingTeamIds", ConcurrentHashMap.newKeySet());
            set(manager, "teamTasks", tasks);
            set(manager, "scheduler", scheduler);
            set(manager, "teamDaoImpl", dao);
            tasks.start();
        }

        ChampionshipTeam team(int id, String name, Map<UUID, String> members) {
            Set<String> nativeEntries = ConcurrentHashMap.newKeySet();
            nativeEntries.addAll(members.values());
            entries.put(id, nativeEntries);
            Team nativeTeam =
                    proxy(
                            Team.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "addEntry" -> nativeEntries.add((String) a[0]);
                                        case "removeEntry" -> nativeEntries.remove(a[0]);
                                        default -> throw new AssertionError(m.getName());
                                    });
            var team = new ChampionshipTeam(id, name, "red", "&c", members, nativeTeam);
            var old = teams.put(name, team);
            if (old != null) old.getMembers().forEach(member -> formal.remove(member, old));
            members.keySet().forEach(member -> formal.put(member, team));
            return team;
        }

        void online(UUID id, String name) {
            online.put(
                    id,
                    proxy(
                            Player.class,
                            (p, m, a) ->
                                    switch (m.getName()) {
                                        case "getUniqueId" -> id;
                                        case "getName" -> name;
                                        default -> throw new AssertionError(m.getName());
                                    }));
        }

        @Override
        public void close() throws Exception {
            tasks.close();
            field(Bukkit.class, "server").set(null, previous);
        }
    }

    private static <T> T await(CompletionStage<T> result) throws Exception {
        return result.toCompletableFuture().get(5, TimeUnit.SECONDS);
    }

    @Test
    void deletionKeepsTheTeamUntilCommitAndFailureDoesNotLoseTheNameOrColor() throws Exception {
        try (var f = new Fixture()) {
            UUID id = UUID.randomUUID();
            var team = f.team(3, "Target", Map.of(id, "Alice"));
            var attempt = f.manager.deleteTeam("Target");
            try {
                assertTrue(f.dao.deleting.await(2, TimeUnit.SECONDS));
                assertSame(team, f.manager.getTeam("Target"));
                assertSame(team, f.manager.getFormalTeamByPlayer(id));
                assertTrue(f.manager.isMutationPending(team));
                assertEquals(
                        TeamManager.TeamDeletionResult.ACTIVE,
                        await(f.manager.deleteTeam("Target")));
                assertFalse(await(f.manager.addTeam("Target", "blue", "&9")));
                assertFalse(await(f.manager.addTeam("Another", "red", "&c")));
                assertFalse(await(f.manager.deleteTeamMember(id, team)));
            } finally {
                f.dao.deleted.complete(false);
            }
            assertEquals(TeamManager.TeamDeletionResult.FAILED, await(attempt));
            assertSame(team, f.manager.getTeam("Target"));
            assertFalse(f.manager.isMutationPending(team));
        }
    }

    @Test
    void aRejectedIdentityTaskReleasesTheNameAndTeamForTheNextAttempt() throws Exception {
        try (var f = new Fixture()) {
            var team = f.team(1, "Target", Map.of());
            var id = UUID.randomUUID();
            f.players.rejected = new RejectedExecutionException("closing");
            var result = f.manager.addTeamMember(id, "Somebody", team);
            assertThrows(ExecutionException.class, () -> await(result));
            assertFalse(f.manager.isMutationPending(team));
            assertEquals(0, f.dao.writes);
            f.players.rejected = null;
            f.players.result.complete(id);
            assertEquals(
                    TeamManager.MemberAddResult.ADDED,
                    await(f.manager.addTeamMember(id, "Somebody", team)));
        }
    }

    @Test
    void reconnectKeepsTheSubstituteRoleAndAStaleLoginCannotRewriteAnActiveTeam() throws Exception {
        try (var f = new Fixture()) {
            var id = UUID.randomUUID();
            var team = f.team(4, "red", Map.of(id, "Original"));
            var membership = new PlayerIdentityMigrationResult.Membership(4, true);
            f.manager.applyIdentityMigration(
                    new PlayerIdentityMigrationResult(
                            "Renamed", id, Set.of(), membership, 0, true, true, null));
            assertTrue(team.isSubstitute(id));
            assertTrue(team.getTeamMemberEntries().getFirst().isSubstitute());
            assertEquals(Set.of("Renamed"), f.entries.get(4));
            f.games.area = allocate(TestArena.class);
            f.games.busy = team;
            f.manager.applyIdentityMigration(
                    new PlayerIdentityMigrationResult(
                            "Renamed",
                            UUID.randomUUID(),
                            Set.of(id),
                            membership,
                            0,
                            true,
                            true,
                            null));
            assertEquals(Set.of(id), team.getMembers());
            assertTrue(team.isSubstitute(id));
        }
    }

    @Test
    void migrationMovesTheFormalIndexAndRemovesAliases() throws Exception {
        try (var f = new Fixture()) {
            UUID old = UUID.randomUUID(), current = UUID.randomUUID();
            var team = f.team(7, "registered", Map.of(old, "Runner"));
            f.manager.applyIdentityMigration(
                    new PlayerIdentityMigrationResult(
                            "Runner",
                            current,
                            Set.of(old),
                            new PlayerIdentityMigrationResult.Membership(7, false),
                            0,
                            true,
                            true,
                            null));
            assertNull(f.manager.getFormalTeamByPlayer(old));
            assertSame(team, f.manager.getFormalTeamByPlayer(current));
            f.manager.applyIdentityMigration(
                    new PlayerIdentityMigrationResult(
                            "Runner", current, Set.of(), null, 0, true, true, null));
            assertNull(f.manager.getFormalTeamByPlayer(current));
        }
    }

    @Test
    void capturedSeatsRemainReservedEvenIfAPlayerIdentityChangesBeforeOpening() throws Exception {
        try (var f = new Fixture()) {
            var original = UUID.randomUUID();
            var replacement = UUID.randomUUID();
            var team = f.team(7, "registered", Map.of(original, "Alice"));
            var reserved = new EventRoster(List.of(team));
            assertTrue(reserved.unchanged());
            team.deleteMember(original);
            team.addMember(replacement, "Alice");
            assertTrue(reserved.includes(original));
            assertFalse(reserved.includes(replacement));
            assertFalse(reserved.unchanged());
        }
    }

    @Test
    void activeTeamRejectsAddsBeforeIdentityLookup() throws Exception {
        try (var f = new Fixture()) {
            var team = f.team(7, "locked", Map.of());
            f.games.busy = team;
            f.games.area = allocate(TestArena.class);
            var result = f.manager.addTeamMember("Alice", team);
            assertEquals(0, f.players.calls);
            assertEquals(
                    TeamManager.MemberAddResult.TEAM_ACTIVE, result.toCompletableFuture().join());
            assertFalse(f.manager.isMutationPending(team));
            assertEquals(0, f.dao.writes);
        }
    }

    @Test
    void activeTeamRejectsRemovalsBeforeDatabaseWrites() throws Exception {
        try (var f = new Fixture()) {
            var id = UUID.randomUUID();
            var team = f.team(7, "locked", Map.of(id, "Alice"));
            f.games.busy = team;
            f.games.area = allocate(TestArena.class);
            assertFalse(
                    f.manager
                            .deleteTeamMember(id, team)
                            .toCompletableFuture()
                            .get(3, TimeUnit.SECONDS));
            assertEquals(0, f.dao.writes);
            assertTrue(team.isTeamMember(id));
            assertFalse(f.manager.isMutationPending(team));
        }
    }

    @Test
    void selectedUuidSurvivesLookupAndAcceptedAdd() throws Exception {
        try (var f = new Fixture()) {
            UUID id = UUID.randomUUID();
            var team = f.team(1, "Target", Map.of());
            var result = f.manager.addTeamMember(id, "PlayerOne", team);
            assertEquals(id, f.players.expected);
            assertTrue(f.manager.isMutationPending(team));
            f.players.result.complete(id);
            assertEquals(TeamManager.MemberAddResult.ADDED, await(result));
            assertEquals(id, f.dao.written);
            assertEquals(1, f.dao.teamId);
            assertTrue(team.getMembers().contains(id));
            assertEquals(Set.of("PlayerOne"), f.entries.get(1));
            assertFalse(f.manager.isMutationPending(team));
        }
    }

    @Test
    void sameNameReplacementTeamIsRejectedBeforeLookupAndAfterLookup() throws Exception {
        try (var f = new Fixture()) {
            UUID id = UUID.randomUUID();
            var old = f.team(1, "Target", Map.of());
            var result = f.manager.addTeamMember(id, "PlayerOne", old);
            var replacement = f.team(2, "Target", Map.of());
            f.players.result.complete(id);
            assertEquals(TeamManager.MemberAddResult.TEAM_NOT_FOUND, await(result));
            assertEquals(
                    TeamManager.MemberAddResult.TEAM_NOT_FOUND,
                    await(f.manager.addTeamMember("PlayerTwo", old)));
            assertEquals(1, f.players.calls);
            assertEquals(0, f.dao.writes);
            assertTrue(replacement.getMembers().isEmpty());
            assertFalse(f.manager.isMutationPending(old));
        }
    }

    @Test
    void identityConflictReleasesReservationWithoutWriting() throws Exception {
        try (var f = new Fixture()) {
            var team = f.team(1, "Target", Map.of());
            UUID id = UUID.randomUUID();
            var result = f.manager.addTeamMember(id, "PlayerOne", team);
            f.players.result.completeExceptionally(
                    new PlayerUuidLookupException(
                            PlayerUuidLookupException.Reason.IDENTITY_CONFLICT, "changed"));
            assertEquals(TeamManager.MemberAddResult.IDENTITY_CONFLICT, await(result));
            assertEquals(0, f.dao.writes);
            assertFalse(f.manager.isMutationPending(team));
            f.players.result = CompletableFuture.completedFuture(id);
            assertEquals(
                    TeamManager.MemberAddResult.ADDED,
                    await(f.manager.addTeamMember(id, "PlayerOne", team)));
        }
    }

    @Test
    void lateLookupCannotWriteAfterLifetimeEnds() throws Exception {
        try (var f = new Fixture()) {
            UUID id = UUID.randomUUID();
            var team = f.team(1, "Target", Map.of());
            var result = f.manager.addTeamMember(id, "PlayerOne", team).toCompletableFuture();
            f.tasks.close();
            f.players.result.complete(id);
            assertTrue(result.isCancelled());
            assertEquals(0, f.dao.writes);
            assertTrue(team.getMembers().isEmpty());
        }
    }

    @Test
    void removalUsesOriginalTeamAndUuidEvenAfterNameChanges() throws Exception {
        try (var f = new Fixture()) {
            UUID selected = UUID.randomUUID(), other = UUID.randomUUID();
            var team = f.team(1, "Target", Map.of(selected, "Renamed", other, "PlayerOne"));
            assertTrue(await(f.manager.deleteTeamMember(selected, team)));
            assertEquals(selected, f.dao.written);
            assertEquals(1, f.dao.teamId);
            assertEquals(Set.of(other), team.getMembers());
            assertEquals(Set.of("PlayerOne"), f.entries.get(1));
            assertFalse(await(f.manager.deleteTeamMember(selected, team)));
            assertEquals(1, f.dao.writes);
            f.team(2, "Target", Map.of(other, "PlayerOne"));
            assertFalse(await(f.manager.deleteTeamMember(other, team)));
            assertEquals(1, f.dao.writes);
        }
    }

    @Test
    void ambiguousNameRemovalCannotChooseAnArbitraryUuid() throws Exception {
        try (var f = new Fixture()) {
            var team =
                    f.team(
                            1,
                            "Target",
                            Map.of(UUID.randomUUID(), "PlayerOne", UUID.randomUUID(), "playerone"));
            assertFalse(await(f.manager.deleteTeamMember("PLAYERONE", "Target")));
            assertEquals(0, f.dao.writes);
            assertEquals(2, team.getMembers().size());
        }
    }

    @Test
    void moveRequiresCurrentOnlineSelectionAndOriginalTargetTeam() throws Exception {
        try (var f = new Fixture()) {
            UUID id = UUID.randomUUID();
            var old = f.team(1, "Target", Map.of());
            assertEquals(
                    TeamManager.MemberMoveResult.INVALID_PLAYER,
                    await(f.manager.moveTeamMember(id, "PlayerOne", old)));
            f.online(id, "Renamed");
            assertEquals(
                    TeamManager.MemberMoveResult.INVALID_PLAYER,
                    await(f.manager.moveTeamMember(id, "PlayerOne", old)));
            f.team(2, "Target", Map.of());
            assertEquals(
                    TeamManager.MemberMoveResult.FAILED,
                    await(f.manager.moveTeamMember(id, "Renamed", old)));
            assertEquals(0, f.dao.writes);
        }
    }

    @Test
    void moveRemovesStoredOldNameAndPublishesOnlyAfterDatabaseSuccess() throws Exception {
        try (var f = new Fixture()) {
            UUID id = UUID.randomUUID();
            var source = f.team(1, "Source", Map.of(id, "OldName"));
            source.addMember(id, "OldName", true);
            var target = f.team(2, "Target", Map.of());
            f.online(id, "NewName");
            f.dao.succeeds = false;
            assertEquals(
                    TeamManager.MemberMoveResult.FAILED,
                    await(f.manager.moveTeamMember(id, "NewName", target)));
            assertEquals(Set.of(id), source.getMembers());
            assertSame(source, f.manager.getFormalTeamByPlayer(id));
            assertEquals(Set.of("OldName"), f.entries.get(1));
            assertTrue(target.getMembers().isEmpty());
            f.dao.succeeds = true;
            assertEquals(
                    TeamManager.MemberMoveResult.SUCCESS,
                    await(f.manager.moveTeamMember(id, "NewName", target)));
            assertTrue(source.getMembers().isEmpty());
            assertTrue(f.entries.get(1).isEmpty());
            assertEquals(Set.of(id), target.getMembers());
            assertEquals(Set.of("NewName"), f.entries.get(2));
            assertSame(target, f.manager.getFormalTeamByPlayer(id));
            assertTrue(target.isSubstitute(id));
            assertEquals(id, f.dao.written);
            assertEquals(2, f.dao.teamId);
            assertFalse(f.manager.isMutationPending(source));
            assertFalse(f.manager.isMutationPending(target));
        }
    }

    @Test
    void staleLoginBurstCannotDeleteOrMoveImportedMembersAndSharesTwoReads() throws Exception {
        try (var f = new Fixture()) {
            var id = UUID.randomUUID();
            var team = f.team(4, "red", Map.of());
            var login =
                    new PlayerIdentityMigrationResult(
                            "Runner",
                            id,
                            Set.of(),
                            null,
                            0,
                            true,
                            true,
                            null,
                            f.manager.rosterEpoch());
            var oldTeam =
                    new PlayerIdentityMigrationResult(
                            "Runner",
                            id,
                            Set.of(),
                            new PlayerIdentityMigrationResult.Membership(7, false),
                            0,
                            true,
                            true,
                            null,
                            f.manager.rosterEpoch());
            var roster =
                    List.of(
                            new FormalTeamSnapshot(
                                    4, "red", "red", "&c", Map.of(id, "Runner"), Set.of()));
            set(f.manager, "nativeTeams", mock(NativeTeamService.class));
            var core = field(TeamManager.class, "plugin").get(f.manager);
            set(core, "playerManager", mock(PlayerManager.class));
            set(core, "visibilityManager", mock(PlayerVisibilityManager.class));
            var started = new CountDownLatch(1);
            var committed = new CompletableFuture<Void>();
            var reads = new java.util.concurrent.atomic.AtomicInteger();
            set(
                    f.manager,
                    "teamDaoImpl",
                    new Dao() {
                        @Override
                        public List<FormalTeamSnapshot> readRoster() {
                            reads.incrementAndGet();
                            started.countDown();
                            committed.orTimeout(5, TimeUnit.SECONDS).join();
                            return roster;
                        }
                    });
            f.manager.applyRosterRead(1, roster);
            assertTrue(f.manager.rosterEpoch() > login.rosterEpoch());
            f.manager.applyRosterRead(0, List.of());
            assertSame(team, f.manager.getFormalTeamByPlayer(id));
            f.manager.applyIdentityMigration(login);
            assertTrue(started.await(3, TimeUnit.SECONDS));
            for (int i = 1; i < 64; i++)
                f.manager.applyIdentityMigration(i % 2 == 0 ? login : oldTeam);
            assertSame(team, f.manager.getFormalTeamByPlayer(id));
            assertEquals(1, reads.get());
            committed.complete(null);
            // Two serial barriers drain the first read and its one queued follow-up.
            for (int i = 0; i < 2; i++) f.tasks.submit(() -> {}).get(3, TimeUnit.SECONDS);
            assertEquals(2, reads.get());
            assertSame(team, f.manager.getFormalTeamByPlayer(id));
            f.manager.applyIdentityMigration(login.withRosterEpoch(f.manager.rosterEpoch()));
            assertNull(f.manager.getFormalTeamByPlayer(id));
        }
    }

    @Test
    void coverageCountsOnlyPlayersOnTheirImportedTeam() throws Exception {
        try (var f = new Fixture()) {
            var id = UUID.randomUUID();
            var other = UUID.randomUUID();
            f.team(1, "red", Map.of(id, "Runner"));
            f.team(2, "blue", Map.of(other, "Wrong"));
            f.online(id, "Runner");
            var coverage =
                    f.manager.importCoverage(
                            List.of(
                                    new TeamImportEntry(
                                            "red",
                                            "red",
                                            "&c",
                                            List.of(
                                                    new TeamImportEntry.Member(id, "Runner"),
                                                    new TeamImportEntry.Member(other, "Wrong"),
                                                    new TeamImportEntry.Member(
                                                            UUID.randomUUID(), "Missing")))));
            assertEquals(3, coverage.expected());
            assertEquals(1, coverage.present());
            assertEquals(1, coverage.online());
            assertEquals(List.of("Wrong", "Missing"), coverage.missing());
            assertFalse(coverage.complete());
        }
    }
}
