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
        Path logFile=Files.createTempFile(home,"sync-",".log");
        Process p=new ProcessBuilder(tool("java"),"-Dfixture.answer="+(success?"approve":"reject"),
                "-cp",System.getProperty("java.class.path"),"pp.Sync","127.0.0.1","25565")
                .directory(home.toFile()).redirectErrorStream(true).redirectOutput(logFile.toFile()).start();
        if(!p.waitFor(90,TimeUnit.SECONDS)){p.destroyForcibly();throw new IOException("Probe timeout");}
        String log=new String(Files.readAllBytes(logFile),UTF_8);
        check((p.exitValue()==0)==success,log);return log;
    }
    static void expect(boolean ok,String name)throws Exception{check(ok,"Failed: "+name);log("PASS "+name);}
    public static void main(String[] args)throws Exception{
        check(Files.notExists(ROOT.resolve("mods"))&&Files.notExists(CONFIG)&&Files.notExists(ROOT.resolve("client")),"Needs an empty test directory");
        Files.write(ROOT.resolve("server.properties"),Collections.singletonList("server-ip=127.0.0.1"),UTF_8,StandardOpenOption.CREATE_NEW);
        Setup.main(new String[]{"init","127.0.0.1","25565",args[0]});
        Path server=Files.createDirectory(ROOT.resolve("mods"));
        Path fixtures=Files.createDirectory(ROOT.resolve("duplicates"));
        Path selected=Files.move(jar(fixtures,"same","1.2"),fixtures.resolve("chosen.jar"));
        Path otherCandidate=jar(fixtures,"same","1.3");
        jar(fixtures,"unique","1.0");
        Set<String> blocked=new HashSet<>();
        Map<String,Mods.FileMod> resolved=Mods.scan(fixtures,id->selected,blocked);
        expect(blocked.isEmpty()&&resolved.get("same").path.equals(selected)&&Files.exists(otherCandidate),
                "loader-selected path wins even if older");
        Map<String,Mods.FileMod> partial=Mods.scan(fixtures,id->null,blocked);
        expect(blocked.contains("same")&&!partial.containsKey("same")&&partial.containsKey("unique"),
                "unresolved duplicate isolated");
        expect(Mods.sameVersion("26.05.18-26.1-fabric","26.5.18-26.1-fabric")&&
                Mods.sameVersion("26.04.07+26.1-fabric","26.4.7+26.1-fabric")&&
                !Mods.sameVersion("1.0+build.01","1.0+build.1")&&!Mods.sameVersion("1.0","1.0.0"),
                "zero padding only in main version");
        expect(Mods.newer("26.05.19-26.1-fabric","26.05.18-26.1-fabric")&&
                Mods.newer("26.04.08+26.1-fabric","26.4.7+26.1-fabric")&&
                !Mods.newer("26.05.17-26.1-fabric","26.05.18-26.1-fabric")&&
                !Mods.newer("26.05.19-26.1-neoforge","26.05.18-26.1-fabric")&&
                !Mods.newer("26.05.19+26.2","26.05.18+26.1"),"suffix and downgrade checks");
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
        Path transfer=CONFIG.resolve("transfer.properties");
        expect(read(transfer).getProperty("encryptedModTransfer").equals("true"),"encrypted transfer enabled by default");
        Files.write(transfer,Collections.singletonList("encryptedModTransfer=false"),UTF_8);
        Host.refresh();
        expect(Host.current.isEmpty()&&run(client,true).contains("Files staged 0")&&
                Files.notExists(client.resolve("pulsepatch-port-updates")),"pause transfer without blocking login");
        Files.write(transfer,Collections.singletonList("encryptedModTransfer=bad"),UTF_8);
        Host.refresh();
        expect(Host.current.isEmpty(),"invalid switch keeps distribution off");
        Files.write(transfer,Collections.singletonList("encryptedModTransfer=true"),UTF_8);
        jar(server,"api_probe","0.155.3+26.1.2");
        Path localNewer=jar(mods,"api_probe","0.155.5+26.1.2");
        String localHash=digest(localNewer);
        Host.refresh();
        expect(Host.current.size()==3,"resume after reload");
        String refusal=run(client,false);
        expect(refusal.contains("FIXTURE REJECT")&&Files.notExists(client.resolve("pulsepatch-port-updates"))&&digest(old).equals(oldHash)
                &&digest(other).equals(otherHash),"decline before staging");
        String downloaded=run(client,true);
        expect(downloaded.contains("Files staged 2")&&downloaded.contains("Skip newer api_probe"),
                "TLS update and missing file while skipping newer client");
        Path fresh=mods.resolve("pulse-older-"+digest(src).substring(0,16)+".jar");
        Path fresh2=mods.resolve("pulse-absent-"+digest(missing).substring(0,16)+".jar");
        for(int i=0;i<100&&Files.notExists(fresh2);i++)Thread.sleep(100);
        expect(Files.notExists(old)&&digest(fresh).equals(digest(src))&&digest(fresh2).equals(digest(missing))&&digest(other).equals(otherHash),"install and retire only matching old file");
        expect(run(client,true).contains("Files staged 0"),"second connection matched");
        Path date=jar(server,"dated","26.05.18-26.1-fabric");
        Path previous=jar(mods,"dated","26.5.18-26.1-fabric");
        Host.refresh();
        expect(run(client,true).contains("Files staged 0"),"padded date already installed");
        jar(server,"dated","26.05.19-26.1-fabric");Host.refresh();
        expect(run(client,true).contains("Files staged 1"),"TLS dated upgrade");
        Path upgraded=mods.resolve("pulse-dated-"+digest(date).substring(0,16)+".jar");
        for(int i=0;i<100&&Files.notExists(upgraded);i++)Thread.sleep(100);
        expect(Files.notExists(previous)&&digest(upgraded).equals(digest(date))&&run(client,true).contains("Files staged 0"),
                "dated upgrade installed and matched");
        jar(server,"older","1.0");Host.refresh();
        String skipped=run(client,true);
        expect(skipped.contains("Files staged 0")&&skipped.contains("Skip newer older")&&digest(localNewer).equals(localHash)
                &&Files.exists(fresh)&&Mods.newer("1.10","1.9")&&!Mods.newer("1.8","2.0"),"no downgrade or prompt for newer versions");
        Host.listener.close();
        log("OK "+WIRE);
    }
}
