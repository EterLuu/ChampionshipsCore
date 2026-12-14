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
        if (session.getTarget().config().isWorldBindingPending() || !session.isWorldConfirmed())
            errors.add(
                    GuiConfig.text(
                            "map-editor.menus.step-list.items.confirm-world.states.rebind.title"));
        for (PrepareStep step : session.getSteps()) {
            if (step.captureType() != StepCaptureType.CONFIRM_WORLD && !step.isSet(session))
                errors.add(
                        net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
                                .plainText()
                                .serialize(step.displayName()));
        }
        return errors;
    }

    /**
     * Publish the edited physical map. Persistent maps only flush their loaded world; template maps
     * override this to snapshot and reload through the map storage bridge.
     */
    public @NotNull CompletableFuture<Boolean> publish(@NotNull PrepareSession session) {
        if (session.sandbox())
            return session.getTarget().saveMap(org.bukkit.World.Environment.NORMAL);
        org.bukkit.World world = org.bukkit.Bukkit.getWorld(session.getTarget().worldName());
        if (world == null) return CompletableFuture.completedFuture(false);
        world.save();
        return CompletableFuture.completedFuture(true);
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
