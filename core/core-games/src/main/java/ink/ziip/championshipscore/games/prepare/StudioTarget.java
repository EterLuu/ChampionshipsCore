package ink.ziip.championshipscore.games.prepare;

import ink.ziip.championshipscore.core.game.setup.SetupTarget;

import java.io.IOException;

/** Private workspace owned by one editor until the session is released. */
sealed interface StudioTarget extends SetupTarget, AutoCloseable
        permits TemplateEditorTarget, BingoEditorTarget {
    int persist(boolean publish) throws IOException;

    @Override
    void close() throws IOException;
}
