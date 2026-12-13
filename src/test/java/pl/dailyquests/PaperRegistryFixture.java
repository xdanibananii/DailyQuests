package pl.dailyquests;

import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.key.Key;
import org.bukkit.Keyed;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.BlockType;
import org.bukkit.map.MapCursor;
import org.mockito.MockedStatic;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Registry identities for mocked presentation calls; this does not emulate a Paper world. */
final class PaperRegistryFixture {
    private PaperRegistryFixture() { }

    static MockedStatic<RegistryAccess> open() {
        MockedStatic<RegistryAccess> access = mockStatic(RegistryAccess.class);
        try {
            RegistryAccess provider = mock(RegistryAccess.class);
            access.when(RegistryAccess::registryAccess).thenReturn(provider);
            when(provider.getRegistry(any(Class.class))).thenAnswer(call -> registry(call.getArgument(0)));
            when(provider.getRegistry(any(RegistryKey.class))).thenAnswer(call -> {
                RegistryKey<?> key = call.getArgument(0);
                Class<?> type = switch (key.key().value()) {
                    case "sound_event" -> Sound.class;
                    case "map_decoration_type" -> MapCursor.Type.class;
                    case "attribute" -> Attribute.class;
                    case "block" -> BlockType.class;
                    default -> null;
                };
                return registry(type);
            });
            // Install all Registry fields before any Sound / MapCursor static constant is read.
            Class.forName(Registry.class.getName(), true, Registry.class.getClassLoader());
            // Material.isAir() resolves a BlockType lazily. Initialize its typed constants first
            // so that creating the first proxy cannot recursively enter the same registry lookup.
            Class.forName(BlockType.class.getName(), true, BlockType.class.getClassLoader());
            return access;
        } catch (ReflectiveOperationException | RuntimeException | Error ex) {
            access.close();
            throw new IllegalStateException("Cannot initialize registry identities for Paper API tests", ex);
        }
    }

    private static Registry<?> registry(Class<?> entryType) {
        Map<NamespacedKey, Keyed> entries = new HashMap<>();
        return (Registry<?>) Proxy.newProxyInstance(Registry.class.getClassLoader(), new Class<?>[]{Registry.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "get", "getOrThrow" -> {
                        if (entryType == null || !entryType.isInterface())
                            throw new UnsupportedOperationException("Registry entry not configured in test: " + entryType);
                        Key key = (Key) args[0];
                        NamespacedKey namespaced = new NamespacedKey(key.namespace(), key.value());
                        yield entries.computeIfAbsent(namespaced, ignored -> identity(entryType, namespaced, entries.size()));
                    }
                    case "getKey", "getKeyOrThrow" -> ((Keyed) args[0]).getKey();
                    case "iterator" -> entries.values().iterator();
                    case "stream" -> entries.values().stream();
                    case "keyStream" -> entries.keySet().stream();
                    case "size" -> entries.size();
                    case "getTags" -> List.of();
                    case "hasTag" -> false;
                    case "toString" -> "Test registry for " + entryType;
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private static Keyed identity(Class<?> entryType, NamespacedKey key, int index) {
        Class<?> identityType = entryType == BlockType.class ? BlockType.Typed.class : entryType;
        return (Keyed) Proxy.newProxyInstance(entryType.getClassLoader(), new Class<?>[]{identityType},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getKey", "key" -> key;
                    case "getValue" -> (byte) index;
                    case "ordinal" -> index;
                    case "name" -> key.getKey().toUpperCase(java.util.Locale.ROOT);
                    case "isAir" -> key.getNamespace().equals(NamespacedKey.MINECRAFT)
                            && List.of("air", "cave_air", "void_air").contains(key.getKey());
                    case "toString" -> key.toString();
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    case "compareTo" -> 0;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }
}
