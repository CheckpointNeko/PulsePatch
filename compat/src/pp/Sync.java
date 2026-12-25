package pp;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.*;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.*;
import javax.net.ssl.*;
import pulse.review.Consent;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static pp.Setup.*;

public final class Sync {
    private static final Consent consent=new Consent(Names.CONNECTION.equals("net.minecraft.class_2535")
            ?Consent.INTERMEDIARY:Names.LITERAL.equals("m_237113_")?Consent.SRG:Consent.NAMED);
    private static final Consent enrollment=new Consent(Names.CONNECTION.equals("net.minecraft.class_2535")
            ?Consent.INTERMEDIARY:Names.LITERAL.equals("m_237113_")?Consent.SRG:Consent.NAMED);
    static boolean pending;
    static final class Entry {
        String version;int size;Install.Change change;
    }
    static SSLSocket connect(Properties cfg,InetAddress ip)throws Exception{
        X509Certificate pin=(X509Certificate)CertificateFactory.getInstance("X.509").generateCertificate(
                new ByteArrayInputStream(Base64.getDecoder().decode(cfg.getProperty("certificate"))));
        pin.checkValidity();
        KeyStore trust=KeyStore.getInstance(KeyStore.getDefaultType());trust.load(null,null);
        trust.setCertificateEntry("pulse",pin);
        TrustManagerFactory tm=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tm.init(trust);
        SSLContext ctx=SSLContext.getInstance("TLS");ctx.init(null,tm.getTrustManagers(),null);
        SSLSocket s=(SSLSocket)ctx.getSocketFactory().createSocket();
        try{
            s.setEnabledProtocols(Host.protocols(s.getSupportedProtocols()));
            s.connect(new InetSocketAddress(ip,Integer.parseInt(cfg.getProperty("port"))),5000);
            s.setSoTimeout(15000);s.startHandshake();
            check(pin.equals(s.getSession().getPeerCertificates()[0]),"Server certificate changed");
            log("Authenticated "+s.getSession().getProtocol());
            return s;
        }catch(SSLHandshakeException e){s.close();throw new IOException("TLS 验证失败，请向服主核实证书是否变更。",e);}
        catch(Exception e){s.close();throw e;}
    }
    static synchronized int run(InetSocketAddress remote,java.util.function.BooleanSupplier active)throws Exception{
        Path conf=CONFIG.resolve("client.properties");
        String endpoint=Consent.endpoint(remote);
        boolean guest=Files.notExists(conf,NOFOLLOW_LINKS);
        String id=guest?Discovery.fingerprint((WIRE+"|"+endpoint).getBytes(java.nio.charset.StandardCharsets.UTF_8)):"";
        if(guest)conf=Install.trustFile(id);
        boolean first=guest&&Files.notExists(conf,NOFOLLOW_LINKS);
        String initialTrust=first?"":digest(conf);
        Properties cfg=first?Discovery.find(remote):read(conf);
        if(cfg==null)return 0;
        if(Integer.parseInt(cfg.getProperty("gamePort"))!=remote.getPort())return 0;
        String host=cfg.getProperty("host");
        if(!host.equalsIgnoreCase(remote.getHostString())&&!Arrays.asList(InetAddress.getAllByName(host)).contains(remote.getAddress()))return 0;
        check(WIRE.equals(cfg.getProperty("target")),"Wrong loader or Minecraft version");
        check(!pending,"已有待安装更新，请完全退出游戏。");
        if(first)enrollment.trust(endpoint+" (TLS "+cfg.getProperty("port")+")",
                Discovery.fingerprint(Base64.getDecoder().decode(cfg.getProperty("certificate"))),active);
        check(active.getAsBoolean(),"连接已取消");
        try(SSLSocket s=connect(cfg,remote.getAddress())){
            DataInputStream in=new DataInputStream(new BufferedInputStream(s.getInputStream()));
            DataOutputStream out=new DataOutputStream(new BufferedOutputStream(s.getOutputStream()));
            out.writeUTF(guest?WIRE+"/public":WIRE);
            if(!guest)out.writeUTF(cfg.getProperty("token"));
            out.flush();
            check(in.readUTF().equals(WIRE),"Protocol mismatch");
            if(first){
                check(active.getAsBoolean(),"连接已取消");
                save(cfg,conf);initialTrust=digest(conf);
                log("Saved TLS certificate for "+endpoint);
            }
            int count=in.readInt();check(count>=0&&count<=512,"Catalog size");
            Set<String> ambiguous=new TreeSet<>();
            Map<String,Mods.FileMod> local=Mods.scan(ambiguous);
            List<Entry> want=new ArrayList<>();long total=0;
            List<Consent.Mod> review=new ArrayList<>();
            Set<String> ids=new HashSet<>();
            for(int i=0;i<count;i++){
                Entry e=new Entry();Install.Change c=new Install.Change();e.change=c;
                c.id=in.readUTF();e.version=in.readUTF();c.hash=in.readUTF();e.size=in.readInt();
                check(Mods.valid(c.id,e.version)&&ids.add(c.id)&&!Mods.RESERVED.contains(c.id)&&
                    c.hash.matches("[0-9a-f]{64}")&&e.size>0&&e.size<=LIMIT,"Invalid metadata");
                check(!ambiguous.contains(c.id),"本机有多个 "+c.id+"，无法确认加载文件，请先检查 mods 目录");
                Mods.FileMod old=local.get(c.id);
                if(old!=null&&Mods.sameVersion(old.version,e.version))continue;
                if(old!=null&&Mods.newer(old.version,e.version)){
                    log("Skip newer "+c.id+" local="+old.version+" server="+e.version);
                    continue;
                }
                check(old==null||(old.universal&&Mods.newer(e.version,old.version)),"无法自动升级 "+c.id+
                    "（本机 "+(old==null?"-":old.version)+"，服务器 "+e.version+"）。请检查版本、后缀或安装位置");
                log(c.id+" "+(old==null?"missing":old.version)+" -> "+e.version);
                c.name=old==null?"":old.path.getFileName().toString();c.oldHash=old==null?"":digest(old.path);
                review.add(new Consent.Mod(c.id,old==null?"":old.version,e.version,e.size,c.hash,c.oldHash));
                want.add(e);total+=e.size;
            }
            log("Compared "+count+"; downloads "+want.size());
            if(want.isEmpty()){out.writeUTF("");out.flush();return 0;}
            check(total<=4L*LIMIT,"Batch size");
            try{
                consent.review(Consent.endpoint(remote),WIRE+initialTrust,review,true,active);
            }catch(IOException refused){
                try{out.writeUTF("");out.flush();}catch(IOException ignored){}
                throw refused;
            }
            check(active.getAsBoolean()&&initialTrust.equals(digest(conf)),"Connection or trust changed");
            log("Player approved "+want.size()+" files");
            Path root=Files.createDirectories(ROOT.resolve("pulsepatch-port-updates"));
            check(Files.isDirectory(root,NOFOLLOW_LINKS)&&Files.getFileStore(root).getUsableSpace()>total+8388608,"Free space");
            Path dir=Files.createDirectory(root.resolve(UUID.randomUUID().toString()));
            List<Install.Change> changes=new ArrayList<>();
            boolean ready=false;
            try{
                for(Entry e:want){
                    Install.Change c=e.change;Path dst=c.staged(dir);
                    out.writeUTF(c.id);out.flush();
                    try(OutputStream file=Files.newOutputStream(dst,StandardOpenOption.CREATE_NEW)){
                        byte[] b=new byte[65536];
                        for(int left=e.size;left>0;){
                            check(active.getAsBoolean(),"Connection cancelled");
                            int n=in.read(b,0,Math.min(left,b.length));check(n>0,"Truncated download");
                            file.write(b,0,n);left-=n;
                        }
                    }
                    check(digest(dst).equals(c.hash),"Digest mismatch "+c.id);
                    Mods.FileMod m=Mods.inspect(dst);
                    check(m!=null&&m.id.equals(c.id)&&m.version.equals(e.version)&&m.universal,"Metadata mismatch");
                    changes.add(c);
                }
                out.writeUTF("");out.flush();
                check(active.getAsBoolean(),"Cancelled");
                check(initialTrust.equals(digest(conf)),"Trust configuration changed");
                Install.arm(dir,changes,id,initialTrust);pending=true;ready=true;
                log("Verified "+changes.size()+" files. Exit the game to install.");
                return changes.size();
            }finally{
                if(!ready)for(Entry e:want)Files.deleteIfExists(e.change.staged(dir));
            }
        }
    }
    public static void main(String[] args)throws Exception{
        log("Files staged "+run(new InetSocketAddress(args[0],Integer.parseInt(args[1])),()->true));
    }
}
