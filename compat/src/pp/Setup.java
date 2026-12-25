package pp;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.security.cert.X509Certificate;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.CREATE_NEW;

public final class Setup {
    static final Path ROOT=Paths.get("").toAbsolutePath().normalize(), CONFIG=ROOT.resolve("config/pulsepatch-port");
    static final Properties TARGET=new Properties();
    static final int LIMIT=128*1024*1024;
    static {
        try(InputStream in=Setup.class.getResourceAsStream("target.properties")){TARGET.load(in);}
        catch(Exception e){throw new ExceptionInInitializerError(e);}
    }
    static final String MC=TARGET.getProperty("mc"), LOADER=TARGET.getProperty("loader");
    static final String WIRE="PulsePatch/port/1/"+LOADER+"/"+MC;
    static void check(boolean yes,String reason)throws IOException{if(!yes)throw new IOException(reason);}
    static void log(String text){System.out.println("[PulsePatch] "+text);}
    static Thread worker(String name,Runnable r){
        Thread t=new Thread(r,"PulsePatch-"+name);t.setDaemon(true);t.start();return t;
    }
    static Properties read(Path p)throws IOException{
        Properties cfg=new Properties();
        try(InputStream in=Files.newInputStream(p,NOFOLLOW_LINKS)){cfg.load(in);}
        return cfg;
    }
    static void save(Properties cfg,Path p)throws IOException{
        try(OutputStream out=Files.newOutputStream(p,CREATE_NEW)){cfg.store(out,"PulsePatch portable - private");}
    }
    static byte[] readBytes(InputStream in,int limit)throws IOException{
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        byte[] b=new byte[4096];
        for(int n;(n=in.read(b))!=-1;){check(out.size()+n<=limit,"Input too large");out.write(b,0,n);}
        return out.toByteArray();
    }
    static String hex(byte[] buf){
        StringBuilder dst=new StringBuilder();
        for(byte b:buf)dst.append(Character.forDigit((b>>4)&15,16)).append(Character.forDigit(b&15,16));
        return dst.toString();
    }
    static String digest(Path path)throws Exception{
        check(Files.isRegularFile(path,NOFOLLOW_LINKS)&&Files.size(path)<=LIMIT,"Invalid file "+path);
        MessageDigest d=MessageDigest.getInstance("SHA-256");
        try(InputStream in=Files.newInputStream(path,NOFOLLOW_LINKS)){
            byte[] b=new byte[65536];int total=0;
            for(int n;(n=in.read(b))!=-1;){total+=n;check(total<=LIMIT,"Oversized");d.update(b,0,n);}
        }
        return hex(d.digest());
    }
    static String random(){
        byte[] b=new byte[32];new SecureRandom().nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }
    static String tool(String name){
        Path bin=Paths.get(System.getProperty("java.home"),"bin");
        return bin.resolve(Files.exists(bin.resolve(name+".exe"))?name+".exe":name).toString();
    }
    public static void main(String[] args)throws Exception{
        log(WIRE);
        if(args.length!=4||!"init".equals(args[0])){
            log("Usage: java -jar <mod.jar> init <server-host> <game-port> <TLS-port>");return;
        }
        int game=Integer.parseInt(args[2]),port=Integer.parseInt(args[3]);
        check(game>0&&game<=65535&&port>0&&port<=65535&&game!=port,"Invalid port");
        Files.createDirectories(CONFIG);
        Path store=CONFIG.resolve("host.p12"),cfg=CONFIG.resolve("host.properties"),invite=CONFIG.resolve("client-invite.properties");
        for(Path p:Arrays.asList(store,cfg,invite))check(Files.notExists(p,NOFOLLOW_LINKS),"Already configured: "+p);
        String pass=random();
        ProcessBuilder keytool=new ProcessBuilder(tool("keytool"),"-genkeypair","-storetype","PKCS12",
            "-alias","pulse","-keyalg","RSA","-keysize","3072","-sigalg","SHA256withRSA","-validity","825",
            "-dname","CN=PulsePatch","-keystore",store.toString(),"-storepass:env","PP_KEY_PASSWORD","-noprompt");
        keytool.environment().put("PP_KEY_PASSWORD",pass);
        check(keytool.inheritIO().start().waitFor()==0,"keytool failed");
        KeyStore ks=KeyStore.getInstance("PKCS12");
        try(InputStream in=Files.newInputStream(store)){ks.load(in,pass.toCharArray());}
        Properties c=new Properties();
        c.setProperty("target",WIRE);c.setProperty("port",args[3]);c.setProperty("token",random());
        Properties server=new Properties();server.putAll(c);server.setProperty("password",pass);
        c.setProperty("host",args[1]);c.setProperty("gamePort",args[2]);
        X509Certificate cert=(X509Certificate)ks.getCertificate("pulse");
        c.setProperty("certificate",Base64.getEncoder().encodeToString(cert.getEncoded()));
        save(server,cfg);save(c,invite);
        pulse.config.TransferSettings.enabled(CONFIG,Setup::log);
        Path required=CONFIG.resolve("required-mods.txt");
        if(Files.notExists(required))Files.write(required,Arrays.asList("# Allowed mod IDs. Exclude server-only files with -id. Review all entries before distributing.","*"),CREATE_NEW);
        log("Give only "+invite+" to trusted players as config/pulsepatch-port/client.properties");
        log("Certificate SHA-256 "+hex(MessageDigest.getInstance("SHA-256").digest(cert.getEncoded())));
    }
}
