package art.rehra.mineqtt.device;

import art.rehra.mineqtt.flow.core.Endpoint;
import art.rehra.mineqtt.flow.core.Mapping;
import art.rehra.mineqtt.flow.core.Scope;
import art.rehra.mineqtt.flow.core.Wire;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.Level;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The wires a device's block carries so copies keep them ({@link WireMirror}), run by Gradle's verifyWireMirror task:
 * which wires are mirrored and with what offset, the NBT form, where a copy looks for its peer and whom it accepts there,
 * the wire it lands, merging pending entries, the record's {@code origin} and that the v1 keys still read flat.
 */
public final class WireMirrorCheck {
    private static final UUID LEVER = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    private static final UUID LAMP = UUID.fromString("00000000-0000-0000-0000-0000000000a2");
    private static final UUID HUB = UUID.fromString("00000000-0000-0000-0000-0000000000a3");
    private static final UUID STEVE = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID GROUP = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
    // Set after the bootstrap, which Level's class needs.
    private static GlobalPos LEVER_POS;
    private static GlobalPos LAMP_POS;
    private static GlobalPos HUB_POS;

    public static void main(String[] args) {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        LEVER_POS = GlobalPos.of(Level.OVERWORLD, new BlockPos(10, 64, 10));
        LAMP_POS = GlobalPos.of(Level.OVERWORLD, new BlockPos(12, 65, 7));
        HUB_POS = GlobalPos.of(Level.NETHER, new BlockPos(0, 64, 0));
        mirroredWires();
        nbtForm();
        landing();
        merging();
        recordOrigin();
        System.out.println("Wire mirror checks passed.");
    }

    private static Map<UUID, GlobalPos> positions() {
        return Map.of(LEVER, LEVER_POS, LAMP, LAMP_POS, HUB, HUB_POS);
    }

    private static Wire wire(UUID from, String fromPort, Endpoint to, Mapping mapping, Scope scope, boolean enabled) {
        return new Wire(UUID.randomUUID(), new Endpoint.PortRef(from, fromPort), to, mapping, scope, STEVE, enabled);
    }

    private static void mirroredWires() {
        List<Wire> wires = List.of(
                wire(LEVER, "powered", new Endpoint.PortRef(LAMP, "state"), Mapping.INVERT, Scope.WIRELESS, false),
                wire(LEVER, "powered", new Endpoint.PortRef(HUB, "state"), Mapping.FOLLOW, Scope.WIRELESS, true),
                wire(LEVER, "powered", new Endpoint.GroupPortRef(GROUP, "state"), Mapping.FOLLOW, Scope.WIRELESS, true),
                wire(LEVER, "powered", new Endpoint.PortRef(LAMP, "state"), Mapping.FOLLOW, Scope.TWIN, true),
                wire(LEVER, "powered", new Endpoint.PortRef(LEVER, "state"), Mapping.FOLLOW, Scope.WIRELESS, true),
                wire(LAMP, "state", new Endpoint.PortRef(LEVER, "state"), Mapping.FOLLOW, Scope.WIRELESS, true));
        List<WireMirror.Entry> entries = WireMirror.of(wires, LEVER, LEVER_POS, positions()::get);
        check(entries.size() == 2, "Only port wires out of the device to another device are mirrored (no group, twin, self or incoming): " + entries);
        WireMirror.Entry lamp = entries.get(0);
        check(lamp.from().equals("powered") && lamp.peer().equals(LAMP) && lamp.peerPort().equals("state") && lamp.mapping() == Mapping.INVERT
                && lamp.owner().equals(STEVE) && !lamp.enabled() && !lamp.pending(), "The wire's ends, mapping, owner and enabled flag: " + lamp);
        check(lamp.offset().equals(Optional.of(new BlockPos(2, 1, -3))) && !lamp.notCopied(), "A peer in the same level is kept by offset: " + lamp);
        WireMirror.Entry hub = entries.get(1);
        check(hub.offset().isEmpty() && hub.notCopied(), "A peer in another level has no offset and is never copied: " + hub);
        check(WireMirror.wanted(hub, LEVER_POS).isEmpty(), "A wire to another level wants no position");
        List<WireMirror.Entry> unknown = WireMirror.of(wires.subList(0, 1), LEVER, LEVER_POS, id -> null);
        check(unknown.size() == 1 && unknown.get(0).notCopied(), "An unregistered peer has no offset either");
        check(lamp.describe("kitchen_lamp").equals("powered -> kitchen_lamp.state (invert)"), "The info line: " + lamp.describe("kitchen_lamp"));
    }

    private static void nbtForm() {
        WireMirror.Entry entry = new WireMirror.Entry("powered", LAMP, "state", Mapping.INVERT, STEVE, false, Optional.of(new BlockPos(2, 1, -3)), true);
        Tag tag = WireMirror.Entry.CODEC.encodeStart(NbtOps.INSTANCE, entry).getOrThrow();
        check(WireMirror.Entry.CODEC.parse(NbtOps.INSTANCE, tag).getOrThrow().equals(entry), "An entry reads back as written: " + tag);
        WireMirror.Entry plain = new WireMirror.Entry("powered", LAMP, "state", Mapping.FOLLOW, STEVE, true, Optional.empty(), false);
        CompoundTag plainTag = (CompoundTag) WireMirror.Entry.CODEC.encodeStart(NbtOps.INSTANCE, plain).getOrThrow();
        check(!plainTag.contains("enabled") && !plainTag.contains("pending") && !plainTag.contains("offset"),
                "Defaults are left out of the block's NBT: " + plainTag);
        check(WireMirror.Entry.CODEC.parse(NbtOps.INSTANCE, plainTag).getOrThrow().equals(plain), "And read back as defaults");
    }

