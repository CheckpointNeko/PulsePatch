# PulsePatch 多版本预览版 1.3.0-alpha.1

**同版本更新**　请在两端替换原 1.3.0-alpha.1 JAR，沿用原 TLS 配置。新包内 pp/target.properties 的 revision 为 `upload-limit`。服务端提供传输开关，客户端保留本地较新的模组。

## 服务端传输开关

初始化或首次启动时生成 `config/pulsepatch-port/transfer.properties`。默认 `encryptedModTransfer=true`，仍需完成下文的 TLS 初始化。要暂停下载，请将文件改成

```properties
encryptedModTransfer=false
```

在服务端控制台执行 `hotpatch mods` 或重启服务端。已配置的 TLS 端口仍会应答已获准的客户端，返回空清单，客户端继续登录。此时不传输模组文件，也不会改用明文。其他模组或加载器仍可能检查必需依赖。数据包与规则更新不受影响。恢复时改回 `true` 并重载。文件丢失会生成默认值，配置值无效或重复时会暂停分发并记录警告。

## 由玩家决定是否下载

所有 Fabric 和 NeoForge 客户端在请求模组文件之前，都会在 Minecraft 内显示本批清单。没有需要下载的文件时照常登录。请核对实际连接的 IP、端口、模组 ID、版本和大小。可用“文件详情”查看完整 SHA-256。部分旧界面不提供额外按钮时，按“下一页”逐页核对。

“继续确认”会显示风险提示。**模组能在本机执行代码，加密和校验无法保证模组没有病毒。** 只有选择“我信任来源，同意安装”才会下载这一批文件。按 Esc、拒绝、超时或游戏界面不可用都会阻止下载。独立运行同步类也无法跳过确认。

阅读超过约 10 秒时会暂停登录，清单最多保留 5 分钟。同意后请在 2 分钟内重连同一服务器。一次许可只对同一游戏进程、连接地址、信任配置和完全匹配的本批文件有效。授权不会写入配置文件。

