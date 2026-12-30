package ink.ziip.championshipscore.games.prepare;

import ink.ziip.championshipscore.core.config.message.GuiConfig;
import ink.ziip.championshipscore.core.game.setup.SetupTarget;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Per-game definition of the prepare flow: which world the player must be in, where "copy 0" is
 * (the teleport target and the spot template points are configured for), and the ordered list of
 * {@link PrepareStep}s for a map setup target. It deliberately has no dependency on a running
 * instance.
 */
public abstract class PrepareFlowDefinition {

    /** World name shown in the "go to world" prompt. */
    public abstract @NotNull String worldName(@NotNull SetupTarget target);

    /** True if the player is currently standing in the correct world for this flow. */
    public boolean isInCorrectWorld(@NotNull Player player, @NotNull SetupTarget target) {
        return target.worldName().equals(player.getWorld().getName());
    }

    /** Where the primary edit-location control sends the player for this map. */
    public abstract @NotNull Location copyZeroLocation(@NotNull SetupTarget target);

    /** Name used for the flow's primary edit location in the prepare UI. */
    public @NotNull String editorLocationName(@NotNull SetupTarget target) {
        return GuiConfig.text("map-editor.menus.step-list.items.template.title");
    }

    /** Build the step list bound to the given map/configuration target. */
    public abstract @NotNull List<PrepareStep> buildSteps(@NotNull SetupTarget target);

    public void afterStamp(PrepareSession session, org.bukkit.World world) {}

    /** Called when a prepare session ends so a flow can release session-only world visuals. */
    public void onSessionExit(@NotNull PrepareSession session) {}

    /**
     * Periodic UI status. Flows with expensive validation must override this with bounded checks.
     */
    public @NotNull List<String> validateForDisplay(@NotNull PrepareSession session) {
        return validate(session);
    }

    /** Full validation for explicit checks and publication. */
    public @NotNull List<String> validate(@NotNull PrepareSession session) {
        List<String> errors = new ArrayList<>();
        String settingsError = session.getTarget().config().settingsError();
        if (settingsError != null) errors.add(settingsError);
        for (PrepareStep step : session.getSteps()) {
            if (session.applicable(step) && !session.satisfied(step))
                errors.add(session.validationLabel(step));
        }
        return errors;
    }

    /** Complete game-specific generation before the editor persists its workspace. */
    public @NotNull CompletableFuture<Boolean> publish(@NotNull PrepareSession session) {
        return session.getTarget().saveMap(org.bukkit.World.Environment.NORMAL);
    }

    /**
     * Persists the physical map without asserting that every gameplay point is configured yet. A
     * draft remains dirty and therefore cannot be selected for a game until a later publish.
     */
    public @NotNull CompletableFuture<Boolean> saveDraft(@NotNull PrepareSession session) {
        return publish(session);
    }

    public void onUnload() {}

    public void beforeExit(Player player) {}

    public boolean canEdit(PrepareSessionManager manager, Player player, PrepareSession session) {
        return true;
    }

    public boolean interceptAction(
            PrepareSessionManager manager, Player player, PrepareSession session, String action) {
        return false;
    }

    public boolean blocksFluid(PrepareSession session, Location from, Location to) {
        return false;
    }
}
