package ink.ziip.championshipscore.core.game.area.rename;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.MapEditorMessages;
import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.database.map.MapRecordRenameMigration;
import ink.ziip.championshipscore.core.database.map.MapRecordRenameTransaction;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.manager.BaseGameInstanceManager;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;
import ink.ziip.championshipscore.spi.world.*;

import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;

/** Stages reversible runtime and file changes before acquiring a database connection. */
public final class MapRenameService {
    private final RuntimePlugin plugin;
    private final AtomicBoolean renameRunning = new AtomicBoolean();

    public MapRenameService(@NotNull RuntimePlugin plugin) {
        this.plugin = plugin;
    }

    public void rename(
            @NotNull CommandSender sender,
            @NotNull GameTypeEnum game,
            @NotNull String requestedOldName,
            @NotNull String newName) {
        if (!Bukkit.isPrimaryThread())
            throw new IllegalStateException("Map rename must begin on the main thread");
        if (renameRunning.get()) {
            CoreMessages.sendAdminError(
                    sender, MapEditorMessages.MAP_EDITOR_RENAME_ALREADY_RUNNING);
            return;
        }

        BaseGameInstanceManager<?> manager = plugin.getGameManager().getAreaManager(game);
        String oldName =
                manager == null
                        ? null
                        : manager.getAreaNameList().stream()
                                .filter(name -> name.equalsIgnoreCase(requestedOldName))
                                .findFirst()
                                .orElse(null);
        String validation = validate(manager, game, oldName, newName);
        if (validation != null) {
            CoreMessages.sendAdminError(sender, validation);
            return;
        }

        BaseGameConfig config = manager.getMapConfig(oldName);
        String oldDisplayName = config.getAreaName();
        String oldWorldName = config.getConfiguredWorld();
        if (game == GameTypeEnum.Bingo
                && Files.exists(plugin.paths().bingoAreasDir().resolve(newName + ".yml"))) {
            CoreMessages.sendAdminError(
                    sender,
                    MapEditorMessages.MAP_EDITOR_RENAME_TARGET_CONFIG_EXISTS.replace(
                            "%file%", newName + ".yml"));
            return;
        }
        if (TemplateConsumptionMode.isTemplateManaged(game)) {
            try {
                if (newName.startsWith("_")) throw new IllegalArgumentException();
                var target = new MapTemplateId(game, newName);
                if (plugin.getWorldManager().templates().exists(target)) {
                    CoreMessages.sendAdminError(
                            sender,
                            MapEditorMessages.MAP_EDITOR_RENAME_TARGET_EXISTS.replace(
                                    "%map%", newName));
                    return;
                }
            } catch (IOException | IllegalArgumentException e) {
                CoreMessages.sendAdminError(
                        sender, MapEditorMessages.MAP_EDITOR_RENAME_INVALID_NAME);
                return;
            }
        }

        if (TemplateConsumptionMode.isTemplateManaged(game)
                && !plugin.getWorldManager()
                        .templateRuntime()
                        .releaseForRename(new MapTemplateId(game, oldName))) {
            CoreMessages.sendAdminError(sender, MapEditorMessages.MAP_EDITOR_RENAME_AREA_RUNNING);
            return;
        }
        var reservation = manager.beginRename(oldName, newName);
        if (reservation == null) {
            CoreMessages.sendAdminError(sender, MapEditorMessages.MAP_EDITOR_RENAME_DETACH_FAILED);
            return;
        }

        renameRunning.set(true);
        RenameContext context =
                new RenameContext(
                        sender,
                        game,
                        manager,
                        reservation,
                        oldName,
                        newName,
                        oldDisplayName,
                        oldWorldName);
        // A closed or saturated queue can reject the operation before the transaction begins.
        // Once started, only the operation itself may roll back the detached registration.
        AtomicBoolean started = new AtomicBoolean();
        try {
            CoreMessages.sendAdminInfo(
                    sender,
                    MapEditorMessages.MAP_EDITOR_RENAME_DETACH_WAITING.replace("%map%", oldName));
            plugin.getDailyStatsManager()
                    .afterPendingWrites()
                    .thenCompose(
                            ignored ->
                                    plugin.getRankManager()
                                            .runAfterPendingPointWrites(
                                                    () -> {
                                                        if (started.compareAndSet(false, true))
                                                            execute(context);
                                                    }))
                    .whenComplete(
                            (ignored, failure) -> {
                                if (failure != null && started.compareAndSet(false, true))
                                    failed(context, new ArrayDeque<>(), failure);
                            });
        } catch (RuntimeException failure) {
            if (started.compareAndSet(false, true)) failed(context, new ArrayDeque<>(), failure);
        }
    }

