package ink.ziip.championshipscore.games.world.execution;

import static ink.ziip.championshipscore.support.TestObjects.*;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.games.bingo.execution.RemoteBingoSlot;
import ink.ziip.championshipscore.protocol.MatchCommand;
import ink.ziip.championshipscore.protocol.MatchCommandType;
import ink.ziip.championshipscore.protocol.MatchEvent;
import ink.ziip.championshipscore.protocol.MatchEventType;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.MatchRunMode;
import ink.ziip.championshipscore.protocol.ProtocolVersion;
import ink.ziip.championshipscore.protocol.bingo.BingoDeck;
import ink.ziip.championshipscore.protocol.bingo.BingoTaskSpec;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoIntroductionMode;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRuntimeRules;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoScoringRules;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoStartRules;
import ink.ziip.championshipscore.protocol.model.MatchMessages;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.model.TeamSnapshot;
import ink.ziip.championshipscore.protocol.model.WorldMatchPresentation;
import ink.ziip.championshipscore.protocol.transport.MatchCommandPublisher;
import ink.ziip.championshipscore.protocol.transport.PlayerRoutingGateway;
import ink.ziip.championshipscore.protocol.transport.RouteReceipt;
import ink.ziip.championshipscore.spi.game.GameStageEnum;
import ink.ziip.championshipscore.support.TestPlugin;

import io.papermc.paper.threadedregions.scheduler.GlobalRegionScheduler;

import org.bukkit.Server;
import org.bukkit.entity.Player;

import java.time.Clock;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.logging.Logger;

/** A gated match with a manual clock, a manual tick queue and squads of four. */
final class FormalMatchFixture {
    static final int TEAM_SIZE = 4;

    final List<UUID> players = new ArrayList<>();
    final UUID spectator = new UUID(1, 1);
    final Set<UUID> online = new HashSet<>();
    final List<UUID> routed = new ArrayList<>();
    final List<MatchCommand> commands = new ArrayList<>();
    final Deque<CompletableFuture<?>> commandReplies = new ArrayDeque<>();
    final Deque<Runnable> ticks = new ArrayDeque<>();
    final RemoteWorldMatch match;
    final RemoteWorldSeats seats;
    PlayerRoutingGateway router =
            route ->
                    CompletableFuture.completedFuture(
                            new RouteReceipt(route.playerId(), route.serverName(), true, "sent"));
    long now = 1_000_000;
    private long sequence;

