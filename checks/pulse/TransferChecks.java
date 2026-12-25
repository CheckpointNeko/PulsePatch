package pulse;

import java.nio.file.*;
import java.util.*;
import net.fabricmc.loader.api.Version;
import pulse.config.TransferSettings;
import static java.nio.charset.StandardCharsets.UTF_8;

public final class TransferChecks {
    private static int count;
    private static void check(boolean ok,String name){
        if(!ok)throw new AssertionError(name);
        count++;
    }
    static void versions(String local,String server,boolean skip)throws Exception{
        check(ClientVersions.newer(Version.parse(local),server)==skip,local+" -> "+server);
    }
    public static void main(String[] args)throws Exception {
        versions("0.155.5+26.1.2","0.155.3+26.1.2",true);
        versions("0.155.3+26.1.2","0.155.5+26.1.2",false);
        versions("1.10.0","1.9.0",true);
        versions("1.0.0","1.0.0",false);
        versions("26.05.19-26.1-fabric","26.5.18-26.1-fabric",true);
        versions("1.0.0","1.0.0-beta.1",true);
        versions("1.0.0-rc.1","1.0.0",false);
        versions("1.0.0+build.3","1.0.0+build.2",false);
        versions("snapshot-z","snapshot-a",false);
        versions("2.0","unknown",false);
        Path dir=Files.createTempDirectory(Path.of("build"),"transfer-");
        Path path=dir.resolve("transfer.properties");
        List<String> warnings=new ArrayList<>();
        try{
            check(TransferSettings.enabled(dir,warnings::add),"default");
            check(Files.readString(path).contains("encryptedModTransfer=true"),"created file");
            check(TransferSettings.load(dir,warnings::add).requireKey,"strict default");
            Files.writeString(path,"encryptedModTransfer=true\n",UTF_8);
            check(TransferSettings.load(dir,warnings::add).requireKey,"legacy strict");
            Files.writeString(path,"encryptedModTransfer=true\nrequirePreinstalledKey=false\n",UTF_8);
            TransferSettings automatic=TransferSettings.load(dir,warnings::add);
            check(automatic.transfer&&!automatic.requireKey,"first use");
            String off="\uFEFF# example\n encryptedModTransfer = false\n";
            Files.writeString(path,off,UTF_8);
            check(!TransferSettings.enabled(dir,warnings::add)&&warnings.isEmpty(),"disabled");
            check(Files.readString(path).equals(off),"preserve user file");
            for(String invalid:List.of("","transfer=true","encryptedModTransfer=no",
                    "encryptedModTransfer=true\nrequirePreinstalledKey=false\nrequirePreinstalledKey=true",
                    "encryptedModTransfer=false\nencryptedModTransfer=true")){
                warnings.clear();Files.writeString(path,invalid,UTF_8);
                check(!TransferSettings.enabled(dir,warnings::add)&&warnings.size()==1,"invalid configuration");
            }
            Files.writeString(path,"encryptedModTransfer = true\n",UTF_8);
            check(TransferSettings.enabled(dir,warnings::add),"re-enabled");
        }finally{Files.deleteIfExists(path);Files.deleteIfExists(dir);}
        System.out.println("PASS "+count+" transfer and version checks");
    }
}
