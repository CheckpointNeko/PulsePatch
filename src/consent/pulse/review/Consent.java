package pulse.review;

import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;

/** One in-memory decision per authenticated batch. Never called on Netty or the render thread. */
public final class Consent {
    public static final int NAMED=0, INTERMEDIARY=1, SRG=2;
    static final String UNAVAILABLE="无法在游戏内显示模组清单，已阻止下载。";
    static final String CANCELLED="已拒绝或取消下载，未更改本地模组。";
    static final String WAITING="核对期间已暂停登录，未下载文件。若已同意，请在 2 分钟内重连。";
    private final int mapping;
    private Review pending;

    public Consent(int mapping){this.mapping=mapping;}

    public static String endpoint(SocketAddress remote){
        if(!(remote instanceof InetSocketAddress))return "";
        InetSocketAddress ip=(InetSocketAddress)remote;
        if(ip.getAddress()==null)return "";
        String host=ip.getAddress().getHostAddress();
        return (host.indexOf(':')<0?host:"["+host+"]")+":"+ip.getPort();
    }

    public static final class Mod {
        final String id,installed,version,hash,oldHash;
        final int bytes;
        public Mod(String id,String installed,String version,int bytes,String hash,String oldHash){
            this.id=id;this.installed=installed==null?"":installed;
            this.version=version;this.bytes=bytes;this.hash=hash;this.oldHash=oldHash;
        }
        boolean same(Mod m){
            return bytes==m.bytes&&id.equals(m.id)&&installed.equals(m.installed)&&version.equals(m.version)
                    &&hash.equals(m.hash)&&oldHash.equals(m.oldHash);
        }
    }

    static final class Review {
        final String server,identity;
        final List<Mod> mods;
        final boolean install;
        final long start=System.nanoTime();
        final CompletableFuture<Long> answer=new CompletableFuture<>();
        volatile boolean detached;
        Review(String server,String identity,List<Mod> mods,boolean install){
            this.server=server;this.identity=identity;this.mods=new ArrayList<>(mods);this.install=install;
        }
        boolean same(Review other){
            if(install!=other.install||!identity.equals(other.identity)||!server.equals(other.server)
                    ||mods.size()!=other.mods.size())return false;
            for(int i=0;i<mods.size();i++)if(!mods.get(i).same(other.mods.get(i)))return false;
            return true;
        }
        boolean trust(){return mods.isEmpty();}
        boolean expired(){return System.nanoTime()-start>=TimeUnit.MINUTES.toNanos(5);}
        void finish(boolean allowed){answer.complete(allowed&&!expired()?System.nanoTime():null);}
        void fail(Throwable cause){answer.completeExceptionally(new IOException(UNAVAILABLE,cause));}
    }

    public synchronized void review(String server,String identity,List<Mod> mods,boolean install,
                                    BooleanSupplier active)throws IOException{
        if(server.isEmpty()||mods.isEmpty()||mods.size()>1024||!active.getAsBoolean())throw new IOException(CANCELLED);
        decide(new Review(server,identity,mods,install),active);
    }
    public synchronized void trust(String server,String fingerprint,BooleanSupplier active)throws IOException{
        if(server.isEmpty()||!fingerprint.matches("[0-9a-f]{64}")||!active.getAsBoolean())throw new IOException(CANCELLED);
        decide(new Review(server,fingerprint,Collections.<Mod>emptyList(),true),active);
    }
    private void decide(Review current,BooleanSupplier active)throws IOException{
        if(pending!=null){
            Review prior=pending;
            if(current.same(prior)&&!prior.expired()&&!prior.answer.isDone())throw new IOException(WAITING);
            pending=null;
            prior.finish(false);
            if(current.same(prior)&&!prior.answer.isCompletedExceptionally()){
                Long approved=prior.answer.getNow(null);
                if(approved!=null&&System.nanoTime()-approved<TimeUnit.MINUTES.toNanos(2)
                        &&active.getAsBoolean())return;
            }
        }
        try{
            GameReview.open(mapping,current);
            while(active.getAsBoolean()&&!current.expired()){
                try{
                    Long approved=current.answer.get(100,TimeUnit.MILLISECONDS);
                    if(approved!=null&&active.getAsBoolean())return;
                    throw new IOException(CANCELLED);
                }catch(TimeoutException tick){
                    // Leave the review open even on servers with short login timeouts.
                    if(current.install&&System.nanoTime()-current.start>=TimeUnit.SECONDS.toNanos(10)){
                        pending=current;current.detached=true;
                        throw new IOException(WAITING);
                    }
                }
            }
            throw new IOException(CANCELLED);
        }catch(InterruptedException e){
            Thread.currentThread().interrupt();throw new IOException(CANCELLED,e);
        }catch(ExecutionException e){throw new IOException(UNAVAILABLE,e.getCause());}
        finally{if(pending!=current)current.finish(false);}
    }
}
