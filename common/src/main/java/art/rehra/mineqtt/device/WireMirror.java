package art.rehra.mineqtt.device;

import art.rehra.mineqtt.flow.core.Endpoint;
import art.rehra.mineqtt.flow.core.Mapping;
import art.rehra.mineqtt.flow.core.Scope;
import art.rehra.mineqtt.flow.core.Wire;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.UUIDUtil;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/**
 * The wires a device is the source of, as its block keeps them ({@link DeviceLink#wireMirror()}), so a copy of the block
 * carries them: a session level copied from a room snapshot, a test run, a snapshot restore, a room import, a chunk
 * template, {@code /clone}. The registry stays the source of truth for the device itself; the mirror is rewritten from
 * it whenever the device's wires change while its block is loaded, and at every attach. Pure, Minecraft types only as
 * values.
 * <p>
 * A mirrored wire names its peer by id and by where the peer stood relative to the source ({@link Entry#offset}).
 * When a copy (or a block the registry never saw) attaches, each mirrored wire is re-made to the device that stands at
 * the same offset in the same level and is that peer or a copy of it ({@link #answers}). Copies therefore wire to each
 * other, never to the originals, and a copy shaped like the snapshot it came from behaves like it, whatever the studio
 * was rewired to since. A wire whose peer stood in another level, or whose peer's copy has not attached yet, stays in
 * the mirror as {@linkplain Entry#pending pending}; it lands when that copy attaches, and one to another level never
 * does ("not copied").
 *
 * @see DeviceRuntime
 */
public final class WireMirror {
    /**
     * One mirrored wire.
     *
     * @param from     the source's out-port
     * @param peer     the target device's id where the wire was made (the original's, in a copy that has not landed it)
     * @param peerPort the target's in-port
     * @param offset   where the target stood relative to the source; empty when it stood in another level
     * @param pending  whether the wire is not in the registry (yet): a copy's wire waiting for its peer's copy
     */
    public record Entry(String from, UUID peer, String peerPort, Mapping mapping, UUID owner, boolean enabled, Optional<BlockPos> offset,
                        boolean pending) {
        public static final Codec<Entry> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.STRING.fieldOf("from").forGetter(Entry::from),
                UUIDUtil.CODEC.fieldOf("peer").forGetter(Entry::peer),
                Codec.STRING.fieldOf("peerPort").forGetter(Entry::peerPort),
                WireCodecs.MAPPING.fieldOf("mapping").forGetter(Entry::mapping),
                UUIDUtil.CODEC.fieldOf("owner").forGetter(Entry::owner),
                Codec.BOOL.optionalFieldOf("enabled", true).forGetter(Entry::enabled),
                BlockPos.CODEC.optionalFieldOf("offset").forGetter(Entry::offset),
                Codec.BOOL.optionalFieldOf("pending", false).forGetter(Entry::pending)
        ).apply(instance, Entry::new));

        public Entry asPending() {
            return pending ? this : new Entry(from, peer, peerPort, mapping, owner, enabled, offset, true);
        }

        /** Whether the wire can never land: its peer stood in another level. */
        public boolean notCopied() {
            return offset.isEmpty();
        }

        /** {@code powered -> <peer>.state (follow)}, with the peer as given. */
        public String describe(String peerName) {
            return from + " -> " + peerName + "." + peerPort + " (" + mapping.name().toLowerCase(Locale.ROOT) + ")";
        }
    }

    private WireMirror() {
    }

    /**
     * The mirror of the registry's wires that leave device {@code source} at {@code sourcePos}: wires from one of its ports
     * to a port of another device. A wire into a group, or one derived from a binding, is not mirrored: a group is not
     * copied with a block, and a binding is the device's own.
     *
     * @param posOf where a device stands; null when it is not registered
     */
    public static List<Entry> of(Collection<Wire> wires, UUID source, GlobalPos sourcePos, Function<UUID, @Nullable GlobalPos> posOf) {
        List<Entry> entries = new ArrayList<>();
        for (Wire wire : wires) {
            if (wire.scope() == Scope.TWIN || !(wire.from() instanceof Endpoint.PortRef from) || !from.node().equals(source)) continue;
            if (!(wire.to() instanceof Endpoint.PortRef to) || to.node().equals(source)) continue;
            GlobalPos peerPos = posOf.apply(to.node());
            Optional<BlockPos> offset = peerPos != null && peerPos.dimension().equals(sourcePos.dimension())
                    ? Optional.of(peerPos.pos().subtract(sourcePos.pos())) : Optional.empty();
            entries.add(new Entry(from.port(), to.node(), to.port(), wire.mapping(), wire.owner(), wire.enabled(), offset, false));
        }
        return entries;
    }

    /** Where a mirrored wire's peer stands for a source at {@code source}: the same level, at the same offset. */
    public static Optional<GlobalPos> wanted(Entry entry, GlobalPos source) {
        return entry.offset().map(offset -> GlobalPos.of(source.dimension(), source.pos().offset(offset)));
    }

    /**
     * Whether the device found where a mirrored wire's peer should stand is that peer: the peer itself (a block the
     * registry had not seen, such as an imported room) or a copy of it.
     *
     * @param origin the id the found device was copied from; null for one that is no copy
     */
    public static boolean answers(Entry entry, UUID id, @Nullable UUID origin) {
        return entry.peer().equals(id) || entry.peer().equals(origin);
    }

    /** The wire a mirrored wire lands as, from device {@code source} to device {@code peer}, with a new id. */
    public static Wire land(Entry entry, UUID source, UUID peer, UUID wireId) {
        return new Wire(wireId, new Endpoint.PortRef(source, entry.from()), new Endpoint.PortRef(peer, entry.peerPort()), entry.mapping(),
                Scope.WIRELESS, entry.owner(), entry.enabled());
    }

    /** The registry's wires, then the pending ones still waiting, without a pending wire that equals a landed one. */
    public static List<Entry> merge(List<Entry> landed, Collection<Entry> pending) {
        List<Entry> entries = new ArrayList<>(landed);
        for (Entry entry : pending) {
            Entry waiting = entry.asPending();
            if (!entries.contains(waiting)) entries.add(waiting);
        }
        return List.copyOf(entries);
    }
}
