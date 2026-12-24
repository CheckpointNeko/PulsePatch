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
    // A launcher may leave multiple versions in mods. Only the loader can identify the
    // active file. Never infer it from a filename, directory iteration order or mtime.
    static Path loadedPath(String id)throws Exception{
        if("fabric".equals(LOADER)){
            Class<?> loader=Class.forName("net.fabricmc.loader.api.FabricLoader");
            Object instance=loader.getMethod("getInstance").invoke(null);
            Optional<?> mod=(Optional<?>)loader.getMethod("getModContainer",String.class).invoke(instance,id);
            if(!mod.isPresent())return null;
            Object origin=Class.forName("net.fabricmc.loader.api.ModContainer").getMethod("getOrigin").invoke(mod.get());
            Class<?> type=Class.forName("net.fabricmc.loader.api.metadata.ModOrigin");
            if(!"PATH".equals(type.getMethod("getKind").invoke(origin).toString()))return null;
            List<?> paths=(List<?>)type.getMethod("getPaths").invoke(origin);
            return paths.size()==1?(Path)paths.get(0):null;
        }
        String prefix=MC.equals("1.20.1")?"net.minecraftforge":"net.neoforged";
        Class<?> list=Class.forName(prefix+".fml.ModList");
        Object instance=list.getMethod("get").invoke(null);
        java.lang.reflect.Method resolve=list.getMethod("getModFileById",String.class);
        Object info=resolve.invoke(instance,id);
        if(info==null)return null;
        java.lang.reflect.Method getFile=resolve.getReturnType().getMethod("getFile");
        Object file=getFile.invoke(info);
        return (Path)getFile.getReturnType().getMethod("getFilePath").invoke(file);
    }
    interface Resolver { Path resolve(String id)throws Exception; }
    static Map<String,FileMod> scan(Set<String> ambiguous)throws Exception{
        return scan(DIR,Mods::loadedPath,ambiguous);
    }
    static Map<String,FileMod> scan(Path dir,Resolver resolver,Set<String> ambiguous)throws Exception{
        Map<String,FileMod> files=new TreeMap<>();
        Map<String,List<FileMod>> groups=new TreeMap<>();
        check(Files.isDirectory(dir,NOFOLLOW_LINKS),"Invalid mods directory");
        try(DirectoryStream<Path> paths=Files.newDirectoryStream(dir)){
            for(Path p:paths){
                String name=p.getFileName().toString();
                if(!name.toLowerCase(Locale.ROOT).endsWith(".jar")||name.startsWith("."))continue;
                FileMod mod=inspect(p);
                if(mod==null||RESERVED.contains(mod.id))continue;
                groups.computeIfAbsent(mod.id,k->new ArrayList<>()).add(mod);
            }
        }
        for(Map.Entry<String,List<FileMod>> group:groups.entrySet()){
            List<FileMod> candidates=group.getValue();
            String id=group.getKey();
            if(candidates.size()==1){files.put(id,candidates.get(0));continue;}
            FileMod selected=null;
            try{
                Path active=resolver.resolve(id);
                if(active!=null&&Files.isRegularFile(active,NOFOLLOW_LINKS)){
                    for(FileMod mod:candidates)if(Files.isSameFile(mod.path,active)){
                        if(selected!=null){selected=null;break;}
                        selected=mod;
                    }
                }
            }catch(Exception|LinkageError e){selected=null;log("Cannot resolve "+id+": "+e);}
            if(selected==null){
                ambiguous.add(id);log("Duplicate ID, no unique loaded file: "+id);
            }else{
                files.put(id,selected);log("Duplicate ID "+id+"; active file "+selected.path.getFileName());
            }
        }
        return files;
    }
    private static final Pattern RELEASE=Pattern.compile("([0-9]+(?:\\.[0-9]+)*)([-+][a-zA-Z0-9_+.-]+)?");
    // Keep release qualifiers, build metadata and game/loader suffixes byte-for-byte.
    // Only decimal components may be compared numerically.
    static boolean sameVersion(String a,String b){
        if(a.equals(b))return true;
        Matcher x=RELEASE.matcher(a),y=RELEASE.matcher(b);
        if(!x.matches()||!y.matches()||!Objects.equals(x.group(2),y.group(2)))return false;
        String[] left=x.group(1).split("\\."),right=y.group(1).split("\\.");
        return left.length==right.length&&compareNumbers(left,right)==0;
    }
    static boolean newer(String next,String old){
        Matcher x=RELEASE.matcher(next),y=RELEASE.matcher(old);
        return x.matches()&&y.matches()&&Objects.equals(x.group(2),y.group(2))&&
            compareNumbers(x.group(1).split("\\."),y.group(1).split("\\."))>0;
    }
    private static int compareNumbers(String[] a,String[] b){
        for(int i=0;i<Math.max(a.length,b.length);i++){
            int n=new java.math.BigInteger(i<a.length?a[i]:"0").compareTo(new java.math.BigInteger(i<b.length?b[i]:"0"));
            if(n!=0)return n;
        }
        return 0;
    }
}
