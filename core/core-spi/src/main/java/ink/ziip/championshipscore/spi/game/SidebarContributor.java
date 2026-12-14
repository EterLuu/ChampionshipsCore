package ink.ziip.championshipscore.spi.game;

public interface SidebarContributor<S> {
    /** Games with only the shared template inherit the empty contribution. */
    default void contributeSidebar(S sidebar) {}
}
