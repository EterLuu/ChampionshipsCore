package ink.ziip.championshipscore.games.acerace.editor;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.games.acerace.config.AceRaceConfig;
import ink.ziip.championshipscore.spi.game.EditorSession;

import org.bukkit.entity.Player;

import java.util.*;
import java.util.function.Supplier;

/** One attachment per actively previewed map, owned by the editor, never by gameplay copies. */
public final class AceRaceCourseEditor {
    private record Attachment(EditorSession<?> session, AceRaceEditorPreview preview) {}

    private final Map<ArenaSlot<AceRaceConfig>, Attachment> active = new IdentityHashMap<>();
    private final RuntimePlugin plugin;

    public AceRaceCourseEditor(RuntimePlugin plugin) {
        this.plugin = plugin;
    }

    public Optional<AceRaceEditorPreview> preview(ArenaSlot<AceRaceConfig> area) {
        return Optional.ofNullable(active.get(area)).map(Attachment::preview);
    }

    public boolean toggle(
            ArenaSlot<AceRaceConfig> area,
            Player viewer,
            Supplier<AceRaceEditorPreview.Course> source) {
        var session = plugin.getPrepareSessionManager().getSession(viewer);
        if (session == null
                || (session.getTarget().config() != area.getGameConfig()
                        && !(session
                                        instanceof
                                        ink.ziip.championshipscore.games.prepare.PrepareSession
                                                prepare
                                && prepare.sandbox()
                                && session.getGameType()
                                        == ink.ziip.championshipscore.spi.game.GameTypeEnum.AceRace
                                && area.mapDefinition()
                                        .getConfigName()
                                        .equals(session.getAreaName())))
                || !plugin.getPrepareSessionManager().currentConnection(viewer, session))
            return false;
        var previous = active.get(area);
        if (previous != null) {
            detach(area);
            if (previous.session() == session) return false;
        }
        var preview = new AceRaceEditorPreview(plugin, area, source);
        var attachment = new Attachment(session, preview);
        active.put(area, attachment);
        boolean enabled = false;
        try {
            enabled = preview.toggle(viewer);
            return enabled;
        } finally {
            if (!enabled && active.remove(area, attachment)) preview.close();
        }
    }

    public void end(ArenaSlot<AceRaceConfig> area, EditorSession<?> session) {
        var attachment = active.get(area);
        if (attachment != null && attachment.session() == session) detach(area);
    }

    public void detach(ArenaSlot<AceRaceConfig> area) {
        var attachment = active.remove(area);
        if (attachment != null) attachment.preview().close();
    }

    public boolean ownsMarker(org.bukkit.entity.Entity entity) {
        return active.values().stream().anyMatch(a -> a.preview().markerIndex(entity) >= 0);
    }
}
