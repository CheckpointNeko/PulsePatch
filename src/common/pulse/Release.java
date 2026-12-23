package pulse;

import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.security.spec.X509EncodedKeySpec;
import java.util.HexFormat;
import static java.nio.charset.StandardCharsets.UTF_8;

/** The only signed data made public to players. No game commands or keys. */
public record Release(long revision, String title, String notes, String digest, byte[] signature) {
    public static final Release EMPTY = new Release(0, "基础版本", "当前没有启用热补丁", "", new byte[0]);

    public static String hex(byte[] data) throws GeneralSecurityException {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
    }

    public static PublicKey verifier(Path path) throws Exception {
        if (Files.size(path) > 128) throw new IOException("公钥格式异常");
        return KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(Files.readAllBytes(path)));
    }

    public static boolean plain(String text, int max) {
        return !text.isBlank() && text.length() <= max &&
            text.codePoints().noneMatch(c -> Character.isISOControl(c) || Character.getType(c) == Character.FORMAT || c == 167);
    }

    public void validate() throws IOException {
        if (revision <= 0 || !plain(title, 48) || !plain(notes, 240) ||
            !digest.matches("[0-9a-f]{64}") || signature.length != 64) throw new IOException("公告格式无效");
    }

    private byte[] message() {
        return ("PulsePatch/26.1.2/release/1\n" + revision + "\n" + title + "\n" + notes + "\n" + digest).getBytes(UTF_8);
    }

    public boolean verify(PublicKey key) throws Exception {
        validate();
        Signature s = Signature.getInstance("Ed25519");
        s.initVerify(key);
        s.update(message());
        return s.verify(signature);
    }

    public Release signed(PrivateKey key) throws Exception {
        Signature s = Signature.getInstance("Ed25519");
        s.initSign(key);
        s.update(message());
        Release release = new Release(revision, title, notes, digest, s.sign());
        release.validate();
        return release;
    }
}
