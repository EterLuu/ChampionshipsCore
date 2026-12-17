package ink.ziip.championshipscore.core.presentation.sidebar;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.game.spectate.SpectatorFocus;

import org.bukkit.entity.Player;

import java.util.*;
import java.util.function.Function;
import java.util.function.ToIntFunction;

/** One viewer's contribution. The renderer owns line limits, tokens and formatting. */
public final class SidebarContribution {
    private final SidebarConfiguration config;
    private final SidebarConfiguration.GameTemplate template;
    private final Map<String, String> values;
    private final Player player;
    private ChampionshipTeam viewerTeam;

    public void highlight(ChampionshipTeam team) {
        viewerTeam = team;
    }

    private final boolean spectator;
    private final List<String> lines;
    private final int templateLines;
    private final Map<String, List<String>> slots = new HashMap<>();

    SidebarContribution(
            SidebarConfiguration config,
            SidebarConfiguration.GameTemplate template,
            Map<String, String> values,
            Player player,
            ChampionshipTeam viewerTeam,
            boolean spectator,
            List<String> lines,
            int templateLines) {
        this.lines = lines;
        this.config = config;
        this.template = template;
        this.values = values;
        this.player = player;
        this.viewerTeam = viewerTeam;
        this.spectator = spectator;
        this.templateLines = templateLines;
    }

    private SpectatorFocus focus = SpectatorFocus.OVERVIEW;

    void focus(SpectatorFocus focus) {
        this.focus = focus;
    }

    public int arena() {
        return focus.arena();
    }

    public boolean overview() {
        return spectator && focus.player() == null;
    }

    public UUID subject() {
        return focus.player() == null ? viewer() : focus.player();
    }

    public Player subjectPlayer() {
        return focus.player() == null
                ? player
                : Objects.requireNonNullElse(org.bukkit.Bukkit.getPlayer(focus.player()), player);
    }

    public void omit(String... keys) {
        for (String line : lines)
            for (String key : keys) if (line.contains("{" + key + "}")) slots.put(line, List.of());
    }

    void leaders(List<ChampionshipTeam> ranked, Function<ChampionshipTeam, String> points) {
        var rows = new ArrayList<String>();
        if (spectator && focus.player() == null) {
            for (var team : ranked.stream().limit(Math.min(3, 16 - templateLines)).toList()) {
                int index = rows.size();
                values.put("leader.name." + index, team.getColoredName());
                values.put("leader.score." + index, points.apply(team));
                rows.add(
                        "<subtle>"
                                + (index + 1)
                                + " <primary>{leader.name."
                                + index
                                + "} <highlight>{leader.score."
                                + index
                                + "}");
            }
        }
        slots.put("{spectator.leaders}", rows);
    }

    public boolean hasSlot(String token) {
        return lines.contains(token);
    }

    public boolean spectator() {
        return spectator;
    }

    public UUID viewer() {
        return player.getUniqueId();
    }

    /** Current connection, valid only during this synchronous render. */
    public Player player() {
        return player;
    }

    public ChampionshipTeam viewerTeam() {
        return viewerTeam;
    }

    public void put(String key, String value) {
        values.put(key, value);
    }

    public String value(String key, String fallback) {
        return config.value(key, fallback);
    }

    List<String> expand(String raw) {
        return slots.getOrDefault(raw, List.of(raw));
    }

    public void holders(List<UUID> holders, Function<UUID, String> displayName) {
        var rows = CoreSidebarManager.holderRows(holders, viewer(), templateLines, displayName);
        var tokens = new ArrayList<String>();
        for (String row : rows) {
            String key = "hoty.holder." + tokens.size();
            values.put(key, row);
            tokens.add("{" + key + "}");
        }
        slots.put("{hoty.holders}", tokens);
    }

    public void matchup(ChampionshipTeam right, ChampionshipTeam left) {
        String undecided =
                config.value(
                        "match.undecided",
                        MessageConfig.codeText("presentation.sidebar.undecided"));
        values.put("match.right", right == null ? undecided : right.getColoredName());
        values.put("match.left", left == null ? undecided : left.getColoredName());
    }

    public void noRanking() {
        slots.put(
                "{ranking}",
                List.of(
                        value(
                                "ranking.none",
                                MessageConfig.codeText("presentation.sidebar.ranking-empty"))));
    }

    public void ranking(List<ChampionshipTeam> ranked, ToIntFunction<ChampionshipTeam> score) {
        ranking(ranked, score, null, false);
    }

    public void ranking(
            List<ChampionshipTeam> ranked,
            ToIntFunction<ChampionshipTeam> score,
            ToIntFunction<ChampionshipTeam> tasks,
            boolean daily) {
        if (tasks == null && ranked.isEmpty()) {
            noRanking();
            return;
        }
        int limit = Math.max(1, Math.min(8, 16 - templateLines));
        List<String> result = new ArrayList<>();
        for (var team : CoreSidebarManager.selectRankingRows(ranked, viewerTeam, limit)) {
            boolean own = team.equals(viewerTeam);
            String raw = own ? template.ownRankingLine() : template.rankingLine();
            if (daily)
                raw =
                        own
                                ? value(
                                        "ranking.bingo-daily-own-row",
                                        MessageConfig.sidebarTemplate(
                                                "presentation.sidebar.bingo-own-row"))
                                : value(
                                        "ranking.bingo-daily-row",
                                        MessageConfig.sidebarTemplate(
                                                "presentation.sidebar.bingo-row"));
            String teamKey = "rank.team." + result.size();
            values.put(teamKey, team.getName());
            String line =
                    raw.replace("{rank.team-color}", team.getColorCode())
                            .replace("{rank.position}", Integer.toString(ranked.indexOf(team) + 1))
                            .replace("{rank.team}", "{" + teamKey + "}")
                            .replace("{rank.score}", Integer.toString(score.applyAsInt(team)));
            if (tasks != null)
                line = line.replace("{rank.tasks}", Integer.toString(tasks.applyAsInt(team)));
            result.add(line);
        }
        slots.put("{ranking}", result);
    }
}
