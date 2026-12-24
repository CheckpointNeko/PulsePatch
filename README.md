# PulsePatch

PulsePatch 为 Minecraft Java 独立服务器和客户端提供数据包与玩法规则热更新、进服前模组核对和加密下载。发现缺失或更新时，玩家可在退出游戏后自动安装，已验证的旧版会在整批替换成功后删除。

**[按游戏版本和加载器选择下载](compat/DOWNLOADS.md)** · [v1.2.0 发行页](https://github.com/CheckpointNeko/PulsePatch/releases/tag/v1.2.0) · [多版本测试记录与部署指南](compat/README-zh_CN.md)

| 使用环境 | 选择 | 安装方式 |
| --- | --- | --- |
| Fabric 26.1.2，日常使用 | [稳定版 1.2.0 完整包](https://github.com/CheckpointNeko/PulsePatch/releases/download/v1.2.0/PulsePatch-1.2.0-MC26.1.2.zip) | 客户端和服务端分开安装，使用原游戏连接与 Fabric API |
| Fabric 1.14 至 26.4.1 | [50 个预览构建](compat/DOWNLOADS.md) | 两端安装对应版本的同一个 JAR，需额外 TLS 端口 |
| NeoForge 1.20.1 至 26.4.1 | [25 个预览构建](compat/DOWNLOADS.md) | 两端安装对应版本的同一个 JAR，需额外 TLS 端口 |

[下载多版本合集](https://github.com/CheckpointNeko/PulsePatch/releases/download/v1.2.0/PulsePatch-1.3.0-alpha.1-Multi.zip) 后只取所需的一个 JAR。v1.2.0 发行页同时提供稳定版和标为 1.3.0-alpha.1 的预览文件。二者协议和配置不同，请勿混装。预览版已逐一检查构建产物，部分组合完成实机测试，具体覆盖见下载索引。

## 26.1.2 Fabric 稳定版 v1.2.0

**无需逐个执行 signmod。** 双端升级后可沿用现有密钥。服务端默认自动分发 `mods/` 根目录里已加载并列入清单的通用模组。升级前请检查 `config/pulsepatch/required-mods.txt`，默认 `*` 会包括声明为通用的服务器工具。正式服建议改成逐行列出允许分发的 ID。

客户端会接受受信服务器在线签发的模组。希望继续只接受离线签名时，在客户端或服务端加 JVM 参数 `-Dpulsepatch.requireOfflineSignatures=true`。详见[部署指南](README-zh_CN.md)。

**[完整发行包 ZIP](https://github.com/CheckpointNeko/PulsePatch/releases/download/v1.2.0/PulsePatch-1.2.0-MC26.1.2.zip)** · [版本说明](https://github.com/CheckpointNeko/PulsePatch/releases/tag/v1.2.0) · [全部版本](https://github.com/CheckpointNeko/PulsePatch/releases) · [SHA-256 校验值](https://github.com/CheckpointNeko/PulsePatch/releases/download/v1.2.0/SHA256SUMS.txt)

初次部署建议下载完整包，内含两端模组、发布工具、中文指南和两套示例补丁。只需要单个组件时可直接下载下表中的 JAR。

| 组件下载 | 放置位置 | 功能 |
| --- | --- | --- |
| [客户端 JAR](https://github.com/CheckpointNeko/PulsePatch/releases/download/v1.2.0/pulsepatch-client-1.2.0-mc26.1.2.jar) | 玩家游戏实例的 `mods/` | 进服前核对模组并加密下载，退出后自动安装 |
| [服务端 JAR](https://github.com/CheckpointNeko/PulsePatch/releases/download/v1.2.0/pulsepatch-server-1.2.0-mc26.1.2.jar) | 独立 Fabric 服务器的 `mods/` | 自动签名并分发清单内的通用模组，在线更新数据包和游戏规则，支持回滚 |
| [发布工具 JAR](https://github.com/CheckpointNeko/PulsePatch/releases/download/v1.2.0/pulsepatch-publisher-1.2.0.jar) | 服主的可信电脑，单独运行 | 生成密钥、打包玩法补丁、签名模组 |

**运行环境**为 Minecraft Java 26.1.2、Java 25、[Fabric Loader](https://fabricmc.net/use/) 0.20.1 和 [Fabric API 0.155.3+26.1.2](https://maven.fabricmc.net/net/fabricmc/fabric-api/fabric-api/0.155.3+26.1.2/fabric-api-0.155.3+26.1.2.jar)。每端只安装对应的一个模组，自动下载还需要服主提供的可信公钥。

玩家点击“加入服务器”后，客户端在 Fabric 登录阶段核对版本。版本一致时继续进服。有更新时，客户端通过当前游戏连接下载文件，在游戏退出后替换并重新校验。安装完成后需要重新启动游戏。

**部署前请阅读 [中文安装与发布指南](README-zh_CN.md)。** 为玩家配置可信发布公钥意味着授权该发布者向此实例安装模组。使用单独的实例并备份存档和模组。只分发获得授权的文件，私钥与测试数据请保留在仓库之外。

## 开发环境

多版本预览版使用 JDK 25 运行 `java compat/Matrix.java` 构建，再用 `java compat/checks/VerifyMatrix.java` 验证。以下为稳定版的开发步骤。

使用 JDK 25，运行环境为 Fabric Loader 0.20.1、Fabric API 0.155.3+26.1.2。项目使用 JDK 自带的编译器和打包工具，构建依赖的下载地址及 SHA-256 保存在 [dependencies.lock](dependencies.lock)。

在仓库根目录运行以下命令，Windows 上也可双击 `build.cmd`。

```sh
java Build.java
java -cp dist/publisher.jar Verify.java
```

首次构建会下载并校验依赖，之后可重用 `build/deps`。已有本地依赖时可用 `java Build.java <缓存目录>`。编译产物为 `dist/pulsepatch-client-26.1.2.jar`、`dist/pulsepatch-server-26.1.2.jar` 和 `dist/publisher.jar`。如要运行安装器的额外 9 项检查，参见 [测试说明](TESTS-zh_CN.md)。

在 VS Code 中用 Java 扩展打开项目，选择 JDK 25，先执行一次构建以准备类路径。Windows 可以在本地创建 `jdk.local`，第一行填写 JDK 25 根目录，供批处理脚本使用。该文件不会提交到 Git。

## 源码结构

| 目录 | 用途 |
| --- | --- |
| `src/common` | 发布签名、文件摘要和传输加密 |
| `src/net` | 登录协议和游戏内消息 |
| `src/core` | 玩法补丁封装格式 |
| `src/client` | 登录检查、下载、退出后安装、公告界面 |
| `src/server` | 登录查询、签名分发、玩法热更新与回滚 |
| `src/tool` | 离线发布工具 |
| `resources` | Fabric 元数据和 Mixin 配置 |
| `example`、`example-v2` | 两个可连续发布的补丁样例 |

## 使用边界

客户端本身、Fabric Loader、Fabric API 和游戏启动必需的依赖需要先装好。自动更新处理服务器加载并纳入清单的通用模组。自动安装成功后旧版不会保留。玩法回滚不会撤销已执行的函数对世界造成的变化。
