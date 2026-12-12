package ink.ziip.championshipscore.api.game.area.rename;

import ink.ziip.championshipscore.ChampionshipsCore;
import ink.ziip.championshipscore.api.game.config.BaseGameConfig;
import ink.ziip.championshipscore.api.game.manager.BaseGameInstanceManager;
import ink.ziip.championshipscore.api.game.model.GameTypeEnum;
import ink.ziip.championshipscore.configuration.config.message.MapEditorMessages;
import ink.ziip.championshipscore.configuration.config.message.MessageConfig;
import ink.ziip.championshipscore.database.map.MapRecordRenameMigration;
import ink.ziip.championshipscore.database.map.MapRecordRenameTransaction;
import ink.ziip.championshipscore.presentation.text.CoreMessages;

import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;

/**
 * Coordinates runtime detach, transactional database migration, config rename, reload and rollback.
 */
public final class MapRenameService {
    private final ChampionshipsCore plugin;
    private final AtomicBoolean renameRunning = new AtomicBoolean();

    public MapRenameService(@NotNull ChampionshipsCore plugin) {
        this.plugin = plugin;
    }

    public void rename(
            @NotNull CommandSender sender,
            @NotNull GameTypeEnum game,
            @NotNull String requestedOldName,
            @NotNull String newName) {
        if (!Bukkit.isPrimaryThread())
            throw new IllegalStateException("Map rename must begin on the main thread");
        if (!renameRunning.compareAndSet(false, true)) {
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
            renameRunning.set(false);
            CoreMessages.sendAdminError(sender, validation);
            return;
        }

        BaseGameConfig config = manager.getMapConfig(oldName);
        String oldDisplayName = config.getAreaName();
        String oldAssetName = game == GameTypeEnum.BuildMart ? oldDisplayName : oldName;
        String oldWorldName = config.getConfiguredWorld();
        BuildMartWorldRename.Plan buildMartWorldPlan = null;
        Path oldPath = plugin.getFolder().resolve(config.getFileName());
        Path newPath = oldPath.resolveSibling(newName + ".yml");
        if (Files.exists(newPath)) {
            renameRunning.set(false);
            CoreMessages.sendAdminError(
                    sender,
                    MapEditorMessages.MAP_EDITOR_RENAME_TARGET_CONFIG_EXISTS.replace(
                            "%file%", String.valueOf(newPath.getFileName())));
            return;
        }
        try {
            MapAssetRename.validate(plugin.getFolder(), game, oldName, oldAssetName, newName);
            if (game == GameTypeEnum.BuildMart)
                buildMartWorldPlan =
                        BuildMartWorldRename.validate(
                                plugin, manager, oldName, newName, oldWorldName);
        } catch (IllegalStateException exception) {
            renameRunning.set(false);
            CoreMessages.sendAdminError(sender, exception.getMessage());
            return;
        }
        String newWorldName =
                buildMartWorldPlan == null ? oldWorldName : buildMartWorldPlan.newWorldName();
        if (!manager.detachAreaForRename(oldName)) {
            renameRunning.set(false);
            CoreMessages.sendAdminError(sender, MapEditorMessages.MAP_EDITOR_RENAME_DETACH_FAILED);
            return;
        }

        CoreMessages.sendAdminInfo(
                sender,
                MapEditorMessages.MAP_EDITOR_RENAME_DETACH_WAITING.replace("%map%", oldName));
        RenameContext context =
                new RenameContext(
                        sender,
                        game,
                        manager,
                        oldName,
                        newName,
                        oldDisplayName,
                        oldAssetName,
                        oldWorldName,
                        newWorldName,
                        buildMartWorldPlan != null && buildMartWorldPlan.movesWorld(),
                        oldPath,
                        newPath);
        plugin.getDailyStatsManager()
                .runAfterPendingWrites(
                        () ->
                                plugin.getRankManager()
                                        .runAfterPendingPointWrites(() -> execute(context)));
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

    private void execute(RenameContext context) {
        MapConfigFileRename.State fileState = null;
        MapAssetRename.State assetState = null;
        FormalEventMapRename.State formalEventState = null;
        BuildMartWorldRename.State worldState = null;
        boolean managedWorldRenamed = false;
        boolean pendingRenamed = false;
        MapRecordRenameTransaction transaction = null;
        try {
            transaction = new MapRecordRenameTransaction(plugin.getDatabaseManager());
            MapRecordRenameMigration.Counts counts =
                    transaction.migrate(
                            context.game(),
                            context.oldName(),
                            context.newName(),
                            context.oldDisplayName(),
                            context.newName());
            if (!plugin.getRankManager()
                    .renamePendingAreaRecords(
                            context.game(), context.oldDisplayName(), context.newName())) {
                throw new IllegalStateException(
                        MapEditorMessages.MAP_EDITOR_RENAME_PENDING_SYNC_FAILED);
            }
            pendingRenamed = true;
            if (context.movesDedicatedBuildMartWorld()) {
                worldState =
                        onMain(
                                () ->
                                        BuildMartWorldRename.rename(
                                                plugin,
                                                context.oldWorldName(),
                                                context.newWorldName()));
                onMain(
                        () -> {
                            context.manager()
                                    .renameManagedWorld(
                                            context.oldWorldName(), context.newWorldName());
                            return true;
                        });
                managedWorldRenamed = true;
            }
            assetState =
                    MapAssetRename.rename(
                            plugin.getFolder(),
                            context.game(),
                            context.oldName(),
                            context.oldAssetName(),
                            context.newName(),
                            context.oldWorldName(),
                            context.newWorldName());
            fileState =
                    MapConfigFileRename.rename(
                            context.oldPath(),
                            context.newPath(),
                            context.newName(),
                            context.oldWorldName(),
                            context.newWorldName());
            formalEventState =
                    onMain(
                            () ->
                                    FormalEventMapRename.rename(
                                            plugin.getConfigurationManager().getCCConfig(),
                                                    context.game(),
                                            context.oldName(), context.newName()));
            boolean loaded =
                    onMain(
                            () ->
                                    context.manager()
                                            .loadAreaAfterRename(
                                                    context.newName(), context.newWorldName()));
            if (!loaded)
                throw new IllegalStateException(
                        MapEditorMessages.MAP_EDITOR_RENAME_NEW_AREA_LOAD_FAILED);
            transaction.commit();
            plugin.getDailyStatsManager()
                    .renameMap(context.game(), context.oldName(), context.newName());
            plugin.getRankManager().refreshAfterPendingPointWrites();
            finish(
                    context.sender(),
                    true,
                    MapEditorMessages.MAP_EDITOR_RENAME_COMPLETED
                            .replace("%old%", context.oldName())
                            .replace("%new%", context.newName())
                            .replace("%count%", String.valueOf(counts.total())));
            return;
        } catch (Exception exception) {
            if (transaction != null) {
                try {
                    transaction.rollback();
                } catch (Exception rollbackException) {
                    plugin.getLogger()
                            .log(
                                    Level.SEVERE,
                                    MessageConfig.codeText("map-rename-service.execute-1"),
                                    rollbackException);
                }
            }
            rollbackRuntime(
                    context,
                    fileState,
                    assetState,
                    formalEventState,
                    worldState,
                    managedWorldRenamed,
                    pendingRenamed);
            plugin.getLogger()
                    .log(
                            Level.SEVERE,
                            MessageConfig.codeText(
                                    "map-rename-service.execute-2",
                                    context.oldName(),
                                    context.newName()),
                            exception);
            finish(context.sender(), false, MapEditorMessages.MAP_EDITOR_RENAME_FAILED_RESTORED);
        } finally {
            if (transaction != null) {
                try {
                    transaction.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private void rollbackRuntime(
            RenameContext context,
            MapConfigFileRename.State fileState,
            MapAssetRename.State assetState,
            FormalEventMapRename.State formalEventState,
            BuildMartWorldRename.State worldState,
            boolean managedWorldRenamed,
            boolean pendingRenamed) {
        try {
            onMain(
                    () -> {
                        if (context.manager().getMapConfig(context.newName()) != null)
                            context.manager().forceDetachAreaAfterFailedRename(context.newName());
                        return true;
                    });
        } catch (Exception rollbackException) {
            plugin.getLogger()
                    .log(
                            Level.SEVERE,
                            MessageConfig.codeText("map-rename-service.rollback-runtime-1"),
                            rollbackException);
        }
        try {
            if (fileState != null) MapConfigFileRename.rollback(fileState);
        } catch (Exception rollbackException) {
            plugin.getLogger()
                    .log(
                            Level.SEVERE,
                            MessageConfig.codeText("map-rename-service.rollback-runtime-2"),
                            rollbackException);
        }
        try {
            if (assetState != null) MapAssetRename.rollback(assetState);
        } catch (Exception rollbackException) {
            plugin.getLogger()
                    .log(
                            Level.SEVERE,
                            MessageConfig.codeText("map-rename-service.rollback-runtime-3"),
                            rollbackException);
        }
        try {
            if (formalEventState != null)
                onMain(
                        () -> {
                            FormalEventMapRename.rollback(
                                    plugin.getConfigurationManager().getCCConfig(),
                                    formalEventState);
                            return true;
                        });
        } catch (Exception rollbackException) {
            plugin.getLogger()
                    .log(
                            Level.SEVERE,
                            MessageConfig.codeText("map-rename-service.rollback-runtime-4"),
                            rollbackException);
        }
        try {
            if (managedWorldRenamed)
                onMain(
                        () -> {
                            context.manager()
                                    .renameManagedWorld(
                                            context.newWorldName(), context.oldWorldName());
                            return true;
                        });
            if (worldState != null)
                onMain(
                        () -> {
                            BuildMartWorldRename.rollback(plugin, worldState);
                            return true;
                        });
        } catch (Exception rollbackException) {
            plugin.getLogger()
                    .log(
                            Level.SEVERE,
                            MessageConfig.codeText("map-rename-service.rollback-runtime-5"),
                            rollbackException);
        }
        try {
            if (pendingRenamed
                    && !plugin.getRankManager()
                            .renamePendingAreaRecords(
                                    context.game(), context.newName(), context.oldDisplayName())) {
                plugin.getLogger()
                        .severe(MessageConfig.codeText("map-rename-service.rollback-runtime-6"));
            }
        } catch (RuntimeException rollbackException) {
            plugin.getLogger()
                    .log(
                            Level.SEVERE,
                            MessageConfig.codeText("map-rename-service.rollback-runtime-6"),
                            rollbackException);
        }
        try {
            onMain(
                    () ->
                            context.manager()
                                    .loadAreaAfterRename(
                                            context.oldName(), context.oldWorldName()));
        } catch (Exception rollbackException) {
            plugin.getLogger()
                    .log(
                            Level.SEVERE,
                            MessageConfig.codeText("map-rename-service.rollback-runtime-7"),
                            rollbackException);
        }
    }

    private <T> T onMain(@NotNull java.util.concurrent.Callable<T> operation) throws Exception {
        if (Bukkit.isPrimaryThread()) return operation.call();
        CompletableFuture<T> result = new CompletableFuture<>();
        Bukkit.getScheduler()
                .runTask(
                        plugin,
                        () -> {
                            try {
                                result.complete(operation.call());
                            } catch (Exception exception) {
                                result.completeExceptionally(exception);
                            }
                        });
        return result.get(30, TimeUnit.SECONDS);
    }

    private void finish(CommandSender sender, boolean success, String message) {
        Runnable completion =
                () -> {
                    renameRunning.set(false);
                    if (success) {
                        plugin.getDailyManager().display().refreshOpenMenus();
                        plugin.getPrepareSessionManager().closeAreaListMenus();
                        CoreMessages.sendAdminSuccess(sender, message);
                    } else CoreMessages.sendAdminError(sender, message);
                };
        if (Bukkit.isPrimaryThread()) completion.run();
        else Bukkit.getScheduler().runTask(plugin, completion);
    }

    private record RenameContext(
            CommandSender sender,
            GameTypeEnum game,
            BaseGameInstanceManager<?> manager,
            String oldName,
            String newName,
            String oldDisplayName,
            String oldAssetName,
            String oldWorldName,
            String newWorldName,
            boolean movesDedicatedBuildMartWorld,
            Path oldPath,
            Path newPath) {}
}