    private String validate(
            BaseGameInstanceManager<?> manager, GameTypeEnum game, String oldName, String newName) {
        if (manager == null) return MapEditorMessages.MAP_EDITOR_RENAME_NO_MANAGER;
        if (oldName == null) return MapEditorMessages.MAP_EDITOR_RENAME_SOURCE_MISSING;
        if (manager.getMapConfig(oldName) == null)
            return MapEditorMessages.MAP_EDITOR_RENAME_SOURCE_NOT_LOADED;
        if (newName.isBlank() || newName.length() > 32 || newName.matches(".*[\\\\/:*?\"<>|].*"))
            return MapEditorMessages.MAP_EDITOR_RENAME_INVALID_NAME;
        if (newName.equals(".") || newName.equals(".."))
            return MapEditorMessages.MAP_EDITOR_RENAME_INVALID_RELATIVE;
        if (oldName.equalsIgnoreCase(newName)) return MapEditorMessages.MAP_EDITOR_RENAME_SAME_NAME;
        if (manager.getAreaNameList().stream().anyMatch(name -> name.equalsIgnoreCase(newName)))
            return MapEditorMessages.MAP_EDITOR_RENAME_TARGET_EXISTS.replace("%map%", newName);
        if (plugin.getPrepareSessionManager().hasActiveSessions())
            return MapEditorMessages.MAP_EDITOR_RENAME_PREPARE_ACTIVE;
        if (plugin.getScheduleManager().isFormalEventRunning(game))
            return MapEditorMessages.MAP_EDITOR_RENAME_EVENT_RUNNING;
        if (!plugin.getGameManager().getSpectatableMapInstances(game, oldName).isEmpty()
                || !manager.canRenameArea(oldName))
            return MapEditorMessages.MAP_EDITOR_RENAME_AREA_RUNNING;
        return null;
    }

    @FunctionalInterface
    private interface Step {
        void run() throws Exception;
    }

    private record Rollback(String message, Step action) {}

    private Rollback rollbackOnMain(String message, Step action) {
        return new Rollback(message, () -> runOnMain(action));
    }

    private void runOnMain(Step action) throws Exception {
        onMain(
                () -> {
                    action.run();
                    return null;
                });
    }

    private void execute(RenameContext context) {
        Deque<Rollback> undo = new ArrayDeque<>();
        MapRecordRenameMigration.Counts committed = null;
        try {
            // The reservation hides both names. Never wait for the server thread while
            // holding row locks or the only available SQLite connection.
            migrateRegistration(context, undo);
            try (var transaction = new MapRecordRenameTransaction(plugin.getDatabaseManager())) {
                var counts =
                        transaction.migrate(
                                context.game(),
                                context.oldName(),
                                context.newName(),
                                context.oldDisplayName(),
                                context.newName());
                transaction.commit();
                committed = counts;
            }
        } catch (Exception failure) {
            if (committed == null) {
                failed(context, undo, failure);
                return;
            }
            // Closing a committed connection must never reverse the configuration or runtime.
            plugin.getLogger().log(Level.WARNING, "Unable to close committed map rename", failure);
        }
        // The transaction already merged conflicting historical rows. Load the committed result
        // through the same serial publisher as ordinary matches, without reimplementing SQL in
        // memory.
        String message =
                MapEditorMessages.MAP_EDITOR_RENAME_COMPLETED
                        .replace("%old%", context.oldName())
                        .replace("%new%", context.newName())
                        .replace("%count%", String.valueOf(committed.total()));
        try {
            plugin.getRankManager().refreshAfterPendingPointWrites();
            plugin.getDailyStatsManager()
                    .reloadFromDatabase()
                    .whenComplete(
                            (ignored, failure) -> {
                                if (failure != null)
                                    plugin.getLogger()
                                            .log(
                                                    Level.WARNING,
                                                    "Unable to refresh committed DAILY statistics",
                                                    failure);
                                finish(context, true, message);
                            });
        } catch (RuntimeException failure) {
            plugin.getLogger()
                    .log(Level.WARNING, "Unable to refresh committed map rename", failure);
            finish(context, true, message);
        }
    }

    /** Register the inverse of each completed change before beginning the next one. */
    private void migrateRegistration(RenameContext context, Deque<Rollback> undo) throws Exception {
        renamePendingPoints(context.game(), context.oldDisplayName(), context.newName());
        undo.push(
                new Rollback(
                        MessageConfig.codeText("map-rename-service.rollback-runtime-6"),
                        () ->
                                renamePendingPoints(
                                        context.game(),
                                        context.newName(),
                                        context.oldDisplayName())));
        if (context.game() == GameTypeEnum.Bingo) {
            Path dir = plugin.paths().bingoAreasDir();
            var file =
                    MapConfigFileRename.rename(
                            dir.resolve(context.oldName() + ".yml"),
                            dir.resolve(context.newName() + ".yml"),
                            context.newName());
            undo.push(
                    new Rollback(
                            MessageConfig.codeText("map-rename-service.rollback-runtime-2"),
                            () -> MapConfigFileRename.rollback(file)));
        } else renameTemplate(context, undo);
        runOnMain(() -> registerTarget(context, undo));
    }

    private void renamePendingPoints(GameTypeEnum game, String oldName, String newName) {
        if (!plugin.getRankManager().renamePendingAreaRecords(game, oldName, newName))
            throw new IllegalStateException(
                    MapEditorMessages.MAP_EDITOR_RENAME_PENDING_SYNC_FAILED);
    }

