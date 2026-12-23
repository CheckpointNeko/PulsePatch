package pulse;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.*;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.*;
import javax.crypto.KeyGenerator;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.nio.file.StandardOpenOption.CREATE_NEW;
import static pulse.Bundle.*;

public final class Publisher {
    public static void main(String[] args) {
        try {
            if (args.length == 2 && args[0].equals("init")) init(Path.of(args[1]));
            else if (args.length == 6 && args[0].equals("signmod"))
                signMod(Path.of(args[1]),args[2],args[3],Path.of(args[4]),Path.of(args[5]));
            else if (args.length == 4 && args[0].equals("pack"))
                publish(Path.of(args[1]), Path.of(args[2]), Path.of(args[3]));
            else if (args.length == 3 && args[0].equals("inspect"))
                describe(unpack(Path.of(args[1]), read(Path.of(args[2]), MAX)));
            else {
                System.out.println("""
                        PulsePatch | Minecraft 26.1.2
                        java -jar publisher.jar init <新密钥目录>
                        java -jar publisher.jar pack <密钥目录> <补丁源码目录> <输出.ppatch>
                        java -jar publisher.jar inspect <密钥目录/server> <补丁.ppatch>""");
                System.out.println("java -jar publisher.jar signmod <密钥目录> <模组ID> <版本> <原始.jar> <签名输出目录>");
                System.exit(2);
            }
        } catch (Exception e) {
            System.err.println("操作失败 | " + e);
            System.exit(1);
        }
    }

    static void init(Path keys) throws Exception {
        if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix"))
            Files.createDirectory(keys, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        else Files.createDirectory(keys);
        Path server = Files.createDirectory(keys.resolve("server"));
        KeyPair pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        Files.write(keys.resolve("signing.pk8"), pair.getPrivate().getEncoded(), CREATE_NEW);
        Files.write(server.resolve("verify.der"), pair.getPublic().getEncoded(), CREATE_NEW);
        var exchange = KeyPairGenerator.getInstance("X25519").generateKeyPair();
        Files.write(server.resolve("transfer.pk8"),exchange.getPrivate().getEncoded(),CREATE_NEW);
        Files.write(server.resolve("transfer.cert"),Distribution.certificate(pair.getPrivate(),exchange.getPublic()),CREATE_NEW);
        KeyGenerator aes = KeyGenerator.getInstance("AES");
        aes.init(256);
        for (String name : List.of("data.key", "state.key"))
            Files.write(server.resolve(name), aes.generateKey().getEncoded(), CREATE_NEW);
        System.out.println("公钥 SHA-256  " + Release.hex(pair.getPublic().getEncoded()));
        System.out.println("仅将 server 文件夹复制到服务端 config/pulsepatch/ 下。signing.pk8 仅供离线签名，切勿分发。");
    }

    static void signMod(Path keys, String id, String version, Path jar, Path out) throws Exception {
        check(Files.isRegularFile(jar,LinkOption.NOFOLLOW_LINKS) && Files.size(jar)>0 &&
              Files.size(jar)<=Distribution.MAX_JAR, "无效模组或超过 128 MiB");
        try (var z = new java.util.zip.ZipFile(jar.toFile())) {
            check(z.getEntry("fabric.mod.json")!=null, "缺少 fabric.mod.json");
        }
        var item = new Distribution.Item(id,version,Math.toIntExact(Files.size(jar)),Distribution.digest(jar),new byte[64]);
        var signer = KeyFactory.getInstance("Ed25519").generatePrivate(
            new PKCS8EncodedKeySpec(read(keys.resolve("signing.pk8"),256)));
        byte[] proof = Distribution.sign(signer,item.message());
        Files.createDirectories(out);
        Files.write(out.resolve(id+".sig"),proof,CREATE_NEW);
        System.out.println(id+"  "+version+"  SHA-256 "+item.hash());
    }

    static void publish(Path keys, Path src, Path output) throws Exception {
        Properties p = new Properties() {
            @Override public synchronized Object put(Object k, Object v) {
                if (containsKey(k)) throw new IllegalArgumentException("重复的配置项 " + k);
                return super.put(k, v);
            }
        };
        p.load(new StringReader(new String(read(src.resolve("patch.properties"), 16384), UTF_8)));
        var rules = new TreeMap<String,String>();
        for (var k : p.stringPropertyNames()) {
            if (k.startsWith("rule.")) rules.put(k.substring(5), p.getProperty(k).strip());
            else check(Set.of("revision","title","notes").contains(k), "未知配置项 " + k);
        }
        var files = new TreeMap<String,byte[]>();
        Path root = src.resolve("data");
        if (Files.exists(root, LinkOption.NOFOLLOW_LINKS)) {
            try (var walk = Files.walk(root, 32)) {
                int size = 0;
                for (Iterator<Path> it = walk.iterator(); it.hasNext();) {
                    Path f = it.next();
                    check(!Files.isSymbolicLink(f), "不接受符号链接 " + f);
                    if (Files.isDirectory(f)) continue;
                    String name = src.relativize(f).toString().replace(File.separatorChar, '/');
                    validateName(name);
                    byte[] data = read(f, ENTRY);
                    size += data.length;
                    check(files.size() < COUNT && size <= MAX, "数据过多");
                    files.put(name, data);
                }
            }
        }
        PrivateKey key = KeyFactory.getInstance("Ed25519").generatePrivate(
            new PKCS8EncodedKeySpec(read(keys.resolve("signing.pk8"), 256)));
        Path server = keys.resolve("server");
        byte[] packed = pack(server, Long.parseLong(p.getProperty("revision","").strip()),
                p.getProperty("title","").strip(), p.getProperty("notes","").strip(), rules, files, key);
        Bundle checked = unpack(server, packed);
        Files.write(output, packed, CREATE_NEW);
        describe(checked);
        System.out.println("补丁已生成  " + output + "  " + packed.length + " B");
    }

    private static void describe(Bundle b) {
        var m = b.release();
        System.out.printf("签名有效  v%d  %s%n%s%n内容 SHA-256  %s%n", m.revision(), m.title(), m.notes(), m.digest());
        new TreeMap<>(b.rules()).forEach((key, value) -> System.out.println("  " + key + " = " + value));
        new TreeSet<>(b.files().keySet()).forEach(f -> System.out.println("  " + f));
    }
}
