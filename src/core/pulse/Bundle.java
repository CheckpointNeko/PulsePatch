package pulse;

import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Fixed-size outer signature; authenticate the envelope before allocation or parsing. */
public record Bundle(Release release, Map<String,String> rules, Map<String,byte[]> files) {
    public static final Bundle EMPTY = new Bundle(Release.EMPTY, Map.of(), Map.of());
    public static final int MAX = 16 * 1024 * 1024, ENTRY = 2 * 1024 * 1024, COUNT = 2048;
    private static final byte[] MAGIC = "PulsePatch/26.1.2/bundle/1\n".getBytes(UTF_8);
    private static final SecureRandom RANDOM = new SecureRandom();

    public static byte[] read(Path path, int max) throws IOException {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) > max)
            throw new IOException("缺少文件、符号链接或超出大小限制 " + path.getFileName());
        try (InputStream in = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            byte[] result = in.readNBytes(max + 1);
            check(result.length <= max, "文件过大");
            return result;
        }
    }
    public static void check(boolean ok, String detail) throws IOException {
        if (!ok) throw new IOException(detail);
    }
    public static byte[] bytes(DataInputStream in, int count) throws IOException {
        byte[] result = in.readNBytes(count);
        check(result.length == count, "文件被截断");
        return result;
    }
    public static byte[] seal(byte[] plain, Path key, byte[] domain) throws Exception {
        byte[] iv = new byte[12];
        RANDOM.nextBytes(iv);
        Cipher c = cipher(Cipher.ENCRYPT_MODE, key, iv, domain);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(iv);
        out.write(c.doFinal(plain));
        return out.toByteArray();
    }
    public static byte[] open(byte[] box, Path key, byte[] domain) throws Exception {
        check(box.length >= 28, "无效密文");
        return cipher(Cipher.DECRYPT_MODE, key, Arrays.copyOf(box, 12), domain)
                .doFinal(box, 12, box.length - 12);
    }
    private static Cipher cipher(int mode, Path key, byte[] iv, byte[] domain) throws Exception {
        byte[] raw = read(key, 32);
        check(raw.length == 32, "AES 密钥必须为 32 字节");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, new SecretKeySpec(raw, "AES"), new GCMParameterSpec(128, iv));
        Arrays.fill(raw, (byte)0);
        cipher.updateAAD(domain);
        return cipher;
    }
    public static void validateName(String name) throws IOException {
        check(name.length() <= 240 && name.matches("data/[a-z0-9_-][a-z0-9_.-]*/((recipe|advancement|loot_table|predicate|item_modifier|tags)/[a-z0-9_./-]+\\.json|function/[a-z0-9_./-]+\\.mcfunction)")
                && !name.contains("//") && !name.contains("/.") && !name.contains(".."), "不支持的数据路径 " + name);
    }
    public static void writeRules(DataOutputStream out, Map<String,String> rules) throws IOException {
        check(rules.size() <= 256, "规则太多");
        out.writeInt(rules.size());
        for (var e : new TreeMap<>(rules).entrySet()) {
            check(e.getKey().matches("[a-z][a-z0-9_]{0,79}") && e.getValue().matches("true|false|-?[0-9]{1,10}"),
                    "规则格式错误 " + e.getKey());
            out.writeUTF(e.getKey());
            out.writeUTF(e.getValue());
        }
    }
    public static Map<String,String> readRules(DataInputStream in) throws IOException {
        int size = in.readInt();
        check(size >= 0 && size <= 256, "规则数量无效");
        Map<String,String> values = new TreeMap<>();
        for (int i = 0; i < size; i++)
            check(values.put(in.readUTF(), in.readUTF()) == null, "规则重复");
        writeRules(new DataOutputStream(OutputStream.nullOutputStream()), values);
        return Map.copyOf(values);
    }
    public static byte[] pack(Path keys, long revision, String title, String notes,
                              Map<String,String> rules, Map<String,byte[]> files, PrivateKey signer) throws Exception {
        check(!rules.isEmpty() || !files.isEmpty(), "不能发布空补丁");
        check(files.size() <= COUNT, "文件数量超限");
        ByteArrayOutputStream payload = new ByteArrayOutputStream();
        DataOutputStream data = new DataOutputStream(payload);
        writeRules(data, rules);
        data.writeInt(files.size());
        for (var e : new TreeMap<>(files).entrySet()) {
            validateName(e.getKey());
            check(e.getValue().length <= ENTRY, "单文件超过 2 MiB");
            data.writeUTF(e.getKey());
            data.writeInt(e.getValue().length);
            data.write(e.getValue());
            check(payload.size() <= MAX, "补丁过大");
        }
        Release meta = new Release(revision, title, notes, Release.hex(payload.toByteArray()), null).signed(signer);
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(raw);
        out.writeLong(revision);
        out.writeUTF(title);
        out.writeUTF(notes);
        out.write(meta.signature());
        payload.writeTo(out);
        byte[] box = seal(raw.toByteArray(), keys.resolve("data.key"), MAGIC);
        Signature sig = Signature.getInstance("Ed25519");
        sig.initSign(signer);
        sig.update(MAGIC);
        sig.update(box);
        ByteArrayOutputStream result = new ByteArrayOutputStream();
        result.write(MAGIC);
        result.write(sig.sign());
        result.write(box);
        check(result.size() <= MAX, "补丁总大小超过 16 MiB");
        return result.toByteArray();
    }
    public static Bundle unpack(Path keys, byte[] blob) throws Exception {
        check(blob.length <= MAX, "补丁过大");
        DataInputStream input = new DataInputStream(new ByteArrayInputStream(blob));
        check(Arrays.equals(MAGIC, bytes(input, MAGIC.length)), "补丁格式或目标版本不匹配");
        byte[] signature = bytes(input, 64), box = input.readAllBytes();
        PublicKey publicKey = Release.verifier(keys.resolve("verify.der"));
        Signature verifier = Signature.getInstance("Ed25519");
        verifier.initVerify(publicKey);
        verifier.update(MAGIC);
        verifier.update(box);
        check(verifier.verify(signature), "发布者签名无效");
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(open(box, keys.resolve("data.key"), MAGIC)));
        long version = in.readLong();
        String title = in.readUTF(), notes = in.readUTF();
        byte[] proof = bytes(in, 64), content = in.readAllBytes();
        Release meta = new Release(version, title, notes, Release.hex(content), proof);
        check(meta.verify(publicKey), "公告签名无效");
        in = new DataInputStream(new ByteArrayInputStream(content));
        var rules = readRules(in);
        int n = in.readInt();
        check(n >= 0 && n <= COUNT && (n > 0 || !rules.isEmpty()), "条目数量无效");
        Map<String,byte[]> files = new TreeMap<>();
        for (int i = 0; i < n; i++) {
            String path = in.readUTF();
            validateName(path);
            int len = in.readInt();
            check(len >= 0 && len <= ENTRY, "单文件大小无效");
            check(files.put(path, bytes(in, len)) == null, "重复路径");
        }
        check(in.read() == -1, "存在多余数据");
        return new Bundle(meta, rules, Map.copyOf(files));
    }
}
