package ink.ziip.championshipscore.core.world.template;

import ink.ziip.championshipscore.spi.world.MapTemplateId;

public record GridCellBinding(MapTemplateId id, int deltaBlockX, int deltaBlockZ, int revision) {}
