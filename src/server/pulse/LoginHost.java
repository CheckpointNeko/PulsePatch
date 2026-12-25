package pulse;

import com.mojang.authlib.GameProfile;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import javax.crypto.*;
import net.fabricmc.fabric.api.networking.v1.*;
import net.minecraft.network.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.network.ServerLoginPacketListenerImpl;
import net.minecraft.server.players.NameAndId;
import static pulse.Handshake.*;
import static pulse.Distribution.*;
import static pulse.PulseServer.LOG;

/** One outstanding request per connection. Fabric's synchronizer holds the login until READY. */
public final class LoginHost {
    static final pulse.config.UploadLimiter upload=new pulse.config.UploadLimiter();
    public interface Access {
        Connection pulsepatch$connection();
        GameProfile pulsepatch$profile();
    }
    private record Catalog(ModWire.Listing list,Map<String,ModService.FileItem> sources,PrivateKey key,
                           ModWire.Listing automatic,Map<String,ModService.FileItem> autoFiles,byte[] publicKey,byte[] enrollment) {}
    private volatile Catalog current;
    private static final ConcurrentMap<ServerLoginPacketListenerImpl,Session> sessions = new ConcurrentHashMap<>();
    private static final Semaphore slots=new Semaphore(8);
    private static final ExecutorService tasks=Executors.newVirtualThreadPerTaskExecutor();

    void publish(ModWire.Listing listing,Map<String,ModService.FileItem> files,PrivateKey key,
                 ModWire.Listing automatic,Map<String,ModService.FileItem> autoFiles,byte[] publicKey,byte[] enrollment) {
        current=new Catalog(listing,files,key,automatic,autoFiles,publicKey,enrollment);
    }
    int count(){return current.publicKey().length==0 ? current.sources().size() : current.autoFiles().size();}
    public static boolean transferring(Object listener) {
        Session s=sessions.get(listener);
        return s!=null && s.sending && s.fresh();
    }
    void init() {
        ServerLoginConnectionEvents.QUERY_START.register((h,mc,sender,sync)->{
            Catalog catalog=current;
            if (catalog==null) {h.disconnect(Component.literal("PulsePatch 模组清单尚未就绪，请联系服主。"));return;}
            if (catalog.list().items().isEmpty()) return;
            Access access=(Access)h;
            var profile=access.pulsepatch$profile();
            if (profile==null) {h.disconnect(Component.literal("无法确认登录身份"));return;}
            var reason=mc.getPlayerList().canPlayerLogin(access.pulsepatch$connection().getRemoteAddress(),new NameAndId(profile));
            if(reason!=null){h.disconnect(reason);return;}
            Session s=new Session(catalog,h,sender);
            sessions.put(h,s);
            sync.waitFor(s.gate);
            var out=packet(HELLO);
            out.writeByteArray(catalog.list().certificate());
            out.writeByteArray(s.salt);
            if(catalog.enrollment().length>0)out.writeByteArray(catalog.enrollment());
            sender.sendPacket(CHANNEL,out);
            LOG.info("PulsePatch LOGIN | checking {} mods before configuration for {}",catalog.list().items().size(),h.getUserName());
        });
        ServerLoginConnectionEvents.DISCONNECT.register((h,mc)->{
            Session s=sessions.remove(h);
            if(s!=null) tasks.submit(s::finish);
        });
        ServerLoginNetworking.registerGlobalReceiver(CHANNEL,(mc,h,understood,input,sync,sender)->{
            Session s=sessions.get(h);
            if (s==null) return;
            if (!understood) {if (!s.listed) s.pass(); else s.stop("连接中断");return;}
            if (input==null || input.readableBytes()>256) {s.stop("登录核对请求错误");return;}
            byte[] copy=new byte[input.readableBytes()];
            input.readBytes(copy);
            tasks.submit(()->{
                var buf=new FriendlyByteBuf(io.netty.buffer.Unpooled.wrappedBuffer(copy));
                try {s.receive(buf);}
                catch(Exception e) {LOG.warn("PulsePatch login transfer failed: {}",e.toString());s.stop("模组核对或下载失败，请重新连接。");}
                finally {buf.release();}
            });
        });
    }

