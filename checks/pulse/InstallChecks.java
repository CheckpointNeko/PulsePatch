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
        var old=jar(mods.resolve("custom name.jar"),"sample","1.0");
        var other=jar(mods.resolve("leave.jar"),"other","1.0");
        var otherHash=digest(other);
        var stage=Files.createDirectory(home.resolve("stage"));
        var newer=jar(stage.resolve("incoming"),mode.equals("wrong-id")?"another":"sample","2.0");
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
    public static void main(String[] args) throws Exception {
        for(String mode:List.of("bad-new","changed-old","duplicate","wrong-id","success",
                "auto-no-key","auto-wrong-key","auto-pin-changed","auto-success")) check(mode);
    }
}
