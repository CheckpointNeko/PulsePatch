package pulse;

import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.*;
import javax.crypto.*;
import net.fabricmc.fabric.api.event.lifecycle.v1.*;
import net.fabricmc.fabric.api.networking.v1.*;
import net.fabricmc.loader.api.*;
import net.fabricmc.loader.api.metadata.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.level.ServerPlayer;
import pulse.config.TransferSettings;
import static pulse.PulseServer.LOG;
import static pulse.ModWire.*;
import static pulse.Distribution.*;

final class ModService {
    private final Path dir = FabricLoader.getInstance().getConfigDir().resolve("pulsepatch");
    record FileItem(Item item,Path path) {}
    private final LoginHost login = new LoginHost();
    private Map<String,FileItem> offers = Map.of();
    private Listing catalog = new Listing(List.of(), NONE);
    private PrivateKey exchange;
    private boolean enabled;
    private final Map<ServerGamePacketListenerImpl,Stream> active = new LinkedHashMap<>();
    private final Map<ServerGamePacketListenerImpl,Long> rate = new HashMap<>();

    void init() {
        ModWire.register();
        login.init();
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            try { rebuild(); } catch (Exception e) { LOG.error("PulsePatch listing disabled",e); }
        });
        ServerPlayConnectionEvents.JOIN.register((h,s,server) -> list(h.player));
        ServerPlayConnectionEvents.DISCONNECT.register((h,server) -> { close(h); rate.remove(h); });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> { List.copyOf(active.keySet()).forEach(this::close); rate.clear(); });
        ServerPlayNetworking.registerGlobalReceiver(Pull.TYPE,(request,ctx) -> start(ctx.player(),request));
        ServerPlayNetworking.registerGlobalReceiver(Ack.TYPE,(ack,ctx) -> {
            var conn=ctx.player().connection;
            var stream=active.get(conn);
            if (stream == null || stream.token!=ack.token()) return;
            if (ack.next()<0) close(conn);
            else if (stream.next == ack.next() && stream.next == stream.limit) stream.limit+=WINDOW;
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            for (var conn : List.copyOf(active.keySet())) {
                Stream stream=active.get(conn);
                try {
                    if (!conn.isAcceptingMessages() || !stream.pump(conn.player)) close(conn);
                } catch (Exception e) {
                    close(conn);
                    fail(conn.player,stream.token);
                    LOG.warn("PulsePatch transfer interrupted",e);
                }
            }
        });
    }
    String refresh(MinecraftServer server) throws Exception {
        rebuild();
        server.getPlayerList().getPlayers().forEach(this::list);
        return enabled?"加密传输已启用，清单共 "+catalog.items().size()+" 项，进服时可下载 "+login.count()+" 项"
                :"模组加密传输已关闭，已停止分发模组。";
    }
    private void list(ServerPlayer player) {
        if (ServerPlayNetworking.canSend(player,Listing.TYPE)) ServerPlayNetworking.send(player,catalog);
    }

    private void stopStreams() {
        for(var conn:List.copyOf(active.keySet())){
            long token=active.get(conn).token;
            close(conn);
            fail(conn.player,token);
        }
    }

    private void rebuild() throws Exception {
        var settings=TransferSettings.load(dir,warning->LOG.warn("{}",warning));
        LoginHost.upload.configure(settings.uploadKiBps);
        LOG.info("PulsePatch uploadLimitKiBps={} (shared, 0=unlimited)",settings.uploadKiBps);
        if(!settings.transfer){
            // Publish an empty snapshot before doing any scanning. Existing login sessions
            // invalidate their snapshot, queued PLAY requests cannot start new streams.
            enabled=false;
            catalog=new Listing(List.of(),NONE);
            offers=Map.of();
            exchange=null;
            login.publish(catalog,offers,null,catalog,offers,NONE,NONE);
            stopStreams();
            LOG.info("PulsePatch encryptedModTransfer=false | mod distribution paused");
            return;
        }
        Files.createDirectories(dir.resolve("signatures"));
        Path config = dir.resolve("required-mods.txt");
        if (Files.notExists(config)) Files.writeString(config,"""
            # * 自动分发 mods 目录内的顶层通用模组。也可删掉星号，每行填写一个模组 ID。
            # 在 ID 前加减号可排除该项，例如 -example
            *
            """, StandardOpenOption.CREATE_NEW);
        Map<String,ModContainer> available = new TreeMap<>();
        for (ModContainer mod : FabricLoader.getInstance().getAllMods()) {
            var m = mod.getMetadata();
            if (m.getEnvironment()!=ModEnvironment.UNIVERSAL || mod.getContainingMod().isPresent() ||
                Set.of("fabricloader","java","minecraft","pulsepatch").contains(m.getId())) continue;
            available.put(m.getId(),mod);
        }
        Set<String> ids = new TreeSet<>(), exclude = new HashSet<>();
        for (String line : Files.readAllLines(config)) {
            String value = line.split("#",2)[0].strip();
            if (value.isEmpty()) continue;
            if (value.equals("*")) ids.addAll(available.keySet());
            else if (value.startsWith("-")) exclude.add(value.substring(1));
            else if (available.containsKey(value)) ids.add(value);
            else throw new IOException("不是已加载的顶层通用模组 "+value);
        }
        ids.removeAll(exclude);
        if (ids.size()>1024) throw new IOException("模组清单超过 1024 项");
        Path keys=dir.resolve("server");
        byte[] cert = NONE;
        PrivateKey privateKey = null;
        PublicKey pin = null;
        if (Files.exists(keys.resolve("transfer.cert"))) {
            pin=Release.verifier(keys.resolve("verify.der"));
            cert=Bundle.read(keys.resolve("transfer.cert"),160);
            authenticate(pin,cert);
            privateKey=KeyFactory.getInstance("X25519").generatePrivate(new PKCS8EncodedKeySpec(Bundle.read(keys.resolve("transfer.pk8"),256)));
        }
        KeyPair online = privateKey!=null && !offlineOnly()
                ? KeyPairGenerator.getInstance("Ed25519").generateKeyPair() : null;
        Path mods = FabricLoader.getInstance().getGameDir().resolve("mods").toAbsolutePath().normalize();
        List<Item> items = new ArrayList<>();
        List<Item> autoItems = new ArrayList<>();
        Map<String,FileItem> autoFiles = new TreeMap<>();
        Map<String,FileItem> allowed = new TreeMap<>();
        List<String> report = new ArrayList<>(List.of("# id | version | file | distribution"));
        for (String id : ids) {
            ModContainer mod=available.get(id);
            String version=mod.getMetadata().getVersion().getFriendlyString();
            Item item=Item.listed(id,version);
            var origin=mod.getOrigin();
            Path path = origin.getKind()==ModOrigin.Kind.PATH && origin.getPaths().size()==1 ? origin.getPaths().getFirst() : null;
            Path sig=dir.resolve("signatures").resolve(id+".sig");
            boolean manual = !Files.notExists(sig,LinkOption.NOFOLLOW_LINKS);
            Item offered=item;
            if (manual || online!=null) {
                try {
                    if (path==null || !Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS) ||
                        !path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar") ||
                        Files.size(path)<1 || Files.size(path)>MAX_JAR) throw new IOException("无可分发文件或体积超限");
                    if (!manual && (!Files.isDirectory(mods,LinkOption.NOFOLLOW_LINKS) ||
                            !Files.isSameFile(mods,path.toAbsolutePath().normalize().getParent())))
                        throw new IOException("仅自动分发 mods 根目录文件");
                    int size=Math.toIntExact(Files.size(path));
                    String hash=digest(path);
                    // An explicit offline signature remains a constraint. Never bypass a stale or bad signature.
                    if (manual) {
                        var signed = new Item(id,version,size,hash,Bundle.read(sig,64));
                        if (!signed.approved(pin)) throw new SignatureException("签名或公钥不匹配");
                        allowed.put(id,new FileItem(signed,path));
                        item=signed;
                    }
                    if (online!=null) {
                        Item descriptor=new Item(id,version,size,hash,new byte[64]);
                        offered=new Item(id,version,size,hash,sign(online.getPrivate(),descriptor.message()));
                        autoFiles.put(id,new FileItem(offered,path));
                    }
                } catch (Exception e) { LOG.warn("PulsePatch list only for {} | {}",id,e.toString()); }
            }
            items.add(item);
            autoItems.add(offered);
            report.add(id+" | "+version+" | "+(path==null ? "-" : path.getFileName())+" | "+
                (item.size()>0 ? "signed" : offered.size()>0 ? "auto" : "list only"));
        }
        Files.write(dir.resolve("mod-report.txt"),report);
        stopStreams();
        catalog=new Listing(List.copyOf(items),cert);
        offers=Map.copyOf(allowed);
        exchange=privateKey;
        login.publish(catalog,offers,exchange,new Listing(List.copyOf(autoItems),cert),Map.copyOf(autoFiles),
                online==null ? NONE : online.getPublic().getEncoded(),settings.requireKey||pin==null?NONE:pin.getEncoded());
        if(pin!=null)LOG.info("PulsePatch requirePreinstalledKey={} | SHA-256 {}",settings.requireKey,Release.hex(pin.getEncoded()));
        enabled=true;
        LOG.info("PulsePatch mod list={} login={} offlineSigned={} encryptedModTransfer=true",items.size(),login.count(),offers.size());
    }

    private void start(ServerPlayer player,Pull req) {
        var c=player.connection;
        if (!ServerPlayNetworking.canSend(player,Chunk.TYPE)) return;
        long now=System.nanoTime();
        if (rate.containsKey(c) && now-rate.get(c)<150_000_000L) return;
        rate.put(c,now);
        FileItem offer=offers.get(req.id());
        if (offer==null || exchange==null || active.size()>=8 || active.containsKey(c)) {
            fail(player,req.token()); return;
        }
        try { active.put(c,new Stream(req,offer,exchange)); }
        catch (Exception ignored) { fail(player,req.token()); }
    }
    private void fail(ServerPlayer player,long token) {
        if (player.connection.isAcceptingMessages()) ServerPlayNetworking.send(player,new Chunk(token,-1,NONE,NONE));
    }
    private void close(ServerGamePacketListenerImpl c) {
        Stream s=active.remove(c);
        if (s!=null) try {s.in.close();} catch (IOException ignored) {}
    }
    private static final class Stream {
        final long token;
        final byte[] salt=Distribution.salt();
        final SecretKey key;
        final InputStream in;
        int remaining, next, limit=WINDOW, waiting;
        long due;
        boolean reserved;
        Stream(Pull req,FileItem offer,PrivateKey exchange) throws Exception {
            token=req.token();
            key=Distribution.key(exchange,decode(req.pub()),salt,offer.item());
            remaining=offer.item().size();
            in=Files.newInputStream(offer.path(),LinkOption.NOFOLLOW_LINKS);
        }
        boolean pump(ServerPlayer p) throws Exception {
            if (next>=limit) return ++waiting < 400;
            waiting=0;
            for (int j=0;j<2 && remaining>0 && next<limit;j++) {
                int length=Math.min(remaining,BLOCK);
                if(!reserved){due=LoginHost.upload.reserve(length);reserved=true;}
                if(System.nanoTime()-due<0)return true;
                reserved=false;
                byte[] plain=in.readNBytes(length);
                if (plain.length!=length) throw new EOFException();
                byte[] sealed=block(Cipher.ENCRYPT_MODE,key,next,plain);
                ServerPlayNetworking.send(p,new Chunk(token,next,next==0 ? salt : NONE,sealed));
                remaining-=plain.length;
                next++;
            }
            return remaining>0;
        }
    }
}
