package pp;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.jar.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static pp.Setup.*;

/** Run inside an empty scratch directory, on the target Java runtime. No game or account required. */
public final class Probe {
    static Path jar(Path dir,String id,String version)throws Exception{
        Path path=dir.resolve(id+".jar");
        Manifest mf=new Manifest();
        mf.getMainAttributes().putValue("Manifest-Version","1.0");
        mf.getMainAttributes().putValue("Implementation-Version",version);
        try(JarOutputStream out=new JarOutputStream(Files.newOutputStream(path),mf)){
            boolean fabric=LOADER.equals("fabric");
            out.putNextEntry(new JarEntry(fabric?"fabric.mod.json":MC.matches("1\\.20\\.[1-4]")?"META-INF/mods.toml":"META-INF/neoforge.mods.toml"));
            String body=fabric?"{\"schemaVersion\":1,\"id\":\""+id+"\",\"version\":\""+version+"\"}":
                    "modLoader=\"javafml\"\n[[mods]]\nmodId=\""+id+"\"\nversion=\"$"+"{file.jarVersion}\"\n[[dependencies."+id+"]]\nmodId=\"minecraft\"\n";
            out.write(body.getBytes(UTF_8));out.closeEntry();
        }
        return path;
    }
    static String run(Path home,boolean success)throws Exception{
        Process p=new ProcessBuilder(tool("java"),"-cp",System.getProperty("java.class.path"),"pp.Sync","127.0.0.1","25565")
                .directory(home.toFile()).redirectErrorStream(true).start();
        if(!p.waitFor(30,TimeUnit.SECONDS)){p.destroyForcibly();throw new IOException("Probe timeout");}
        String log=new String(readBytes(p.getInputStream(),16384),UTF_8);
        check((p.exitValue()==0)==success,log);return log;
    }
    static void expect(boolean ok,String name)throws Exception{check(ok,"Failed: "+name);log("PASS "+name);}
    public static void main(String[] args)throws Exception{
        check(Files.notExists(ROOT.resolve("mods"))&&Files.notExists(CONFIG)&&Files.notExists(ROOT.resolve("client")),"Needs an empty test directory");
        Files.write(ROOT.resolve("server.properties"),Collections.singletonList("server-ip=127.0.0.1"),UTF_8,StandardOpenOption.CREATE_NEW);
        Setup.main(new String[]{"init","127.0.0.1","25565",args[0]});
        Path server=Files.createDirectory(ROOT.resolve("mods"));
        Path src=jar(server,"older","2.0"),missing=jar(server,"absent","1.2");
        jar(server,"private_mod","1.0");
        Files.write(CONFIG.resolve("required-mods.txt"),Arrays.asList("*","-private_mod"),UTF_8);
        Host.start();
        expect(Host.current.size()==2&&!Host.current.containsKey("private_mod"),"server allow-list");
        Path client=ROOT.resolve("client"),mods=Files.createDirectories(client.resolve("mods"));
        Path old=jar(mods,"older","1.0"),other=jar(mods,"other","1.0");
        String oldHash=digest(old),otherHash=digest(other);
        Path config=Files.createDirectories(client.resolve("config/pulsepatch-port")).resolve("client.properties");
        Path invite=CONFIG.resolve("client-invite.properties");
        Properties bad=read(invite);bad.setProperty("token","invalid");save(bad,config);
        run(client,false);expect(digest(old).equals(oldHash),"bad access token rejected");
        Files.delete(config);
        bad=read(invite);bad.setProperty("certificate","bad");save(bad,config);
        run(client,false);expect(digest(old).equals(oldHash),"invalid certificate rejected");
        Files.copy(invite,config,StandardCopyOption.REPLACE_EXISTING);
        expect(run(client,true).contains("Files staged 2"),"TLS update and missing file");
        Path fresh=mods.resolve("pulse-older-"+digest(src).substring(0,16)+".jar");
        Path fresh2=mods.resolve("pulse-absent-"+digest(missing).substring(0,16)+".jar");
        for(int i=0;i<100&&Files.notExists(fresh2);i++)Thread.sleep(100);
        expect(Files.notExists(old)&&digest(fresh).equals(digest(src))&&digest(fresh2).equals(digest(missing))&&digest(other).equals(otherHash),"install and retire only matching old file");
        expect(run(client,true).contains("Files staged 0"),"second connection matched");
        jar(server,"older","1.0");Host.refresh();run(client,false);
        expect(Files.exists(fresh)&&Mods.newer("1.10","1.9")&&!Mods.newer("1.8","2.0"),"downgrade refused");
        Host.listener.close();
        log("OK "+WIRE);
    }
}
