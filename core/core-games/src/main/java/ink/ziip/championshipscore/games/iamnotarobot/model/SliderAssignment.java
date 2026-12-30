package ink.ziip.championshipscore.games.iamnotarobot.model;

import java.util.EnumMap;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Claims last for the lifetime of the hall, including across disconnects. */
public final class SliderAssignment {
    private static final List<SliderStationId> ORDER =
            List.of(SliderStationId.A, SliderStationId.C, SliderStationId.B, SliderStationId.D);
    private final EnumMap<SliderStationId, UUID> owners = new EnumMap<>(SliderStationId.class);

    public SliderStationId track(UUID member) {
        for (var entry : owners.entrySet())
            if (entry.getValue().equals(member)) return entry.getKey();
        return null;
    }

    public UUID owner(SliderStationId hall) {
        return owners.get(hall);
    }

    public SliderStationId claim(UUID member) {
        Objects.requireNonNull(member);
        var existing = track(member);
        if (existing != null) return existing;
        for (var hall : ORDER) if (owners.putIfAbsent(hall, member) == null) return hall;
        return null;
    }
}
