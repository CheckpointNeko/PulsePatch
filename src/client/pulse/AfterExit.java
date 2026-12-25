package pulse;

import com.google.gson.*;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.zip.*;
import net.fabricmc.loader.api.Version;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static pulse.Distribution.*;

/**
 * Local installer run with the installed client, Fabric Loader and Gson. Downloaded files never
 * appear on this process's class path. The install plan comes from the parent via stdin.
 */
public final class AfterExit {
    public record Change(Item item,String oldName,String oldVersion,String oldHash) {
        public String target() {return "pulse-"+item.id()+"-"+item.hash().substring(0,16)+".jar";}
        public String payload() {return "mod-"+item.hash()+".bin";}
        public void write(DataOutputStream out) throws IOException {
            out.writeUTF(item.id());out.writeUTF(item.version());out.writeInt(item.size());
            out.writeUTF(item.hash());out.write(item.proof());
            out.writeUTF(oldName);out.writeUTF(oldVersion);out.writeUTF(oldHash);
        }
        static Change read(DataInputStream in) throws IOException {
            var item=new Item(in.readUTF(),in.readUTF(),in.readInt(),in.readUTF(),in.readNBytes(64));
            return new Change(item,in.readUTF(),in.readUTF(),in.readUTF());
        }
    }
    static void require(boolean ok,String reason) throws IOException {
        if(!ok) throw new IOException(reason);
    }
    static Path regular(Path path) throws IOException {
        require(Files.isRegularFile(path,NOFOLLOW_LINKS),"Missing or linked file "+path.getFileName());
        return path;
    }
    static Path dir(Path path) throws IOException {
        require(Files.isDirectory(path,NOFOLLOW_LINKS),"Missing or linked directory "+path.getFileName());
        return path;
    }
    static String metadata(Path path,String wanted,String version,boolean incoming) throws Exception {
        try(ZipFile zip=new ZipFile(regular(path).toFile())) {
            ZipEntry entry=zip.getEntry("fabric.mod.json");
            if (entry==null && wanted==null) return "";
            require(entry!=null && entry.getSize()>=0 && entry.getSize()<=1024*1024,"Missing or invalid Fabric metadata");
            byte[] bytes;
            try(var in=zip.getInputStream(entry)){bytes=in.readNBytes(1024*1024+1);}
            require(bytes.length<=1024*1024,"Oversized metadata");
            var data=JsonParser.parseString(new String(bytes,UTF_8)).getAsJsonObject();
            String found=data.get("id").getAsString();
            if(wanted!=null){
                require(found.equals(wanted),"模组 ID 不符，清单为 "+wanted+"，文件为 "+found);
                String declared=data.get("version").getAsString();
                // The signed catalog uses Fabric's display form (e.g. 26.05.18 -> 26.5.18).
                // Do not compare precedence: builds and prerelease text must still match exactly.
                String loaded=Version.parse(declared).getFriendlyString();
                require(version.equals(loaded),"模组 "+wanted+" 版本不符，清单为 "+version+"，文件为 "+declared);
                if(incoming) require(!data.has("environment") || "*".equals(data.get("environment").getAsString()),"Not universal "+wanted);
            }
            return found;
        }
    }

    public static void main(String[] args) {
        try {
            var in=new DataInputStream(new BufferedInputStream(System.in));
            long pid=in.readLong();
            var parent=ProcessHandle.current().parent().orElseThrow();
            require(parent.pid()==pid,"Unexpected parent");
            String batch=UUID.fromString(in.readUTF()).toString();
            String fingerprint=in.readUTF();
            String trustId=in.readUTF();
            // Private parent pipe only. Never read a verification key supplied by a staged JAR.
            int length=in.readInt();
            require(length>0 && length<=96,"Invalid catalog key length");
            PublicKey signer=catalogKey(in.readNBytes(length));
            int count=in.readInt();
            require(count>=1 && count<=1024,"Bad count");
            List<Change> changes=new ArrayList<>();
            for(int i=0;i<count;i++) changes.add(Change.read(in));
            Class.forName("com.google.gson.JsonParser");
            Version.parse("1.0"); // Fail before READY if the installed loader cannot be used.
            Path home=Path.of("").toRealPath();
            Path stage=dir(dir(home.resolve("pulsepatch-updates")).resolve(batch));
            System.err.println("Waiting for Minecraft to close. Batch "+batch);
            System.out.println("READY");
            System.out.flush();
            if(in.read()!=1) return;
            parent.onExit().join();
            apply(home,stage,batch,fingerprint,changes,signer,trustId);
            Files.writeString(stage.resolve("installed.txt"),"Installed "+count+" verified mod(s).",StandardOpenOption.CREATE_NEW);
            System.err.println("Installed "+count+" verified mod(s).");
        } catch(Throwable t) {t.printStackTrace(System.err);System.exit(1);}
    }