    private static void landing() {
        WireMirror.Entry entry = WireMirror.of(List.of(wire(LEVER, "powered", new Endpoint.PortRef(LAMP, "state"), Mapping.INVERT, Scope.WIRELESS, false)),
                LEVER, LEVER_POS, positions()::get).get(0);
        // A copy of the lever in a session level, 1000 blocks away from where the studio's stood.
        GlobalPos copy = GlobalPos.of(Level.END, new BlockPos(1010, 64, -990));
        check(WireMirror.wanted(entry, copy).equals(Optional.of(GlobalPos.of(Level.END, new BlockPos(1012, 65, -993)))),
                "The copy looks for its peer at the same offset in its own level: " + WireMirror.wanted(entry, copy));
        UUID lampCopy = UUID.randomUUID();
        check(WireMirror.answers(entry, lampCopy, LAMP), "A copy of the peer answers");
        check(WireMirror.answers(entry, LAMP, null), "The peer itself answers (an imported room, a lost registry)");
        check(!WireMirror.answers(entry, lampCopy, null), "Another device at that spot does not");
        check(!WireMirror.answers(entry, lampCopy, HUB), "Nor a copy of another device");
        UUID leverCopy = UUID.randomUUID();
        UUID wireId = UUID.randomUUID();
        Wire landed = WireMirror.land(entry, leverCopy, lampCopy, wireId);
        check(landed.id().equals(wireId) && landed.from().equals(new Endpoint.PortRef(leverCopy, "powered"))
                && landed.to().equals(new Endpoint.PortRef(lampCopy, "state")) && landed.mapping() == Mapping.INVERT
                && landed.scope() == Scope.WIRELESS && landed.owner().equals(STEVE) && !landed.enabled(),
                "The landed wire joins the copies with the mirrored mapping, owner and enabled flag: " + landed);
        // The landed wire, mirrored again from the copy's own registry entries, is the entry it came from.
        List<WireMirror.Entry> again = WireMirror.of(List.of(landed), leverCopy, copy,
                Map.of(lampCopy, GlobalPos.of(Level.END, new BlockPos(1012, 65, -993)))::get);
        check(again.size() == 1 && again.get(0).offset().equals(entry.offset()) && again.get(0).peer().equals(lampCopy),
                "A copy's mirror names its own peer at the same offset, so a copy of the copy works too: " + again);
    }

    private static void merging() {
        WireMirror.Entry landed = new WireMirror.Entry("powered", LAMP, "state", Mapping.FOLLOW, STEVE, true, Optional.of(new BlockPos(1, 0, 0)), false);
        WireMirror.Entry waiting = new WireMirror.Entry("powered", HUB, "state", Mapping.FOLLOW, STEVE, true, Optional.of(new BlockPos(0, 0, 5)), false);
        List<WireMirror.Entry> merged = WireMirror.merge(List.of(landed), List.of(waiting, waiting, landed.asPending()));
        check(merged.size() == 3 && merged.get(0).equals(landed) && merged.get(1).equals(waiting.asPending()) && merged.get(2).equals(landed.asPending()),
                "The registry's wires come first, then each waiting wire once, marked pending: " + merged);
        check(waiting.asPending().pending() && waiting.asPending().asPending().equals(waiting.asPending()), "asPending is idempotent");
        check(WireMirror.merge(List.of(), List.of()).isEmpty(), "No wires, no mirror");
    }

    private static void recordOrigin() {
        DeviceRecord record = new DeviceRecord(LAMP, Identifier.fromNamespaceAndPath("mineqtt", "smart_lamp"), LAMP_POS, "Lamp", "lamp");
        CompoundTag plain = (CompoundTag) DeviceRecord.CODEC.encodeStart(NbtOps.INSTANCE, record).getOrThrow();
        check(!plain.contains("origin"), "A device that is no copy writes no origin: " + plain);
        record.setOrigin(HUB);
        record.setLegacyUniqueId("mineqtt_lamp_1");
        record.setLegacyTopic("home/lamp");
        CompoundTag tag = (CompoundTag) DeviceRecord.CODEC.encodeStart(NbtOps.INSTANCE, record).getOrThrow();
        check(tag.contains("origin") && tag.contains("legacyUniqueId") && tag.contains("legacyTopic"),
                "origin is written, and the v1 keys stay flat keys of the record: " + tag);
        DeviceRecord read = DeviceRecord.CODEC.parse(NbtOps.INSTANCE, tag).getOrThrow();
        check(HUB.equals(read.origin()) && "mineqtt_lamp_1".equals(read.legacyUniqueId()) && "home/lamp".equals(read.legacyTopic()),
                "And read back: origin " + read.origin() + ", legacy " + read.legacyUniqueId() + " / " + read.legacyTopic());
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
