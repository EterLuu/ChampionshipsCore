package ink.ziip.championshipscore.games.prepare;

import ink.ziip.championshipscore.core.RuntimePlugin;
import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.world.template.TemplateWorldInspector;
import ink.ziip.championshipscore.games.hotycodydusky.config.HotyCodyDuskyConfig;
import ink.ziip.championshipscore.spi.world.MapTemplateId;

import org.bukkit.World;

import java.io.IOException;
import java.nio.file.Path;

/** Check a disposable mount so chunk loading cannot change the candidate. */
record StudioVerification(
        PrepareSession original, String digest, java.util.function.BooleanSupplier current) {

    static String mechanisms(World world, BaseGameConfig config) {
        if (config instanceof HotyCodyDuskyConfig hot && !hot.isPrebuilt()) {
            BasinMechanisms.verify(world, hot);
            return BasinMechanisms.digest(world, hot);
        }
        return "";
    }

    void verify(
            RuntimePlugin plugin,
            MapTemplateId id,
            Path candidate,
            World.Environment environment,
            BaseGameConfig config)
            throws IOException {
        var clones = plugin.getWorldManager().clones();
        var version = clones.serverFormat().dataVersion();
        var format = TemplateWorldInspector.inspect(candidate, version);
        if (format.minDataVersion() <= 0 || format.maxDataVersion() > version)
            throw new IOException("Unreadable or incompatible terrain");
        var name = clones.stageUpgrade(candidate).join();
        try {
            var world = clones.mount(name, environment);
            var source = original.getTarget().config();
            config.bindActiveRuntimeWorld(name);
            var target =
                    new TemplateEditorTarget(
                            plugin, id, source, config, candidate, world, 0, false, name);
            var flow = original.getFlow();
            var session = new PrepareSession(plugin, id.game(), id.map(), target, flow);
            var errors = flow.validate(session);
            if (!current.getAsBoolean()
                    || !errors.isEmpty()
                    || session.replicasOutdated()
                    || !digest.equals(mechanisms(world, config)))
                throw new IOException("Staged world failed validation " + errors);
        } finally {
            clones.disposeEphemeralWorld(name);
        }
    }
}
