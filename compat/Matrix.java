import java.io.*;
import java.net.URI;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.jar.*;
import javax.tools.ToolProvider;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Run from repository root with JDK 25. No game JAR is linked or distributed. */
class Matrix {
    static final Path DIR=Path.of("compat"), OUT=Path.of("dist/preview"), BUILD=Path.of("build/portable");
    static final String VERSION="1.3.0-alpha.1";
    static String hash(Path p)throws Exception{
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(p)));
    }
    static void entry(JarOutputStream out,String name,byte[] bytes)throws IOException{
        JarEntry e=new JarEntry(name);
        e.setTime(315532800000L);
        out.putNextEntry(e);out.write(bytes);out.closeEntry();
    }
    static void entry(JarOutputStream out,String name,String s)throws IOException{entry(out,name,s.getBytes(UTF_8));}
    static String cp;
    static Path compile(String variant)throws Exception{
        boolean intermediary=variant.equals("intermediary"), forge=variant.equals("forge"),neo=variant.equals("neo");
        Path classes=Files.createTempDirectory(BUILD,variant);
        var args=new ArrayList<>(List.of("-proc:none","-Xlint:-options","--release","8","-encoding","UTF-8","-cp",cp,"-d",classes.toString()));
        for(Path root:List.of(DIR.resolve("src"),Path.of("src/consent"),Path.of("src/settings")))try(var paths=Files.walk(root)){
            paths.filter(p->p.toString().endsWith(".java")).sorted().forEach(p->args.add(p.toString()));
        }
        var names=classes.resolve("Names.java");
        Files.writeString(names,"""
            package pp;
            public interface Names {
                String CONNECTION="%s", HELLO="%s", DEDICATED="%s", CONSOLE="%s";
                String TEXT="%s", LITERAL="%s", DISCONNECT="%s";
            }
            """.formatted(intermediary?"net.minecraft.class_2535":"net.minecraft.network.Connection",
                intermediary?"net.minecraft.class_2915":"net.minecraft.network.protocol.login.ServerboundHelloPacket",
                intermediary?"net.minecraft.class_3176":"net.minecraft.server.dedicated.DedicatedServer",
                intermediary?"method_13947":forge?"m_139645_":"handleConsoleInput",
                intermediary?"net.minecraft.class_2561":"net.minecraft.network.chat.Component",
                intermediary?"method_43470":forge?"m_237113_":"literal",
                intermediary?"method_10747":forge?"m_129507_":"disconnect"));
        args.add(names.toString());
        if(neo||forge){
            var mod=classes.resolve("Entry.java");
            Files.writeString(mod,"package pp; @"+(forge?"net.minecraftforge":"net.neoforged")+".fml.common.Mod(\"pulsepatch\") public final class Entry {public Entry(){}}");
            args.add(mod.toString());
        }
        if(ToolProvider.getSystemJavaCompiler().run(null,null,null,args.toArray(String[]::new))!=0)throw new IOException("Compilation: "+variant);
        return classes;
    }
    static Path pack(Path classes, String loader,String mc,int java,String ref)throws Exception{
        boolean fabric=loader.equals("fabric"), old=mc.matches("1\\.20\\.[1-4]");
        String target=loader+"-"+mc;
        Path dest=OUT.resolve(loader).resolve("pulsepatch-"+VERSION+"-"+target+".jar");
        Files.createDirectories(dest.getParent());
        try(var out=new JarOutputStream(Files.newOutputStream(dest))){
            entry(out,"META-INF/MANIFEST.MF","Manifest-Version: 1.0\r\nMain-Class: pp.Setup\r\nImplementation-Version: "+VERSION+"\r\n"+(!fabric&&mc.equals("1.20.1")?"MixinConfigs: pulsepatch.port.json\r\n":"")+"\r\n");
            if(!fabric&&old){
                int pack=mc.equals("1.20.1")?15:mc.equals("1.20.2")?18:26;
                entry(out,"pack.mcmeta","{\"pack\":{\"description\":\"PulsePatch\",\"pack_format\":"+pack+"}}");
            }
            if(fabric)entry(out,"fabric.mod.json","""
               {"schemaVersion":1,"id":"pulsepatch","name":"PulsePatch Portable","version":"%s",
                "environment":"*","mixins":["pulsepatch.port.json"],
                "depends":{"fabricloader":">=0.16.0","minecraft":"=%s","java":">=%d"}}
               """.formatted(VERSION,mc,java));
            else entry(out,old?"META-INF/mods.toml":"META-INF/neoforge.mods.toml","""
                modLoader="javafml"
                loaderVersion="[1,)"
                license="All Rights Reserved"
                [[mods]]
                modId="pulsepatch"
                version="%s"
                displayName="PulsePatch Portable"
                description='''Minecraft %s. Dedicated server and client.'''
                [[dependencies.pulsepatch]]
                modId="minecraft"
                %s
                versionRange="[%s]"
                ordering="NONE"
                side="BOTH"
                %s
                """.formatted(VERSION,mc,mc.matches("1\\.20\\.[12]")?"mandatory=true":"type=\"required\"",mc,
                    mc.equals("1.20.1")?"":"[[mixins]]\nconfig=\"pulsepatch.port.json\""));
            entry(out,"pulsepatch.port.json","""
                {"required":true,"minVersion":"0.8","package":"pp.hooks","compatibilityLevel":"JAVA_8",
                 "mixins":["ServerHook"],"client":["JoinHook"],"injectors":{"defaultRequire":1}}
                """);
            entry(out,"pp/target.properties","loader="+loader+"\nmc="+mc+"\nref="+ref+"\njava="+java+"\nrevision=transfer-settings\n");
            try(var paths=Files.walk(classes)){
                for(Path p:paths.filter(p->p.toString().endsWith(".class")).sorted().toList())
                    entry(out,classes.relativize(p).toString().replace('\\','/'),Files.readAllBytes(p));
            }
        }
        try(JarFile j=new JarFile(dest.toFile())){
            for(String name:List.of("pp/hooks/ServerHook.class","pp/hooks/JoinHook.class","pp/Install.class",
                         fabric?"fabric.mod.json":"pp/Entry.class","pp/target.properties"))
                if(j.getEntry(name)==null)throw new IOException("Missing: "+name);
        }
        return dest;
    }
    public static void main(String[] argv)throws Exception{
        Path cache=argv.length==0?Path.of("build/deps"):Path.of(argv[0]);
        Files.createDirectories(cache);Files.createDirectories(BUILD);Files.createDirectories(OUT);
        var libs=new ArrayList<String>();
        var locks=new ArrayList<>(Files.readAllLines(Path.of("dependencies.lock")));
        locks.addAll(Files.readAllLines(DIR.resolve("extra.lock")));
        for(String line:locks){
            if(!line.matches("(sponge-mixin|netty-|loader-|language-java-|mergetool-|gson-).*"))continue;
            String[] a=line.split(" ");
            Path p=cache.resolve(a[0]);
            if(Files.notExists(p)){
                Path tmp=Files.createTempFile(cache,"dep",".tmp");
                try(var in=URI.create(a[2]).toURL().openStream()){Files.copy(in,tmp,StandardCopyOption.REPLACE_EXISTING);}
                if(!hash(tmp).equalsIgnoreCase(a[1]))throw new IOException("Hash "+p);
                Files.move(tmp,p);
            }
            if(!hash(p).equalsIgnoreCase(a[1]))throw new IOException("Hash "+p);
            libs.add(p.toString());
        }
        cp=String.join(File.pathSeparator,libs);
        Map<String,Path> variants=new HashMap<>();
        for(String v:List.of("intermediary","named","forge","neo"))variants.put(v,compile(v));
        var sums=new TreeSet<String>();
        var index=new ArrayList<String>();
        index.add("minecraft,loader,reference,java,jar");
        for(String row:Files.readAllLines(DIR.resolve("versions.csv")).stream().skip(1).toList()){
            var fields=row.split(",");
            for(String l:List.of("fabric","neoforge")){
                boolean f=l.equals("fabric");
                if(!f && fields[2].equals("-"))continue;
                String mc=fields[0], variant=f?(mc.startsWith("1.")?"intermediary":"named"):(mc.equals("1.20.1")?"forge":"neo");
                String ref=f?"0.20.1":fields[2];
                Path jar=pack(variants.get(variant),l,mc,Integer.parseInt(fields[1]),ref);
                String rel=OUT.relativize(jar).toString().replace('\\','/');
                sums.add(hash(jar)+"  "+rel);index.add(String.join(",",mc,l,ref,fields[1],rel));
            }
        }
        Files.write(OUT.resolve("SHA256SUMS.txt"),sums);
        Files.write(OUT.resolve("versions.csv"),index);
        Files.copy(DIR.resolve("README-zh_CN.md"),OUT.resolve("README-zh_CN.md"),StandardCopyOption.REPLACE_EXISTING);
        try(var paths=Files.walk(DIR.resolve("examples"))){
            for(Path p:paths.filter(Files::isRegularFile).toList()){
                Path target=OUT.resolve(DIR.relativize(p));
                Files.createDirectories(target.getParent());
                Files.copy(p,target,StandardCopyOption.REPLACE_EXISTING);
            }
        }
        System.out.println("Built "+sums.size()+" portable JARs");
    }
}
