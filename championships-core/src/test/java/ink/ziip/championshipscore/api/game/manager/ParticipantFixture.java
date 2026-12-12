package ink.ziip.championshipscore.api.game.manager;

import ink.ziip.championshipscore.api.game.instance.BaseGameInstance;
import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.support.TestObjects;

import java.util.*;

/** Installs the real registry on manager fixtures created without a Bukkit plugin loader. */
public final class ParticipantFixture {
    private final ParticipantRegistry registry = new ParticipantRegistry();

    public ParticipantFixture(GameManager manager) throws ReflectiveOperationException {
        TestObjects.set(manager, "participants", registry);
    }

    public void claim(BaseGameInstance area, UUID... ids) {
        claim(area, List.of(), List.of(ids));
    }

    public void claim(BaseGameInstance area, List<ChampionshipTeam> teams, Collection<UUID> ids) {
        registry.claim(area, teams, ids, false);
    }

    public void clear() {
        registry.clear();
    }
}
