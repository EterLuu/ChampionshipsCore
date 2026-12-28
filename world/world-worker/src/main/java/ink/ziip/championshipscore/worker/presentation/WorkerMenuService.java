package ink.ziip.championshipscore.worker.presentation;

import static ink.ziip.championshipscore.worker.presentation.WorkerPresentationService.teamColor;

import ink.ziip.championshipscore.platform.bukkit.gui.BingoCardMenu;
import ink.ziip.championshipscore.platform.bukkit.gui.BingoTaskItems;
import ink.ziip.championshipscore.platform.bukkit.gui.PlayerListMenu;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.protocol.MatchManifest;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.model.TeamSnapshot;
import ink.ziip.championshipscore.protocol.model.WorldMatchPresentation;
import ink.ziip.championshipscore.shared.presentation.BingoCardPresentation;
import ink.ziip.championshipscore.shared.presentation.BingoTaskPresentation;
import ink.ziip.championshipscore.shared.presentation.PlayerListPresentation;
import ink.ziip.championshipscore.worker.runtime.bingo.WorkerBoard;
import ink.ziip.championshipscore.worker.runtime.bingo.WorkerTaskCompletion;
import ink.ziip.championshipscore.worker.runtime.bingo.WorkerTaskDisplay;
import ink.ziip.championshipscore.worker.session.WorkerMatchSession;

import net.kyori.adventure.text.Component;

import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Read-only worker UI rendered exclusively from the immutable match manifest and replay state. */
public final class WorkerMenuService {
    private WorkerMenuService() {}

    public static void openCard(
            Player player,
            MatchManifest manifest,
            WorkerBoard.View view,
            Component title,
            Integer viewerTeamId) {
        var presentation =
                WorkerTheme.templates(
                        new ink.ziip.championshipscore.protocol.model.WorldMatchPresentation(
                                manifest.payload().messages()));
        int width = manifest.scoring().cardWidth();
        List<ItemStack> items = new ArrayList<>();
        for (int slot = 0; slot < view.tasks().size(); slot++) {
            int cell = view.cellAt(slot);
            items.add(
                    taskItem(
                            view.tasks().get(cell),
                            manifest,
                            view.hidden().contains(cell),
                            view.locked().contains(cell),
                            view.claims(cell),
                            viewerTeamId,
                            view.theme()));
        }
        BingoCardMenu.open(
                player,
                view.menu(),
                width,
                Map.of(
                        "%title%",
                        presentation
                                        .messages()
                                        .containsKey(BingoCardPresentation.PREFIX + "version")
                                ? LegacyText.serialize(title)
                                : presentation.message("card.title"),
                        "%card-title%",
                        presentation.message("card.title"),
                        "%win-hint%",
                        presentation.message("card.win_hint")),
                items);
    }

    public static void openTeammates(
            Player player,
            MatchManifest manifest,
            Object owner,
            java.util.function.BooleanSupplier admitted,
            java.util.function.Supplier<List<PlayerSnapshot>> participants,
            java.util.function.Consumer<UUID> select) {
        var presentation =
                WorkerTheme.templates(
                        new ink.ziip.championshipscore.protocol.model.WorldMatchPresentation(
                                manifest.payload().messages()));
        var source = participants.get();
        if (source.isEmpty()) {
            player.sendMessage(
                    WorkerPresentationService.message(presentation, "compass.no_teammates"));
            return;
        }
        PlayerListMenu.open(
                player,
                owner,
                PlayerListPresentation.teammates(presentation),
                presentation
                                .messages()
                                .containsKey(PlayerListPresentation.TEAMMATE_PREFIX + "version")
                        ? Map.of()
                        : Map.of("%prefix%", presentation.messages().getOrDefault("prefix", "")),
                admitted,
                () ->
                        participants.get().stream()
                                .sorted(
                                        java.util.Comparator.comparing(
                                                PlayerSnapshot::username,
                                                String.CASE_INSENSITIVE_ORDER))
                                .map(
                                        target -> {
                                            String suffix = teammateLocationSuffix(player, target);
                                            String display = target.username() + suffix;
                                            return new PlayerListMenu.Target(
                                                    target.uuid(),
                                                    Map.of(
                                                            "%player%",
                                                            display,
                                                            "%formatted-player%",
                                                            LegacyText.serialize(
                                                                    Component.text(
                                                                                    target
                                                                                            .username(),
                                                                                    teamColor(
                                                                                            manifest.teamsById()
                                                                                                    .get(
                                                                                                            target
                                                                                                                    .teamId())))
                                                                            .append(
                                                                                    LegacyText
                                                                                            .component(
                                                                                                    suffix)))));
                                        })
                                .toList(),
                select);
    }

