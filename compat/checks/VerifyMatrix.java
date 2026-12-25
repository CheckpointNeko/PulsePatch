import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.jar.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Run with JDK 25 from repository root after building. No game accounts or downloads. */
class VerifyMatrix {
    public static void main(String[] args)throws Exception{
        Path dir=args.length==0?Path.of("dist/preview"):Path.of(args[0]);
        Set<String> targets=new HashSet<>();
        Set<String> sums=new TreeSet<>(Files.readAllLines(dir.resolve("SHA256SUMS.txt")));
        int f=0,n=0;
        for(String row:Files.readAllLines(dir.resolve("versions.csv")).stream().skip(1).toList()){
            String[] a=row.split(",");
            boolean fabric=a[1].equals("fabric");
            if(fabric)f++;else n++;
            String id=a[1]+"/"+a[0];
            if(!targets.add(id))throw new IOException("Duplicate "+id);
            Path path=dir.resolve(a[4]);
            String h=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path)));
            if(!sums.remove(h+"  "+a[4]))throw new IOException("Digest mismatch "+path);
            try(JarFile j=new JarFile(path.toFile())){
                String desc=fabric?"fabric.mod.json":a[0].matches("1\\.20\\.[1-4]")?"META-INF/mods.toml":"META-INF/neoforge.mods.toml";
                String meta=new String(j.getInputStream(j.getEntry(desc)).readAllBytes(),UTF_8);
                if(!meta.contains(fabric?"\"minecraft\":\"="+a[0]+"\"":"versionRange=\"["+a[0]+"]\""))throw new IOException("Metadata "+id);
                Properties p=new Properties();p.load(j.getInputStream(j.getEntry("pp/target.properties")));
                if(!"transfer-settings".equals(p.getProperty("revision"))||j.getEntry("pulse/config/TransferSettings.class")==null||
                   j.getEntry("pulse/review/Consent.class")==null||
                   j.getEntry("pulse/review/GameReview.class")==null||j.getEntry("pulse/review/ReviewDialog.class")!=null)
                    throw new IOException("Missing in-game consent UI "+id);
                if(!p.getProperty("mc").equals(a[0])||!p.getProperty("loader").equals(a[1]))throw new IOException("Profile "+id);
                for(var e:j.stream().toList()){
                    if(e.getName().endsWith(".class")){
                        try(DataInputStream input=new DataInputStream(j.getInputStream(e))){
                            if(input.readInt()!=0xcafebabe||input.readUnsignedShort()!=0||input.readUnsignedShort()!=52)throw new IOException("Bytecode "+id);
                        }
                    }else if(!Set.of("META-INF/MANIFEST.MF",desc,"pp/target.properties","pulsepatch.port.json","pack.mcmeta").contains(e.getName()))
                        throw new IOException("Unexpected resource "+e.getName());
                }
            }
            Process proc=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),"-jar",path.toString()).redirectErrorStream(true).start();
            String output=new String(proc.getInputStream().readAllBytes(),UTF_8);
            if(proc.waitFor()!=0||!output.contains("PulsePatch/port/1/"+id+"\n")&&!output.contains("PulsePatch/port/1/"+id+"\r\n"))
                throw new IOException("CLI "+id);
        }
        if(f!=50||n!=25||!sums.isEmpty())throw new IOException("Incomplete matrix");
        System.out.println("OK - 50 Fabric, 25 NeoForge. JAR hashes, descriptors, bytecode, resource list and CLI.");
    }
}
