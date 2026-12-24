package pulse;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.jar.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static pulse.Distribution.*;
import static pulse.AfterExit.*;

public final class InstallChecks {
    static Path jar(Path file,String id,String version) throws Exception {
        try(var out=new JarOutputStream(Files.newOutputStream(file))){
            out.putNextEntry(new JarEntry("fabric.mod.json"));
            out.write(("{\"schemaVersion\":1,\"id\":\""+id+"\",\"version\":\""+version+"\"}").getBytes(UTF_8));
            out.closeEntry();
        }
        return file;
    }
    static void check(String mode) throws Exception {
        var home=Files.createTempDirectory(Path.of("build"),"install-test-").toRealPath();
        var keys=KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        var pk=keys.getPublic().getEncoded();
        Files.write(Files.createDirectories(home.resolve("config/pulsepatch")).resolve("verify.der"),pk);
        var mods=Files.createDirectory(home.resolve("mods"));
        boolean padded=mode.equals("auto-padded-success");
        var old=jar(mods.resolve("custom name.jar"),"sample",padded?"01.00":"1.0");
        var other=jar(mods.resolve("leave.jar"),"other","1.0");
        var otherHash=digest(other);
        var stage=Files.createDirectory(home.resolve("stage"));
        var newer=jar(stage.resolve("incoming"),mode.equals("wrong-id")?"another":"sample",padded?"02.00":"2.0");
        var desc=new Item("sample","2.0",(int)Files.size(newer),digest(newer),new byte[64]);
        var temp=KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        var signer=mode.startsWith("auto")?temp:keys;
        var item=new Item(desc.id(),desc.version(),desc.size(),desc.hash(),sign(signer.getPrivate(),desc.message()));
        var change=new Change(item,old.getFileName().toString(),"1.0",digest(old));
        Path src=Files.move(newer,stage.resolve(change.payload()));
        if(mode.equals("changed-old")) Files.write(old,new byte[]{1},StandardOpenOption.APPEND);
        if(mode.equals("bad-new")) Files.write(src,new byte[]{1},StandardOpenOption.APPEND);
        if(mode.equals("duplicate")) Files.copy(old,mods.resolve("other-copy.jar"));
        String before=digest(old);
        boolean ok=true;
        if(mode.equals("auto-pin-changed")) Files.write(home.resolve("config/pulsepatch/verify.der"),temp.getPublic().getEncoded());
        PublicKey authenticated=mode.equals("auto-wrong-key") ? keys.getPublic() : catalogKey(temp.getPublic().getEncoded());
        try {
            if(mode.startsWith("auto") && !mode.equals("auto-no-key"))
                apply(home,stage,"test",Release.hex(pk),List.of(change),authenticated);
            else apply(home,stage,"test",Release.hex(pk),List.of(change));
        }
        catch(Exception ex){ok=false;}
        if(!digest(other).equals(otherHash) || ok!=mode.endsWith("success")) throw new AssertionError(mode);
        if(ok) {
            if(Files.exists(old)||!digest(mods.resolve(change.target())).equals(item.hash()))throw new AssertionError(mode);
            try(var files=Files.list(stage)){if(files.findAny().isPresent()) throw new AssertionError("cleanup");}
        } else if(!digest(old).equals(before)||Files.exists(mods.resolve(change.target()))) throw new AssertionError("failed update modified files");
        System.out.println("PASS "+mode);
    }
    static void versions() throws Exception {
        var root=Files.createTempDirectory(Path.of("build"),"version-test-");
        String[][] pairs={
            {"26.05.18-26.1-fabric","26.5.18-26.1-fabric","yes"},
            {"26.05.26-26.1-fabric","26.5.26-26.1-fabric","yes"},
            {"26.04.07+26.1-fabric","26.4.7+26.1-fabric","yes"},
            {"26.05.18-26.1-fabric","26.5.19-26.1-fabric","no"},
            {"26.05.18-26.1-fabric","26.5.18-26.1-forge","no"},
            {"26.04.07+26.1-fabric","26.4.7+26.2-fabric","no"},
            {"1.0+build.01","1.0+build.1","no"},
            {"1.0.0","1.0","no"},
            {"snapshot-001","snapshot-001","yes"},
            {"snapshot-001","snapshot-1","no"}
        };
        for(var row:pairs){
            Path file=jar(root.resolve("test.jar"),"sample",row[0]);
            boolean accepted=true;
            try {metadata(file,"sample",row[1],true);}
            catch(java.io.IOException e){accepted=false;}
            if(accepted!=row[2].equals("yes"))throw new AssertionError(Arrays.toString(row));
        }
        System.out.println("PASS "+pairs.length+" Fabric version checks");
    }
    public static void main(String[] args) throws Exception {
        versions();
        for(String mode:List.of("bad-new","changed-old","duplicate","wrong-id","success",
                "auto-no-key","auto-wrong-key","auto-pin-changed","auto-success","auto-padded-success")) check(mode);
    }
}