    private void renameTemplate(RenameContext context, Deque<Rollback> undo) throws Exception {

        var worlds = plugin.getWorldManager();
        var store = worlds.templates();
        var source = new MapTemplateId(context.game(), context.oldName());
        var target = new MapTemplateId(context.game(), context.newName());
        if (store.exists(target)) throw new IOException("Target template already exists");

        if (!store.renameTemplate(source, target)) throw new IOException("Cannot rename template");
        undo.push(
                new Rollback(
                        "Cannot restore template",
                        () -> {
                            if (!store.renameTemplate(target, source))
                                throw new IOException("Cannot restore template");
                        }));
        Path draft = store.draftConfigFile(target);
        if (Files.isRegularFile(draft)) {
            byte[] original = Files.readAllBytes(draft);
            var yaml = new org.bukkit.configuration.file.YamlConfiguration();
            yaml.load(draft.toFile());
            yaml.set("name", target.map());
            replaceDraft(
                    draft, yaml.saveToString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            undo.push(new Rollback("Cannot restore draft", () -> replaceDraft(draft, original)));
        }
    }

    private static void replaceDraft(Path draft, byte[] bytes) throws IOException {
        Path temp = Files.createTempFile(draft.getParent(), ".rename-", ".tmp");
        try {
            Files.write(temp, bytes);
            Files.move(
                    temp,
                    draft,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private void registerTarget(RenameContext context, Deque<Rollback> undo) throws Exception {
        var config = plugin.getConfigurationManager().getCCConfig();
        var formal =
                FormalEventMapRename.rename(
                        config, context.game(), context.oldName(), context.newName());
        undo.push(
                rollbackOnMain(
                        MessageConfig.codeText("map-rename-service.rollback-runtime-4"),
                        () -> FormalEventMapRename.rollback(config, formal)));
        // The loader may fail after publishing its first runtime instance.
        var reservation = context.reservation();
        undo.push(
                rollbackOnMain(
                        MessageConfig.codeText("map-rename-service.rollback-runtime-1"),
                        reservation::discardTarget));
        if (!reservation.loadTarget(context.oldWorldName()))
            throw new IllegalStateException(
                    MapEditorMessages.MAP_EDITOR_RENAME_NEW_AREA_LOAD_FAILED);
    }

    private void failed(RenameContext context, Deque<Rollback> undo, Throwable failure) {
        undo.addLast(
                rollbackOnMain(
                        MessageConfig.codeText("map-rename-service.rollback-runtime-7"),
                        () -> {
                            if (!context.reservation().restoreSource(context.oldWorldName()))
                                throw new IllegalStateException(
                                        "Original map is no longer available");
                        }));
        for (var step : undo) {
            try {
                step.action().run();
            } catch (Exception rollbackFailure) {
                plugin.getLogger().log(Level.SEVERE, step.message(), rollbackFailure);
            }
        }
        plugin.getLogger()
                .log(
                        Level.SEVERE,
                        MessageConfig.codeText(
                                "map-rename-service.execute-2",
                                context.oldName(),
                                context.newName()),
                        failure);
        finish(context, false, MapEditorMessages.MAP_EDITOR_RENAME_FAILED_RESTORED);
    }

    private <T> T onMain(@NotNull java.util.concurrent.Callable<T> operation) throws Exception {
        if (Bukkit.isPrimaryThread()) return operation.call();
        CompletableFuture<T> result = new CompletableFuture<>();
        AtomicBoolean claimed = new AtomicBoolean();
        Bukkit.getScheduler()
                .runTask(
                        plugin,
                        () -> {
                            if (!claimed.compareAndSet(false, true)) return;
                            try {
                                result.complete(operation.call());
                            } catch (Exception failure) {
                                result.completeExceptionally(failure);
                            }
                        });
        try {
            return result.get(30, TimeUnit.SECONDS);
        } catch (TimeoutException | InterruptedException failure) {
            // Cancel an unstarted mutation. If already started, retain its rollback information.
            if (claimed.compareAndSet(false, true)) throw failure;
            return result.join();
        }
    }

    private void finish(RenameContext context, boolean success, String message) {
        context.reservation().close();
        renameRunning.set(false);
        Runnable completion =
                () -> {
                    if (success) {
                        plugin.getDailyManager().display().refreshOpenMenus();
                        plugin.getPrepareSessionManager().closeAreaListMenus();
                        CoreMessages.sendAdminSuccess(context.sender(), message);
                    } else CoreMessages.sendAdminError(context.sender(), message);
                };
        if (Bukkit.isPrimaryThread()) completion.run();
        else if (plugin.isEnabled()) Bukkit.getScheduler().runTask(plugin, completion);
    }

    private record RenameContext(
            CommandSender sender,
            GameTypeEnum game,
            BaseGameInstanceManager<?> manager,
            BaseGameInstanceManager<?>.Rename reservation,
            String oldName,
            String newName,
            String oldDisplayName,
            String oldWorldName) {}
}
