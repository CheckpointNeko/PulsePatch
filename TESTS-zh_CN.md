# PulsePatch 验证记录

使用 Java 25、Minecraft Java 26.1.2、Fabric Loader 0.20.1、Fabric API 0.155.3+26.1.2，在独立目录运行原版游戏客户端与 Fabric 独立服务器。测试服仅监听 127.0.0.1。双端联机使用临时本地离线测试玩家，没有使用个人账号或正式世界。测试后进程均已关闭。

| 检查 | 观察结果 |
| --- | --- |
| 总上传限速 | 512 KiB/s 下，稳定版和预览版在 Fabric 26.1.2 分别下载约 3 MiB 样例，耗时约 6 秒，退出安装后摘要一致。另用四个并发任务测试共享额度，合计 512 KiB 耗时约 1 秒 |
| 首次信任 | 1.2.0 与 1.3.0-alpha.1 的 Fabric 26.1.2 客户端在无预装公钥或邀请时拒绝后不安装。同意指纹及清单后下载一个样例并退出安装，跳过本机新版，再次登录不重复询问。另用不同的公钥或证书模拟身份不匹配，两端均停止同步并保留原记录 |
| 在线发布 | 第一版配方数量从 1515 增到 1516，keep_inventory 变为 true，示例函数可调用 |
| 重启恢复 | 新进程恢复第一版、规则和历史版本上限，修订后的启动挂载没有出现缺包警告 |
| 全量替换 | 第二版移除第一版规则，keep_inventory 恢复 false，immediate_respawn 变为 true |
| 失败恢复 | 签名正确、配方类型不存在的测试包被游戏跳过。模组检测到缺失并重新加载旧版配方，保留原版本 |
| 回滚与重放 | 手动回滚恢复原规则，历史最高版本不下降，拒绝重复发布旧版本。首次发布可回到基础版本 |
| 客户端联机 | 真实渲染界面显示公告，进服、在线更新和回滚均收到通知，patchlog 命令能回看记录 |
| 登录查询 | 在服务器记录玩家加入前核对 3 项，1 项一致，缺失 journey_test 1.1.0，daily_test 从 1.0.0 更新为 2.0.0 |
| 自动加密下载 | 两个授权测试 JAR 分别为 38,651 和 1,401,068 字节。客户端收到并验证加密清单和分块，两份文件的 SHA-256 与服务端原件逐一相同。首次连接在进入世界前显示更新完成界面 |
| 退出后安装 | 两个新版文件安装成功，旧 daily_test.jar 自动删除，未留下旧版备份。再次启动加载 2.0.0 和 1.1.0，先核对匹配再进入世界 |
| 离线测试 | Verify.java 的 39 项检查均通过，包含登录通道双向收发、篡改、重放和跨会话拒绝。另有 10 个安装测试覆盖新版篡改、原件变化、重复 ID、错误 ID 和成功清理 |

## 传输开关与本地较新版本

- 两套 Fabric 26.1.2 本机客户端和专用服务端各完成三次登录。用仅含元数据的 `api_probe` 模拟服务端 `0.155.3+26.1.2`、客户端 `0.155.5+26.1.2`，另有一个客户端缺少的测试模组。
- 关闭传输服务后均正常进服，没有确认页或新暂存批次。重新开启后跳过客户端较新的样例，经过确认只下载缺少的一项。退出安装后新文件与服务端样例摘要一致，已安装的高版本样例摘要未变。再次启动后均直接进服。
- 1.2.0 另有 19 项设置与版本检查，包括配置创建、关闭、恢复、重复设置、无效值、预发布版本、数字版本和无法判断的版本。使用 JDK 25 在源码根目录运行以下命令，Windows 以外的系统将类路径分隔符换成冒号。

```text
javac -proc:none -encoding UTF-8 -cp "dist/pulsepatch-client-26.1.2.jar;dist/pulsepatch-server-26.1.2.jar;build/deps/fabric-loader-0.20.1.jar" -d build/checks checks/pulse/TransferChecks.java
java -cp "dist/pulsepatch-client-26.1.2.jar;dist/pulsepatch-server-26.1.2.jar;build/deps/fabric-loader-0.20.1.jar;build/checks" pulse.TransferChecks
```

