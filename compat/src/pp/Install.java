package pp;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static pp.Setup.*;

/** Only the installed mod JAR is on this helper's class path. The plan is never read from disk. */
public final class Install {
    static Process helper;
    static OutputStream lifetime;
    static final class Change {
        String id,hash,name,oldHash;
        Path target(Path mods){return mods.resolve("pulse-"+id+"-"+hash.substring(0,16)+".jar");}
        Path staged(Path dir){return dir.resolve(hash+".bin");}
        Path original(Path mods)throws IOException{
            Path p=mods.resolve(name).normalize();
            check(p.getParent().equals(mods)&&p.getFileName().toString().equals(name)&&name.toLowerCase(Locale.ROOT).endsWith(".jar"),"Unsafe path");
            return p;
        }
    }
    static Path self()throws Exception{
        java.net.URI uri=Install.class.getProtectionDomain().getCodeSource().getLocation().toURI();
        if("file".equalsIgnoreCase(uri.getScheme())){
            Path jar=Paths.get(uri);
            if(Files.isRegularFile(jar,NOFOLLOW_LINKS))return jar;
        }
        // SecureJarHandler may report a virtual union: location. Resolve the loader's actual mod file.
        Path path=Mods.loadedPath("pulsepatch");
        check(path!=null&&Files.isRegularFile(path,NOFOLLOW_LINKS),"Cannot locate PulsePatch JAR");
        return path.toAbsolutePath();
    }
    static Path trustFile(String id)throws IOException{
        if(id.isEmpty())return CONFIG.resolve("client.properties");
        check(id.matches("[0-9a-f]{64}"),"Invalid trust ID");
        Path dir=CONFIG.resolve("trusted");
        Files.createDirectories(dir);
        check(Files.isDirectory(dir,NOFOLLOW_LINKS),"Invalid trust directory");
        return dir.resolve(id+".properties");
    }
    static void arm(Path batch,List<Change> changes,String id,String fingerprint)throws Exception{
        Path jar=self();
        Process p=new ProcessBuilder(tool(File.separatorChar=='\\'?"javaw":"java"),"-Xmx96m","-cp",
                jar.toString(),"pp.Install").directory(ROOT.toFile()).redirectError(batch.resolve("install.log").toFile()).start();
        try{
            DataOutputStream out=new DataOutputStream(p.getOutputStream());
            out.writeUTF(batch.getFileName().toString());
            out.writeUTF(id);out.writeUTF(fingerprint);
            out.writeInt(changes.size());
            for(Change c:changes){out.writeUTF(c.id);out.writeUTF(c.hash);out.writeUTF(c.name);out.writeUTF(c.oldHash);}
            out.flush();
            check(p.getInputStream().read()==1,"Installer not ready");
            // An open pipe lasts until this JVM closes. No temporary executable or shell script.
            out.writeByte(1);out.flush();lifetime=out;helper=p;
        }catch(Exception e){p.destroy();throw e;}
    }
    public static void main(String[] argv)throws Exception{
        DataInputStream in=new DataInputStream(System.in);
        Path batch=ROOT.resolve("pulsepatch-port-updates").resolve(UUID.fromString(in.readUTF()).toString());
        Path trust=trustFile(in.readUTF());
        String fingerprint=in.readUTF();int count=in.readInt();
        check(count>0&&count<=512,"Invalid count");
        List<Change> changes=new ArrayList<>();
        Set<String> ids=new HashSet<>();
        for(int i=0;i<count;i++){
            Change c=new Change();c.id=in.readUTF();c.hash=in.readUTF();c.name=in.readUTF();c.oldHash=in.readUTF();
            check(c.id.matches("[a-z][a-z0-9_-]{1,63}")&&ids.add(c.id)&&c.hash.matches("[0-9a-f]{64}"),"Bad plan");
            changes.add(c);
        }
        System.out.write(1);System.out.flush();
        if(in.read()!=1||in.read()!=-1)return;
        Thread.sleep(1000);
        check(digest(trust).equals(fingerprint),"Changed trust");
        apply(batch,changes);
        Files.write(batch.resolve("installed.txt"),Arrays.asList("Installed "+count),StandardOpenOption.CREATE_NEW);
    }
    static void move(Path a,Path b)throws Exception{
        for(int i=0;;i++)try{Files.move(a,b);return;}catch(AccessDeniedException e){if(i>=24)throw e;Thread.sleep(250);}
    }
    static void apply(Path batch,List<Change> changes)throws Exception{
        Path mods=ROOT.resolve("mods");
        check(Files.isDirectory(mods,NOFOLLOW_LINKS)&&Files.isDirectory(batch,NOFOLLOW_LINKS)
            &&Files.isDirectory(batch.getParent(),NOFOLLOW_LINKS),"Unsafe directory");
        for(Change c:changes){
            check(Files.notExists(c.target(mods),NOFOLLOW_LINKS)&&digest(c.staged(batch)).equals(c.hash),"Changed payload");
            if(!c.name.isEmpty())check(digest(c.original(mods)).equals(c.oldHash),"Changed original");
        }
        Map<Path,Path> originals=new LinkedHashMap<>(),added=new LinkedHashMap<>();
        try{
            for(Change c:changes)if(!c.name.isEmpty()){
                Path old=c.original(mods),saved=batch.resolve(c.id+".previous");
                move(old,saved);originals.put(saved,old);
                check(digest(saved).equals(c.oldHash),"Original changed");
            }
            for(Change c:changes){
                Path dest=c.target(mods);move(c.staged(batch),dest);added.put(dest,c.staged(batch));
                check(digest(dest).equals(c.hash),"Bad installation");
            }
        }catch(Exception failure){
            for(Map.Entry<Path,Path> e:added.entrySet())try{move(e.getKey(),e.getValue());}catch(Exception ex){failure.addSuppressed(ex);}
            for(Map.Entry<Path,Path> e:originals.entrySet())try{move(e.getKey(),e.getValue());}catch(Exception ex){failure.addSuppressed(ex);}
            throw failure;
        }
        for(Change c:changes)if(!c.name.isEmpty()){
            Path saved=batch.resolve(c.id+".previous");
            check(digest(saved).equals(c.oldHash),"Changed backup");Files.delete(saved);
        }
    }
}
