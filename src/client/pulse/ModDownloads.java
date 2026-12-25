package pulse;

import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import javax.crypto.*;
import com.mojang.brigadier.arguments.*;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.*;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.slf4j.*;
import pulse.review.Consent;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.*;
import static pulse.Distribution.*;
import static pulse.ModWire.*;

final class ModDownloads {
    private static final Logger LOG=LoggerFactory.getLogger("PulsePatch");
    private final PublicKey configured;
    private PublicKey pin;
    private PublicKey server;
    private record Difference(Item item,String installed,boolean fetchable) {}
    private final Map<String,Difference> diff=new TreeMap<>();
    private final Deque<Item> queue=new ArrayDeque<>();
    private final Path dir=FabricLoader.getInstance().getGameDir().resolve("pulsepatch-downloads");
    private final SecureRandom random=new SecureRandom();
    private Download active;
    private volatile Object reviewing;
    private int total=-1, missing, delay;

    ModDownloads(PublicKey pin) {this.configured=pin;}
    void init() {
        ModWire.register();
        ClientPlayNetworking.registerGlobalReceiver(Listing.TYPE,(listing,ctx) -> compare(listing));
        ClientPlayNetworking.registerGlobalReceiver(Chunk.TYPE,(chunk,ctx) -> receive(chunk));
        ClientPlayConnectionEvents.DISCONNECT.register((h,mc) -> {
            clear(false); server=null; total=-1; diff.clear();
        });
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (active!=null) {
                if (System.nanoTime()-active.last>30_000_000_000L) { clear(true); say("下载超时，已清理临时文件",0xFF9987); }
            } else if (!queue.isEmpty() && --delay<=0) start();
        });
        ClientCommandRegistrationCallback.EVENT.register((d,r) -> d.register(literal("patchmods")
            .executes(c -> page(1))
            .then(literal("page").then(argument("number",IntegerArgumentType.integer(1)).executes(c -> page(IntegerArgumentType.getInteger(c,"number")))))
            .then(literal("get").then(argument("id",StringArgumentType.word()).suggests((c,b) -> {
                diff.forEach((id,entry) -> { if(entry.fetchable() && id.startsWith(b.getRemaining())) b.suggest(id); });
                return b.buildFuture();
            }).executes(c -> fetch(StringArgumentType.getString(c,"id")))))
            .then(literal("getall").executes(c -> fetch(null)))
            .then(literal("cancel").executes(c -> {clear(true);say("已取消下载",0xFFCC80);return 1;}))));
    }
    private void say(String msg,int color) {
        var player=Minecraft.getInstance().player;
        if (player!=null) player.sendSystemMessage(Component.literal("[模组] "+msg).withColor(color));
    }
    private void compare(Listing listing) {
        boolean interrupted=reviewing!=null || active!=null || !queue.isEmpty();
        clear(true);
        if (interrupted) say("服务器刷新了清单，请重新选择下载项",0xFFCC80);
        diff.clear();
        server=null;
        total=listing.items().size();
        missing=0;
        pin=configured;
        if(pin==null&&listing.certificate().length!=0)try{
            Path home=FabricLoader.getInstance().getGameDir();
            if(Files.notExists(AfterExit.trustFile(home,""),LinkOption.NOFOLLOW_LINKS)){
                String addr=Consent.endpoint(Minecraft.getInstance().getConnection().getConnection().getRemoteAddress());
                Path key=AfterExit.trustFile(home,Release.hex(addr.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
                if(Files.isRegularFile(key,LinkOption.NOFOLLOW_LINKS))pin=Release.verifier(key);
            }
        }catch(Exception invalid){LOG.warn("Cannot load server identity",invalid);}
        if (pin!=null && listing.certificate().length!=0) {
            try {server=authenticate(pin,listing.certificate());}
            catch(Exception e){say("分发证书验证失败，已禁用下载",0xFF9987);}
        }
        for (var item:listing.items()) {
            var local=FabricLoader.getInstance().getModContainer(item.id()).map(m->m.getMetadata().getVersion()).orElse(null);
            if (local!=null && (item.version().equals(local.getFriendlyString()) || ClientVersions.newer(local,item.version()))) continue;
            boolean allowed=false;
            if (local==null) missing++;
            if (server!=null && item.size()>0) try {allowed=item.approved(pin);} catch(Exception ignored) {}
            diff.put(item.id(),new Difference(item,local==null?null:local.getFriendlyString(),allowed));
        }
        LOG.info("PulsePatch compared={} missing={} different={} downloadable={}",total,missing,diff.size()-missing,
                diff.values().stream().filter(Difference::fetchable).count());
        if (!diff.isEmpty()) page(1);
    }
    private int page(int page) {
        if (total<0) {say("未收到服务器模组清单",0xFFCC80);return 0;}
        int pages=Math.max(1,(diff.size()+5)/6);
        if (page>pages) {say("最大页码 "+pages,0xFFCC80);return 0;}
        say("已比对 "+total+" 项，缺少 "+missing+" 项，版本不同 "+(diff.size()-missing)+" 项  ·  "+page+"/"+pages,0x70E5C2);
        diff.values().stream().skip((page-1)*6L).limit(6).forEach(e -> {
            var item=e.item();
            String state=e.installed()==null ? "缺少" : e.installed()+" →";
            String action=e.fetchable() ? String.format(Locale.ROOT,"可下载 %.2f MiB",item.size()/1048576.0) : "仅比对";
            say(item.id()+"  "+state+" "+item.version()+"  ·  "+action,e.fetchable()?0x8BC4FF:0xFFCC80);
        });
        if (page<pages) say("/patchmods page "+(page+1)+" 查看下一页",0xC0D1DF);
        if (!diff.isEmpty() && pin==null) say("下载前需从服主处取得可信公钥 config/pulsepatch/verify.der 并重启",0xFFCC80);
        else if (diff.values().stream().anyMatch(Difference::fetchable))
            say("/patchmods get <ID> 单项下载，/patchmods getall 补齐及更新。退出游戏后手动安装。",0xC0D1DF);
        return 1;
    }
    private int fetch(String id) {
        if (reviewing!=null) {say("请先在游戏内确认，或用 /patchmods cancel 取消",0xFFCC80);return 0;}
        if (active!=null || !queue.isEmpty()) {say("正在下载，可用 /patchmods cancel 取消",0xFFCC80);return 0;}
        if (server==null || !ClientPlayNetworking.canSend(Pull.TYPE)) {say("缺少可信分发证书或服务器未开放下载",0xFF9987);return 0;}
        var mc=Minecraft.getInstance();
        var connection=mc.getConnection();
        if(connection==null)return 0;
        var chosen=new ArrayList<Item>();
        var review=new ArrayList<Consent.Mod>();
        long bytes=0;
        for (var e:diff.values()) {
            if (!e.fetchable() || (id!=null && !id.equals(e.item().id()))) continue;
            var item=e.item();
            bytes+=item.size();
            chosen.add(item);
            review.add(new Consent.Mod(item.id(),e.installed(),item.version(),item.size(),item.hash(),""));
        }
        if (bytes>512L*1024*1024) {say("本批超过 512 MiB，请分项下载",0xFFCC80);return 0;}
        if (chosen.isEmpty()) {say("没有可获取的匹配项。批量下载跳过本地较新的版本。",0xFFCC80);return 0;}
        say("请在游戏内确认下载，仅保存文件。",0x8BC4FF);
        String source=Consent.endpoint(connection.getConnection().getRemoteAddress());
        var key=server;
        Object token=new Object();
        reviewing=token;
        Thread.ofPlatform().daemon().name("PulsePatch manual review").start(()->{
            try {
                new Consent(Consent.NAMED).review(source,Release.hex(key.getEncoded()),review,false,
                        ()->reviewing==token && connection.isAcceptingMessages());
                mc.execute(()->{
                    if(reviewing!=token)return;
                    reviewing=null;
                    if(mc.getConnection()!=connection||!connection.isAcceptingMessages()||key!=server)return;
                    queue.addAll(chosen);
                    delay=1;
                });
            } catch(Exception failure) {
                mc.execute(()->{
                    if(reviewing!=token)return;
                    reviewing=null;
                    say(Objects.toString(failure.getMessage(),"未确认下载"),0xFFCC80);
                });
            }
        });
        return 1;
    }

    private void start() {
        var item=queue.removeFirst();
        delay=6;
        try {
            if (!item.approved(pin)) throw new SignatureException("签名无效");
            Files.createDirectories(dir);
            if (Files.isSymbolicLink(dir)) throw new IOException("下载目录不能是符号链接");
            Path out=dir.resolve("pulse-"+item.id()+"-"+item.hash()+".jar");
            if (Files.exists(out,LinkOption.NOFOLLOW_LINKS)) {
                if (!Files.isRegularFile(out,LinkOption.NOFOLLOW_LINKS) || Files.size(out)!=item.size() ||
                    !digest(out).equals(item.hash())) throw new IOException("已存在同名异常文件，请人工检查");
                say("已校验现有下载 "+item.id()+" "+item.version(),0x70E5C2);
                return;
            }
            var pair=KeyPairGenerator.getInstance("X25519").generateKeyPair();
            active=new Download(item,out,pair.getPrivate());
            ClientPlayNetworking.send(new Pull(active.token,item.id(),pair.getPublic().getEncoded()));
        } catch(Exception e){error(e);}
    }
    private final class Download {
        final Item item;
        final Path output,tmp;
        final long token=random.nextLong();
        final PrivateKey privateKey;
        final MessageDigest hash=MessageDigest.getInstance("SHA-256");
        final OutputStream out;
        SecretKey session;
        long last=System.nanoTime();
        int number,received;
        Download(Item item,Path output,PrivateKey secret) throws Exception {
            this.item=item; this.output=output; privateKey=secret;
            tmp=Files.createTempFile(dir,"download-",".part");
            try {out=Files.newOutputStream(tmp,LinkOption.NOFOLLOW_LINKS,StandardOpenOption.WRITE);}
            catch(Exception e){ Files.deleteIfExists(tmp); throw e; }
        }
        void discard() {
            try {out.close();} catch(IOException ignored){}
            try {Files.deleteIfExists(tmp);} catch(IOException e){LOG.warn("Could not delete partial download",e);}
        }
    }
    private void receive(Chunk chunk) {
        var d=active;
        if (d==null || d.token!=chunk.token()) return;
        try {
            if (chunk.number()<0) throw new IOException("服务器繁忙、清单已变更或文件不可用");
            if (chunk.number()!=d.number) throw new IOException("分块顺序错误");
            if (d.number==0) d.session=key(d.privateKey,server,chunk.salt(),d.item);
            byte[] plain=block(Cipher.DECRYPT_MODE,d.session,d.number,chunk.sealed());
            if (plain.length!=Math.min(BLOCK,d.item.size()-d.received)) throw new IOException("分块长度不符");
            d.hash.update(plain);
            d.out.write(plain);
            d.received+=plain.length;
            d.number++;
            d.last=System.nanoTime();
            int percent=(int)(100L*d.received/d.item.size());
            Minecraft.getInstance().gui.setOverlayMessage(Component.literal("↓ "+d.item.id()+"   "+percent+"%"),false);
            if (d.received==d.item.size()) {
                d.out.close();
                if (!HexFormat.of().formatHex(d.hash.digest()).equals(d.item.hash()) || !d.item.approved(pin))
                    throw new SignatureException("模组校验失败");
                Files.move(d.tmp,d.output);
                active=null;
                delay=6;
                LOG.info("PulsePatch verified download {} {} SHA-256 {}",d.item.id(),d.item.version(),d.item.hash());
                say("已验签 "+d.item.id()+" "+d.item.version()+"，存入实例目录 pulsepatch-downloads/",0x70E5C2);
                if (queue.isEmpty()) say("请退出游戏，备份并移出同 ID 旧版，再把下载的 JAR 放到 mods 后重启。",0x8BC4FF);
            } else if (d.number%WINDOW==0) ClientPlayNetworking.send(new Ack(d.token,d.number));
        } catch(Exception e){error(e);}
    }
    private void error(Exception e) {
        clear(true);
        LOG.warn("PulsePatch download failed",e);
        say("下载中止，未安装文件。"+Objects.toString(e.getMessage(),"请检查日志"),0xFF9987);
    }
    private void clear(boolean notify) {
        reviewing=null;
        queue.clear();
        var d=active;
        active=null;
        if (d==null) return;
        d.discard();
        if (notify && ClientPlayNetworking.canSend(Ack.TYPE)) ClientPlayNetworking.send(new Ack(d.token,-1));
    }
}
