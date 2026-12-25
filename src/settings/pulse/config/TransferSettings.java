package pulse.config;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Shared by dedicated servers. Only a valid, explicit true enables file distribution. */
public final class TransferSettings {
    private TransferSettings(){}
    public static final String FILE="transfer.properties";
    public static final String KEY="encryptedModTransfer";
    private static final List<String> DEFAULTS=Arrays.asList(
            "# PulsePatch | 模组加密传输服务",
            "# true = 启用加密下载，仍需验证来源及玩家同意。",
            "# false = 暂停分发模组，不发送明文 JAR。数据包和玩法规则仍可更新。",
            "# 修改后在服务端控制台运行 hotpatch mods，或重启服务端。",
            KEY+"=true");

    public static boolean enabled(Path directory,Consumer<String> warn) {
        Path path=directory.resolve(FILE);
        try {
            Files.createDirectories(directory);
            if(Files.notExists(path,NOFOLLOW_LINKS))
                Files.write(path,DEFAULTS,UTF_8,StandardOpenOption.CREATE_NEW);
            if(!Files.isRegularFile(path,NOFOLLOW_LINKS)||Files.size(path)>16384)
                throw new IOException("Expected a regular file up to 16 KiB");
            Boolean result=null;
            try(BufferedReader reader=new BufferedReader(new InputStreamReader(
                    Files.newInputStream(path,NOFOLLOW_LINKS),UTF_8))){
                for(String line;(line=reader.readLine())!=null;){
                    line=line.replaceFirst("^\uFEFF","").trim();
                    if(line.isEmpty()||line.startsWith("#")||line.startsWith("!"))continue;
                    int eq=line.indexOf('=');
                    if(eq<0||!KEY.equals(line.substring(0,eq).trim())||result!=null)
                        throw new IOException("Expected one "+KEY+" setting");
                    String value=line.substring(eq+1).trim();
                    if(!value.equalsIgnoreCase("true")&&!value.equalsIgnoreCase("false"))
                        throw new IOException("Expected true or false");
                    result=Boolean.valueOf(value);
                }
            }
            if(result==null)throw new IOException("Missing "+KEY);
            return result;
        } catch(IOException|SecurityException e) {
            warn.accept("PulsePatch 模组传输已暂停，请检查 "+path+" | "+e.getMessage());
            return false;
        }
    }
}
