package ink.ziip.championshipscore.core.command.event;

import ink.ziip.championshipscore.api.team.TeamManager;
import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.CCConfig;
import ink.ziip.championshipscore.core.config.message.EventMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.event.EventStateStore;
import ink.ziip.championshipscore.core.event.EventTeamImport;
import ink.ziip.championshipscore.core.event.WebEventApiClient;
import ink.ziip.championshipscore.core.finale.FinaleGameRegistry;
import ink.ziip.championshipscore.core.team.entry.TeamImportEntry;
import ink.ziip.championshipscore.core.vote.VotePoolOverride;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.team.TeamEntrantKind;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

final class EventCommandSupport {
    private static final Map<String, String> TEAM_COLORS = createTeamColors();

    private EventCommandSupport() {}

    static @Nullable GameTypeEnum parse(@NotNull String raw) {
        return GameTypeEnum.fromCommand(raw);
    }

    static boolean canSchedule(RuntimePlugin plugin, @NotNull GameTypeEnum game) {
        return plugin.getScheduleManager().supportsFormalEvent(game);
    }

    static @NotNull List<String> enabledFormalGames(RuntimePlugin plugin) {
        List<String> names = new ArrayList<>();

        for (GameTypeEnum game : GameTypeEnum.values()) {
            if (plugin.getGameManager().isGameEnabled(game) && canSchedule(plugin, game))
                names.add(game.commandName());
        }
        return names;
    }

    static @NotNull WebEventApiClient webClient() {
        return new WebEventApiClient(
                CCConfig.WEB_LEADERBOARD_SYNC_BASE_URL,
                CCConfig.WEB_LEADERBOARD_SYNC_HMAC_SECRET,
                Boolean.TRUE.equals(CCConfig.WEB_LEADERBOARD_SYNC_ALLOW_INSECURE_PRIVATE_HTTP),
                CCConfig.WEB_LEADERBOARD_SYNC_CONNECT_TIMEOUT_SECONDS,
                CCConfig.WEB_LEADERBOARD_SYNC_REQUEST_TIMEOUT_SECONDS);
    }

