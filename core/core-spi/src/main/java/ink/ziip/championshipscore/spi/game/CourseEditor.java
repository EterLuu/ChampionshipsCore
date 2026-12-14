package ink.ziip.championshipscore.spi.game;

import org.bukkit.entity.Player;

import java.util.List;

public interface CourseEditor {
    void loadCoursePoints();

    boolean isMapEditPreviewEnabled(EditorSession<?> session);

    boolean toggleMapEditPreview(Player viewer);

    void disableMapEditPreview(EditorSession<?> session);

    int getRespawnPointIndexForConfig(int index);

    int getRespawnPointBinding(int index);

    boolean setRespawnPointBinding(int index, int binding);

    List<?> getProgressPoints();
}
