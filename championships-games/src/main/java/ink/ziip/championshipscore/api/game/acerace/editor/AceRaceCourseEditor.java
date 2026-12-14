package ink.ziip.championshipscore.api.game.acerace.editor;

import ink.ziip.championshipscore.CorePlugin;
import ink.ziip.championshipscore.api.game.acerace.runtime.AceRaceArea;
import ink.ziip.championshipscore.api.game.spi.EditorSession;

import org.bukkit.entity.Player;

import java.util.*;
import java.util.function.Supplier;

/** One attachment per actively previewed map, owned by the editor, never by gameplay copies. */
public final class AceRaceCourseEditor {
    private record Attachment(EditorSession session, AceRaceEditorPreview preview) {}

    private final Map<AceRaceArea, Attachment> active = new IdentityHashMap<>();
    private final CorePlugin plugin;

    public AceRaceCourseEditor(CorePlugin plugin) {
        this.plugin = plugin;
    }

    public Optional<AceRaceEditorPreview> preview(AceRaceArea area) {
        return Optional.ofNullable(active.get(area)).map(Attachment::preview);
    }

    public boolean toggle(
            AceRaceArea area, Player viewer, Supplier<AceRaceEditorPreview.Course> source) {
        var session = plugin.getPrepareSessionManager().getSession(viewer);
        if (session == null
                || session.getTarget().config() != area.getGameConfig()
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

    public void end(AceRaceArea area, EditorSession session) {
        var attachment = active.get(area);
        if (attachment != null && attachment.session() == session) detach(area);
    }

    public void detach(AceRaceArea area) {
        var attachment = active.remove(area);
        if (attachment != null) attachment.preview().close();
    }
}
