package ink.ziip.championshipscore.games.bingo.gui;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.games.bingo.card.BingoCard;
import ink.ziip.championshipscore.games.bingo.config.BingoCardMenuConfig;
import ink.ziip.championshipscore.games.bingo.game.BingoRound;
import ink.ziip.championshipscore.games.bingo.task.AdvancementTask;
import ink.ziip.championshipscore.games.bingo.task.AllOfTask;
import ink.ziip.championshipscore.games.bingo.task.CardDisplayInfo;
import ink.ziip.championshipscore.games.bingo.task.EventTask;
import ink.ziip.championshipscore.games.bingo.task.GameTask;
import ink.ziip.championshipscore.games.bingo.task.OneOfTask;
import ink.ziip.championshipscore.games.bingo.task.PotionTask;
import ink.ziip.championshipscore.games.bingo.task.StatisticTask;
import ink.ziip.championshipscore.games.bingo.util.BingoTeamAdapter;
import ink.ziip.championshipscore.platform.bukkit.bingo.map.BingoCardPainter;
import ink.ziip.championshipscore.platform.bukkit.bingo.map.BingoCardPainter.Badge;
import ink.ziip.championshipscore.platform.bukkit.bingo.map.TaskImageAtlas;
import ink.ziip.championshipscore.platform.bukkit.map.VirtualMapChannel;
import ink.ziip.championshipscore.shared.presentation.BingoTaskPresentation;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.format.TextColor;

import org.jetbrains.annotations.Nullable;

/**
 * Renders a team's live bingo card onto a 128x128 filled-map using the real item textures from
 * {@link TaskImageAtlas}. Only redraws when the card state changes.
 */
public final class BingoCardMapRenderer {
    private static final Key OMINOUS_BANNER_ICON_KEY = Key.key("minecraft", "ominous_banner");
    private static final Key HEALING_POTION_ICON_KEY = Key.key("minecraft", "healing_potion");
    private final BingoCard card;
    private final @Nullable String teamId;
    private final @Nullable TextColor teamColor;

    /** Fixed number of border segments (0 = dynamic, one per completing team). */
    private final int tierSegments;

    private final @Nullable BingoRound round;

    private final @Nullable ChampionshipTeam viewerTeam;
    private final BingoCardPainter painter;
    private final Object[] objectives;
    private final int[] states;

    private boolean unchanged() {
        for (int i = 0; i < states.length; i++) {
            var task = card.getTasks().get(i);
            if (objectives[i] != task.data || states[i] != state(task)) return false;
        }
        return true;
    }

    private static int state(GameTask task) {
        return task.completionCount() * 4 + (task.isHidden() ? 2 : 0) + (task.isLocked() ? 1 : 0);
    }

    private long renderedRevision = Long.MIN_VALUE;
    private final BingoTaskPresentation taskTheme;

    public BingoCardMapRenderer(BingoCard card, String teamId, TextColor teamColor) {
        this(card, teamId, teamColor, 0, null, null);
    }

    public BingoCardMapRenderer(
            BingoCard card, String teamId, TextColor teamColor, int tierSegments) {
        this(card, teamId, teamColor, tierSegments, null, null);
    }

    public BingoCardMapRenderer(
            BingoCard card,
            String teamId,
            TextColor teamColor,
            int tierSegments,
            @Nullable BingoRound round) {
        this(card, teamId, teamColor, tierSegments, round, null);
    }

    public BingoCardMapRenderer(
            BingoCard card,
            String teamId,
            TextColor teamColor,
            int tierSegments,
            @Nullable BingoRound round,
            @Nullable ChampionshipTeam viewerTeam) {

        this.card = card;
        painter = new BingoCardPainter(card.size.size);
        states = new int[round == null ? card.getTasks().size() : 0];
        objectives = new Object[states.length];
        this.taskTheme = BingoCardMenuConfig.taskSnapshot();
        this.teamId = teamId;
        this.teamColor = teamColor;
        this.tierSegments = tierSegments;
        this.round = round;
        this.viewerTeam = viewerTeam;
    }

    public void render(VirtualMapChannel channel) {
        long revision = round == null ? -1 : round.displayRevision();
        if (renderedRevision != Long.MIN_VALUE
                && (round == null ? unchanged() : renderedRevision == revision)) return;
        painter.background();
        int[] order =
                round == null || viewerTeam == null ? null : round.parallaxDisplayOrder(viewerTeam);
        for (int slot = 0; slot < card.getTasks().size(); slot++) {
            var task = card.atDisplaySlot(slot, order);
            if (BingoTaskPresentation.masked(
                    task.isCompleted(), task.isHidden(), task.isLocked())) {
                painter.blocked(slot, task.isLocked(), taskTheme);
                continue;
            }
            drawTask(painter, slot, task);
            painter.border(
                    slot,
                    task.allCompletions(),
                    this::own,
                    c -> own(c) && teamColor != null ? teamColor : c.teamColor(),
                    tierSegments);
        }
        if (round != null && round.finished()) {
            var winner = round.winner();
            if (winner != null) {
                var id = BingoTeamAdapter.id(winner);
                var color = BingoTeamAdapter.color(winner);
                if (round.wonByLines()) painter.lines(color, i -> completed(i, id));
                else painter.highlight(color, i -> completed(i, id));
            }
        } else if (teamId != null && teamColor != null) {
            painter.lines(teamColor, i -> completed(i, teamId));
        }
        painter.flush(channel);
        for (int i = 0; i < states.length; i++) {
            var task = card.getTasks().get(i);
            objectives[i] = task.data;
            states[i] = state(task);
        }
        renderedRevision = revision;
    }

    private boolean own(GameTask.Completion c) {
        return teamId != null && teamId.equals(c.teamId());
    }

    private boolean completed(int cell, String team) {
        return card.getTasks().get(cell).isCompletedByTeam(team);
    }

    private static void drawTask(BingoCardPainter painter, int slot, GameTask task) {
        Key key = task.data.getDisplayMaterial(CardDisplayInfo.DEFAULT).key();
        int amount = task.data.getRequiredAmount();
        switch (task.data) {
            case StatisticTask stat -> {
                var handle = stat.statistic();
                if (handle.usesOminousBannerIcon()) key = OMINOUS_BANNER_ICON_KEY;
                else if (handle.hasEntity()) key = handle.entityType().key();
                else if (handle.displayEntity() != null) key = handle.displayEntity().key();
                painter.statistic(
                        slot, key, handle.statisticType(), stat.usesAnyTemplate(), amount);
            }
            case EventTask event -> {
                if (event.mapIconKey() != null) key = event.mapIconKey();
                else if (event.entityIconKey() != null) key = event.entityIconKey();
                painter.event(
                        slot,
                        key,
                        event.eventBadgeKey(),
                        event.usesGreenCheckBadge(),
                        event.usesAnyTemplate(),
                        amount);
            }
            case OneOfTask _ -> painter.item(slot, key, Badge.ANY, amount);
            case AllOfTask _ -> painter.item(slot, key, Badge.ALL, amount);
            case PotionTask potion ->
                    painter.potion(slot, key, potion.form().infix, potion.effect(), amount);
            case AdvancementTask advancement -> {
                if (advancement.usesOminousBannerIcon()) key = OMINOUS_BANNER_ICON_KEY;
                else if (advancement.usesHealingPotionIcon()) key = HEALING_POTION_ICON_KEY;
                painter.advancement(slot, key, advancement.frameType());
            }
            default -> painter.item(slot, key, Badge.NONE, amount);
        }
    }
}
