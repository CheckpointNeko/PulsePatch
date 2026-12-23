# PulsePatch

为 Minecraft Java 26.1.2 独立 Fabric 服务器和客户端提供玩法热更新、进服前模组同步和加密下载。当前版本为 **1.1.0**。

| 组件 | 功能 |
| --- | --- |
| 独立服务端 | 在线重载数据包和游戏规则，发布失败时尝试恢复，支持手动回滚一次 |
| 客户端 | 进服前比对模组，自动下载已授权的缺失项和新版，退出后安装并删除已替换的旧版 |
| 发布工具 | 生成部署密钥、打包玩法补丁、校验补丁、为可分发模组签名 |

玩家点击“加入服务器”后，客户端在 Fabric 登录阶段核对版本。版本一致时继续进服。有更新时，客户端通过当前游戏连接下载文件，在游戏退出后替换并重新校验。安装完成后需要重新启动游戏。

**部署前请阅读 [中文安装与发布指南](README-zh_CN.md)。** 为玩家配置可信发布公钥意味着授权该发布者向此实例安装模组。使用单独的实例并备份存档和模组。只分发获得授权的文件，私钥与测试数据请保留在仓库之外。

## 开发环境

使用 JDK 25，运行环境为 Fabric Loader 0.20.1、Fabric API 0.155.3+26.1.2。项目使用 JDK 自带的编译器和打包工具，构建依赖的下载地址及 SHA-256 保存在 [dependencies.lock](dependencies.lock)。

在仓库根目录运行以下命令，Windows 上也可双击 `build.cmd`。

```sh
java Build.java
java -cp dist/publisher.jar Verify.java
```

首次构建会下载并校验依赖，之后可重用 `build/deps`。已有本地依赖时可用 `java Build.java <缓存目录>`。编译产物为 `dist/pulsepatch-client-26.1.2.jar`、`dist/pulsepatch-server-26.1.2.jar` 和 `dist/publisher.jar`。如要运行安装器的额外 5 项检查，参见 [测试说明](TESTS-zh_CN.md)。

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

客户端本身、Fabric Loader、Fabric API 和游戏启动必需的依赖需要先装好。自动更新只处理服务器加载并明确授权的通用模组。自动安装成功后旧版不会保留。玩法回滚不会撤销已执行的函数对世界造成的变化。
