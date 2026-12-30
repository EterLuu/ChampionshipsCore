package ink.ziip.championshipscore.games.prepare;

import ink.ziip.championshipscore.core.game.config.BaseGameConfig;
import ink.ziip.championshipscore.core.world.template.TemplateWorldInspector;
import ink.ziip.championshipscore.games.hotycodydusky.config.HotyCodyDuskyConfig;

import org.bukkit.World;

import java.io.IOException;

/** Check a disposable mount so chunk loading cannot change the candidate. */
record StudioVerification(
        PrepareSession original, String digest, java.util.function.BooleanSupplier current) {

    StudioVerification(PrepareSession original, java.util.function.BooleanSupplier current) {
        this(
                original,
                mechanisms(
                        original.getPlugin().getServer().getWorld(original.getTarget().worldName()),
                        original.getTarget().config()),
                current);
    }

    private static String mechanisms(World world, BaseGameConfig config) {
        if (config instanceof HotyCodyDuskyConfig hot && !hot.isPrebuilt()) {
            BasinMechanisms.verify(world, hot);
            return BasinMechanisms.digest(world, hot);
        }
        return "";
    }

    void verify(GameActivation game, TemplateSource snapshot, World.Environment environment)
            throws IOException {
        var plugin = game.plugin();
        var id = game.id();
        var candidate = snapshot.world();
        var config = game.load(snapshot.document(), snapshot.assets());
        var clones = plugin.getWorldManager().clones();
        var version = clones.serverFormat().dataVersion();
        var format = TemplateWorldInspector.inspect(candidate, version);
        if (format.minDataVersion() <= 0 || format.maxDataVersion() > version)
            throw new IOException("Unreadable or incompatible terrain");
        var name = clones.stageUpgrade(candidate).join();
        try {
            var world = clones.mount(name, environment);
            config.bindActiveRuntimeWorld(name);
            var target =
                    new TemplateEditorTarget(
                            new TemplateWorkspace(plugin, id, candidate, world, 0),
                            game,
                            config,
                            false);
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
