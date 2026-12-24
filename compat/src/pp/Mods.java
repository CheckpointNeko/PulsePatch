package pp;
import com.google.gson.*;
import java.nio.file.*;
import java.io.*;
import java.util.*;
import java.util.regex.*;
import java.util.jar.*;
import java.util.zip.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static pp.Setup.*;

final class Mods {
    static final Path DIR=ROOT.resolve("mods");
    static final Set<String> RESERVED=new HashSet<>(Arrays.asList("minecraft","java","fabricloader","pulsepatch","neoforge","forge"));
    static final class FileMod {
        final Path path;final String id,version;final boolean universal;
        FileMod(Path p,String i,String v,boolean u)throws IOException{
            check(valid(i,v),"Invalid mod identity "+p.getFileName());
            path=p;id=i;version=v;universal=u;
        }
    }
    static boolean valid(String id,String v){
        return id.matches("[a-z][a-z0-9_-]{1,63}")&&v.matches("[0-9a-zA-Z_+.-]{1,128}");
    }
    static String toml(String body,String key)throws IOException{
        Matcher m=Pattern.compile("(?m)^\\s*"+key+"\\s*=\\s*['\"]([^'\"\\r\\n]+)['\"]\\s*(?:#.*)?$").matcher(body);
        check(m.find(),"Unresolved TOML "+key);return m.group(1);
    }
    @SuppressWarnings("deprecation") // Also runs on Gson 2.8.0 bundled by Minecraft 1.14
    static FileMod inspect(Path p)throws Exception{
        check(Files.isRegularFile(p,NOFOLLOW_LINKS),"Not regular JAR");
        try(ZipFile z=new ZipFile(p.toFile())){
            boolean fabric="fabric".equals(LOADER);
            ZipEntry e=z.getEntry(fabric?"fabric.mod.json":"META-INF/neoforge.mods.toml");
            if(!fabric&&e==null)e=z.getEntry("META-INF/mods.toml");
            if(e==null)return null;
            String body;
            try(InputStream in=z.getInputStream(e)){body=new String(readBytes(in,1048576),UTF_8);}
            if(fabric){
                JsonObject obj=new JsonParser().parse(body).getAsJsonObject();
                return new FileMod(p,obj.get("id").getAsString(),obj.get("version").getAsString(),
                        !obj.has("environment")||"*".equals(obj.get("environment").getAsString()));
            }
            String[] sections=body.split("(?m)^\\s*\\[\\[mods\\]\\]\\s*(?:#.*)?$");
            check(sections.length==2,"Only single-ID NeoForge files are supported");
            String main=sections[1].split("(?m)^\\s*\\[",2)[0];
            String id=toml(main,"modId"),version=toml(main,"version");
            if(version.equals("$"+"{file.jarVersion}")){
                ZipEntry mf=z.getEntry("META-INF/MANIFEST.MF");check(mf!=null,"No manifest");
                try(InputStream in=z.getInputStream(mf)){
                    version=new Manifest(new ByteArrayInputStream(readBytes(in,1048576))).getMainAttributes().getValue("Implementation-Version");
                }
                check(version!=null,"No implementation version");
            }
            return new FileMod(p,id,version,true);
        }
    }
    static Map<String,FileMod> scan()throws Exception{
        Map<String,FileMod> files=new TreeMap<>();
        check(Files.isDirectory(DIR,NOFOLLOW_LINKS),"Invalid mods directory");
        try(DirectoryStream<Path> paths=Files.newDirectoryStream(DIR)){
            for(Path p:paths){
                String name=p.getFileName().toString();
                if(!name.toLowerCase(Locale.ROOT).endsWith(".jar")||name.startsWith("."))continue;
                FileMod mod=inspect(p);
                if(mod==null||RESERVED.contains(mod.id))continue;
                check(files.put(mod.id,mod)==null,"Duplicate ID "+mod.id);
            }
        }
        return files;
    }
    // Refuse ambiguous, equal or descending versions. Compare dotted numeric releases only.
    static boolean newer(String next,String old){
        if(!next.matches("\\d+(\\.\\d+)*")||!old.matches("\\d+(\\.\\d+)*"))return false;
        String[] a=next.split("\\."),b=old.split("\\.");
        for(int i=0;i<Math.max(a.length,b.length);i++){
            int n=new java.math.BigInteger(i<a.length?a[i]:"0").compareTo(new java.math.BigInteger(i<b.length?b[i]:"0"));
            if(n!=0)return n>0;
        }
        return false;
    }
}