    static @NotNull List<TeamImportEntry> validateImport(@NotNull EventTeamImport imported) {
        if (imported.event() == null
                || imported.event().id() == null
                || imported.event().id().isBlank()
                || imported.event().id().length() > 64
                || imported.teams() == null
                || imported.event().slug() == null
                || imported.event().title() == null
                || !imported.event().slug().matches("[a-z0-9][a-z0-9-]{1,31}")
                || imported.event().title().length() > 255
                || imported.event().title().isBlank())
            throw new IllegalArgumentException(EventMessages.EVENT_IMPORT_INCOMPLETE);
        if (imported.event().games() == null
                || imported.event().games().isEmpty()
                || imported.event().games().size() > 16)
            throw new IllegalArgumentException(EventMessages.EVENT_IMPORT_GAMES_EMPTY);
        Set<GameTypeEnum> eventGames = new HashSet<>();
        for (EventTeamImport.Game configured : imported.event().games()) {
            GameTypeEnum game =
                    configured == null || configured.key() == null
                            ? null
                            : GameTypeEnum.fromCommand(configured.key());
            if (game == null || !eventGames.add(game))
                throw new IllegalArgumentException(
                        EventMessages.EVENT_IMPORT_GAME_INVALID.replace(
                                "%game%", configured == null ? "null" : configured.key()));
            if (configured.label() == null
                    || configured.label().isBlank()
                    || configured.label().length() > 80)
                throw new IllegalArgumentException(
                        EventMessages.EVENT_IMPORT_VARIANT_INVALID.replace(
                                "%game%", configured.key()));
        }
        // The configured games are an unordered pool; the order is decided while the event runs.
        // Multipliers belong to scoring rounds, so fewer rounds than pool games is valid.
        long finaleGames = eventGames.stream().filter(FinaleGameRegistry::isRegistered).count();
        if (finaleGames > 1)
            throw new IllegalArgumentException(EventMessages.EVENT_IMPORT_FINALE_COUNT_INVALID);
        if (!EventStateStore.validRoundCount(
                imported.event().roundMultipliers(), scoringPoolGames(imported.event()).size()))
            throw new IllegalArgumentException(EventMessages.EVENT_IMPORT_MULTIPLIER_COUNT_INVALID);
        for (Double multiplier : imported.event().roundMultipliers()) {
            if (multiplier == null
                    || !Double.isFinite(multiplier)
                    || multiplier < 0D
                    || multiplier > 100D)
                throw new IllegalArgumentException(EventMessages.EVENT_IMPORT_MULTIPLIER_INVALID);
        }
        if (imported.teams().isEmpty() || imported.teams().size() > TEAM_COLORS.size())
            throw new IllegalArgumentException(EventMessages.EVENT_IMPORT_TEAM_COUNT_INVALID);
        Set<String> names = new HashSet<>();
        Set<String> colors = new HashSet<>();
        Set<UUID> uuids = new HashSet<>();
        Set<String> usernames = new HashSet<>();
        List<TeamImportEntry> teams = new ArrayList<>();
        for (EventTeamImport.Team team : imported.teams()) {
            if (team == null
                    || team.name() == null
                    || team.colorName() == null
                    || team.members() == null)
                throw new IllegalArgumentException(EventMessages.EVENT_IMPORT_INCOMPLETE);
            String name = team.name().trim();
            String color = team.colorName().toLowerCase(Locale.ROOT);
            if (name.isBlank()
                    || name.length() > 64
                    || name.chars().anyMatch(Character::isISOControl))
                throw new IllegalArgumentException(
                        EventMessages.EVENT_IMPORT_TEAM_NAME_INVALID.replace("%team%", name));
            if (!names.add(name.toLowerCase(Locale.ROOT)))
                throw new IllegalArgumentException(
                        EventMessages.EVENT_IMPORT_TEAM_NAME_DUPLICATE.replace("%team%", name));
            if (!colors.add(color))
                throw new IllegalArgumentException(
                        EventMessages.EVENT_IMPORT_TEAM_COLOR_DUPLICATE.replace("%color%", color));
            String expectedHex = TEAM_COLORS.get(color);
            if (expectedHex == null || !expectedHex.equalsIgnoreCase(team.colorHex()))
                throw new IllegalArgumentException(
                        EventMessages.EVENT_IMPORT_TEAM_COLOR_FIXED.replace("%color%", color));
            if (team.members().isEmpty()
                    || team.members().size() > CCConfig.TEAM_MAX_EVENT_ROSTER_MEMBERS)
                throw new IllegalArgumentException(
                        EventMessages.EVENT_IMPORT_TEAM_SIZE_INVALID
                                .replace("%team%", name)
                                .replace("%min%", "1")
                                .replace(
                                        "%max%",
                                        String.valueOf(CCConfig.TEAM_MAX_EVENT_ROSTER_MEMBERS)));
            TeamEntrantKind entrantKind = TeamEntrantKind.fromWire(team.kind());
            List<TeamImportEntry.Member> members = new ArrayList<>();
            for (EventTeamImport.Member member : team.members()) {
                if (member == null || member.username() == null || member.uuid() == null)
                    throw new IllegalArgumentException(EventMessages.EVENT_IMPORT_INCOMPLETE);
                if (entrantKind == TeamEntrantKind.BOT && member.isSubstitute())
                    throw new IllegalArgumentException(
                            "Bot teams cannot declare substitute members: " + name);
                if (!member.username().matches("[A-Za-z0-9_]{3,16}"))
                    throw new IllegalArgumentException(
                            EventMessages.EVENT_IMPORT_USERNAME_INVALID.replace(
                                    "%player%", member.username()));
                UUID uuid;
                try {
                    uuid = UUID.fromString(member.uuid());
                } catch (IllegalArgumentException failure) {
                    throw new IllegalArgumentException(
                            EventMessages.EVENT_IMPORT_UUID_INVALID.replace(
                                    "%player%", member.username()));
                }
                if (!uuids.add(uuid) || !usernames.add(member.username().toLowerCase(Locale.ROOT)))
                    throw new IllegalArgumentException(
                            EventMessages.EVENT_IMPORT_PLAYER_DUPLICATE.replace(
                                    "%player%", member.username()));
                members.add(
                        new TeamImportEntry.Member(uuid, member.username(), member.isSubstitute()));
            }
            teams.add(
                    new TeamImportEntry(
                            name, color, expectedHex, entrantKind, List.copyOf(members)));
        }
        return List.copyOf(teams);
    }

