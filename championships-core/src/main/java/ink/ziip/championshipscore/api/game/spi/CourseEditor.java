package ink.ziip.championshipscore.api.game.spi;

import ink.ziip.championshipscore.api.game.area.prepare.PrepareSession;

import org.bukkit.entity.Player;

import java.util.List;

public interface CourseEditor {
    void loadCoursePoints();

    boolean isMapEditPreviewEnabled(PrepareSession session);

    boolean toggleMapEditPreview(Player viewer);

    void disableMapEditPreview(PrepareSession session);

    int getRespawnPointIndexForConfig(int index);

    int getRespawnPointBinding(int index);

    boolean setRespawnPointBinding(int index, int binding);

    List<?> getProgressPoints();
}
