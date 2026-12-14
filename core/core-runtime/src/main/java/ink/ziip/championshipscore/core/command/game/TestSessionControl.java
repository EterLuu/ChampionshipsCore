package ink.ziip.championshipscore.core.command.game;

import com.google.gson.Gson;

import ink.ziip.championshipscore.core.test.TestEventPlan;
import ink.ziip.championshipscore.core.test.TestRoster;
import ink.ziip.championshipscore.core.test.TestSession;
import ink.ziip.championshipscore.core.test.TestSessionManager;
import ink.ziip.championshipscore.core.test.TestSessionManager.Action;
import ink.ziip.championshipscore.core.test.TestSessionMode;
import ink.ziip.championshipscore.core.test.TestSessionPlan;
import ink.ziip.championshipscore.protocol.BingoDifficulty;
import ink.ziip.championshipscore.protocol.BingoMode;
import ink.ziip.championshipscore.protocol.BingoRemix;
import ink.ziip.championshipscore.protocol.BingoVariantRules;

import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/** Shared plan parser and synchronous, session-scoped acknowledgements for the RCON harness. */
record TestSessionControl(TestSessionManager manager, Function<String, TestEventPlan> profiles) {
    private static final Gson JSON = new Gson();
    static final String DEFAULT_PROFILE = "idle";

    String execute(String... args) {
        try {
            if (args.length == 0) throw new IllegalArgumentException("missing test command");
            Map<String, ?> response =
                    switch (args[0]) {
                        case "single", "event" ->
                                Map.of("action", "created", "sessionId", create(args).sessionId());
                        case "status" -> {
                            if (args.length != 1)
                                throw new IllegalArgumentException("unexpected status arguments");
                            var status = manager.status();
                            yield status == null
                                    ? Map.of("action", "none")
                                    : Map.of("action", "status", "session", status);
                        }
                        case "lease" -> submit(args, Action.LEASE, "web");
                        case "run" -> submit(args, Action.RUN, null);
                        case "stop" -> submit(args, Action.STOP, "--confirm");
                        default -> throw new IllegalArgumentException("unsupported test command");
                    };
            return JSON.toJson(response);
        } catch (RuntimeException failure) {
            return JSON.toJson(
                    Map.of("action", "error", "message", String.valueOf(failure.getMessage())));
        }
    }

    private Map<String, ?> submit(String[] args, Action action, String option) {
        if (args.length != (option == null ? 2 : 3) || option != null && !option.equals(args[1]))
            throw new IllegalArgumentException("missing session id or invalid arguments");
        UUID id = UUID.fromString(args[args.length - 1]);
        manager.submit(id, action);
        return Map.of("action", args[0], "sessionId", id);
    }

    TestSession create(String[] args) {
        if (args.length < 3 || !args[1].equalsIgnoreCase("start"))
            throw new IllegalArgumentException("expected a game or event start command");
        if (args[0].equalsIgnoreCase("single")) {
            if (args.length < 4) throw new IllegalArgumentException("missing test map");
            String profile = args.length >= 5 ? args[4] : DEFAULT_PROFILE;
            var plan = new TestSessionPlan(args[2], args[3], profile, parseVariant(args, 5));
            return manager.createSession(TestSessionMode.SINGLE_GAME, defaultRoster(), plan);
        }
        if (!args[0].equalsIgnoreCase("event"))
            throw new IllegalArgumentException("unsupported test mode");
        String profile = args[2];
        var plan = profiles.apply(profile);
        if (args.length > 3) {
            var variant = parseVariant(args, 3);
            plan =
                    new TestEventPlan(
                            plan.profile(),
                            plan.rounds().stream()
                                    .map(
                                            round ->
                                                    new TestEventPlan.Round(
                                                            round.game(), round.map(), variant))
                                    .toList());
        }
        return manager.createEventSession(
                defaultRoster(), new TestSessionPlan(profile, null, DEFAULT_PROFILE), plan);
    }

    private static TestRoster defaultRoster() {
        return TestRoster.fromBotUsernames(TestRoster.defaultBotUsernames());
    }

    private static BingoVariantRules parseVariant(String[] args, int offset) {
        if (args.length <= offset) return BingoVariantRules.FIXED_POINTS;
        if (args.length > offset + 2)
            throw new IllegalArgumentException("usage: [profile] [difficulty] [remix]");
        try {
            BingoDifficulty difficulty =
                    BingoDifficulty.valueOf(args[offset].trim().toUpperCase(Locale.ROOT));
            BingoRemix remix =
                    args.length == offset + 2
                            ? BingoRemix.valueOf(args[offset + 1].trim().toUpperCase(Locale.ROOT))
                            : BingoRemix.NONE;
            return new BingoVariantRules(BingoMode.POINTS, difficulty, 1, remix);
        } catch (IllegalArgumentException failure) {
            throw new IllegalArgumentException(
                    "invalid Bingo test variant; use difficulty and remix", failure);
        }
    }
}
