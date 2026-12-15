package ink.ziip.championshipscore.games.acerace.editor;

import ink.ziip.championshipscore.core.game.slot.ArenaSlot;
import ink.ziip.championshipscore.games.acerace.config.*;
import ink.ziip.championshipscore.games.acerace.config.AceRaceConfig;
import ink.ziip.championshipscore.games.acerace.model.AceRaceCourse;
import ink.ziip.championshipscore.games.prepare.PrepareSession;
import ink.ziip.championshipscore.games.registry.GameModule;
import ink.ziip.championshipscore.spi.game.*;

import org.bukkit.entity.Player;

import java.util.List;

/** Uses the registered area's preview attachment but never replaces the active race's course. */
public final class AceRaceDraftCourse implements CourseEditor {
    private final PrepareSession session;
    private final ArenaSlot<AceRaceConfig> area;
    private final AceRaceCourseEditor editor;
    private final AceRaceConfig config;
    private AceRaceCourse course;

    public AceRaceDraftCourse(PrepareSession session) {
        this.session = session;
        var manager = session.getPlugin().getGameManager().manager(GameModule.ACE_RACE);
        area = manager.getArea(session.getAreaName());
        editor = manager.getEditor();
        config = (AceRaceConfig) session.getTarget().config();
        loadCoursePoints();
    }

    public void loadCoursePoints() {
        course =
                AceRaceCourseLoader.load(
                        config,
                        config.getConfiguredWorld(),
                        -64,
                        (action, detail) ->
                                session.getPlugin().getLogger().warning(action + " " + detail));
        editor.preview(area).ifPresent(AceRaceEditorPreview::refresh);
    }

    public boolean isMapEditPreviewEnabled(EditorSession<?> session) {
        return editor.preview(area).map(preview -> preview.enabled(session)).orElse(false);
    }

    public boolean toggleMapEditPreview(Player viewer) {
        return editor.toggle(
                area,
                viewer,
                () -> {
                    var world =
                            session.getPlugin().getServer().getWorld(config.getConfiguredWorld());
                    var markers =
                            course.respawns().stream()
                                    .map(
                                            marker ->
                                                    new AceRaceEditorPreview.Marker(
                                                            marker.point().destination(world),
                                                            marker.configIndex(),
                                                            marker.binding()))
                                    .toList();
                    return new AceRaceEditorPreview.Course(
                            world, config.getAreaName(), markers, course.progressPoints());
                });
    }

    public void disableMapEditPreview(EditorSession<?> session) {
        editor.end(area, session);
    }

    public int getRespawnPointIndexForConfig(int index) {
        return course.loadedIndexForConfig(index);
    }

    public int getRespawnPointBinding(int index) {
        return course.bindingForConfig(index);
    }

    public boolean setRespawnPointBinding(int index, int binding) {
        if (getRespawnPointIndexForConfig(index) < 0
                || index < 0
                || index >= config.ensureRespawnPoints().size()
                || binding < -1
                || binding >= course.progressPoints().size()) return false;
        config.setRespawnProgressPointBinding(index, binding);
        loadCoursePoints();
        return true;
    }

    public List<?> getProgressPoints() {
        return course.progressPoints();
    }
}
