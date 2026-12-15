package ink.ziip.championshipscore.games.prepare.step;

import ink.ziip.championshipscore.core.config.message.MapEditorMessages;
import ink.ziip.championshipscore.core.game.setup.SetupTarget;
import ink.ziip.championshipscore.core.presentation.text.CoreMessages;
import ink.ziip.championshipscore.games.prepare.PrepareSession;
import ink.ziip.championshipscore.games.prepare.PrepareStep;
import ink.ziip.championshipscore.games.prepare.StepCaptureType;

import net.kyori.adventure.text.Component;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;

import java.util.function.BiConsumer;
import java.util.function.Predicate;

/**
 * Captures the player's current WorldEdit selection (pos1/pos2) into a pair of config fields, e.g.
 * {@code area-pos1}/{@code area-pos2}. Requires a selection; if none is made, returns a prompt to
 * make one.
 */
public class WeSelectionStep extends PrepareStep {

    private final Predicate<SetupTarget> setPredicate;
    private final BiConsumer<SetupTarget, Vector[]> setter; // [pos1, pos2]
    private final String doneMessage;

    public WeSelectionStep(
            @NotNull String key,
            @NotNull Component name,
            @NotNull Component description,
            @NotNull Material icon,
            @NotNull Predicate<SetupTarget> setPredicate,
            @NotNull BiConsumer<SetupTarget, Vector[]> setter,
            @NotNull String doneMessage) {
        super(key, name, description, icon, StepCaptureType.WE_SELECTION);
        this.setPredicate = setPredicate;
        this.setter = setter;
        this.doneMessage = doneMessage;
    }

    @Override
    public boolean isSet(PrepareSession session) {
        return session != null && setPredicate.test(session.getTarget());
    }

    @Override
    public String capture(@NotNull PrepareSession session, @NotNull Player player) {
        Vector[] selection;
        try {
            selection = session.getPlugin().getWorldEditManager().getPlayerSelection(player, true);
        } catch (Exception e) {
            return CoreMessages.formatAdminError(
                    MapEditorMessages.MAP_EDITOR_STEP_SELECT_TWO_WORLDEDIT_ENDPOINTS);
        }
        setter.accept(session.getTarget(), selection);
        if (key().equals("area_pos") || key().equals("boundary") || key().equals("hub"))
            session.replication().invalidate();
        session.markDirty();
        return doneMessage;
    }
}
