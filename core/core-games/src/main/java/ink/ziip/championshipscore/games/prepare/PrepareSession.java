package ink.ziip.championshipscore.games.prepare;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.core.config.message.MapEditorMessages;
import ink.ziip.championshipscore.core.game.setup.SetupTarget;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.core.world.template.MapTemplateManifest;
import ink.ziip.championshipscore.games.prepare.buildmart.BuildMartBlueprintWorkshop;
import ink.ziip.championshipscore.games.prepare.step.CountdownBlockDisappearanceStep;
import ink.ziip.championshipscore.games.prepare.step.StandAndRunStep;
import ink.ziip.championshipscore.games.prepare.step.ToggleStep;
import ink.ziip.championshipscore.platform.bukkit.player.SpectatorStateService;
import ink.ziip.championshipscore.platform.bukkit.text.LegacyText;
import ink.ziip.championshipscore.spi.game.EditorSession;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import org.bukkit.Material;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * One player's active prepare-mode session: the game/area being edited, the flow's step list, and
 * the session-only flags (brush, stamped). The saved inventory snapshot is held by {@link
 * PrepareSessionManager}, not here, so a crash can restore the inventory even though the session
 * itself does not survive a restart.
 */
public class PrepareSession implements EditorSession<SetupTarget> {
    @Override
    public List<String> validationErrors() {
        return flow.validateForDisplay(this);
    }

    @Override
    public boolean correctWorld(org.bukkit.entity.Player player) {
        return flow.isInCorrectWorld(player, target);
    }

    private final RuntimePlugin plugin;
    private final GameTypeEnum gameType;
    private final String areaName;
    private final SetupTarget target;
    private final PrepareFlowDefinition flow;
    private final List<PrepareStep> steps;
    private StudioPointBrush pointBrush;
    private boolean stamped;
    private boolean replicasOutdated;
    private boolean visualizerEnabled;
    private final StudioReplication replication;

    public StudioReplication replication() {
        return replication;
    }

    public boolean visualizerEnabled() {
        return visualizerEnabled;
    }

    public void toggleVisualizer() {
        visualizerEnabled = !visualizerEnabled;
    }

    public boolean replicasOutdated() {
        return replication.generated() && (replicasOutdated || replication.needsSync());
    }

    public void sourceChanged(org.bukkit.util.Vector block) {
        if (!replication.generated() || replicasOutdated) return;
        var region = replication.source();
        if (region != null && block.isInAABB(region.min(), region.max())) {
            replication.invalidate();
            markDirty();
        }
    }

    public boolean applicable(PrepareStep step) {
        if (step.key().startsWith("spawns_area")) return !replication.generated();
        if (step.captureType() == StepCaptureType.STAMP) return replication.generated();
        if (step.captureType() == StepCaptureType.SCHEMATIC)
            return step("area_pos") == null && step("boundary") == null;
        return true;
    }

    public String validationLabel(PrepareStep step) {
        return switch (step.captureType()) {
            case STAMP -> GuiConfig.text("map-editor.menus.step-list.labels.sync");
            case SCHEMATIC ->
                    replication.generated()
                            ? GuiConfig.text("map-editor.menus.step-list.labels.source")
                            : GuiConfig.text("map-editor.menus.step-list.labels.prebuilt-bounds");
            default ->
                    net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
                            .plainText()
                            .serialize(step.displayName());
        };
    }

    public boolean satisfied(PrepareStep step) {
        if (step.captureType() == StepCaptureType.STAMP && replicasOutdated()) return false;
        if (step.captureType() == StepCaptureType.SCHEMATIC) return replication.source() != null;
        return step.isSet(this);
    }

    private BuildMartBlueprintWorkshop blueprintWorkshop;

    public BuildMartBlueprintWorkshop getBlueprintWorkshop() {
        return blueprintWorkshop;
    }

    public void setBlueprintWorkshop(BuildMartBlueprintWorkshop workshop) {
        this.blueprintWorkshop = workshop;
    }

    public PrepareSession(
            @NotNull RuntimePlugin plugin,
            @NotNull GameTypeEnum gameType,
            @NotNull String areaName,
            @NotNull SetupTarget target,
            @NotNull PrepareFlowDefinition flow) {
        this.plugin = plugin;
        this.gameType = gameType;
        this.areaName = areaName;
        this.target = target;
        this.flow = flow;
        this.steps = new ArrayList<>(flow.buildSteps(target));
        addCommonIntroductionSpawnStep();
        this.stamped = target.config().isPrepareWorldBuilt();
        this.visualizerEnabled = sandbox();
        this.replication = new StudioReplication(this);
        this.replicasOutdated = replication.needsSync();
    }

