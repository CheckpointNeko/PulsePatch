import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import pulse.Bundle;
import pulse.Release;
import pulse.Distribution;
import java.security.*;
import java.security.spec.PKCS8EncodedKeySpec;
import javax.crypto.Cipher;

/** Run after Build.java with java -cp dist/publisher.jar Verify.java */
public final class Verify {
    static int passed;
    interface Action { void run() throws Exception; }
    static void yes(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
        System.out.println("PASS " + name);
        passed++;
    }
    static void reject(String name, Action a) throws Exception {
        try { a.run(); } catch (Exception e) { yes(true,name); return; }
        throw new AssertionError(name);
    }
    static int invoke(String... arguments) throws Exception {
        List<String> command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"),"bin","java").toString(),
                "-jar","dist/publisher.jar"));
        command.addAll(List.of(arguments));
        return new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .start().waitFor();
    }
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory(Path.of("build"),"verify-");
        Path keys = root.resolve("keys"), pub = keys.resolve("server");
        Path wrong = root.resolve("wrong"), first = root.resolve("a.ppatch"), second = root.resolve("b.ppatch");
        try {
            yes(invoke("init",keys.toString())==0 && invoke("init",wrong.toString())==0,"key generation");
            yes(invoke("init",keys.toString())!=0,"refuse key overwrite");
            for (Path dest : List.of(first,second))
                yes(invoke("pack",keys.toString(),"example",dest.toString())==0,"create " + dest.getFileName());
            yes(invoke("pack",keys.toString(),"example-v2",first.toString())!=0,"refuse package overwrite");
            yes(invoke("inspect",pub.toString(),first.toString())==0,"CLI inspect");
            byte[] a = Files.readAllBytes(first), b = Files.readAllBytes(second);
            yes(!Arrays.equals(a,b),"fresh encryption");
            Bundle one = Bundle.unpack(pub,a), two = Bundle.unpack(pub,b);
            yes(one.release().digest().equals(two.release().digest()) && one.files().size()==2 &&
                one.rules().equals(Map.of("keep_inventory","true")), "round trip");
            yes(!new String(a,StandardCharsets.ISO_8859_1).contains("keep_inventory"),"no plaintext rule in envelope");
            Release r = one.release();
            var key = Release.verifier(pub.resolve("verify.der"));
            yes(r.verify(key),"valid signed announcement");
            byte[] cert=Files.readAllBytes(pub.resolve("transfer.cert"));
            var remote=Distribution.authenticate(key,cert);
            cert[cert.length-1]^=1;
            reject("modified transfer certificate",()->Distribution.authenticate(key,cert));
            var client=KeyPairGenerator.getInstance("X25519").generateKeyPair();
            var sk=KeyFactory.getInstance("X25519").generatePrivate(new PKCS8EncodedKeySpec(Files.readAllBytes(pub.resolve("transfer.pk8"))));
            Path jar=Path.of("dist/pulsepatch-client-26.1.2.jar");
            yes(invoke("signmod",keys.toString(),"sample","1.0",jar.toString(),root.toString())==0,"CLI signmod");
            byte[] proof=Files.readAllBytes(root.resolve("sample.sig"));
            var item=new Distribution.Item("sample","1.0",(int)Files.size(jar),Distribution.digest(jar),proof);
            yes(item.approved(key),"authorized JAR");
            yes(!new Distribution.Item("sample","1.1",item.size(),item.hash(),proof).approved(key),"wrong mod version");
            byte[] salt=Distribution.salt();
            var serverTransport=new Distribution.Transport(sk,client.getPublic(),salt,true);
            var clientTransport=new Distribution.Transport(client.getPrivate(),remote,salt,false);
            byte[] listing="daily_test 2.0.0".getBytes(StandardCharsets.UTF_8);
            byte[] encoded=serverTransport.seal(listing);
            yes(!new String(encoded,StandardCharsets.ISO_8859_1).contains("daily_test") &&
                Arrays.equals(clientTransport.open(encoded),listing),"encrypted login catalog");
            byte[] request=clientTransport.seal(listing);
            yes(!Arrays.equals(request,encoded) && Arrays.equals(serverTransport.open(request),listing),"separate request direction");
            byte[] payload=new byte[512*1024];
            new Random(42).nextBytes(payload);
            byte[] protectedData=serverTransport.seal(payload);
            yes(Arrays.equals(clientTransport.open(protectedData),payload),"encrypted full login chunk");
            reject("replayed login frame",()->clientTransport.open(protectedData));
            var checkTransport=new Distribution.Transport(client.getPrivate(),remote,salt,false);
            encoded[encoded.length-1]^=1;
            reject("modified login frame",()->checkTransport.open(encoded));
            var otherTransport=new Distribution.Transport(client.getPrivate(),remote,Distribution.salt(),false);
            reject("different login session",()->otherTransport.open(protectedData));
            var send=Distribution.key(sk,client.getPublic(),salt,item);
            var recv=Distribution.key(client.getPrivate(),remote,salt,item);
            byte[] sealed=Distribution.block(Cipher.ENCRYPT_MODE,send,1,a);
            yes(Arrays.equals(a,Distribution.block(Cipher.DECRYPT_MODE,recv,1,sealed)),"mod transfer round trip");
            reject("reordered chunk",()->Distribution.block(Cipher.DECRYPT_MODE,recv,2,sealed));
            sealed[0]^=1;
            reject("modified chunk",()->Distribution.block(Cipher.DECRYPT_MODE,recv,1,sealed));
            yes(!new Release(3,r.title(),r.notes(),r.digest(),r.signature()).verify(key),"changed announcement");
            reject("other publisher",() -> Bundle.unpack(wrong.resolve("server"),a));
            for (int pos : new int[]{0,40,150,a.length-1}) {
                byte[] changed = a.clone();
                changed[pos] ^= 1;
                reject("modified byte at "+pos,() -> Bundle.unpack(pub,changed));
            }
            reject("truncated package",() -> Bundle.unpack(pub,Arrays.copyOf(a,50)));
            Files.copy(wrong.resolve("server/data.key"),pub.resolve("data.key"),StandardCopyOption.REPLACE_EXISTING);
            reject("wrong AES key",() -> Bundle.unpack(pub,a));
            byte[] domain = {1};
            Path state = pub.resolve("state.key");
            byte[] encrypted = Bundle.seal(a,state,domain);
            yes(Arrays.equals(a,Bundle.open(encrypted,state,domain)),"state round trip");
            reject("wrong domain",() -> Bundle.open(encrypted,state,new byte[]{2}));
            encrypted[encrypted.length-2] ^= 1;
            reject("modified state",() -> Bundle.open(encrypted,state,domain));
            for (String name : List.of("../file","data/example/function/../a.mcfunction","data/ex/recipe/test.jar",
                    "data/test/worldgen/biome/example.json","assets/ex/recipe/name.json"))
                reject("reject " + name,() -> Bundle.validateName(name));
            System.out.println("OK " + passed);
        } finally {
            try (var paths = Files.walk(root)) {
                for (var f : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(f);
            }
        }
    }
}
