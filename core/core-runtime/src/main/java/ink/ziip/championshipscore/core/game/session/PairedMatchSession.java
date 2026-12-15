package ink.ziip.championshipscore.core.game.session;

import ink.ziip.championshipscore.api.team.ChampionshipTeam;
import ink.ziip.championshipscore.core.event.TeamGameEndEvent;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.game.flow.*;

import java.util.*;
import java.util.function.BiConsumer;

public class PairedMatchSession<C extends BaseGameConfig> extends MatchSession<C> {
    private final PairedDuelBoutFlow duel;

    public PairedMatchSession(SessionContext<C> request) {
        this(request, new PairedDuelBoutFlow(request.teams()));
    }

    protected PairedMatchSession(SessionContext<C> request, BoutFlow flow) {
        super(request, flow);
        duel =
                flow instanceof PairedDuelBoutFlow paired
                        ? paired
                        : new PairedDuelBoutFlow(request.teams());
    }

    @Override
    public void submitRecipients(Set<UUID> recipients, BiConsumer<UUID, ChampionshipTeam> submit) {
        duel.submit(recipients, submit);
    }

    @Override
    protected TeamGameEndEvent result() {
        return duel.result(this);
    }

    public final ChampionshipTeam rightTeam() {
        return teams().getFirst();
    }

    public final ChampionshipTeam leftTeam() {
        return teams().getLast();
    }

    public ChampionshipTeam getMatchWinner() {
        return null;
    }
}