    FormalMatchFixture(MatchRunMode mode, int size) throws Exception {
        CCConfig.WORLD_FORMAL_MAX_IN_FLIGHT = 8;
        CCConfig.WORLD_FORMAL_ATTEMPT_TIMEOUT_SECONDS = 35;
        CCConfig.WORLD_FORMAL_MAX_ATTEMPTS = 3;
        CCConfig.WORLD_FORMAL_STALL_TIMEOUT_SECONDS = 45;
        CCConfig.WORLD_FORMAL_HARD_TIMEOUT_SECONDS = 240;
        CCConfig.WORLD_FORMAL_MIN_ARRIVAL_SHARE = 0.9;
        var teams = new ArrayList<TeamSnapshot>();
        var participants = new ArrayList<PlayerSnapshot>();
        var arenaTeams = new ArrayList<ChampionshipTeam>();
        for (int first = 0; first < size; first += TEAM_SIZE) {
            int team = first / TEAM_SIZE + 1;
            var members = new ArrayList<UUID>();
            for (int i = first; i < Math.min(size, first + TEAM_SIZE); i++) {
                var id = new UUID(0, i);
                members.add(id);
                participants.add(
                        new PlayerSnapshot(id, "p" + i, ParticipantRole.PLAYER, team, false, 0D));
            }
            players.addAll(members);
            arenaTeams.add(
                    new ChampionshipTeam(
                            team, "team" + team, "red", "#ff0000", Set.copyOf(members), null) {});
            teams.add(new TeamSnapshot(team, "team" + team, "red", "red", members));
        }
        participants.add(
                new PlayerSnapshot(
                        spectator, "viewer", ParticipantRole.SPECTATOR, null, false, 0D));
        online.addAll(players);
        online.add(spectator);
        var manifest =
                new MatchManifest(
                        ProtocolVersion.CURRENT,
                        UUID.randomUUID(),
                        1,
                        1,
                        "worker",
                        mode,
                        60,
                        1,
                        "test",
                        new BingoScoringRules(1, List.of(1), 0, 0, 0),
                        new BingoRuntimeRules(
                                new BingoStartRules(90, 5, 100, 0, 10, 130, List.of()),
                                false,
                                45,
                                List.of(),
                                BingoIntroductionMode.ADVENTURE,
                                null,
                                null,
                                new WorldMatchPresentation(Map.of())),
                        BingoDeck.shared(
                                List.of(
                                        new BingoTaskSpec(
                                                0, "stone", "item", Map.of("material", "STONE")))),
                        teams,
                        participants);
        var plugin = allocate(TestPlugin.class);
        set(plugin, "logger", Logger.getAnonymousLogger());
        set(plugin, "server", server());
        var arena = allocate(RemoteBingoSlot.class);
        set(arena, "plugin", plugin);
        set(arena, "teams", List.copyOf(arenaTeams));
        set(arena, "gameStageEnum", GameStageEnum.LOADING);
        match =
                new RemoteWorldMatch(
                        plugin,
                        manifest,
                        arena,
                        publisher(),
                        route -> {
                            routed.add(route.playerId());
                            return router.route(route);
                        },
                        "worker",
                        null,
                        (event, owner) -> CompletableFuture.completedFuture(null));
        seats = new RemoteWorldSeats(match, () -> now);
        set(match, "seats", seats);
        match.markPreparing();
    }

    private Server server() {
        var scheduler =
                proxy(
                        GlobalRegionScheduler.class,
                        (p, method, args) -> {
                            switch (method.getName()) {
                                case "execute" -> ((Runnable) args[1]).run();
                                case "runDelayed" ->
                                        ticks.addLast(() -> ((Consumer<?>) args[1]).accept(null));
                                default -> throw new AssertionError(method.getName());
                            }
                            return null;
                        });
        return proxy(
                Server.class,
                (p, method, args) ->
                        switch (method.getName()) {
                            case "getGlobalRegionScheduler" -> scheduler;
                            case "getOnlinePlayers" -> List.of();
                            case "getPlayer" ->
                                    online.contains(args[0])
                                            ? proxy(Player.class, (p2, m2, a2) -> null)
                                            : null;
                            default -> null;
                        });
    }

    private MatchCommandPublisher publisher() {
        return proxy(
                MatchCommandPublisher.class,
                (p, method, args) -> {
                    commands.add((MatchCommand) args[0]);
                    return commandReplies.isEmpty()
                            ? CompletableFuture.completedFuture(null)
                            : commandReplies.removeFirst();
                });
    }

    boolean apply(MatchEventType type, Map<String, String> attributes) {
        MatchEvent event =
                MatchMessages.event(
                        match.manifest().matchId(),
                        1,
                        ++sequence,
                        type,
                        attributes,
                        Clock.systemUTC());
        return match.apply(event).toCompletableFuture().join();
    }

    boolean ready(UUID... retained) {
        return apply(
                MatchEventType.READY,
                Map.of(
                        "configHash",
                        "test",
                        "retainedPlayers",
                        String.join(",", Arrays.stream(retained).map(UUID::toString).toList())));
    }

    boolean arrive(UUID id) {
        online.remove(id);
        return apply(
                MatchEventType.PLAYER_ARRIVED, Map.of("role", "PLAYER", "playerId", id.toString()));
    }

    /** Run the single queued gate step after the given delay. */
    void tick(long elapsed) {
        now += elapsed;
        ticks.removeFirst().run();
    }

    List<MatchCommandType> sent() {
        return commands.stream().map(MatchCommand::type).toList();
    }
}
