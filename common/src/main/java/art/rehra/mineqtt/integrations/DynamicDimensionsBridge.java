package art.rehra.mineqtt.integrations;

import art.rehra.mineqtt.MineQTT;
import art.rehra.mineqtt.device.InstanceLevels;
import art.rehra.mineqtt.runtime.ServerHooks;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The bridge to DynamicDimensions (mod id {@code dyndims}, 1.1.0 or newer), a library other mods create levels with at
 * runtime: it tells {@link InstanceLevels} which levels are instances of another one and which keep their traffic to
 * themselves, and the runtime when a level was created, changed or deleted for good ({@link ServerHooks}).
 * <p>
 * The library's API is called by reflection: it is published on no public repository, so MineQTT is built without it,
 * and works the same without it installed. The names used here are its public API ({@code art.rehra.dyndims.api}):
 * {@code DynamicDimensions.metadata}, {@code wasDeleted}, {@code managedLevels} and {@code addListener}, the records
 * {@code LevelMetadata(origin, isolated)} and {@code ManagedLevel(key, ..., metadata)}, and {@code LevelListener}.
 */
public final class DynamicDimensionsBridge implements InstanceLevels.Source {
    public static final String MOD_ID = "dyndims";
    private static final String API = "art.rehra.dyndims.api.";

    private final Method metadata;
    private final Method wasDeleted;
    private final Method managedLevels;
    private final Method addListener;
    private final Method origin;
    private final Method isolated;
    private final Method levelKey;
    private final Method levelMetadata;
    private final Class<?> listenerType;
    // A call that fails is logged once, not at every device's attach.
    private boolean failed;

    private DynamicDimensionsBridge() throws ReflectiveOperationException {
        Class<?> api = Class.forName(API + "DynamicDimensions");
        Class<?> metadataType = Class.forName(API + "LevelMetadata");
        Class<?> levelType = Class.forName(API + "ManagedLevel");
        listenerType = Class.forName(API + "LevelListener");
        metadata = api.getMethod("metadata", MinecraftServer.class, ResourceKey.class);
        wasDeleted = api.getMethod("wasDeleted", MinecraftServer.class, ResourceKey.class);
        managedLevels = api.getMethod("managedLevels", MinecraftServer.class);
        addListener = api.getMethod("addListener", listenerType);
        origin = metadataType.getMethod("origin");
        isolated = metadataType.getMethod("isolated");
        levelKey = levelType.getMethod("key");
        levelMetadata = levelType.getMethod("metadata");
    }

    /**
     * At mod init: when DynamicDimensions is installed, asks it about levels from now on and listens to it. An older
     * version without level metadata is left alone, and its levels are treated like any other.
     */
    public static void register() {
        if (!MineQTT.modLoaderUtils.isModLoaded(MOD_ID)) return;
        try {
            DynamicDimensionsBridge bridge = new DynamicDimensionsBridge();
            bridge.listen();
            InstanceLevels.setSource(bridge);
            MineQTT.LOGGER.info("DynamicDimensions is installed: devices in its instance levels are named after them, and isolated levels keep their Raw Links to themselves");
        } catch (ReflectiveOperationException | LinkageError e) {
            MineQTT.LOGGER.warn("DynamicDimensions is installed, but not in a version MineQTT knows (1.1.0 or newer): its levels are treated like any other ({})",
                    e.toString());
        }
    }

    @Override
    public InstanceLevels.Info info(MinecraftServer server, ResourceKey<Level> level) {
        try {
            Optional<?> found = (Optional<?>) metadata.invoke(null, server, level);
            return found.isPresent() ? info(found.get()) : InstanceLevels.Info.NONE;
        } catch (ReflectiveOperationException | RuntimeException e) {
            failed("metadata", e);
            return InstanceLevels.Info.NONE;
        }
    }

    @Override
    public boolean wasDeleted(MinecraftServer server, ResourceKey<Level> level) {
        try {
            return (Boolean) wasDeleted.invoke(null, server, level);
        } catch (ReflectiveOperationException | RuntimeException e) {
            failed("wasDeleted", e);
            return false;
        }
    }

    @Override
    public List<ResourceKey<Level>> levels(MinecraftServer server) {
        try {
            List<ResourceKey<Level>> levels = new ArrayList<>();
            for (Object level : (List<?>) managedLevels.invoke(null, server)) {
                if (!info(levelMetadata.invoke(level)).equals(InstanceLevels.Info.NONE)) levels.add(key(levelKey.invoke(level)));
            }
            return levels;
        } catch (ReflectiveOperationException | RuntimeException e) {
            failed("managedLevels", e);
            return List.of();
        }
    }

    private InstanceLevels.Info info(Object levelMetadata) throws ReflectiveOperationException {
        Optional<?> from = (Optional<?>) origin.invoke(levelMetadata);
        return new InstanceLevels.Info(from.map(DynamicDimensionsBridge::key), (Boolean) isolated.invoke(levelMetadata));
    }

    // The library's listener: every method runs on the server thread, and one that throws is logged there.
    private void listen() throws ReflectiveOperationException {
        InvocationHandler handler = (proxy, method, args) -> {
            switch (method.getName()) {
                case "created" -> ServerHooks.levelChanged((MinecraftServer) args[0], key(levelKey.invoke(args[1])));
                case "metadataChanged" -> ServerHooks.levelChanged((MinecraftServer) args[0], key(args[1]));
                case "deleted" -> ServerHooks.levelDeleted((MinecraftServer) args[0], key(args[1]));
                case "equals" -> {
                    return proxy == args[0];
                }
                case "hashCode" -> {
                    return System.identityHashCode(proxy);
                }
                case "toString" -> {
                    return "MineQTT's level listener";
                }
                default -> {
                    // What a newer version tells in addition is left to its own default.
                    if (method.isDefault()) return InvocationHandler.invokeDefault(proxy, method, args);
                }
            }
            return null;
        };
        addListener.invoke(null, Proxy.newProxyInstance(listenerType.getClassLoader(), new Class<?>[]{listenerType}, handler));
    }

    @SuppressWarnings("unchecked")
    private static ResourceKey<Level> key(Object key) {
        return (ResourceKey<Level>) key;
    }

    private void failed(String call, Exception e) {
        if (failed) return;
        failed = true;
        Throwable cause = e instanceof InvocationTargetException target && target.getCause() != null ? target.getCause() : e;
        MineQTT.LOGGER.warn("Asking DynamicDimensions about a level failed ({}); its levels are treated like any other until it answers", call, cause);
    }
}
