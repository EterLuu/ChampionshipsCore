package ink.ziip.championshipscore.worker.session;

import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.platform.bukkit.text.PlayerPresentation;
import ink.ziip.championshipscore.protocol.MatchEventType;
import ink.ziip.championshipscore.protocol.MatchRunMode;
import ink.ziip.championshipscore.protocol.MatchState;
import ink.ziip.championshipscore.protocol.model.ParticipantRole;
import ink.ziip.championshipscore.protocol.model.PlayerSnapshot;
import ink.ziip.championshipscore.protocol.model.TeamSnapshot;
import ink.ziip.championshipscore.worker.presentation.WorkerChampionshipPlaceholderValues;
import ink.ziip.championshipscore.worker.presentation.WorkerPresentationService;
import ink.ziip.championshipscore.worker.presentation.WorkerTheme;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;

import org.bukkit.entity.Player;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

public final class WorkerSessionAudience {
    private final WorkerMatchSession host;

    WorkerSessionAudience(WorkerMatchSession host) {
        this.host = host;
    }

    private final Map<UUID, Long> deadlines = new java.util.HashMap<>();

    static boolean authorized(Map<UUID, Long> deadlines, UUID id, long now) {
        return deadlines.getOrDefault(id, 0L) > now;
    }

    private String testMap;
    private int testRound = 1;

    void configureTelemetry(Map<String, String> attributes) {
        for (var participant : host.manifest().participants()) {
            String value = attributes.get("telemetry." + participant.uuid());
            if (value != null) deadlines.put(participant.uuid(), Long.parseLong(value));
        }
        testMap = attributes.getOrDefault("testMap", host.config.slotId());
        testRound = Integer.parseInt(attributes.getOrDefault("testRound", "1"));
        if (testRound < 1) throw new IllegalArgumentException("Invalid telemetry round");
    }

    public void replayTelemetry(Player player) {
        var role = host.participant(player.getUniqueId());
        if (role != null) sendTelemetry(player, role, host.state());
    }

    void sendTelemetry(Player player, PlayerSnapshot role, MatchState phase) {
        if (host.config == null
                || !host.config.testEnabled()
                || deadlines.isEmpty()
                || !host.active()
                || phase != host.state()) return;
        String stage =
                switch (phase) {
                    case CREATED, READY, ROUTING -> "WAITING";
                    case PREPARING -> "PREPARATION";
                    case COUNTDOWN -> "COUNTDOWN";
                    case RUNNING -> "PROGRESS";
                    case SETTLING, SUSPENDED, FINISHED, ABORTED -> "END";
                };
        ink.ziip.championshipscore.platform.bukkit.telemetry.TestTelemetryChannel.send(
                host.plugin(),
                host.config.testEnabled(),
                player,
                target ->
                        authorized(deadlines, target.getUniqueId(), System.currentTimeMillis())
                                && host.connected(target, role),
                host.manifest().slotId(),
                host.manifest().slotId(),
                testMap == null ? host.config.slotId() : testMap,
                stage,
                testRound,
                role.role() != ParticipantRole.PLAYER);
    }

    public void showSidebar(Player player, PlayerSnapshot snapshot) {
        sendTelemetry(player, snapshot, host.state());
        host.runtime().show(player, snapshot);
    }

    String resolveChampionshipPlaceholder(UUID playerId, String params) {
        PlayerSnapshot participant = host.participants().get(playerId);
        TeamSnapshot team =
                participant == null || participant.teamId() == null
                        ? null
                        : host.teams.get(participant.teamId());
        boolean daily =
                host.manifest().runMode() == ink.ziip.championshipscore.protocol.MatchRunMode.DAILY;
        return WorkerChampionshipPlaceholderValues.resolve(
                participant, team, host.presentation(), params, daily, !daily && isAdmin(playerId));
    }

    PlayerPresentation playerPresentation(UUID playerId) {
        PlayerSnapshot participant = host.participants().get(playerId);
        TeamSnapshot team =
                participant == null || participant.teamId() == null
                        ? null
                        : host.teams.get(participant.teamId());
        boolean daily = host.manifest().runMode() == MatchRunMode.DAILY;
        var format =
                ink.ziip.championshipscore.shared.presentation.PlayerTextFormat.from(
                        WorkerTheme.templates(host.presentation()).messages());
        String spectator = host.presentation().message("papi.spectator");
        String label =
                !daily && isAdmin(playerId)
                        ? LegacyText.translateColorCodes(format.adminLabel())
                        : team == null
                                ? daily
                                        ? ink.ziip.championshipscore.shared.presentation
                                                .MessageTemplate.render(
                                                host.presentation()
                                                        .message("presentation.daily-game"),
                                                Map.of("%game%", host.audience().gameName()))
                                        : spectator
                                : team.colorCode() + team.name();
        boolean activePlayer =
                participant != null && participant.role() == ParticipantRole.PLAYER && team != null;
        return new PlayerPresentation(
                label, team == null ? null : team.colorCode(), activePlayer, daily, format);
    }

