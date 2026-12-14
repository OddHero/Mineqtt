package art.rehra.mineqtt.device;

import com.google.gson.JsonObject;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * What another mod says about the levels it creates at runtime: that a level is an instance of another one (a session of
 * an escape room is a copy of the room's studio), and that a level keeps its traffic to itself. MineQTT asks here and
 * knows no such mod itself; a bridge to one that is installed sets the {@link Source} at mod init. Without one, no level
 * is an instance or isolated.
 * <p>
 * In an isolated level every Raw Link channel resolves under the level's {@link #scope scope} ({@link RawTopics}), so
 * copies of a level never switch each other's devices. The devices of an instance are named after it, stay out of Home
 * Assistant and go with their level when it is deleted ({@code DeviceRuntime.levelDeleted}).
 */
public final class InstanceLevels {
    private static final Source NONE = new Source() {
    };
    private static volatile Source source = NONE;

    private InstanceLevels() {
    }

    /**
     * What is known about a level.
     *
     * @param origin   the level this one is an instance of; empty for a level that is none
     * @param isolated whether the level keeps its traffic to itself
     */
    public record Info(Optional<ResourceKey<Level>> origin, boolean isolated) {
        public static final Info NONE = new Info(Optional.empty(), false);

        public Info {
            Objects.requireNonNull(origin, "origin");
        }
    }

    /** A mod that creates levels at runtime, as its bridge reports them. Every call is on the server thread. */
    public interface Source {
        /** What is known about a level; {@link Info#NONE} for a level the mod does not manage. */
        default Info info(MinecraftServer server, ResourceKey<Level> level) {
            return Info.NONE;
        }

        /**
         * Whether the mod deleted a level for good. False for a level that is merely unloaded and for one it never
         * managed: only a level known to be gone may lose its devices.
         */
        default boolean wasDeleted(MinecraftServer server, ResourceKey<Level> level) {
            return false;
        }

        /** The levels the mod has something to say about, loaded or not. */
        default List<ResourceKey<Level>> levels(MinecraftServer server) {
            return List.of();
        }
    }

    /** Sets the mod to ask, at mod init; null for none. */
    public static void setSource(@Nullable Source source) {
        InstanceLevels.source = source == null ? NONE : source;
    }

    public static Info info(MinecraftServer server, ResourceKey<Level> level) {
        return source.info(server, level);
    }

    public static boolean wasDeleted(MinecraftServer server, ResourceKey<Level> level) {
        return source.wasDeleted(server, level);
    }

    public static List<ResourceKey<Level>> levels(MinecraftServer server) {
        return source.levels(server);
    }

    /** A level's name for people, from its key's path: {@code escapeworlds:session/12} is {@code session 12}. */
    public static String label(ResourceKey<Level> level) {
        return level.identifier().getPath().replace('/', ' ').replace('_', ' ').strip();
    }

    /**
     * The name of a device copied into an instance: its original's name with the instance's label, {@code Door} in
     * {@code escapeworlds:session/12} is {@code Door [session 12]}. A name that carries the label already keeps it once.
     */
    public static String copyName(String name, ResourceKey<Level> instance) {
        String suffix = " [" + label(instance) + "]";
        return name.endsWith(suffix) ? name : name + suffix;
    }

    /**
     * What the bridge tells about a level, retained under {@code <base>/<bridgeId>/instances/<scope>}: its key and label,
     * the level it is an instance of, and where its Raw Links live when it keeps them to itself, so a flow can follow
     * every session of a room.
     */
    public static JsonObject describe(ResourceKey<Level> level, Info info) {
        JsonObject json = new JsonObject();
        json.addProperty("level", level.identifier().toString());
        json.addProperty("label", label(level));
        info.origin().ifPresent(origin -> json.addProperty("origin", origin.identifier().toString()));
        json.addProperty("isolated", info.isolated());
        if (info.isolated()) json.addProperty("raw", RawTopics.shared(RawTopics.INSTANCES + "/" + scope(level)));
        return json;
    }

    /**
     * The scope the Raw Links of a level's devices resolve into ({@link RawTopics#resolve}): the level's own for an
     * isolated level, null for any other.
     */
    public static @Nullable String rawScope(MinecraftServer server, ResourceKey<Level> level) {
        return info(server, level).isolated() ? scope(level) : null;
    }

    /**
     * A level's scope in topics: its key as topic levels, {@code escapeworlds:session/12} is
     * {@code escapeworlds/session/12}. A level key holds no MQTT wildcard.
     */
    public static String scope(ResourceKey<Level> level) {
        return level.identifier().getNamespace() + "/" + level.identifier().getPath();
    }
}
