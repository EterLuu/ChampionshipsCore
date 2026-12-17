package ink.ziip.championshipscore.core.game.spectate;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;

import java.util.UUID;

/** The display subject of a viewer, never a source of gameplay eligibility. */
public record SpectatorFocus(int arena, ChampionshipTeam team, UUID player) {
    public static final SpectatorFocus OVERVIEW = new SpectatorFocus(-1, null, null);
}
