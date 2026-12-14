package ink.ziip.championshipscore.api.game.spi;

import ink.ziip.championshipscore.presentation.sidebar.SidebarContribution;

public interface SidebarContributor {
    /** Games with only the shared template inherit the empty contribution. */
    default void contributeSidebar(SidebarContribution sidebar) {}
}
