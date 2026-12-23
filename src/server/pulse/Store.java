package pulse;

import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static pulse.Bundle.*;

final class Store {
    private static final byte[] DOMAIN = "PulsePatch/ledger/1".getBytes(UTF_8);
    record Slot(String hash, Map<String,String> baseline) {
        static final Slot EMPTY = new Slot("", Map.of());
        void write(DataOutputStream out) throws IOException { out.writeUTF(hash); writeRules(out,baseline); }
        static Slot readSlot(DataInputStream in) throws IOException { return new Slot(in.readUTF(),readRules(in)); }
    }
    // repair is replayed after a crash until a successful world save.
    record Ledger(long high, Slot active, Slot previous, Map<String,String> repair) {
        static final Ledger INITIAL = new Ledger(0, Slot.EMPTY, null, Map.of());
        Ledger withRepair(Map<String,String> values) { return new Ledger(high, active, previous, Map.copyOf(values)); }
    }
    record Candidate(Bundle bundle, byte[] bytes, String hash) {}
    final Path inbox, keys, archive, ledger;
    Store(Path config, Path world) throws IOException {
        keys = config.resolve("server");
        inbox = Files.createDirectories(config.resolve("inbox"));
        archive = Files.createDirectories(world.resolve("archive"));
        ledger = world.resolve("ledger.bin");
    }
    Candidate candidate(String name) throws Exception {
        check(name.matches("[a-zA-Z0-9_-]{1,64}"), "只填写补丁名，不带扩展名");
        byte[] blob = read(inbox.resolve(name + ".ppatch"), MAX);
        return new Candidate(unpack(keys,blob),blob,Release.hex(blob));
    }
    Bundle load(Slot slot) throws Exception {
        if (slot.hash().isEmpty()) return Bundle.EMPTY;
        check(slot.hash().matches("[a-f0-9]{64}"), "归档索引无效");
        byte[] blob = read(archive.resolve(slot.hash()+".ppatch"), MAX);
        check(Release.hex(blob).equals(slot.hash()), "补丁归档与索引不一致");
        return unpack(keys,blob);
    }
    void archive(Candidate c) throws IOException {
        atomic(archive.resolve(c.hash()+".ppatch"), c.bytes());
    }
    Ledger readLedger() throws Exception {
        if (Files.notExists(ledger)) {
            try (var files = Files.list(archive)) {
                check(files.noneMatch(p -> p.toString().endsWith(".ppatch")), "发现归档但缺少 ledger.bin，请先恢复备份");
            }
            return Ledger.INITIAL;
        }
        byte[] plain = open(read(ledger, 128 * 1024), keys.resolve("state.key"), DOMAIN);
        try (var in = new DataInputStream(new ByteArrayInputStream(plain))) {
            Ledger l = new Ledger(in.readLong(), Slot.readSlot(in), in.readBoolean() ? Slot.readSlot(in) : null, readRules(in));
            check(in.read() == -1 && l.high() >= 0, "状态无效");
            return l;
        }
    }
    void commit(Ledger l) throws Exception {
        var raw = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(raw)) {
            out.writeLong(l.high());
            l.active().write(out);
            out.writeBoolean(l.previous() != null);
            if (l.previous() != null) l.previous().write(out);
            writeRules(out,l.repair());
        }
        atomic(ledger, seal(raw.toByteArray(),keys.resolve("state.key"),DOMAIN));
    }
    private static void atomic(Path target, byte[] data) throws IOException {
        Path tmp = Files.createTempFile(target.getParent(), ".pulse-", ".tmp");
        try {
            try (var ch = FileChannel.open(tmp,StandardOpenOption.WRITE)) {
                var bytes = java.nio.ByteBuffer.wrap(data);
                while (bytes.hasRemaining()) ch.write(bytes);
                ch.force(true);
            }
            Files.move(tmp,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(tmp); }
    }
}
