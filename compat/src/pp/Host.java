package pp;
import java.util.*;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.*;
import java.util.concurrent.Semaphore;
import javax.net.ssl.*;
import pulse.config.TransferSettings;
import static java.nio.charset.StandardCharsets.UTF_8;
import static pp.Setup.*;

public final class Host {
    static final pulse.config.UploadLimiter upload=new pulse.config.UploadLimiter();
    static final Semaphore slots=new Semaphore(6);
    static SSLServerSocket listener;
    static volatile byte[] announcement;
    static volatile boolean open;
    static byte[] advertisement(){return open?announcement:null;}
    static final class Offer {
        final Mods.FileMod file; final String hash; final int size;
        Offer(Mods.FileMod m)throws Exception{
            file=m;hash=digest(m.path);size=(int)Files.size(m.path);
            check(size>0&&size<=LIMIT,"Size "+m.id);
        }
    }
    static volatile Map<String,Offer> current=Collections.emptyMap();
    static synchronized void refresh()throws Exception{
        TransferSettings settings=TransferSettings.load(CONFIG,Setup::log);
        upload.configure(settings.uploadKiBps);
        log("uploadLimitKiBps="+settings.uploadKiBps+" (shared, 0=unlimited)");
        open=false;
        if(!settings.transfer){
            // Keep the authenticated endpoint available for installed clients, including
            // older builds. An empty catalog lets them continue login without any transfer.
            current=Collections.emptyMap();
            log("encryptedModTransfer=false | mod distribution paused");
            return;
        }
        Set<String> include=new HashSet<>(),exclude=new HashSet<>();
        for(String line:Files.readAllLines(CONFIG.resolve("required-mods.txt"),UTF_8)){
            String id=line.split("#",-1)[0].trim();
            if(id.isEmpty())continue;
            if(id.startsWith("-"))exclude.add(id.substring(1));else include.add(id);
        }
        Map<String,Offer> catalog=new TreeMap<>();
        List<String> report=new ArrayList<>();
        Set<String> ambiguous=new TreeSet<>();
        for(Mods.FileMod m:Mods.scan(ambiguous).values()){
            if(!m.universal||exclude.contains(m.id)||(!include.contains("*")&&!include.contains(m.id)))continue;
            Offer o=new Offer(m);
            catalog.put(m.id,o);
            report.add(m.id+" | "+m.version+" | "+o.hash);
        }
        for(String id:ambiguous)report.add(id+" | SKIPPED: duplicate ID without a unique loaded file");
        for(String id:include)check(id.equals("*")||catalog.containsKey(id),"Missing or ambiguous required ID "+id);
        check(catalog.size()<=512,"Too many mods");
        Files.write(CONFIG.resolve("mod-report.txt"),report,UTF_8);
        current=Collections.unmodifiableMap(catalog);
        open=!settings.requireKey;
        if(open)log("Public TLS distribution: anyone can download the catalog and listed mods");
        log("Catalog ready: "+catalog.size()+" encryptedModTransfer=true");
    }
    public static synchronized void start(){
        if(listener!=null)return;
        log("Console hook "+WIRE);
        try{
            Files.createDirectories(CONFIG.resolve("inbox"));
            if(!Files.isRegularFile(CONFIG.resolve("host.properties"))){
                TransferSettings.enabled(CONFIG,Setup::log);
                log("TLS off. Run init to enable mod sync.");return;
            }
            Properties cfg=read(CONFIG.resolve("host.properties"));
            check(WIRE.equals(cfg.getProperty("target")),"Wrong profile");
            refresh();
            char[] password=cfg.getProperty("password").toCharArray();
            KeyStore store=KeyStore.getInstance("PKCS12");
            try(InputStream in=Files.newInputStream(CONFIG.resolve("host.p12"))){store.load(in,password);}
            KeyManagerFactory km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            km.init(store,password);
            SSLContext ctx=SSLContext.getInstance("TLS");
            ctx.init(km.getKeyManagers(),null,null);
            Properties server=read(ROOT.resolve("server.properties"));
            String bind=server.getProperty("server-ip","").trim();
            int port=Integer.parseInt(cfg.getProperty("port"));
            byte[] cert=store.getCertificate("pulse").getEncoded();
            log("Certificate SHA-256 "+Discovery.fingerprint(cert));
            SSLServerSocket ss=(SSLServerSocket)ctx.getServerSocketFactory().createServerSocket(port,16,
                    bind.isEmpty()?null:InetAddress.getByName(bind));
            ss.setEnabledProtocols(protocols(ss.getSupportedProtocols()));
            listener=ss;
            announcement=Discovery.response(port,cert);
            worker("listener",()->listen(ss,cfg.getProperty("token")));
            log("TLS listening "+ss.getLocalSocketAddress());
        }catch(Exception e){log("Sync disabled: "+e);}
    }
    static String[] protocols(String[] supported){
        return Arrays.asList(supported).contains("TLSv1.3")?new String[]{"TLSv1.3","TLSv1.2"}:new String[]{"TLSv1.2"};
    }
    static void listen(SSLServerSocket ss,String token){
        while(!ss.isClosed())try{
            SSLSocket socket=(SSLSocket)ss.accept();
            if(!slots.tryAcquire()){socket.close();continue;}
            worker("send",()->{
                try(SSLSocket s=socket){
                    s.setSoTimeout(15000);s.startHandshake();
                    DataInputStream in=new DataInputStream(new BufferedInputStream(s.getInputStream()));
                    DataOutputStream out=new DataOutputStream(new BufferedOutputStream(s.getOutputStream()));
                    String wire=in.readUTF();
                    boolean guest=wire.equals(WIRE+"/public");
                    if(!guest&&(!WIRE.equals(wire)||!MessageDigest.isEqual(token.getBytes(UTF_8),in.readUTF().getBytes(UTF_8))))return;
                    Map<String,Offer> snapshot;
                    synchronized(Host.class){
                        snapshot=guest&&!open?Collections.<String,Offer>emptyMap():current;
                    }
                    out.writeUTF(WIRE);out.writeInt(snapshot.size());
                    for(Offer o:snapshot.values()){
                        out.writeUTF(o.file.id);out.writeUTF(o.file.version);out.writeUTF(o.hash);out.writeInt(o.size);
                    }
                    out.flush();
                    Set<String> sent=new HashSet<>();long total=0;
                    for(String id;!(id=in.readUTF()).isEmpty();){
                        Offer o=snapshot.get(id);
                        check((!guest||open)&&snapshot==current&&o!=null&&sent.add(id)&&(total+=o.size)<=4L*LIMIT,"Invalid request");
                        check(digest(o.file.path).equals(o.hash),"File changed");
                        try(InputStream data=Files.newInputStream(o.file.path,LinkOption.NOFOLLOW_LINKS)){
                            byte[] b=new byte[65536];
                            for(int left=o.size;left>0;){
                                check(snapshot==current,"Catalog changed while sending");
                                int n=data.read(b,0,Math.min(b.length,left));check(n>0,"Short file");
                                upload.await(n);
                                check(snapshot==current&&(!guest||open),"Distribution changed");
                                out.write(b,0,n);left-=n;
                            }
                        }
                        out.flush();
                    }
                }catch(Exception e){log("Transfer ended: "+e);}finally{slots.release();}
            });
        }catch(IOException e){if(!ss.isClosed())log("TLS accept: "+e);}
    }
}
