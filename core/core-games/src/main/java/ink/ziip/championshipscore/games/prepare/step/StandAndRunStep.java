package ink.ziip.championshipscore.games.prepare.step;

import ink.ziip.championshipscore.core.game.setup.SetupTarget;
import ink.ziip.championshipscore.core.game.spatial.TeleportPositions;
import ink.ziip.championshipscore.games.prepare.PrepareSession;
import ink.ziip.championshipscore.games.prepare.PrepareStep;
import ink.ziip.championshipscore.games.prepare.StepCaptureType;
import ink.ziip.championshipscore.spi.game.GameTypeEnum;

import net.kyori.adventure.text.Component;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.function.BiConsumer;
import java.util.function.Predicate;

/**
 * Captures the player's current location into a config field (the "stand here, then click" pattern
 * used by every {@code *SpawnPoint} / {@code *Spawn} option across the games).
 */
public class StandAndRunStep extends PrepareStep {

    private final Predicate<SetupTarget> setPredicate;
    private final BiConsumer<SetupTarget, Location> setter;
    private final String doneMessage;

    public StandAndRunStep(
            @NotNull String key,
            @NotNull Component name,
            @NotNull Component description,
            @NotNull Material icon,
            @NotNull Predicate<SetupTarget> setPredicate,
            @NotNull BiConsumer<SetupTarget, Location> setter,
            @NotNull String doneMessage) {
        super(key, name, description, icon, StepCaptureType.STAND_AND_RUN);
        this.setPredicate = setPredicate;
        this.setter = setter;
        this.doneMessage = doneMessage;
    }

    @Override
    public boolean isSet(PrepareSession session) {
        return session != null && setPredicate.test(session.getTarget());
    }

    @Override
    public String capture(@NotNull PrepareSession session, @NotNull Player player) {
        Location point = player.getLocation().clone();
        if (session.getGameType() == GameTypeEnum.Bingo) point.setWorld(null);
        else point = TeleportPositions.centerOnBlock(point);
        setter.accept(session.getTarget(), point);
        session.markDirty();
        return doneMessage;
    }
}
