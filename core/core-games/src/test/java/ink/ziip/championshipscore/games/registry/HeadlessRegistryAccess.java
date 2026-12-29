package ink.ziip.championshipscore.games.registry;

import static org.mockito.Mockito.*;

import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;

import org.bukkit.Keyed;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.potion.PotionEffectType;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Paper resolves sound and effect constants once, on the first registry access in this JVM. */
public final class HeadlessRegistryAccess implements RegistryAccess {
    private final Map<Class<?>, Registry<?>> registries = new ConcurrentHashMap<>();

    @Override
    @SuppressWarnings("unchecked")
    public <T extends Keyed> Registry<T> getRegistry(Class<T> type) {
        return (Registry<T>) registries.computeIfAbsent(type, HeadlessRegistryAccess::registry);
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T extends Keyed> Registry<T> getRegistry(RegistryKey<T> key) {
        if (key == RegistryKey.SOUND_EVENT) return (Registry<T>) getRegistry(Sound.class);
        if (key == RegistryKey.ATTRIBUTE)
            return (Registry<T>) getRegistry(org.bukkit.attribute.Attribute.class);
        if (key == RegistryKey.MOB_EFFECT) return (Registry<T>) getRegistry(PotionEffectType.class);
        return mock(Registry.class);
    }

    private static Registry<?> registry(Class<?> type) {
        var entries = new ConcurrentHashMap<NamespacedKey, Object>();
        return mock(
                Registry.class,
                call -> {
                    if (call.getMethod().getName().equals("get")
                            && call.getArgument(0) instanceof NamespacedKey key)
                        return entries.computeIfAbsent(key, k -> mock(type, k.toString()));
                    return CALLS_REAL_METHODS.answer(call);
                });
    }
}