## 游戏内确认回归

- 使用独立的 Fabric 26.1.2 客户端与本机测试服。首次拒绝后，没有新增暂存批次或安装文件。再次连接查看文件详情，经过风险提示页同意后才开始传输。退出安装后的 JAR 与服务器样例摘要一致，再次登录时不再询问。
- 用 9 个只含测试元数据的样例验证分页、查看详情、返回清单和第二步拒绝。拒绝后未暂存，下一次明确同意后 9 个文件全部安装并核对摘要。
- 等待登录暂停后，在原游戏内确认并重连。第一次连接未请求模组文件，第二次核对同批文件后完成下载。另在无游戏界面的测试环境检查 14 项授权条件，包括地址、信任身份、用途、版本、大小、文件摘要、过期和重复使用。
- 用 JDK 25 编译并运行授权检查。以下命令使用 Windows 的类路径分隔符。

```text
javac -encoding UTF-8 -cp dist/pulsepatch-client-26.1.2.jar -d build/checks checks/ConsentChecks.java
java -cp "dist/pulsepatch-client-26.1.2.jar;build/checks" pulse.review.ConsentChecks
```

## 1.2.0 自动签名回归

在隔离的 26.1.2 双端环境，清单含 2 个已有离线签名项目和 3 个自动签名项目。客户端首次缺少两个通用模组，分别为 696,572 和 4,201,188 字节。登录期间通过 AES-256-GCM 下载，首次未进入世界。退出后两项安装成功，SHA-256 与原件一致。再次启动核对 5 项，缺失 0，差异 0，成功进服。额外安装测试包括错误验签密钥、缺少临时密钥、本机信任变化、自动签名成功替换。
未进行公网、大型整合包、代理转发、真实正版登录、多人压力或断电恢复测试。首次部署前应在目标整合包的测试存档确认兼容性。

## v1.2.0 同版本客户端修复

- 原客户端在 188 项真实清单中误拒绝了 3 个日期版本，修订版全部通过。用隔离目录和临时签名模拟安装 187 个缺失文件，辅助进程在游戏退出后完成校验和安装。测试没有运行整批第三方模组。
- 另用三个仅含元数据的日期版本样例做实际双端测试。客户端发现 2 项缺失、1 项需要升级，使用 AES-256-GCM 下载，退出安装后删除对应旧文件。再次启动时清单一致并进入世界。
- 通过 39 项基础检查、10 项版本检查和 10 项安装检查。其中包含拒绝真实版本差异、错误 ID、不同构建后缀及内容变化。

## 从源码构建

在源码包解压后的根目录使用 JDK 25。无需安装 Gradle。首次构建会从 Mojang 和 Fabric 下载 dependencies.lock 中指定的依赖，检查 SHA-256 并缓存到 build/deps。已有匹配文件的离线环境可运行 `java Build.java <依赖缓存目录>`。源码包未附带游戏文件。

```text
java Build.java
java -cp dist/publisher.jar Verify.java
```

生成的两个模组和发布工具位于 dist。Verify.java 在 build 下创建临时测试密钥，测试结束后清理。服务器实测步骤可按 README 中两版示例复现。复测模组同步时，在测试服放入有权分发的通用模组，无需逐项签名，确认报告为 auto，使用缺失该模组的独立客户端实例点击连接。安装后核对客户端和原始 JAR 的 SHA-256。

附加安装测试在 Windows 的执行方式如下。Linux 和 macOS 将 classpath 内的分号改为冒号即可。

```text
javac -proc:none -encoding UTF-8 -cp "dist/pulsepatch-client-26.1.2.jar;build/deps/gson-2.13.2.jar;build/deps/fabric-loader-0.20.1.jar" -d build/checks checks/pulse/InstallChecks.java
java -cp "dist/pulsepatch-client-26.1.2.jar;build/deps/gson-2.13.2.jar;build/deps/fabric-loader-0.20.1.jar;build/checks" pulse.InstallChecks
```
