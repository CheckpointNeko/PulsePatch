# PulsePatch

PulsePatch 在进入 Minecraft Java 服务器前核对模组。**玩家在游戏内查看清单并确认后，才会从服务器加密下载本批模组。** 退出游戏后自动安装，整批校验通过后删除对应旧版。服主也可以在线更新数据包和玩法规则，必要时回滚。

**限速仅需更新服务端。已使用 first-use-trust 的 1.2.0 客户端可继续使用。** v1.2.0 稳定版和 v1.3.0-alpha.1 的 75 个预览构建都支持服务端传输开关。新客户端跳过版本明确高于服务端的模组，保留本机文件，继续处理其他缺失项和更新项。服务端新构建标记为 `upload-limit`，可用发行页的 SHA-256 清单核对。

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

### 服务端如何暂停模组传输

| 版本 | 服务端首次运行后生成的配置文件 |
| --- | --- |
| 1.2.0 | `config/pulsepatch/transfer.properties` |
| 1.3.0-alpha.1 | `config/pulsepatch-port/transfer.properties` |

默认 `encryptedModTransfer=true`。改为 `encryptedModTransfer=false` 后，在服务端控制台执行 `hotpatch mods` 或重启服务端。关闭时 PulsePatch 暂停分发模组，不会明文发送 JAR，也不会因为缺少模组中断登录。数据包和玩法规则照常更新。其他模组或加载器仍可能要求客户端先安装依赖。

### 玩家如何选择

1. 客户端只在有可下载的差异时显示游戏内清单。核对连接的 IP、端口、模组 ID、版本和大小。在支持扩展按钮的版本中，点击“文件详情”可查看完整 SHA-256。
2. “继续确认”会打开风险提示。**模组可以在电脑上执行代码。加密、签名和摘要校验无法排除恶意代码。** 只在信任来源时选择“我信任来源，同意安装”。拒绝、按 Esc、超时或界面加载失败都不会下载本批 JAR。
3. 确认页最多保留 5 分钟。超过约 10 秒时登录会暂停，可以继续阅读。同意后请在同一游戏进程内于 2 分钟内重连，一次许可只匹配同一服务器、信任凭据及同一批文件。不会保存永久授权。

## 选择下载

