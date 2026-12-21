package ink.ziip.championshipscore.core.command.game;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.command.BaseMainCommand;
import ink.ziip.championshipscore.core.config.message.AdminMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.core.test.TestEventProfileLoader;
import ink.ziip.championshipscore.core.test.TestRoster;
import ink.ziip.championshipscore.core.test.TestSession;
import ink.ziip.championshipscore.core.test.TestSessionManager;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.protocol.bingo.BingoDifficulty;
import ink.ziip.championshipscore.protocol.bingo.rules.BingoRemix;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Controls the Core-owned test session without touching formal event state. */
public final class TestMainCommand extends BaseMainCommand {
    public TestMainCommand(RuntimePlugin plugin) {
        super(
                plugin,
                "test",
                MessageConfig.codeText("admin.test-session.description"),
                TEST_AUTOMATION_PERMISSION);
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length == 0) {
            sendUsage(sender);
            return true;
        }
        TestSessionManager manager = plugin.getTestSessionManager();
        var control =
                new TestSessionControl(
                        manager, profile -> new TestEventProfileLoader(plugin).load(profile));
        if ("--json".equals(args[0])) {
            sender.sendMessage(control.execute(Arrays.copyOfRange(args, 1, args.length)));
            return true;
        }
        try {
            switch (args[0].toLowerCase(java.util.Locale.ROOT)) {
                case "single", "event", "observe" ->
                        CoreMessages.sendAdminSuccess(
                                sender,
                                MessageConfig.codeText(
                                        "admin.test-session.created",
                                        control.create(args).sessionId()));
                case "lease" -> registerLease(sender, manager, args);
                case "join" -> join(sender, manager, args);
                case "leave" -> leave(sender, manager, args);
                case "spectate" -> spectate(sender, manager, args);
                case "status" -> status(sender, manager);
                case "run" -> run(sender, manager, args);
                case "stop" -> stop(sender, manager, args);
                default -> sendUsage(sender);
            }
        } catch (RuntimeException failure) {
            CoreMessages.sendAdminError(
                    sender,
                    MessageConfig.codeText("admin.test-session.error", failure.getMessage()));
            sendUsage(sender);
        }
        return true;
    }

    private void registerLease(CommandSender sender, TestSessionManager manager, String[] args) {
        if (args.length != 2) {
            sendUsage(sender);
            return;
        }
        if (args[1].equalsIgnoreCase("web")) {
            manager.registerWebLeases()
                    .whenComplete(
                            (count, failure) -> {
                                Runnable feedback =
                                        () -> {
                                            if (failure == null)
                                                CoreMessages.sendAdminSuccess(
                                                        sender,
                                                        MessageConfig.codeText(
                                                                "admin.test-session.lease-registered",
                                                                "cc-web "
                                                                        + count
                                                                        + " Bot lease(s)"));
                                            else
                                                CoreMessages.sendAdminError(
                                                        sender,
                                                        MessageConfig.codeText(
                                                                "admin.test-session.error",
                                                                failure.getMessage()));
                                        };
                                if (org.bukkit.Bukkit.isPrimaryThread()) feedback.run();
                                else if (plugin.isEnabled())
                                    plugin.getServer().getScheduler().runTask(plugin, feedback);
                            });
            return;
        }
        manager.registerSignedLease(args[1], Instant.now());
        CoreMessages.sendAdminSuccess(
                sender,
                MessageConfig.codeText("admin.test-session.lease-registered", "signed token"));
    }

    private void join(CommandSender sender, TestSessionManager manager, String[] args) {
        if (!(sender instanceof Player player) || args.length != 2)
            throw new IllegalArgumentException("usage: /cc game test join <team>");
        manager.joinDeveloper(Integer.parseInt(args[1]), player);
        CoreMessages.sendAdminSuccess(
                sender, MessageConfig.codeText("admin.test-session.developer-joined", args[1]));
    }

    private void leave(CommandSender sender, TestSessionManager manager, String[] args) {
        if (!(sender instanceof Player player) || args.length != 1)
            throw new IllegalArgumentException("usage: /cc game test leave");
        String bot = manager.leaveDeveloper(findDeveloperTeam(manager, player), player);
        CoreMessages.sendAdminSuccess(
                sender, MessageConfig.codeText("admin.test-session.developer-left", bot));
    }

    private void spectate(CommandSender sender, TestSessionManager manager, String[] args) {
        if (!(sender instanceof Player player) || (args.length != 1 && args.length != 2))
            throw new IllegalArgumentException("usage: /cc game test spectate [leave]");
        if (args.length == 2) {
            if (!args[1].equalsIgnoreCase("leave"))
                throw new IllegalArgumentException("usage: /cc game test spectate [leave]");
            if (!manager.leaveDeveloperSpectator(player))
                throw new IllegalStateException("you are not spectating the test game");
            CoreMessages.sendAdminSuccess(
                    sender, MessageConfig.codeText("admin.test-session.spectator-left"));
            return;
        }
        if (!manager.spectateDeveloper(player))
            throw new IllegalStateException("test game has no available spectator instance");
        CoreMessages.sendAdminSuccess(
                sender, MessageConfig.codeText("admin.test-session.spectator-joined"));
    }

    private void status(CommandSender sender, TestSessionManager manager) {
        var status = manager.status();
        if (status == null) {
            CoreMessages.sendAdminInfo(sender, MessageConfig.codeText("admin.test-session.none"));
            return;
        }
        CoreMessages.sendAdminInfo(
                sender,
                MessageConfig.codeText(
                        "admin.test-session.status",
                        status.sessionId(),
                        status.mode(),
                        status.state(),
                        status.bound(),
                        status.transientTeams(),
                        status.eventRound(),
                        status.standings()));
    }

    private void stop(CommandSender sender, TestSessionManager manager, String[] args) {
        if (args.length != 2 || !args[1].equalsIgnoreCase("--confirm")) {
            sendUsage(sender);
            return;
        }
        manager.closeActiveSessionAsync()
                .whenComplete(
                        (ignored, failure) -> {
                            Runnable feedback =
                                    () -> {
                                        if (failure == null)
                                            CoreMessages.sendAdminSuccess(
                                                    sender,
                                                    MessageConfig.codeText(
                                                            "admin.test-session.stopped"));
                                        else
                                            CoreMessages.sendAdminError(
                                                    sender,
                                                    MessageConfig.codeText(
                                                            "admin.test-session.error",
                                                            "cleanup incomplete: "
                                                                    + failure.getMessage()));
                                    };
                            if (org.bukkit.Bukkit.isPrimaryThread()) feedback.run();
                            else if (plugin.isEnabled())
                                plugin.getServer().getScheduler().runTask(plugin, feedback);
                        });
    }

    private void run(CommandSender sender, TestSessionManager manager, String[] args) {
        if (args.length != 1) {
            sendUsage(sender);
            return;
        }
        manager.startPlannedGame()
                .whenComplete(
                        (result, failure) -> {
                            Runnable feedback =
                                    () -> {
                                        if (failure != null || result == null || !result.started())
                                            CoreMessages.sendAdminError(
                                                    sender,
                                                    MessageConfig.codeText(
                                                            "admin.test-session.run-failed",
                                                            failure == null
                                                                    ? result == null
                                                                            ? "unknown"
                                                                            : result.detail()
                                                                    : failure.getMessage()));
                                        else
                                            CoreMessages.sendAdminSuccess(
                                                    sender,
                                                    MessageConfig.codeText(
                                                            "admin.test-session.run-started",
                                                            result.detail()));
                                    };
                            if (org.bukkit.Bukkit.isPrimaryThread()) feedback.run();
                            else if (plugin.isEnabled()) {
                                try {
                                    plugin.getServer().getScheduler().runTask(plugin, feedback);
                                } catch (RuntimeException schedulingFailure) {
                                    plugin.getLogger()
                                            .log(
                                                    java.util.logging.Level.FINE,
                                                    "Test start feedback was skipped during"
                                                            + " shutdown",
                                                    schedulingFailure);
                                }
                            }
                        });
    }

    private static int findDeveloperTeam(TestSessionManager manager, Player player) {
        TestSession session = manager.activeSession();
        if (session == null) throw new IllegalStateException("no test session");
        return session.roster().snapshot().stream()
                .filter(seat -> seat.occupantType() == TestRoster.OccupantType.DEVELOPER)
                .filter(seat -> player.getUniqueId().equals(seat.occupantUuid()))
                .map(TestRoster.SeatSnapshot::teamNumber)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("you do not occupy a test seat"));
    }

    @Override
    public @Nullable List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args) {
        if (args.length == 1)
            return filterStartsWith(
                    List.of(
                            "single",
                            "event",
                            "observe",
                            "lease",
                            "join",
                            "leave",
                            "spectate",
                            "status",
                            "run",
                            "stop"),
                    args[0]);
        if (args[0].equalsIgnoreCase("single") && args.length == 2)
            return filterStartsWith(List.of("start"), args[1]);
        if ((args[0].equalsIgnoreCase("event") || args[0].equalsIgnoreCase("observe"))
                && args.length == 2) return filterStartsWith(List.of("start"), args[1]);
        if (args[0].equalsIgnoreCase("stop") && args.length == 2)
            return filterStartsWith(List.of("--confirm"), args[1]);
        if (args[0].equalsIgnoreCase("lease") && args.length == 2)
            return filterStartsWith(List.of("web"), args[1]);
        if (args[0].equalsIgnoreCase("join") && args.length == 2)
            return filterStartsWith(
                    java.util.stream.IntStream.rangeClosed(1, TestRoster.TEAM_COUNT)
                            .mapToObj(Integer::toString)
                            .toList(),
                    args[1]);
        if (args[0].equalsIgnoreCase("spectate") && args.length == 2)
            return filterStartsWith(List.of("leave"), args[1]);
        if (args[0].equalsIgnoreCase("single")) return completeSingle(args);
        if (args[0].equalsIgnoreCase("event")) return completeEvent(args);
        return List.of();
    }

    private List<String> completeSingle(String[] args) {
        if (args.length == 3) return filterStartsWith(enabledGameNames(), args[2]);
        if (args.length < 4) return List.of();
        GameTypeEnum game = GameTypeEnum.fromCommand(args[2]);
        if (game == null || !plugin.getGameManager().isGameEnabled(game)) return List.of();
        if (args.length == 4) return filterStartsWith(enabledAreaNames(game), args[3]);
        if (args.length == 5)
            return filterStartsWith(List.of(TestSessionControl.DEFAULT_PROFILE), args[4]);
        if (game != GameTypeEnum.Bingo) return List.of();
        if (args.length == 6)
            return filterStartsWith(
                    Arrays.stream(BingoDifficulty.values()).map(Enum::name).toList(), args[5]);
        if (args.length == 7)
            return filterStartsWith(
                    Arrays.stream(BingoRemix.values()).map(Enum::name).toList(), args[6]);
        return List.of();
    }

    private List<String> completeEvent(String[] args) {
        if (args.length == 3) return filterStartsWith(eventProfiles(), args[2]);
        if (args.length == 4)
            return filterStartsWith(
                    Arrays.stream(BingoDifficulty.values()).map(Enum::name).toList(), args[3]);
        if (args.length == 5)
            return filterStartsWith(
                    Arrays.stream(BingoRemix.values()).map(Enum::name).toList(), args[4]);
        return List.of();
    }

    private List<String> eventProfiles() {
        java.util.Set<String> profiles = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        profiles.add("smoke");
        java.io.File directory = plugin.paths().testEventsDir().toFile();
        java.io.File[] files = directory.listFiles((file, name) -> name.endsWith(".yml"));
        if (files != null)
            for (java.io.File file : files)
                profiles.add(file.getName().substring(0, file.getName().length() - 4));
        return new ArrayList<>(profiles);
    }

    private void sendUsage(CommandSender sender) {
        sender.sendMessage(
                LegacyText.translateColorCodes(
                        AdminMessages.COMMAND_USAGE
                                .replace(
                                        "%usage%",
                                        MessageConfig.codeText("admin.test-session.usage"))
                                .replace(
                                        "%description%",
                                        MessageConfig.codeText("admin.test-session.description"))));
    }
}