    static List<GameTypeEnum> scoringPoolGames(EventTeamImport.Event event) {
        return event.games().stream()
                .map(game -> GameTypeEnum.fromCommand(game.key()))
                .filter(VotePoolOverride::isScoringGame)
                .distinct()
                .toList();
    }

    static String poolSummary(EventTeamImport.Event event) {
        var pool = scoringPoolGames(event);
        String summary =
                MessageConfig.codeText(
                        "event.command.team-import.vote-pool",
                        pool.size(),
                        String.join(", ", pool.stream().map(GameTypeEnum::commandName).toList()));
        return summary
                + event.games().stream()
                        .map(game -> GameTypeEnum.fromCommand(game.key()))
                        .filter(FinaleGameRegistry::isRegistered)
                        .findFirst()
                        .map(
                                game ->
                                        MessageConfig.codeText(
                                                "event.vote.fixed-finale", game.commandName()))
                        .orElse("");
    }

    /** Only a first import or a different event id ends the stored event's score epoch. */
    static boolean resetsScores(
            @Nullable EventStateStore.ActiveEvent stored, @NotNull EventTeamImport.Event imported) {
        return stored == null
                || imported.id() == null
                || !stored.id().equalsIgnoreCase(imported.id());
    }

    static @NotNull String importCompleted(
            @Nullable String title, @NotNull List<TeamImportEntry> teams, boolean resetScores) {
        String scores =
                resetScores
                        ? EventMessages.EVENT_IMPORT_SCORES_RESET
                        : EventMessages.EVENT_IMPORT_SCORES_KEPT;
        String message =
                EventMessages.EVENT_IMPORT_COMPLETED
                        .replace("%event%", String.valueOf(title))
                        .replace("%teams%", String.valueOf(teams.size()))
                        .replace(
                                "%players%",
                                String.valueOf(
                                        teams.stream()
                                                .mapToInt(team -> team.members().size())
                                                .sum()));
        // Older runtime message files lack the placeholder; still tell the admin what happened.
        return message.contains("%scores%")
                ? message.replace("%scores%", scores)
                : message + scores;
    }

    /** The live roster can still differ from the database, so report what the server recognises. */
    static @NotNull String importCoverage(@NotNull TeamManager.ImportCoverage coverage) {
        return coverage.complete()
                ? MessageConfig.codeText(
                        "event.command.team-import.coverage",
                        coverage.present(),
                        coverage.expected(),
                        coverage.online())
                : MessageConfig.codeText(
                        "event.command.team-import.shortfall",
                        coverage.present(),
                        coverage.expected(),
                        coverage.online(),
                        String.join(", ", coverage.missing()));
    }

    private static Map<String, String> createTeamColors() {
        Map<String, String> colors = new HashMap<>();
        colors.put("white", "#F9FFFE");
        colors.put("orange", "#F9801D");
        colors.put("magenta", "#C74EBD");
        colors.put("light_blue", "#3AB3DA");
        colors.put("yellow", "#FED83D");
        colors.put("lime", "#80C71F");
        colors.put("pink", "#F38BAA");
        colors.put("gray", "#474F52");
        colors.put("light_gray", "#9D9D97");
        colors.put("cyan", "#169C9C");
        colors.put("purple", "#8932B8");
        colors.put("blue", "#3C44AA");
        colors.put("brown", "#835432");
        colors.put("green", "#5E7C16");
        colors.put("red", "#B02E26");
        colors.put("black", "#1D1D21");
        return Map.copyOf(colors);
    }
}
