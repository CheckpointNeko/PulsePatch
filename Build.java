import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.jar.*;
import javax.tools.ToolProvider;
import static java.nio.charset.StandardCharsets.UTF_8;

public final class Build {
    private static final Path DIST = Path.of("dist"), TEMP = Path.of("build");
    private static final List<String> cp = new ArrayList<>();

    public static void main(String[] args) throws Exception {
        if (Runtime.version().feature() < 25) throw new IllegalStateException("Use JDK 25");
        Files.createDirectories(DIST);
        Files.createDirectories(TEMP);
        Path cache = args.length == 0 ? TEMP.resolve("deps") : Path.of(args[0]);
        Files.createDirectories(cache);
        for (String line : Files.readAllLines(Path.of("dependencies.lock"))) {
            if (line.isBlank()) continue;
            String[] dep = line.split(" ");
            Path dest = cache.resolve(dep[0]);
            if (!Files.exists(dest)) {
                System.out.println("Fetching " + dep[0]);
                Path tmp = Files.createTempFile(cache,"fetch-", ".tmp");
                try (var http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build()) {
                    var req = HttpRequest.newBuilder(URI.create(dep[2])).timeout(java.time.Duration.ofMinutes(5)).build();
                    var response = http.send(req,HttpResponse.BodyHandlers.ofFile(tmp));
                    if (response.statusCode() != 200) throw new IOException("HTTP " + response.statusCode() + " for " + dep[2]);
                    verify(tmp,dep[1]);
                    Files.move(tmp,dest);
                } finally { Files.deleteIfExists(tmp); }
            }
            verify(dest,dep[1]);
            cp.add(dest.toString());
        }
        Path libs = Files.createDirectories(TEMP.resolve("fabric"));
        try (var api = new JarFile(cache.resolve("api.jar").toFile())) {
            for (var entry : api.stream().filter(e -> e.getName().matches("META-INF/jars/[^/]+\\.jar")).toList()) {
                Path jar = libs.resolve(Path.of(entry.getName()).getFileName());
                try (var in = api.getInputStream(entry)) { Files.copy(in,jar,StandardCopyOption.REPLACE_EXISTING); }
                cp.add(jar.toString());
            }
        }
        build("client","common","net","client","consent");
        build("server","common","net","core","server","settings");
        build("publisher","common","core","tool");
        System.out.println("Ready in dist/");
    }

    static void verify(Path file,String expected) throws Exception {
        String actual = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
        if (!expected.equalsIgnoreCase(actual)) throw new IOException("SHA-256 mismatch " + file);
    }

    static void build(String name, String... roots) throws Exception {
        Path dir = Files.createTempDirectory(TEMP,name+"-");
        List<String> args = new ArrayList<>(List.of("--release","25","-encoding","UTF-8","-proc:none","-d",
                dir.toString(),"-classpath",String.join(File.pathSeparator,cp)));
        for (String root : roots) try (var paths = Files.walk(Path.of("src",root))) {
            paths.filter(p -> p.toString().endsWith(".java")).sorted().forEach(p -> args.add(p.toString()));
        }
        if (ToolProvider.getSystemJavaCompiler().run(null,null,null,args.toArray(String[]::new)) != 0)
            throw new IllegalStateException("Compilation failed " + name);
        boolean tool = name.equals("publisher");
        var dest = DIST.resolve(tool ? "publisher.jar" : "pulsepatch-" + name + "-26.1.2.jar");
        String main = tool ? "Main-Class: pulse.Publisher\r\n" : "";
        try (var jar = new JarOutputStream(Files.newOutputStream(dest))) {
            add(jar,"META-INF/MANIFEST.MF",("Manifest-Version: 1.0\r\n"+main+"\r\n").getBytes(UTF_8));
            for (var base : tool ? List.of(dir) : List.of(dir,Path.of("resources",name))) {
                try (var paths = Files.walk(base)) {
                    for (var f : paths.filter(Files::isRegularFile).sorted().toList()) {
                        add(jar,base.relativize(f).toString().replace(File.separatorChar,'/'),Files.readAllBytes(f));
                    }
                }
            }
        }
        System.out.println("Built " + dest);
    }
    static void add(JarOutputStream out,String name,byte[] data) throws IOException {
        JarEntry entry = new JarEntry(name);
        entry.setTimeLocal(java.time.LocalDateTime.of(2026,4,9,0,0));
        out.putNextEntry(entry);
        out.write(data);
        out.closeEntry();
    }
}