| 发行版 | 游戏与加载器 | 安装方式 |
| --- | --- | --- |
| [v1.2.0 稳定版](https://github.com/CheckpointNeko/PulsePatch/releases/tag/v1.2.0) | Fabric 26.1.2 | 客户端和服务端分别安装，依赖 Fabric API，下载走原游戏连接 |
| [v1.3.0-alpha.1 预览版](https://github.com/CheckpointNeko/PulsePatch/releases/tag/v1.3.0-alpha.1) | Fabric 1.14 至 26.4.1，共 50 个构建<br>NeoForge 1.20.1 至 26.4.1，共 25 个构建 | 两端安装相同的单个 JAR，模组同步需要额外的 TLS 端口和邀请文件 |

**[按 Minecraft 版本和加载器下载单个 JAR](compat/DOWNLOADS.md)** · [预览版合集 ZIP](https://github.com/CheckpointNeko/PulsePatch/releases/download/v1.3.0-alpha.1/PulsePatch-1.3.0-alpha.1-Multi.zip) · [预览版安装说明与实测范围](compat/README-zh_CN.md)

Fabric 26.1.2 日常使用建议选择稳定版。预览版只需选一个与游戏版本和加载器匹配的 JAR，部分组合尚未完成联机测试。两个版本的协议、密钥和补丁格式不同，请勿混装。

## 26.1.2 Fabric 稳定版 v1.2.0

**无需逐个执行 signmod。** 双端升级后可沿用现有密钥。服务端默认自动分发 `mods/` 根目录里已加载并列入清单的通用模组。升级前请检查 `config/pulsepatch/required-mods.txt`，默认 `*` 会包括声明为通用的服务器工具。正式服建议改成逐行列出允许分发的 ID。

客户端会接受受信服务器在线签发的模组。希望继续只接受离线签名时，在客户端或服务端加 JVM 参数 `-Dpulsepatch.requireOfflineSignatures=true`。详见[部署指南](README-zh_CN.md)。

**[完整发行包 ZIP](https://github.com/CheckpointNeko/PulsePatch/releases/download/v1.2.0/PulsePatch-1.2.0-MC26.1.2.zip)** · [版本说明](https://github.com/CheckpointNeko/PulsePatch/releases/tag/v1.2.0) · [全部版本](https://github.com/CheckpointNeko/PulsePatch/releases) · [SHA-256 校验值](https://github.com/CheckpointNeko/PulsePatch/releases/download/v1.2.0/SHA256SUMS.txt)

初次部署建议下载完整包，内含两端模组、发布工具、中文指南和两套示例补丁。只需要单个组件时可直接下载下表中的 JAR。

| 组件下载 | 放置位置 | 功能 |
| --- | --- | --- |
| [客户端 JAR](https://github.com/CheckpointNeko/PulsePatch/releases/download/v1.2.0/pulsepatch-client-1.2.0-mc26.1.2.jar) | 玩家游戏实例的 `mods/` | 进服前核对模组，玩家同意后加密下载，退出后自动安装 |
| [服务端 JAR](https://github.com/CheckpointNeko/PulsePatch/releases/download/v1.2.0/pulsepatch-server-1.2.0-mc26.1.2.jar) | 独立 Fabric 服务器的 `mods/` | 自动签名并分发清单内的通用模组，在线更新数据包和游戏规则，支持回滚 |
| [发布工具 JAR](https://github.com/CheckpointNeko/PulsePatch/releases/download/v1.2.0/pulsepatch-publisher-1.2.0.jar) | 服主的可信电脑，单独运行 | 生成密钥、打包玩法补丁、签名模组 |

**运行环境**为 Minecraft Java 26.1.2、Java 25、[Fabric Loader](https://fabricmc.net/use/) 0.20.1 和 [Fabric API 0.155.3+26.1.2](https://maven.fabricmc.net/net/fabricmc/fabric-api/fabric-api/0.155.3+26.1.2/fabric-api-0.155.3+26.1.2.jar)。每端只安装对应的一个模组，自动下载还需要服主提供的可信公钥。

玩家点击“加入服务器”后，客户端在 Fabric 登录阶段核对版本。版本一致时继续进服。有更新时，玩家确认后客户端通过当前游戏连接下载文件，在游戏退出后替换并重新校验。安装完成后需要重新启动游戏。

**部署前请阅读 [中文安装与发布指南](README-zh_CN.md)。** 预装或首次核对的公钥用于验证来源。每批模组仍由玩家决定是否接收。使用单独的实例并备份存档和模组。只分发获得授权的文件，私钥与测试数据请保留在仓库之外。

## 开发环境

多版本预览版使用 JDK 25 运行 `java compat/Matrix.java` 构建，再用 `java compat/checks/VerifyMatrix.java` 验证。以下为稳定版的开发步骤。

使用 JDK 25，运行环境为 Fabric Loader 0.20.1、Fabric API 0.155.3+26.1.2。项目使用 JDK 自带的编译器和打包工具，构建依赖的下载地址及 SHA-256 保存在 [dependencies.lock](dependencies.lock)。

在仓库根目录运行以下命令，Windows 上也可双击 `build.cmd`。

```sh
java Build.java
java -cp dist/publisher.jar Verify.java
```

首次构建会下载并校验依赖，之后可重用 `build/deps`。已有本地依赖时可用 `java Build.java <缓存目录>`。编译产物为 `dist/pulsepatch-client-26.1.2.jar`、`dist/pulsepatch-server-26.1.2.jar` 和 `dist/publisher.jar`。如要运行安装器的额外 20 项检查，参见 [测试说明](TESTS-zh_CN.md)。

在 VS Code 中用 Java 扩展打开项目，选择 JDK 25，先执行一次构建以准备类路径。Windows 可以在本地创建 `jdk.local`，第一行填写 JDK 25 根目录，供批处理脚本使用。该文件不会提交到 Git。

## 源码结构

| 目录 | 用途 |
| --- | --- |
| `src/common` | 发布签名、文件摘要和传输加密 |
| `src/net` | 登录协议和游戏内消息 |
| `src/core` | 玩法补丁封装格式 |
| `src/client` | 登录检查、下载、退出后安装、公告界面 |
| `src/consent` | 两条版本线共用的游戏内确认页和单次授权检查 |
| `src/settings` | 两条版本线共用的服务端传输开关 |
| `src/server` | 登录查询、签名分发、玩法热更新与回滚 |
| `src/tool` | 离线发布工具 |
| `resources` | Fabric 元数据和 Mixin 配置 |
| `example`、`example-v2` | 两个可连续发布的补丁样例 |

## 使用边界

客户端本身、Fabric Loader、Fabric API 和游戏启动必需的依赖需要先装好。自动更新处理服务器加载并纳入清单的通用模组。自动安装成功后旧版不会保留。玩法回滚不会撤销已执行的函数对世界造成的变化。