    /** Every game shares the optional dedicated rule-introduction spawn from BaseGameConfig. */
    private void addCommonIntroductionSpawnStep() {
        if (steps.stream().anyMatch(step -> step.key().equals("introduction_spawn"))) return;

        PrepareStep introductionSpawn =
                new StandAndRunStep(
                        "introduction_spawn",
                        LegacyText.component(
                                GuiConfig.text(
                                        "map-editor.menus.step-list.items.introduction-spawn.title")),
                        LegacyText.component(
                                GuiConfig.line(
                                        "map-editor.menus.step-list.items.introduction-spawn.lore",
                                        0)),
                        Material.BOOK,
                        setup ->
                                setup.config().getIntroductionSpawnPoint() != null
                                        || setup.config().getSpectatorSpawnPoint() != null,
                        (setup, location) -> setup.config().setIntroductionSpawnPoint(location),
                        CoreMessages.formatAdminSuccess(
                                MapEditorMessages.MAP_EDITOR_STEP_INTRODUCTION_SPAWN_SET));

        int spectatorSpawn = -1;
        for (int i = 0; i < steps.size(); i++) {
            if (steps.get(i).key().equals("spectator_spawn")) spectatorSpawn = i;
        }
        int insertionPoint = spectatorSpawn + 1;
        steps.add(Math.max(0, Math.min(insertionPoint, steps.size())), introductionSpawn);

        PrepareStep introductionMode =
                new ToggleStep(
                        "introduction_game_mode",
                        LegacyText.component(
                                GuiConfig.text(
                                        "map-editor.menus.step-list.items.introduction-mode.title")),
                        LegacyText.component(
                                GuiConfig.line(
                                        "map-editor.menus.step-list.items.introduction-mode.lore",
                                        0)),
                        Material.RECOVERY_COMPASS,
                        setup ->
                                SpectatorStateService.isSpectatorMode(
                                                setup.config().getIntroductionGameMode())
                                        ? GuiConfig.text(
                                                "map-editor.menus.step-list.items.introduction-mode.states.spectator.title")
                                        : GuiConfig.text(
                                                "map-editor.menus.step-list.items.introduction-mode.states.adventure.title"),
                        setup ->
                                setup.config()
                                        .setIntroductionGameMode(
                                                SpectatorStateService.introductionMode(
                                                        !SpectatorStateService.isSpectatorMode(
                                                                setup.config()
                                                                        .getIntroductionGameMode()))));
        steps.add(Math.max(0, Math.min(insertionPoint + 1, steps.size())), introductionMode);

        // The opening countdown removal is a TGTTOS-specific mechanic. Keeping it out of the shared
        // flow prevents unrelated games from exposing or persisting a misleading optional step.
        if (gameType == GameTypeEnum.TGTTOS) {
            steps.add(
                    Math.max(0, Math.min(insertionPoint + 2, steps.size())),
                    new CountdownBlockDisappearanceStep());
        }
    }

    public RuntimePlugin getPlugin() {
        return plugin;
    }

    public GameTypeEnum getGameType() {
        return gameType;
    }

    public String getAreaName() {
        return areaName;
    }

    public SetupTarget getTarget() {
        return target;
    }

    public PrepareFlowDefinition getFlow() {
        return flow;
    }

    public List<PrepareStep> getSteps() {
        return steps;
    }

    /** True when at least one actual step needs a WorldEdit selection. */
    public boolean requiresWorldEdit() {
        return steps.stream().anyMatch(PrepareStep::requiresWorldEdit);
    }

    public @Nullable PrepareStep step(@NotNull String key) {
        for (PrepareStep step : steps) {
            if (step.key().equals(key)) return step;
        }
        return null;
    }

    private ink.ziip.championshipscore.spi.game.CourseEditor courseEditor;

    public ink.ziip.championshipscore.spi.game.CourseEditor courseEditor() {
        if (courseEditor == null)
            courseEditor =
                    new ink.ziip.championshipscore.games.acerace.editor.AceRaceDraftCourse(this);
        return courseEditor;
    }

    public boolean sandbox() {
        return target instanceof TemplateEditorTarget;
    }

    public int playablePrevious(@Nullable MapTemplateManifest manifest) {
        if (!(target instanceof TemplateEditorTarget editor) || manifest == null) return 0;
        int previous = manifest.previousRevision();
        return previous > 0 && editor.game.canRollbackTo(previous) ? previous : 0;
    }

    public @Nullable StudioPointBrush pointBrush() {
        return pointBrush;
    }

    public void activatePointBrush(
            PrepareStep step, int slot, org.bukkit.inventory.ItemStack stashed) {
        if (pointBrush != null
                || step.captureType() != StepCaptureType.LIST
                || step(step.key()) != step) throw new IllegalStateException("Invalid point brush");
        pointBrush = new StudioPointBrush(step, slot, stashed);
    }

    void clearPointBrush() {
        pointBrush = null;
    }

    public boolean isStamped() {
        return stamped;
    }

    public void setStamped(boolean stamped) {
        this.stamped = stamped;
        if (stamped) replication.recordCount();
        replicasOutdated = !stamped;
    }

    /** Total step count. */
    public int totalSteps() {
        return (int) steps.stream().filter(this::applicable).count();
    }

    /** Steps satisfied right now (including session-only state). */
    public int doneCount() {
        int n = 0;
        for (PrepareStep step : steps) {
            if (applicable(step) && satisfied(step)) n++;
        }
        return n;
    }

    @Override
    public int configTotal() {
        return totalSteps();
    }

    @Override
    public int configDone() {
        return doneCount();
    }

    public void markDirty() {
        target.config().markPrepareDirty();
    }
}
