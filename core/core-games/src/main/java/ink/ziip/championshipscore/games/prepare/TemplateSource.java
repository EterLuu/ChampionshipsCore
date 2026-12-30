package ink.ziip.championshipscore.games.prepare;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

import ink.ziip.championshipscore.core.config.message.MessageConfig;
import ink.ziip.championshipscore.core.world.template.MapTemplateStore;
import ink.ziip.championshipscore.core.world.template.TemplateGeometry;
import ink.ziip.championshipscore.spi.world.MapInstallRequest;
import ink.ziip.championshipscore.spi.world.MapTemplateId;

import java.io.IOException;
import java.nio.file.*;

record TemplateSource(Path document, Path assets, Path world) {
    static TemplateSource incoming(Path root, MapInstallRequest request) throws IOException {
        Path folder = root.resolve(request.folder());
        if (Files.isSymbolicLink(root.getParent())
                || Files.isSymbolicLink(root)
                || !Files.isDirectory(folder, NOFOLLOW_LINKS))
            throw new IOException(
                    MessageConfig.codeText("admin.command.map-install.folder", request.folder()));
        try (var paths = Files.walk(folder)) {
            if (paths.anyMatch(Files::isSymbolicLink))
                throw new IOException(
                        MessageConfig.codeText(
                                "admin.command.map-install.folder", request.folder()));
        }
        var source =
                new TemplateSource(
                        folder.resolve("map.yml"),
                        folder.resolve("assets"),
                        folder.resolve("world"));
        if (!Files.isDirectory(source.world, NOFOLLOW_LINKS)
                || !Files.isRegularFile(source.document, NOFOLLOW_LINKS))
            throw new IOException(MessageConfig.codeText("admin.command.map-install.missing"));
        TemplateGeometry.regions(source.world);
        return source;
    }

    static TemplateSource editor(MapTemplateStore store, MapTemplateId id) throws IOException {
        if (!Files.isRegularFile(store.draftConfigFile(id), NOFOLLOW_LINKS)) {
            var active = store.activeDefinition(id);
            return new TemplateSource(
                    active.configFile(), active.assetsDir(), store.currentWorldDir(id));
        }
        Path world = store.draftDir(id).resolve("world");
        if (Files.notExists(world, NOFOLLOW_LINKS) && !store.hasPublishedRevision(id)) world = null;
        return new TemplateSource(store.draftConfigFile(id), store.draftAssetsDir(id), world);
    }

    Path worldOrEmpty(Path root) throws IOException {
        return world == null ? Files.createDirectory(root.resolve("void")) : world;
    }
}