    static void apply(Path home,Path stage,String batch,String fingerprint,List<Change> changes) throws Exception {
        apply(home,stage,batch,fingerprint,changes,null);
    }
    static void apply(Path home,Path stage,String batch,String fingerprint,List<Change> changes,PublicKey signer) throws Exception {
        apply(home,stage,batch,fingerprint,changes,signer,"");
    }
    static Path trustFile(Path home,String id)throws IOException{
        Path root=home.resolve("config/pulsepatch");
        if(id.isEmpty())return root.resolve("verify.der");
        require(id.matches("[0-9a-f]{64}"),"Invalid server identity");
        Path trusted=root.resolve("trusted");
        if(!Files.notExists(trusted,NOFOLLOW_LINKS))dir(trusted);
        return trusted.resolve(id+".der");
    }
    static void apply(Path home,Path stage,String batch,String fingerprint,List<Change> changes,PublicKey signer,String trustId) throws Exception {
        Path mods=dir(home.resolve("mods"));
        Path pub=regular(trustFile(home,trustId));
        PublicKey key=Release.verifier(pub);
        require(Release.hex(key.getEncoded()).equals(fingerprint),"Publisher changed");
        Map<String,Path> old=new LinkedHashMap<>();
        Set<String> ids=new HashSet<>();
        for(Change change:changes) {
            var item=change.item();
            require(ids.add(item.id()) && !Set.of("java","fabricloader","minecraft","pulsepatch").contains(item.id()),"Forbidden ID");
            Path file=regular(stage.resolve(change.payload()));
            require(item.approved(signer==null?key:signer) && Files.size(file)==item.size() && digest(file).equals(item.hash()),"Unverified payload "+item.id());
            metadata(file,item.id(),item.version(),true);
            require(Files.notExists(mods.resolve(change.target()),NOFOLLOW_LINKS),"Destination already exists");
            if(!change.oldName().isEmpty()) {
                Path path=mods.resolve(change.oldName()).normalize();
                require(path.getParent().equals(mods) && path.getFileName().toString().equals(change.oldName()) &&
                    change.oldName().toLowerCase(Locale.ROOT).endsWith(".jar"),"Bad original name");
                metadata(path,item.id(),change.oldVersion(),false);
                require(digest(path).equals(change.oldHash()),"Local JAR changed "+item.id());
                old.put(item.id(),path);
            }
        }
        // Detect a second copy added between the login attempt and shutdown.
        try (var list=Files.list(mods)) {
            for(Path path:list.filter(p->p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar")).toList()) {
                if(Files.isSymbolicLink(path)) continue;
                String id;
                try {id=metadata(path,null,null,false);}
                catch(Exception ignored){continue;}
                if(ids.contains(id)) require(path.equals(old.get(id)),"Duplicate local ID "+id);
            }
        }
        var moved=new LinkedHashMap<Path,Path>();
        var installed=new LinkedHashMap<Path,Path>();
        try {
            for(var c:changes) {
                Path path=old.get(c.item().id());
                if(path==null) continue;
                Path saved=stage.resolve("previous-"+c.item().id()+".tmp");
                move(path,saved);
                moved.put(saved,path);
                require(digest(regular(saved)).equals(c.oldHash()),"Original changed while moving");
            }
            for(Change change:changes) {
                Path src=stage.resolve(change.payload()),dest=mods.resolve(change.target());
                move(src,dest);
                installed.put(dest,src);
            }
            for(Change change:changes) {
                Path dest=regular(mods.resolve(change.target()));
                require(digest(dest).equals(change.item().hash()),"Installed hash mismatch for "+change.item().id());
                metadata(dest,change.item().id(),change.item().version(),true);
            }
        } catch(Exception failure) {
            for(var e:installed.entrySet()) try {move(e.getKey(),e.getValue());} catch(Exception ex){failure.addSuppressed(ex);}
            for(var e:moved.entrySet()) try {move(e.getKey(),e.getValue());} catch(Exception ex){failure.addSuppressed(ex);}
            throw failure;
        }
        // The replacement batch is complete. Only retire verified originals moved by this transaction.
        for(Change change:changes) {
            if(change.oldName().isEmpty())continue;
            Path saved=stage.resolve("previous-"+change.item().id()+".tmp");
            require(moved.containsKey(saved) && digest(regular(saved)).equals(change.oldHash()),"Refuse to delete changed original");
            for(int attempt=0;;attempt++) {
                try {Files.delete(saved);break;}
                catch(FileSystemException e){if(attempt>=10)throw e;Thread.sleep(250);}
            }
            System.err.println("Deleted verified original "+change.oldName()+" after installing "+change.item().version());
        }
    }
    private static void move(Path src,Path dst) throws Exception {
        for(int attempt=0;;attempt++) {
            try {Files.move(src,dst);return;}
            catch(FileAlreadyExistsException e){throw e;}
            catch(FileSystemException e){if(attempt>=10)throw e;Thread.sleep(250);}
        }
    }
}
