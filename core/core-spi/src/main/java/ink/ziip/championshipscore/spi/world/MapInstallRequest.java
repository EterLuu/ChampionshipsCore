package ink.ziip.championshipscore.spi.world;

public record MapInstallRequest(
        MapTemplateId id, String folder, boolean publish, boolean replaceDraft) {
    public MapInstallRequest {
        if (!validFolder(folder)
                || id.map().startsWith("_") && !id.equals(MapTemplateId.RIPTIDE_INTRODUCTION))
            throw new IllegalArgumentException("Invalid install target or folder");
    }

    public static boolean validFolder(String name) {
        return name != null && name.matches("[A-Za-z0-9_][A-Za-z0-9_-]*");
    }
}