    private boolean isAdmin(UUID playerId) {
        if (host.plugin() == null || host.plugin().getServer() == null) return false;
        Player online = host.plugin().getServer().getPlayer(playerId);
        return online != null && online.hasPermission("cc.admin");
    }

    boolean sendTeamMessage(Player sender, Component message) {
        TeamSnapshot team;
        List<PlayerSnapshot> recipients;
        PlayerPresentation presentation;
        synchronized (host) {
            PlayerSnapshot senderSnapshot = host.participants().get(sender.getUniqueId());
            if (host.released()
                    || senderSnapshot == null
                    || senderSnapshot.role() != ParticipantRole.PLAYER
                    || senderSnapshot.teamId() == null
                    || host.state().terminal()) return false;
            team = host.teams.get(senderSnapshot.teamId());
            if (team == null) return false;
            recipients = host.participants().members(team.id());
            presentation = playerPresentation(sender.getUniqueId());
        }
        Component line =
                host.audience()
                        .message("chat.team.prefix")
                        .append(presentation.chatLine(sender.getName(), message));
        host.scheduler.runGlobal(
                () -> {
                    for (PlayerSnapshot recipientSnapshot : recipients) {
                        Player recipient =
                                host.plugin().getServer().getPlayer(recipientSnapshot.uuid());
                        if (recipient != null)
                            host.scheduler.runEntity(
                                    recipient,
                                    () -> {
                                        if (!host.state().terminal()
                                                && host.connected(recipient, recipientSnapshot))
                                            recipient.sendMessage(line);
                                    });
                    }
                });
        return true;
    }

    int onlineParticipantCount() {
        int online = 0;
        for (var participant : host.participants().snapshot()) {
            if (participant.role() == ParticipantRole.PLAYER
                    && host.plugin().getServer().getPlayer(participant.uuid()) != null) online++;
        }
        return online;
    }

    /** A retired admission may still remove its own bar. Never touch a replacement connection. */
    void hideBar(BossBar bar) {
        for (UUID id : host.participants().ids()) {
            Player player = host.plugin().getServer().getPlayer(id);
            if (player != null)
                host.scheduler.runEntity(
                        player,
                        () -> {
                            if (host.plugin().getServer().getPlayer(id) == player)
                                player.hideBossBar(bar);
                        });
        }
    }

    public void forEachOnlineParticipant(
            java.util.function.BiConsumer<Player, PlayerSnapshot> action) {
        List<Map.Entry<Player, PlayerSnapshot>> online = new ArrayList<>();
        for (PlayerSnapshot snapshot : host.participants().snapshot()) {
            Player player = host.plugin().getServer().getPlayer(snapshot.uuid());
            if (player != null) online.add(Map.entry(player, snapshot));
        }
        for (Map.Entry<Player, PlayerSnapshot> entry : online) {
            host.scheduler.runEntity(
                    entry.getKey(),
                    () -> {
                        if (host.connected(entry.getKey(), entry.getValue()))
                            action.accept(entry.getKey(), entry.getValue());
                    });
        }
    }

    private final AtomicBoolean sidebarRefreshPending = new AtomicBoolean();

    public static void showTitle(
            Player player,
            Component title,
            Component subtitle,
            int fadeInTicks,
            int stayTicks,
            int fadeOutTicks) {
        player.showTitle(
                Title.title(
                        title,
                        subtitle,
                        Title.Times.times(
                                Duration.ofMillis(fadeInTicks * 50L),
                                Duration.ofMillis(stayTicks * 50L),
                                Duration.ofMillis(fadeOutTicks * 50L))));
    }

    void updateSidebar() {
        host.runtime().updateSidebar();
    }

    public void requestSidebarUpdate() {
        if (host.released()
                || host.state().terminal()
                || !sidebarRefreshPending.compareAndSet(false, true)) return;
        try {
            host.scheduler.runGlobalLater(
                    () -> {
                        sidebarRefreshPending.set(false);
                        if (!host.released() && !host.state().terminal()) updateSidebar();
                    },
                    1L);
        } catch (RuntimeException failure) {
            sidebarRefreshPending.set(false);
            throw failure;
        }
    }

    void phaseChanged(MatchState next) {
        if (host.config == null || !host.config.testEnabled() || deadlines.isEmpty()) return;
        // No Bukkit player queries under the state lock. Entity work rechecks admission.
        try {
            host.scheduler.runGlobal(
                    () -> {
                        if (!host.active() || host.released() || host.state() != next) return;
                        forEachOnlineParticipant(
                                (player, role) -> sendTelemetry(player, role, next));
                    });
        } catch (org.bukkit.plugin.IllegalPluginAccessException stopped) {
            if (host.plugin().isEnabled()) throw stopped;
        }
    }

    void heartbeat() {
        host.events()
                .emit(
                        MatchEventType.HEARTBEAT,
                        Map.of(
                                "state",
                                host.state().name(),
                                "online",
                                Integer.toString(onlineParticipantCount())));
    }

    public Component message(String key, String... replacements) {
        return WorkerPresentationService.message(host.presentation(), key, replacements);
    }

    public String gameName() {
        return host.presentation().message("game.name");
    }
}
