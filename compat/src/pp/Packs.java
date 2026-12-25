package pp;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Stream;
import static pp.Setup.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.CREATE_NEW;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Only a dedicated server's actual console queue calls this. No remote file uploads or chat commands. */
public final class Packs {
    static final String RULES="pulsepatch-rules.properties";
    static Path live,history;
    static Path directory(Path p)throws IOException{
        Files.createDirectories(p);check(Files.isDirectory(p,NOFOLLOW_LINKS),"Unsafe directory: "+p);return p;
    }
    static void init()throws Exception{
        String name=read(ROOT.resolve("server.properties")).getProperty("level-name","world");
        Path world=ROOT.resolve(name).normalize();
        check(ROOT.equals(world.getParent())&&Files.isDirectory(world,NOFOLLOW_LINKS),"Requires standard level-name");
        live=directory(world.resolve("datapacks")).resolve("PulsePatchLive");
        history=directory(world.resolve("pulsepatch-port"));
        directory(CONFIG.resolve("inbox"));
    }
    public static synchronized String console(String input){
        String[] args=input.trim().split("\\s+");
        if(!args[0].equals("hotpatch"))return input;
        try{
            if(args.length==2&&args[1].equals("mods")){Host.refresh();return "list";}
            init();
            if(args.length==2&&args[1].equals("status")){
                log(Host.upload.status());
                log("Active: "+(Files.exists(live)?live:"none")+"; history: "+history);return "list";
            }
            boolean rollback=args.length==2&&args[1].equals("rollback");
            check(rollback||(args.length==3&&args[1].equals("apply")&&args[2].matches("[a-z0-9_-]{1,60}")),
                "Use hotpatch apply <name> | rollback | status | mods");
            boolean existing=Files.exists(live,NOFOLLOW_LINKS);
            if(existing)check(Files.isDirectory(live,NOFOLLOW_LINKS)&&Files.isRegularFile(live.resolve(RULES),NOFOLLOW_LINKS),"Live name occupied");
            Path marker=history.resolve("previous.txt"),previous=null;
            if(rollback){
                check(existing&&Files.isRegularFile(marker,NOFOLLOW_LINKS),"No history");
                previous=history.resolve(UUID.fromString(Files.readAllLines(marker,UTF_8).get(0)).toString());
                check(Files.isDirectory(previous,NOFOLLOW_LINKS),"Missing snapshot");
            }
            Path stage=Files.createTempDirectory(history,"stage-");
            Path source=rollback?previous:CONFIG.resolve("inbox").resolve(args[2]);
            Properties old=existing?read(live.resolve(RULES)):new Properties();
            Properties rules=prepare(stage,source,old,rollback);
            Path backup=history.resolve(UUID.randomUUID().toString());
            if(existing)Files.move(live,backup,StandardCopyOption.ATOMIC_MOVE);
            else{
                Files.createDirectory(backup);
                Files.copy(stage.resolve("pack.mcmeta"),backup.resolve("pack.mcmeta"));
                save(new Properties(),backup.resolve(RULES));
            }
            try{
                Files.move(stage,live,StandardCopyOption.ATOMIC_MOVE);
                Path tmp=Files.createTempFile(history,"pointer-",".tmp");
                Files.write(tmp,Collections.singletonList(backup.getFileName().toString()),UTF_8);
                Files.move(tmp,marker,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            }catch(Exception e){
                if(Files.exists(live))Files.move(live,stage);
                if(existing)Files.move(backup,live);
                throw e;
            }
            log("Queued vanilla reload for "+(rollback?"rollback":args[2])+", rules="+rules.size()+". Check the server reload log.");
            return "reload";
        }catch(Exception e){log("Rejected: "+e);return "list";}
    }
    @SuppressWarnings("deprecation")
    static void validateJson(Path file,boolean meta)throws Exception{
        try(Reader input=Files.newBufferedReader(file,UTF_8)){
            com.google.gson.JsonElement json=new com.google.gson.JsonParser().parse(input);
            check(json!=null&&!json.isJsonNull(),"Empty JSON: "+file.getFileName());
            if(meta)check(json.isJsonObject()&&json.getAsJsonObject().has("pack")&&
                    json.getAsJsonObject().get("pack").isJsonObject(),"Missing pack metadata");
        }
    }
    static Properties prepare(Path stage,Path src,Properties old,boolean rollback)throws Exception{
        check(Files.isDirectory(src,NOFOLLOW_LINKS),"Missing patch "+src);
        int count=0;long size=0;
        try(Stream<Path> stream=Files.walk(src)){
            Iterator<Path> it=stream.iterator();
            while(it.hasNext()){
                Path p=it.next();
                check(!Files.isSymbolicLink(p),"Linked entry");
                if(Files.isDirectory(p,NOFOLLOW_LINKS))continue;
                String n=src.relativize(p).toString().replace('\\','/');
                if(n.equals("rules.properties")||rollback&&(n.equals(RULES)||n.startsWith("data/pulsepatch_port/")||
                        n.matches("data/minecraft/tags/functions?/load.json")))continue;
                check((n.equals("pack.mcmeta")||n.matches("data/[a-z0-9_.-]+/[a-z0-9_./-]+\\.(json|mcfunction)"))
                    &&!n.contains("..")&&!n.startsWith("data/pulsepatch_port/")&&!n.matches("data/minecraft/tags/functions?/load.json"),
                    "Unsupported or reserved file "+n);
                check(Files.isRegularFile(p,NOFOLLOW_LINKS)&&++count<=2048&&(size+=Files.size(p))<=16*1024*1024,"Patch size limit");
                Path dest=stage.resolve(n);Files.createDirectories(dest.getParent());Files.copy(p,dest);
                if(n.endsWith(".json")||n.equals("pack.mcmeta"))validateJson(dest,n.equals("pack.mcmeta"));
            }
        }
        check(Files.isRegularFile(stage.resolve("pack.mcmeta")),"Supply pack.mcmeta for "+MC);
        Path ruleFile=src.resolve(rollback?RULES:"rules.properties");
        Properties rules=Files.exists(ruleFile)?read(ruleFile):new Properties();
        // Values are target,baseline. Carry baselines over when a newer patch omits a rule.
        for(String key:old.stringPropertyNames()){
            String base=old.getProperty(key).split(",")[1];
            if(!rules.containsKey(key))rules.setProperty(key,base+","+base);
        }
        List<String> lines=new ArrayList<>();
        for(String key:new TreeSet<>(rules.stringPropertyNames())){
            String value=rules.getProperty(key);
            check(key.matches("[a-z][A-Za-z0-9_]{0,79}")&&value.matches("((true|false),(true|false)|-?[0-9]{1,10},-?[0-9]{1,10})"),
                    "Expected rule=value,baseline for "+key);
            if(old.containsKey(key))check(old.getProperty(key).split(",")[1].equals(value.split(",")[1]),"Conflicting baseline "+key);
            lines.add("gamerule "+key+" "+value.split(",")[0]);
        }
        save(rules,stage.resolve(RULES));
        if(!lines.isEmpty()){
            String fn=MC.startsWith("26.")||MC.startsWith("1.21")?"function":"functions";
            Path folder=directory(stage.resolve("data/pulsepatch_port/"+fn));
            Path tags=directory(stage.resolve("data/minecraft/tags/"+fn));
            Files.write(folder.resolve("apply.mcfunction"),lines,UTF_8,CREATE_NEW);
            Files.write(tags.resolve("load.json"),Arrays.asList("{\"values\":[\"pulsepatch_port:apply\"]}"),UTF_8,CREATE_NEW);
        }
        return rules;
    }
}