    private final class Session {
        final ServerLoginPacketListenerImpl h;
        final LoginPacketSender sender;
        final Catalog snapshot;
        final CompletableFuture<Void> gate=new CompletableFuture<>();
        final long started=System.nanoTime();
        long pacing;
        volatile long last=started;
        volatile boolean sending;
        final Set<String> requested=new HashSet<>();
        int remaining,index,total;
        InputStream source;
        Transport transport;
        boolean automatic;
        volatile boolean listed;
        final byte[] salt=Distribution.salt();
        Session(Catalog snapshot,ServerLoginPacketListenerImpl h,LoginPacketSender sender) {
            this.snapshot=snapshot; this.h=h; this.sender=sender;
        }
        boolean fresh() {
            long now=System.nanoTime();
            return now-started-pacing<900_000_000_000L && now-last<25_000_000_000L;
        }
        synchronized void receive(FriendlyByteBuf in) throws Exception {
            if(gate.isDone() || !h.isAcceptingMessages()) return;
            if(current!=snapshot || !fresh()) {stop("清单已变化或传输超时，请重新连接");return;}
            last=System.nanoTime();
            if(!listed) {
                int first=in.readUnsignedByte();
                if(first==EXCHANGE && snapshot.key()!=null) {
                    transport=new Transport(snapshot.key(),decode(in.readByteArray(96)),salt,true);
                    automatic=snapshot.publicKey().length!=0 && in.isReadable() && in.readUnsignedByte()==AUTO_CATALOG;
                    LOG.info("PulsePatch LOGIN | encrypted channel ready");
                } else if(first!=COMPARE_ONLY) throw new IOException("No exchange");
                var list=packet(LIST);
                (automatic?snapshot.automatic():snapshot.list()).write(list);
                if(automatic) list.writeByteArray(snapshot.publicKey());
                listed=true;
                sender.sendPacket(CHANNEL,wrap(transport,list));
                return;
            }
            var body=unwrap(transport,in);
            try {process(body);} finally {if(body!=in) body.release();}
        }
        void process(FriendlyByteBuf in) throws Exception {
            int action=in.readUnsignedByte();
            if(action==STOP){stop("客户端已停止模组同步，请检查公钥和更新日志。");return;}
            if(action==READY && !sending){LOG.info("PulsePatch LOGIN | matched, continuing");pass();return;}
            if(action==DONE && sending && remaining==0){
                LOG.info("PulsePatch LOGIN | staged {} files, waiting for restart, no world entry",requested.size());
                stop("已校验并暂存 "+requested.size()+" 个模组。请完全退出游戏，等待自动替换后重新启动。");
                return;
            }
            if(action==WANT && remaining==0 && transport!=null) {
                String id=in.readUtf(64);
                var file=(automatic?snapshot.autoFiles():snapshot.sources()).get(id);
                if(file==null || !requested.add(id) || (long)total+file.item().size()>MAX_BATCH)
                    throw new IOException("invalid request");
                if (!sending && !slots.tryAcquire()) {stop("同步通道繁忙，请稍后再试。");return;}
                sending=true;
                if(!digest(file.path()).equals(file.item().hash())) throw new IOException("File changed since catalog refresh");
                source=Files.newInputStream(file.path(),LinkOption.NOFOLLOW_LINKS);
                index=0;
                remaining=file.item().size();
                total+=remaining;
                LOG.info("PulsePatch LOGIN | sending {} {} bytes",id,remaining);
            } else if(action!=NEXT || remaining==0 || in.readInt()!=index) throw new IOException("sequence");
            int length=Math.min(CHUNK,remaining);
            long before=System.nanoTime();
            upload.await(length);
            pacing+=System.nanoTime()-before;
            if(!h.isAcceptingMessages())return;
            if(current!=snapshot){stop("清单已变化，请重新连接");return;}
            byte[] data=source.readNBytes(length);
            if (data.length!=length) throw new EOFException();
            var out=packet(DATA);
            out.writeInt(index);
            out.writeByteArray(data);
            index++;
            remaining-=length;
            if(remaining==0) {source.close();source=null;}
            sender.sendPacket(CHANNEL,wrap(transport,out));
        }
        synchronized void pass(){sessions.remove(h,this);finish();}
        synchronized void stop(String message) {
            if(gate.isDone()) return;
            // The main thread closes the connection before the login gate is lifted.
            ServerLoginNetworking.getServer(h).execute(()->{
                if(h.isAcceptingMessages()) h.disconnect(Component.literal("[PulsePatch] "+message));
                pass();
            });
        }
        synchronized void finish(){
            if(sending){sending=false;slots.release();}
            if(source!=null) try{source.close();} catch(IOException ignored){}
            source=null;
            gate.complete(null);
        }
    }
}
