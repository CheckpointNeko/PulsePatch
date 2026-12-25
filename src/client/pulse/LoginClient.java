package pulse;

import com.google.gson.JsonParser;
import io.netty.buffer.Unpooled;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import net.fabricmc.fabric.api.client.networking.v1.*;
import net.fabricmc.loader.api.*;
import net.fabricmc.loader.api.metadata.ModOrigin;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientHandshakePacketListenerImpl;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import org.slf4j.*;
import pulse.mixin.LoginAccess;
import pulse.review.Consent;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.charset.StandardCharsets.UTF_8;
import static pulse.AfterExit.*;
import static pulse.Distribution.*;
import static pulse.Handshake.*;

/** Negotiated while Minecraft still displays ConnectScreen, before vanilla configuration. */
final class LoginClient {
    private static final Logger LOG=LoggerFactory.getLogger("PulsePatch");
    private final FabricLoader loader=FabricLoader.getInstance();
    private final PublicKey configured;
    private final Consent enrollment=new Consent(Consent.NAMED);
    private final Consent consent=new Consent(Consent.NAMED);
    private final Map<ClientHandshakePacketListenerImpl,Attempt> sessions=new ConcurrentHashMap<>();
    private final ExecutorService io=Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("PulsePatch download").factory());
    private boolean pending;
    private volatile List<Change> completed;
    LoginClient(PublicKey pin){this.configured=pin;}

    void init() {
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(mc->{
            var ready=completed;
            if(ready!=null && mc.screen instanceof net.minecraft.client.gui.screens.DisconnectedScreen) {
                completed=null;
                mc.setScreen(new UpdateScreen(ready));
            }
        });
        ClientLoginConnectionEvents.DISCONNECT.register((handler,mc)->{
            Attempt a=sessions.remove(handler);
            if(a!=null){a.cancelled=true;io.submit(a::discard);}
        });
        ClientLoginNetworking.registerGlobalReceiver(CHANNEL,(mc,handler,buf,listeners)->{
            byte[] copied=new byte[buf.readableBytes()];
            buf.readBytes(copied);
            Attempt a=sessions.computeIfAbsent(handler,Attempt::new);
            return CompletableFuture.supplyAsync(()->{
                var wire=new FriendlyByteBuf(Unpooled.wrappedBuffer(copied));
                try {return a.receive(wire);}
                catch(Exception e){
                    LOG.warn("PulsePatch pre-join check failed",e);
                    a.discard();
                    String reason=Objects.toString(e.getMessage(),"核对失败");
                    a.disconnect("更新中止，原模组未改动。\n"+reason.substring(0,Math.min(reason.length(),180)));
                    return packet(STOP);
                } finally {wire.release();}
            },io);
        });
    }

    private final class Attempt {
        final ClientHandshakePacketListenerImpl handler;
        final LoginAccess access;
        final String batch=UUID.randomUUID().toString();
        final List<Change> changes=new ArrayList<>();
        final Path home=loader.getGameDir().toAbsolutePath().normalize();
        Path stage,partial;
        volatile boolean cancelled;
        boolean greeted,listed,committed;
        Transport transport;
        PublicKey pin=configured,catalogSigner=pin;
        String trustId="";
        boolean enrolling;
        byte[] serverCertificate=NONE;
        final boolean allowAuto=!offlineOnly();
        OutputStream out;
        MessageDigest hash;
        int which,received,index;
        long expected;
        Attempt(ClientHandshakePacketListenerImpl h){handler=h;access=(LoginAccess)h;}
        void show(String text) {
            Minecraft.getInstance().execute(()->{
                if(!cancelled && handler.isAcceptingMessages()) access.pulsepatch$status().accept(Component.literal(text));
            });
        }
        void disconnect(String text){
            if (!cancelled && handler.isAcceptingMessages())
                access.pulsepatch$connection().disconnect(Component.literal("[PulsePatch]\n"+text));
        }
        FriendlyByteBuf receive(FriendlyByteBuf wire) throws Exception {
            require(!cancelled && handler.isAcceptingMessages(),"连接已取消");
            if(!greeted) {
                require(wire.readUnsignedByte()==HELLO,"握手协议不匹配");
                greeted=true;
                if(pending){disconnect("已准备好模组更新。请完全退出游戏，等待替换完成后重启。");return packet(STOP);}
                byte[] cert=wire.readByteArray(160),salt=wire.readByteArray(32);
                show("正在与服务器核对模组…");
                byte[] offer=wire.isReadable()?wire.readByteArray(96):NONE;
                require(!wire.isReadable(),"无效的身份信息");
                String source=Consent.endpoint(access.pulsepatch$connection().getRemoteAddress());
                if(pin==null&&offer.length>0){
                    require(!source.isEmpty()&&Files.notExists(loader.getConfigDir().resolve("pulsepatch/verify.der"),NOFOLLOW_LINKS),
                            "请检查已配置的公钥，不能自动替换。");
                    trustId=Release.hex(source.getBytes(UTF_8));
                    Path saved=trustFile(home,trustId);
                    enrolling=Files.notExists(saved,NOFOLLOW_LINKS);
                    pin=enrolling?catalogKey(offer):Release.verifier(regular(saved));
                }
                if(pin==null || cert.length==0) return packet(COMPARE_ONLY);
                require(offer.length==0||Arrays.equals(pin.getEncoded(),offer),"服务器公钥已变化，已停止同步。请向服主核实指纹。");
                catalogSigner=pin;
                var server=authenticate(pin,cert);
                serverCertificate=cert;
                var pair=KeyPairGenerator.getInstance("X25519").generateKeyPair();
                transport=new Transport(pair.getPrivate(),server,salt,false);
                var answer=packet(EXCHANGE);
                answer.writeByteArray(pair.getPublic().getEncoded());
                if(allowAuto) answer.writeByte(AUTO_CATALOG);
                return answer;
            }
            FriendlyByteBuf plain=unwrap(transport,wire);
            try {
                int type=plain.readUnsignedByte();
                if(type==LIST && !listed) {
                    listed=true;
                    var listing=ModWire.Listing.read(plain);
                    if(transport!=null) require(Arrays.equals(serverCertificate,listing.certificate()),"分发证书变化");
                    // Only accept the temporary signing key inside the authenticated encrypted response.
                    if(plain.isReadable()){
                        require(transport!=null && allowAuto,"未授权的自动分发清单");
                        catalogSigner=catalogKey(plain.readByteArray(96));
                        require(!plain.isReadable(),"清单格式异常");
                        LOG.info("PulsePatch LOGIN | authenticated automatic catalog");
                    }
                    if(enrolling){
                        // Only prompt after the authenticated response proves possession of the certified key.
                        String source=Consent.endpoint(access.pulsepatch$connection().getRemoteAddress());
                        enrollment.trust(source,Release.hex(pin.getEncoded()),()->!cancelled&&handler.isAcceptingMessages());
                        require(!cancelled&&handler.isAcceptingMessages(),"连接已取消");
                        Path saved=trustFile(home,trustId);
                        Files.createDirectories(saved.getParent());
                        dir(saved.getParent());
                        Files.write(saved,pin.getEncoded(),StandardOpenOption.CREATE_NEW);
                        LOG.info("PulsePatch saved publisher for {} SHA-256 {}",source,Release.hex(pin.getEncoded()));
                    }
                    return wrap(transport,compare(listing));
                }
                require(transport!=null && type==DATA && listed && out!=null,"更新协议顺序不符");
                return wrap(transport,accept(plain));
            } finally {if(plain!=wire) plain.release();}
        }
        FriendlyByteBuf compare(ModWire.Listing list) throws Exception {
            List<String> manual=new ArrayList<>();
            int missing=0,different=0,newer=0;
            for(Item item:list.items()){
                String id=item.id();
                var mod=loader.getModContainer(id).orElse(null);
                if(mod!=null && mod.getMetadata().getVersion().getFriendlyString().equals(item.version())) continue;
                if(mod!=null && mod.getMetadata().getId().equals(id) &&
                        ClientVersions.newer(mod.getMetadata().getVersion(),item.version())){
                    newer++;
                    LOG.info("PulsePatch LOGIN | skip newer {} local={} server={}",id,
                            mod.getMetadata().getVersion().getFriendlyString(),item.version());
                    continue;
                }
                if(mod==null)missing++; else different++;
                String line=id+"  "+(mod==null ? "缺少" : mod.getMetadata().getVersion().getFriendlyString())+" → "+item.version();
                LOG.info("PulsePatch LOGIN | {}",line);
                if(transport==null) {manual.add(line+"（未建立可信加密连接）");continue;}
                if(item.size()==0) {manual.add(line+"（服务器仅提供比对）");continue;}
                require(item.approved(catalogSigner),"模组签名无效 "+id);
                require(!Set.of("minecraft","fabricloader","java","pulsepatch").contains(id),"不可自动替换 "+id);
                String old="",ver="",oldHash="";
                if(mod!=null){
                    var meta=mod.getMetadata();
                    var origin=mod.getOrigin();
                    if(!meta.getId().equals(id) || mod.getContainingMod().isPresent() ||
                       origin.getKind()!=ModOrigin.Kind.PATH || origin.getPaths().size()!=1) {
                        manual.add(line+"（嵌套或非独立文件）");continue;
                    }
                    if(meta.getVersion().compareTo(Version.parse(item.version()))>=0) {
                        manual.add(line+"（不自动降级）");continue;
                    }
                    Path path=origin.getPaths().getFirst().toAbsolutePath().normalize();
                    if(!Files.isSameFile(path.getParent(),dir(home.resolve("mods"))) || Files.isSymbolicLink(path)) {
                        manual.add(line+"（非标准 mods 目录）");continue;
                    }
                    old=path.getFileName().toString();
                    ver=meta.getVersion().getFriendlyString();
                    metadata(path,id,ver,false);
                    oldHash=digest(path);
                }
                expected+=item.size();
                require(expected<=MAX_BATCH,"本批超过 512 MiB，请服主拆分更新");
                changes.add(new Change(item,old,ver,oldHash));
            }
            LOG.info("PulsePatch LOGIN | compared={} missing={} different={} channel={} selected={} skippedNewer={}",
                    list.items().size(),missing,different,transport==null?"compare-only":"AES-256-GCM",changes.size(),newer);
            if(!manual.isEmpty()) {
                LOG.warn("PulsePatch manual items {}",manual);
                String detail=String.join("\n",manual.subList(0,Math.min(4,manual.size())));
                String advice=pin==null?"请配置服主公钥 config/pulsepatch/verify.der 后重启。":"请查看服务端 mod-report.txt，核对两端版本和安装位置。";
                disconnect("有 "+manual.size()+" 项需要人工处理，整批未安装。\n"+detail+"\n"+advice);
                return packet(STOP);
            }
            if(changes.isEmpty()){show("模组核对通过，正在连接…");return packet(READY);}
            show("请核对服务器模组…");
            var review=changes.stream().map(c->new Consent.Mod(c.item().id(),c.oldVersion(),c.item().version(),
                    c.item().size(),c.item().hash(),c.oldHash())).toList();
            String source=Consent.endpoint(access.pulsepatch$connection().getRemoteAddress());
            String identity=Release.hex(pin.getEncoded())+Release.hex(serverCertificate)+Release.hex(catalogSigner.getEncoded());
            try {
                consent.review(source,identity,review,true,
                        ()->!cancelled&&handler.isAcceptingMessages());
            } catch(IOException refused) {
                LOG.info("PulsePatch LOGIN | review stopped: {}",refused.getMessage());
                disconnect(refused.getMessage());
                return packet(STOP);
            }
            require(!cancelled&&handler.isAcceptingMessages(),"已取消更新");
            LOG.info("PulsePatch LOGIN | player approved {} files",review.size());
            Path root=home.resolve("pulsepatch-updates");
            Files.createDirectories(root);
            stage=Files.createDirectory(dir(root).resolve(batch));
            require(Files.getFileStore(stage).getUsableSpace()>expected+8L*1024*1024,"磁盘空间不足");
            return request();
        }

        FriendlyByteBuf request() throws Exception {
            var c=changes.get(which);
            partial=stage.resolve(c.payload()+".part");
            out=Files.newOutputStream(partial,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE);
            hash=MessageDigest.getInstance("SHA-256");
            received=0;index=0;
            status(c.item());
            var req=packet(WANT);
            req.writeUtf(c.item().id(),64);
            return req;
        }
        void status(Item item) {
            show("加密下载 "+(which+1)+"/"+changes.size()+"  "+item.id()+"  "+(100L*received/item.size())+"%");
        }
        FriendlyByteBuf accept(FriendlyByteBuf in) throws Exception {
            Change c=changes.get(which);
            var item=c.item();
            require(in.readInt()==index,"分块序号错误");
            byte[] data=in.readByteArray(CHUNK);
            require(data.length==Math.min(CHUNK,item.size()-received) && !in.isReadable(),"分块长度错误");
            out.write(data);hash.update(data);
            index++;received+=data.length;
            status(item);
            if(received<item.size()){
                var ack=packet(NEXT);ack.writeInt(index);return ack;
            }
            out.close();out=null;
            require(HexFormat.of().formatHex(hash.digest()).equals(item.hash()) && item.approved(catalogSigner),"收到的模组校验失败 "+item.id());
            metadata(partial,item.id(),item.version(),true);
            Files.move(partial,stage.resolve(c.payload()));
            partial=null;
            LOG.info("PulsePatch LOGIN | verified {} {}",item.id(),item.hash());
            if(++which<changes.size())return request();
            require(!pending && !cancelled && handler.isAcceptingMessages(),"已取消更新");
            show("正在准备退出后的自动替换…");
            arm();
            LOG.info("PulsePatch LOGIN | installer armed for {} verified files",changes.size());
            return packet(DONE);
        }
        void arm() throws Exception {
            Path self=regular(loader.getModContainer("pulsepatch").orElseThrow().getOrigin().getPaths().getFirst()).toAbsolutePath();
            Path gson=regular(Path.of(JsonParser.class.getProtectionDomain().getCodeSource().getLocation().toURI())).toAbsolutePath();
            Path fabric=regular(Path.of(Version.class.getProtectionDomain().getCodeSource().getLocation().toURI())).toAbsolutePath();
            Path bin=Path.of(System.getProperty("java.home"),"bin");
            String java=bin.resolve(Files.exists(bin.resolve("javaw.exe"))?"javaw.exe":"java").toString();
            Process helper=new ProcessBuilder(java,"-Xmx128m","-cp",String.join(File.pathSeparator,
                    self.toString(),gson.toString(),fabric.toString()),"pulse.AfterExit")
                    .directory(home.toFile()).redirectError(stage.resolve("install.log").toFile()).start();
            try(var pipe=new DataOutputStream(new BufferedOutputStream(helper.getOutputStream()))) {
                pipe.writeLong(ProcessHandle.current().pid());
                pipe.writeUTF(batch);
                pipe.writeUTF(Release.hex(pin.getEncoded()));
                pipe.writeUTF(trustId);
                byte[] signer=catalogSigner.getEncoded();
                pipe.writeInt(signer.length);
                pipe.write(signer);
                pipe.writeInt(changes.size());
                for(var c:changes)c.write(pipe);
                pipe.flush();
                String status=CompletableFuture.supplyAsync(()->{
                    try {return helper.inputReader(UTF_8).readLine();}
                    catch(IOException e){return null;}
                }).get(12,TimeUnit.SECONDS);
                require("READY".equals(status) && !cancelled && handler.isAcceptingMessages(),"无法启动替换工具，请查看 install.log");
                pipe.write(1);pipe.flush();
                committed=true;pending=true;completed=List.copyOf(changes);
            } finally {if(!committed) helper.destroy();}
        }
        void discard() {
            if(committed)return;
            if(out!=null)try{out.close();}catch(IOException ignored){}
            if(partial!=null)try{Files.deleteIfExists(partial);}catch(IOException ignored){}
            if(stage!=null)for(var c:changes)try{Files.deleteIfExists(stage.resolve(c.payload()));}catch(IOException ignored){}
        }
    }
}
