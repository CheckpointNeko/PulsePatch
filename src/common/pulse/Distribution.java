package pulse;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.security.*;
import java.security.spec.*;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Publisher signatures authorize an exact artifact and a separate X25519 transfer key. */
public final class Distribution {
    public static final int MAX_JAR = 128 * 1024 * 1024, BLOCK = 48 * 1024, WINDOW = 8;
    public static final byte[] NONE = new byte[0];
    private static final SecureRandom RNG = new SecureRandom();
    public record Item(String id,String version,int size,String hash,byte[] proof) {
        public Item {
            if (!id.matches("[a-z][a-z0-9_-]{1,63}") || !Release.plain(version,128) ||
                size < 0 || size > MAX_JAR || (size == 0 ? !hash.isEmpty() || proof.length != 0 :
                !hash.matches("[0-9a-f]{64}") || proof.length != 64))
                throw new IllegalArgumentException("模组条目无效");
        }
        public static Item listed(String id,String version) { return new Item(id,version,0,"",NONE); }
        public byte[] message() {
            return ("PulsePatch/26.1.2/mod/1\n"+id+"\n"+version+"\n"+size+"\n"+hash).getBytes(UTF_8);
        }
        public boolean approved(PublicKey key) throws Exception {
            return size > 0 && key != null && verify(key,message(),proof);
        }
    }
    public static String digest(Path path) throws Exception {
        MessageDigest d = MessageDigest.getInstance("SHA-256");
        try (var in = new DigestInputStream(Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS),d)) {
            in.transferTo(OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(d.digest());
    }
    public static byte[] sign(PrivateKey k, byte[] msg) throws Exception {
        Signature s = Signature.getInstance("Ed25519");
        s.initSign(k);
        s.update(msg);
        return s.sign();
    }
    private static boolean verify(PublicKey k,byte[] msg,byte[] proof) throws Exception {
        Signature s = Signature.getInstance("Ed25519");
        s.initVerify(k);
        s.update(msg);
        return s.verify(proof);
    }
    private static byte[] binding(byte[] pub) {
        return ("PulsePatch/26.1.2/transfer/1\n"+Base64.getEncoder().encodeToString(pub)).getBytes(UTF_8);
    }
    public static byte[] certificate(PrivateKey signer,PublicKey server) throws Exception {
        byte[] pub = server.getEncoded();
        return ByteBuffer.allocate(pub.length+64).put(pub).put(sign(signer,binding(pub))).array();
    }
    public static PublicKey authenticate(PublicKey pin,byte[] cert) throws Exception {
        if (pin == null || cert.length < 65 || cert.length > 160) throw new GeneralSecurityException("缺少可信公钥或服务器证书");
        byte[] pub = Arrays.copyOf(cert,cert.length-64);
        if (!verify(pin,binding(pub),Arrays.copyOfRange(cert,pub.length,cert.length)))
            throw new SignatureException("分发证书无效");
        return decode(pub);
    }
    public static PublicKey decode(byte[] encoded) throws Exception {
        return KeyFactory.getInstance("X25519").generatePublic(new X509EncodedKeySpec(encoded));
    }
    public static PublicKey catalogKey(byte[] encoded) throws Exception {
        if (encoded.length==0 || encoded.length>96) throw new InvalidKeyException("Invalid catalog key");
        return KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(encoded));
    }
    public static boolean offlineOnly() {
        return Boolean.getBoolean("pulsepatch.requireOfflineSignatures");
    }
    public static byte[] salt() { byte[] salt = new byte[32]; RNG.nextBytes(salt); return salt; }
    public static SecretKey key(PrivateKey mine,PublicKey peer,byte[] salt,Item item) throws Exception {
        return derive(mine,peer,salt,item.message());
    }
    private static SecretKey derive(PrivateKey mine,PublicKey peer,byte[] salt,byte[] info) throws Exception {
        if (salt.length != 32) throw new GeneralSecurityException("salt");
        KeyAgreement agreement = KeyAgreement.getInstance("X25519");
        agreement.init(mine);
        agreement.doPhase(peer,true);
        byte[] secret = agreement.generateSecret();
        try {
            return KDF.getInstance("HKDF-SHA256").deriveKey("AES",HKDFParameterSpec.ofExtract()
                    .addIKM(secret).addSalt(salt).thenExpand(info,32));
        } finally { Arrays.fill(secret,(byte)0); }
    }
    /** One instance per login. Each traffic direction has a distinct key and implicit sequence. */
    public static final class Transport {
        private final SecretKey tx,rx;
        private int outbound,inbound;
        public Transport(PrivateKey own,PublicKey peer,byte[] salt,boolean isServer) throws Exception {
            SecretKey s2c=derive(own,peer,salt,"PulsePatch/26.1.2/login/2/server".getBytes(UTF_8));
            SecretKey c2s=derive(own,peer,salt,"PulsePatch/26.1.2/login/2/client".getBytes(UTF_8));
            tx=isServer?s2c:c2s;
            rx=isServer?c2s:s2c;
        }
        public byte[] seal(byte[] data) throws Exception {
            if(outbound>=8192) throw new GeneralSecurityException("Frame limit");
            return block(Cipher.ENCRYPT_MODE,tx,outbound++,data);
        }
        public byte[] open(byte[] data) throws Exception {
            if(inbound>=8192) throw new GeneralSecurityException("Frame limit");
            return block(Cipher.DECRYPT_MODE,rx,inbound++,data);
        }
    }
    public static byte[] block(int mode,SecretKey key,int index,byte[] bytes) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        byte[] iv = ByteBuffer.allocate(12).putLong(0L).putInt(index).array();
        cipher.init(mode,key,new GCMParameterSpec(128,iv));
        return cipher.doFinal(bytes);
    }
}