    private static String teammateLocationSuffix(Player viewer, PlayerSnapshot target) {
        Player online = org.bukkit.Bukkit.getPlayer(target.uuid());
        if (online == null
                || !org.bukkit.Bukkit.isOwnedByCurrentRegion(online)
                || !online.isOnline()
                || online.getWorld() == null) return "";
        String dim =
                switch (online.getWorld().getEnvironment()) {
                    case NETHER -> "Nether";
                    case THE_END -> "End";
                    default -> "Overworld";
                };
        if (viewer.getWorld() != null
                && viewer.getWorld().equals(online.getWorld())
                && org.bukkit.Bukkit.isOwnedByCurrentRegion(online)) {
            long dist = Math.round(viewer.getLocation().distance(online.getLocation()));
            return " <subtle>(" + dim + " · " + dist + "m)";
        }
        return " <subtle>(" + dim + ")";
    }

    public static void openSpectatorTargets(
            Player player,
            WorkerMatchSession session,
            java.util.function.BooleanSupplier admitted,
            java.util.function.Supplier<List<PlayerSnapshot>> participants,
            java.util.function.Consumer<UUID> select) {
        var presentation = WorkerTheme.templates(session.presentation());
        var teams = session.manifest().teamsById();
        PlayerListMenu.open(
                player,
                session,
                PlayerListPresentation.spectator(presentation),
                presentation
                                .messages()
                                .containsKey(PlayerListPresentation.SPECTATOR_PREFIX + "version")
                        ? Map.of()
                        : Map.of("%prefix%", presentation.messages().getOrDefault("prefix", "")),
                admitted,
                () ->
                        participants.get().stream()
                                .filter(candidate -> !candidate.uuid().equals(player.getUniqueId()))
                                .sorted(
                                        java.util.Comparator.comparing(
                                                PlayerSnapshot::username,
                                                String.CASE_INSENSITIVE_ORDER))
                                .map(
                                        target -> {
                                            TeamSnapshot team =
                                                    target.teamId() == null
                                                            ? null
                                                            : teams.get(target.teamId());
                                            Component label =
                                                    team == null
                                                            ? WorkerPresentationService.message(
                                                                    presentation,
                                                                    "spectator.teleport.player")
                                                            : WorkerPresentationService.message(
                                                                    presentation,
                                                                    "spectator.teleport.team",
                                                                    "{0}",
                                                                    team.name());
                                            var badge =
                                                    targetBadge(
                                                            presentation,
                                                            target,
                                                            session.seats().sideline(target));
                                            return new PlayerListMenu.Target(
                                                    target.uuid(),
                                                    Map.of(
                                                            "%player%",
                                                            badge + target.username(),
                                                            "%formatted-player%",
                                                            badge
                                                                    + LegacyText.serialize(
                                                                            Component.text(
                                                                                    target
                                                                                            .username(),
                                                                                    teamColor(
                                                                                            team))),
                                                            "%team-label%",
                                                            LegacyText.serialize(label),
                                                            "%click-hint%",
                                                            LegacyText.serialize(
                                                                    WorkerPresentationService
                                                                            .message(
                                                                                    presentation,
                                                                                    "spectator.teleport.click"))));
                                        })
                                .toList(),
                select);
    }

    static String targetBadge(
            WorldMatchPresentation presentation,
            PlayerSnapshot target,
            WorldMatchPresentation.Sideline sideline) {
        if (sideline != null) return presentation.message(sideline.badgeKey());
        return target.role() == ParticipantRole.SPECTATOR
                ? presentation.message(WorldMatchPresentation.VIEWER_BADGE)
                : "";
    }

    public static boolean isReadOnly(Inventory inventory) {
        return BingoCardMenu.owns(inventory) || PlayerListMenu.owns(inventory);
    }

    private static ItemStack taskItem(
            WorkerTaskDisplay task,
            MatchManifest manifest,
            boolean hidden,
            boolean locked,
            List<WorkerTaskCompletion> details,
            Integer viewerTeamId,
            BingoTaskPresentation theme) {
        var completions = new ArrayList<BingoTaskItems.Completion>();
        BingoTaskItems.Completion ownCompletion = null;
        for (var detail : details) {
            var value = new BingoTaskItems.Completion(detail.playerName(), detail.seconds());
            completions.add(value);
            if (Integer.valueOf(detail.teamId()).equals(viewerTeamId)) ownCompletion = value;
        }
        return BingoTaskItems.render(
                theme,
                task.menuItem(theme),
                BingoTaskPresentation.state(
                        ownCompletion != null,
                        !details.isEmpty(),
                        viewerTeamId == null,
                        manifest.scoring().variant().mode().locksCells(),
                        hidden,
                        locked),
                completions,
                ownCompletion,
                WorkerTheme.templates(
                                new ink.ziip.championshipscore.protocol.model
                                        .WorldMatchPresentation(manifest.payload().messages()))
                        .messages());
    }
}
