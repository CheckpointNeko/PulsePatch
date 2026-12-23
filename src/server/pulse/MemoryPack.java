package pulse;

import java.io.*;
import java.util.*;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.*;
import net.minecraft.server.packs.repository.*;
import net.minecraft.server.packs.resources.IoSupplier;
import static java.nio.charset.StandardCharsets.UTF_8;

public final class MemoryPack extends AbstractPackResources {
    public static final String ID = "pulsepatch:live";
    private static final byte[] META = """
        {"pack":{"description":"PulsePatch 26.1.2","min_format":[101,1],"max_format":[101,1]}}
        """.getBytes(UTF_8);
    private static volatile Mount mounted;
    private record Mount(PackRepository owner, Pack pack) {}
    private final Map<String,byte[]> files;
    private final Set<String> namespaces;

    private MemoryPack(PackLocationInfo location, Map<String,byte[]> data) {
        super(location);
        files = data;
        Set<String> names = new TreeSet<>();
        for (String path : files.keySet()) names.add(path.split("/",3)[1]);
        namespaces = Set.copyOf(names);
    }

    static void mount(PackRepository owner, Bundle bundle) {
        Map<String,byte[]> files = bundle.files();
        if (files.isEmpty()) { mounted = null; return; }
        PackLocationInfo info = new PackLocationInfo(ID, Component.literal("PulsePatch v" + bundle.release().revision()),
                PackSource.SERVER, Optional.empty());
        Pack pack = Pack.readMetaAndCreate(info, new Pack.ResourcesSupplier() {
            public PackResources openPrimary(PackLocationInfo l) { return new MemoryPack(l, files); }
            public PackResources openFull(PackLocationInfo l, Pack.Metadata m) { return openPrimary(l); }
        }, PackType.SERVER_DATA, new PackSelectionConfig(true, Pack.Position.TOP, true));
        if (pack == null || !pack.getCompatibility().isCompatible()) throw new IllegalStateException("数据包元数据不兼容");
        mounted = new Mount(owner, pack);
    }

    public static Pack forRepository(Object owner) {
        Mount m = mounted;
        return m != null && m.owner() == owner ? m.pack() : null;
    }

    @Override public IoSupplier<InputStream> getRootResource(String... parts) {
        return parts.length == 1 && parts[0].equals("pack.mcmeta") ? () -> new ByteArrayInputStream(META) : null;
    }
    @Override public IoSupplier<InputStream> getResource(PackType type, Identifier id) {
        if (type != PackType.SERVER_DATA) return null;
        byte[] data = files.get("data/" + id.getNamespace() + "/" + id.getPath());
        return data == null ? null : () -> new ByteArrayInputStream(data);
    }
    @Override public void listResources(PackType type, String namespace, String dir, ResourceOutput output) {
        if (type != PackType.SERVER_DATA) return;
        String base = "data/" + namespace + "/", prefix = base + (dir.isEmpty() ? "" : dir + "/");
        files.forEach((name, data) -> {
            if (name.startsWith(prefix)) output.accept(Identifier.fromNamespaceAndPath(namespace, name.substring(base.length())),
                    () -> new ByteArrayInputStream(data));
        });
    }
    @Override public Set<String> getNamespaces(PackType type) { return type == PackType.SERVER_DATA ? namespaces : Set.of(); }
    @Override public void close() {}
}