适用于独立服务器与客户端。**同一服务器的双端使用同一个预览 JAR，游戏版本、加载器都要一致。** 支持范围按 [Fabric Meta](https://meta.fabricmc.net/v2/versions/game) 和 [NeoForge Maven](https://maven.neoforged.net/releases/net/neoforged/neoforge/maven-metadata.xml) 选取正式游戏版本。NeoForge 1.20.1 采用早期 47.1.106 分支，[官方指南](https://docs.neoforged.net/user/docs/) 更推荐 1.20.2 及以上版本。部分游戏版本只有测试版加载器。

| 选择 | 可下载的目标版本 | 适用场景 |
| --- | --- | --- |
| [稳定版 v1.2.0](https://github.com/CheckpointNeko/PulsePatch/releases/tag/v1.2.0) | Fabric 26.1.2 | 已有 26.1.2 部署。使用原游戏连接、离线签名的加密玩法补丁、游戏内公告与安装界面 |
| [预览版](https://github.com/CheckpointNeko/PulsePatch/releases/tag/v1.3.0-alpha.1) | Fabric 1.14 至 26.4.1，50 个构建。NeoForge 1.20.1 至 26.4.1，25 个构建 | 跨版本测试。使用独立 TLS 端口、控制台和本地数据包目录。只覆盖下文功能 |

**不要混装或直接用于正式存档。** 两条产品线的密钥、传输协议和补丁格式独立。预览功能不包含稳定版的公告界面、游戏内管理命令、离线签名的 .ppatch 封装、重载结果自动核验和自动回退。需要上述功能的 26.1.2 服务器请继续使用稳定版。

## 第一次安装

1. 备份测试世界和实例。检查解压目录的 versions.csv，选择与你的 Minecraft 和加载器对应的唯一一个文件，复制进双端各自的 mods 文件夹。不要把整个文件夹放进去。预览版自身不需要 Fabric API。其他模组要求的 API 和启动前依赖仍要先装好。
2. 游戏运行时选对应版本的 Java。1.14 到 1.16.5 用 Java 8，1.17 系列用 Java 16，1.18 到 1.20.4 用 Java 17，1.20.5 到 1.21.11 用 Java 21，26.x 用 Java 25。初始化需要包含 keytool 的 Java。建议给每台服务器配置独立的客户端实例。
3. 仅测试玩法热更新时，可以直接启动服务端，跳到“发布玩法”。要同步模组，先在服务端根目录运行下面的命令一次。示例为本机 NeoForge 26.4.1，游戏端口 25565，额外 TLS 端口 25566。将 JAR 文件名、服务器地址和两个端口换成实际值。

```sh
java -jar mods/pulsepatch-1.3.0-alpha.1-neoforge-26.4.1.jar init 127.0.0.1 25565 25566
```

4. 查看服务端 `config/pulsepatch-port/required-mods.txt`。默认星号选择 mods 根目录有对应元数据的独立 JAR。Fabric 会排除声明为单端的文件，NeoForge 元数据无法可靠标明服务端专用文件。**正式分发前建议去掉星号，改成每行一个允许分发的模组 ID。** 也可以用减号排除，例如 `-private_mod`。客户端不会上传完整模组列表。只提供有权再分发的文件。
5. 启动服务端。检查控制台有 `TLS listening` 和正确的地址。下载端口绑定 server.properties 中的 server-ip，留空会监听所有可用接口。外网使用时需要配置额外的 TCP 端口。只在本机测试时，server-ip 应为 127.0.0.1。不要把临时离线测试服开放到公网。
6. 免邀请模式可跳过本步。默认模式下，通过可信渠道只给获准玩家发送 `config/pulsepatch-port/client-invite.properties`。玩家核实来源后复制为客户端的 **`config/pulsepatch-port/client.properties`**。不要给玩家 host.p12 和 host.properties。邀请文件含有公用访问凭据、固定证书、地址和端口，任何持有者都可下载清单内的文件。不要公开上传邀请文件。服务器被信任后可以提供可执行代码，固定证书只能验证来源，无法判断代码是否安全。
7. 点击加入服务器。对配置匹配的目标，客户端在发送登录请求前核对目录。无差异就继续登录，缺失或可更新的模组经玩家确认后通过 TLS 1.2 或 1.3 下载。已验证的文件会暂存，客户端显示断开连接提示。完全退出游戏，等 `pulsepatch-port-updates/<批次>/installed.txt` 出现后再启动。安装器校验原件与新件，整批替换后删除已确认的旧文件。出错时先查看同目录的 install.log，保留恢复文件。
8. 新增或更新服务端 JAR 时停服替换再启动。只改清单时在服务端控制台执行 `hotpatch mods`，检查生成的 mod-report.txt。密钥丢失、证书 825 天到期或邀请泄露时，应停服、隔离旧凭据、重新初始化并私下更换玩家的邀请。

## 限制模组上传速度

在服务端的 `transfer.properties` 中添加或修改以下两行。稳定版文件位于 `config/pulsepatch/`，预览版位于 `config/pulsepatch-port/`。

```properties
uploadLimitEnabled=true
uploadLimitKiBps=2048
```

所有玩家共享 2 MiB/s（约 16.8 Mbps）。可选 256 至 1048576 的整数，单位 KiB/s。将 `uploadLimitEnabled` 改为 `false` 可关闭限速并保留数值。新配置默认关闭。老配置仅有 `uploadLimitKiBps` 时沿用原上限，未设置或为 0 时不限速。开启时不填数值则默认 2048，不能填 0。配置错误或重复会暂停分发。更新服务端 JAR 后先重启。以后修改配置可在控制台执行 `hotpatch mods`，请尽量在无人下载时重载，刷新清单会中断正在下载的批次。用 `hotpatch status` 查看当前限速状态和生效上限。

限速按模组文件字节计算，涵盖进服下载和稳定版的游戏内手动下载。分块发送会有短时峰值，协议开销、清单和正常游戏流量另计。请给游戏留出上行带宽。多名玩家同时下载大包时耗时增加，预览版还可能受游戏或代理登录超时限制。

### 免预装公钥或邀请文件

在服务端对应的 `transfer.properties` 中设置以下两行，已有同名项请直接修改。执行 `hotpatch mods` 或重启服务端。

```properties
encryptedModTransfer=true
requirePreinstalledKey=false
```

第二项默认或缺省为 `true`，沿用手动配置。设为 `false` 后，首次连接时请通过可信渠道向服主核对游戏内显示的完整 SHA-256 指纹。服主可从启动日志获取指纹。确认后，客户端按实际 IP 和游戏端口在配置目录的 `trusted/` 下保存身份。再次连接自动验证，身份不匹配时停止同步。合法换钥也请先核实，再移走对应记录。预装的公钥或邀请文件优先。**信任身份后，每批模组仍须单独确认。下载始终加密，来源验证无法判断模组是否有害。**

**1.3.0 预览版须先完成 TLS 初始化。免邀请模式会向所有能连接下载端口的人开放清单和所列 JAR。** 私服请保留默认值。无邀请且无记录时，客户端先向游戏地址发起一次状态查询，取得证书和同一 IP 上的下载端口。请保持下载端口固定并使用 1024 至 65535 之间的独立端口。代理不转发查询时请使用邀请文件。

### 同步边界

- 存在 client.properties 时仅核对其中配置的目标。无邀请时按实际地址分别保存信任记录。代理、SRV 重定向、共享地址、超时和更早的加载器握手可能影响核对。不会绕过 Minecraft 或模组本身的登录限制。
- 每项最大 128 MiB，每批最大 512 MiB，最多 512 项。网络中断或登录超时需重新连接。支持普通单 ID JAR，NeoForge 支持常规 mods.toml、neoforge.mods.toml 和清单中的 Implementation-Version。多 ID、非标准 TOML、嵌套依赖和外部模组目录需要手动处理。无法解析的文件仍可能中止整批操作。
- 相同 ID 和版本直接视为匹配，不比较二进制内容。数字部分的前导零不影响同版本判断，组件数量和后缀仍需一致。后缀相同且本机数字版本更高时，直接跳过该项，其他模组照常核对。比如本机 0.155.5+26.1.2 会保留，服务端的 0.155.3+26.1.2 不会下载。只在数字版本递增且后缀完全相同时自动升级，例如 26.05.18-26.1-fabric 到 26.05.19-26.1-fabric。后缀变化或无法判断先后时需要手动处理。不自动更新加载器或 PulsePatch 自身。完成安装前不要改动 mods 或再次启动同一实例。
- 同一 ID 有多个文件时，优先使用加载器实际加载的文件，不按文件名或时间猜测。无法确定唯一文件时，服务端会在 mod-report.txt 标为 SKIPPED，明确点名要求该 ID 时则拒绝刷新。客户端只有在服务器要求这个无法辨别的 ID 时才会暂停整批安装。未选中的副本不会被自动删除。加载器本身在启动阶段拒绝重复文件时，仍需先手动整理。
- 服务端从本机 mods 目录读取文件，未按玩家的 Minecraft 身份逐人授权。提前检查分发清单、访问范围与版权许可。

## 发布玩法

只接受**服务端本机控制台**命令。使用标准 server.properties 的 level-name 世界目录。补丁来自本机受信任的文件夹，任何能写入该文件夹的人都可能通过游戏函数执行管理命令。禁止给不可信玩家写权限。先备份世界。

1. 选择 examples 内与测试版本匹配的样例，把该文件夹内容放入服务端 `config/pulsepatch-port/inbox/sample/`。该目录下应直接看到 pack.mcmeta、可选 data 目录和 rules.properties。其他版本自行准备对应游戏版本可用的数据包元数据和文件。只用小写英文、数字、下划线或短横线作为补丁名。
2. 在控制台输入 `hotpatch apply sample`。程序检查文件路径、JSON 基本结构和规则语法，保存旧包，将新包写入 `<世界>/datapacks/PulsePatchLive` 并请求原版 reload。等重载完全结束后用 `datapack list` 和 `gamerule` 确认生效，再执行下一次操作。服务器会为规则生成 load 标签和函数。预留 minecraft 的 load 标签与 pulsepatch_port 命名空间，其他载入函数请放在独立包内。
3. `hotpatch status` 查看当前路径。执行 `hotpatch rollback` 交换当前包和前一份快照。历史备份在 `<世界>/pulsepatch-port/`。配置规则时需给出目标值和恢复值，例如旧版写 `keepInventory=true,false`，新版写 `keep_inventory=true,false`。逗号后是移除该规则或首次回滚时要恢复的值，请按原世界配置填写。此值在后续补丁中必须一致。规则由数据包载入时重新设置。
4. 每个补丁为完整替换，最多 2048 个文件和 16 MiB。只接受 pack.mcmeta、规则配置和 data 目录内的 JSON、mcfunction。不会自动验证游戏注册表、配方类型或规则名称。重载失败、日志报错或内容被游戏跳过时，请手动执行 rollback 并再次核对。回滚无法撤销已执行的函数或物品变化。

## 验证记录

| 范围 | 实际完成的检查 |
| --- | --- |
| 75 个目标 | 分加载器及映射编译，生成每版独立元数据、配置和 JAR。运行命令行入口并检查描述文件。这里的运行不代表已在 75 个游戏实例中进服 |
| Fabric 1.14、1.21.1、26.4.1 | 独立服务端实际启动、TLS 监听、数据包加载、规则从 false 到 true 再回滚为 false |
| NeoForge 1.20.1（47.1.106）与 26.4.1（26.4.1.5-beta） | 独立服务端实际启动、TLS 监听、数据包与规则更新、回滚 |
| Fabric 26.1.2 | 真实游戏客户端连接本地测试服，登录前以 TLS 1.3 下载两个缺失样例，退出安装，重启核对一致并进服 |
| 游戏内确认 | Fabric 26.1.2 真实双端验证 Esc 拒绝、查看文件详情、确认后下载、退出安装、清单一致直接进服、延迟确认后重新连接 |
| 传输开关 | 在 Fabric 26.1.2 实机关闭传输后直接登录。恢复时跳过本地新版，确认后仅下载缺失样例，退出安装后再次进服 |
| 隔离回归 | Fabric 1.14、26.1.2 和 NeoForge 1.20.1、1.21.1、26.1.2、26.4.1，跨 Java 8、17、21、25。用模拟界面和实际 TLS 传输验证每组 19 项，包括开关重载、异常配置、拒绝时不暂存、重复 ID、日期版本升级、跳过本地新版和安装校验。NeoForge 图形客户端尚未联机实测 |
| 大批量传输 | Fabric 26.1.2 独立进程通过 TLS 1.3 核对 188 项，下载、校验并安装 187 个缺失文件，重连缺失 0 项。未启动整批第三方模组。另用 Fabric 1.14 和 26.4.1 实服验证重复 ID 正确选择已加载文件 |

其余组合只完成构建和文件检查。没有公网、大型整合包和并发压力测试。版本清单来自 [Fabric Meta](https://meta.fabricmc.net/v2/versions/game)、[NeoForge 发布目录](https://maven.neoforged.net/releases/net/neoforged/neoforge/) 和 [1.20.1 旧版目录](https://maven.neoforged.net/releases/net/neoforged/forge/)。NeoForge 从 20.2 后期起可在 TOML 里声明 [Mixin 配置](https://neoforged.net/news/20.3release/)。

## 从源码构建

在仓库根目录使用 JDK 25 执行 `java compat/Matrix.java`，可选的第一个参数为已缓存依赖的目录。依赖校验值来自 dependencies.lock 与 compat/extra.lock。产物在 dist/preview，源码的 compat/versions.csv 为构建输入。运行 `java compat/checks/VerifyMatrix.java` 检查 75 个 JAR 的摘要、元数据、字节码、资源清单和命令行入口。

独立进程测试使用模拟游戏界面。在源码根目录用 JDK 25 运行 `java compat/checks/ScreenFixtures.java build/fixture named`。末尾参数按测试目标选择，旧 Fabric 1.14 使用 `intermediary`，NeoForge 1.20.1 使用 `srg`，使用 Gui.screen() 的新版本如 26.4.1 使用 `gui`。每次用全新的编译目录。将 compat/checks/Probe.java 用 javac --release 8 编译到同一目录。编译和运行的类路径均需包含一个目标 JAR 和 Gson。切换到全新的空白测试目录，运行 `java -cp <编译目录和两个JAR的绝对类路径> pp.Probe 45510`，也可选择其他本机空闲端口。测试类只用于独立测试，勿加入游戏实例。不要把测试密钥提交到仓库。
