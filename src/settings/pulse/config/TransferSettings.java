package pulse.config;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Shared by dedicated servers. Only a valid, explicit true enables file distribution. */
public final class TransferSettings {
    public static final String FILE="transfer.properties";
    public static final String KEY="encryptedModTransfer";
    public static final String PRESET="requirePreinstalledKey";
    public final boolean transfer,requireKey;
    public final int uploadKiBps;
    private TransferSettings(boolean transfer,boolean requireKey,int speed){
        this.transfer=transfer;this.requireKey=requireKey;this.uploadKiBps=speed;
    }
    private static final List<String> DEFAULTS=Arrays.asList(
            "# PulsePatch | 模组加密传输服务",
            "# true = 启用加密下载，仍需验证来源及玩家同意。",
            "# false = 暂停分发模组，不发送明文 JAR。数据包和玩法规则仍可更新。",
            "# 修改后在服务端控制台运行 hotpatch mods，或重启服务端。",
            KEY+"=true",
            "# true 需预配公钥或邀请。false 首次在游戏内核对指纹，预览版会开放清单下载。",
            PRESET+"=true",
            "# true 开启总上传限速，false 关闭并保留数值。",
            "uploadLimitEnabled=false",
            "# 所有玩家共享的模组上传上限，单位 KiB/s，允许 256 到 1048576。",
            "uploadLimitKiBps=2048");

    public static boolean enabled(Path directory,Consumer<String> warn) {
        return load(directory,warn).transfer;
    }
    public static TransferSettings load(Path directory,Consumer<String> warn) {
        Path path=directory.resolve(FILE);
        try {
            Files.createDirectories(directory);
            if(Files.notExists(path,NOFOLLOW_LINKS))
                Files.write(path,DEFAULTS,UTF_8,StandardOpenOption.CREATE_NEW);
            if(!Files.isRegularFile(path,NOFOLLOW_LINKS)||Files.size(path)>16384)
                throw new IOException("Expected a regular file up to 16 KiB");
            Boolean result=null,pre=null,limit=null;
            Integer speed=null;
            try(BufferedReader reader=new BufferedReader(new InputStreamReader(
                    Files.newInputStream(path,NOFOLLOW_LINKS),UTF_8))){
                for(String line;(line=reader.readLine())!=null;){
                    line=line.replaceFirst("^\uFEFF","").trim();
                    if(line.isEmpty()||line.startsWith("#")||line.startsWith("!"))continue;
                    int eq=line.indexOf('=');
                    if(eq<0)throw new IOException("Expected key=value");
                    String key=line.substring(0,eq).trim();
                    String value=line.substring(eq+1).trim();
                    if(key.equals("uploadLimitKiBps")){
                        if(speed!=null||!value.matches("[0-9]{1,7}"))throw new IOException("Invalid or duplicate "+key);
                        speed=Integer.valueOf(value);
                        if(speed!=0&&(speed<256||speed>1048576))throw new IOException(key+" must be 0 or 256..1048576");
                        continue;
                    }
                    if(!value.equalsIgnoreCase("true")&&!value.equalsIgnoreCase("false"))
                        throw new IOException("Expected true or false");
                    if(KEY.equals(key)&&result==null)result=Boolean.valueOf(value);
                    else if("uploadLimitEnabled".equals(key)&&limit==null)limit=Boolean.valueOf(value);
                    else if(PRESET.equals(key)&&pre==null)pre=Boolean.valueOf(value);
                    else throw new IOException("Unknown or duplicate setting: "+key);
                }
            }
            if(result==null)throw new IOException("Missing "+KEY);
            // Preserve settings written before the separate switch was introduced.
            if(Boolean.TRUE.equals(limit)&&speed!=null&&speed==0)
                throw new IOException("Set uploadLimitKiBps to 256..1048576 when enabled");
            int effective=Boolean.FALSE.equals(limit)?0:speed!=null?speed:Boolean.TRUE.equals(limit)?2048:0;
            return new TransferSettings(result,pre==null||pre,effective);
        } catch(IOException|SecurityException e) {
            warn.accept("PulsePatch 模组传输已暂停，请检查 "+path+" | "+e.getMessage());
            return new TransferSettings(false,true,0);
        }
    }
}
