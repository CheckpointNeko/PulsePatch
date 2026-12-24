# PulsePatch 1.2.0 ｜ Minecraft Java 26.1.2

**同版本客户端修复**　如果旧客户端显示 Wrong mod ID or version for delightlib，请完全退出游戏，替换 v1.2.0 的客户端 JAR，保留公钥和原模组。无需修改服务端、模组清单或第三方 JAR。新客户端和退出安装器都使用 Fabric Loader 解析文件版本，再按完整显示版本核对。例如 26.05.18-26.1-fabric 会显示为 26.5.18-26.1-fabric。模组 ID、版本后缀、签名和文件摘要仍然需要匹配。

点击“加入服务器”后，客户端在 Fabric 登录阶段核对模组。清单一致就直接进服。有缺失或更新时，从当前服务器自动加密下载，显示版本差异。点击“退出游戏并安装”，等安装完成再启动游戏即可。**同 ID 旧版会自动删除，不留备份。** 建议整合包使用单独实例，更新前自行备份。

| 内容 | 何时生效 | 入口 |
| --- | --- | --- |
| 配方、函数、战利品表等数据和游戏规则 | 发布并重载成功时，会有短暂的重载开销 | 服主用 `/hotpatch apply 名称` |
| 服主列入清单的 Fabric 通用模组 | 进入世界前自动核对并下载，退出后替换，重启生效 | 点击加入服务器即可 |
| 公告、发布和回滚记录 | 进服或发布后显示，断线清空 | 玩家用 `/patchlog` |

**从 1.0.0 或 1.1.0 升级**时两端都需先换成 1.2.0，可继续使用原有密钥和签名。初次安装仍需玩家本地已有可启动的 Minecraft、Loader、Fabric API、PulsePatch 客户端和可信发布公钥。检查发生在 Fabric 登录查询阶段，早于原版配置和世界加载。游戏启动前就因依赖缺失而崩溃、代理不转发登录查询、其他模组更早拒绝连接等情况，需要先解决相应的启动或连接问题。

## 1　安装

两端均使用 Minecraft Java 26.1.2、Java 25、[Fabric Loader](https://fabricmc.net/use/) 0.20.1 和 [Fabric API 0.155.3+26.1.2](https://maven.fabricmc.net/net/fabricmc/fabric-api/fabric-api/0.155.3+26.1.2/fabric-api-0.155.3+26.1.2.jar)。这组版本已实测。发行包不含游戏本体、Loader、Fabric API 或生产密钥。

1. 独立 Fabric 服务端把 `server/mods/` 里的 JAR 放进服务端 `mods/`，并安装对应 Fabric API。
2. 玩家把 `client/mods/` 里的 JAR 放进所用实例的 `mods/`，并安装对应 Fabric API。使用版本隔离时选该实例目录。两个 PulsePatch JAR 使用同一个模组 ID，每端只装对应的一个。
3. 服主把 `publisher/` 留在可信电脑上。发布工具是独立程序，不放入 `mods/`。先完成下面的初始化。玩家不装客户端时仍可接收普通更新消息，其他模组本身的联机限制照常生效。

## 2　生成密钥并建立信任

发行包用户在解压后的 `publisher` 目录打开 PowerShell。源码用户构建后在仓库根目录运行脚本，使用 Java 命令时请将路径写成 `dist/publisher.jar`。每个发布环境只执行一次。目录已存在时工具会拒绝覆盖。

```powershell
.\publish.cmd init keys
```

Windows 脚本依次查找本地 jdk.local、JAVA_HOME 和 PATH 中的 Java。其他系统或想明确指定 Java 时，将所有 `.\publish.cmd` 换成 `java -jar publisher.jar`，确保是 Java 25。

| 生成的文件 | 放置方式 |
| --- | --- |
| `keys/signing.pk8` | 发布私钥，只留在发布电脑，另做加密备份。不要上传到服务器或发给玩家 |
| `keys/server/` 整个目录 | 通过安全渠道复制到服务端 `config/pulsepatch/server/`。该目录中直接放置 `verify.der`、`data.key`、`state.key`、`transfer.cert`、`transfer.pk8` |
| **仅** `keys/server/verify.der` | 通过可信渠道给玩家，放在客户端 `config/pulsepatch/verify.der`。核对公钥指纹后重启客户端 |

公钥指纹可用 `Get-FileHash .\keys\server\verify.der -Algorithm SHA256` 验证。生成后保管好整套密钥，限制文件读取权限。**生成密钥后不要把整个发布目录打包发给玩家。** 客户端每个游戏实例信任一个发布公钥。未配置公钥时可以比对版本，公告标注未验签，模组下载关闭。

## 3　第一次在线发布

先启动独立服务器，再在发布电脑的 `publisher` 目录执行以下命令。示例会开启死亡保留物品，并让两个小麦合成一个面包。

```powershell
.\publish.cmd pack keys example spring.ppatch
.\publish.cmd inspect keys\server spring.ppatch
```

把 `spring.ppatch` 复制到服务端 `config/pulsepatch/inbox/`。有最高管理权限的玩家在游戏里执行以下指令。服务端控制台执行时去掉开头的斜杠。

```text
/hotpatch check spring
/hotpatch apply spring
/hotpatch status
/gamerule keep_inventory
/function pulse:info
```

`check` 会验证签名、解密、检查版本、解析规则和数据文件，不改变世界。完整的游戏注册检查在 `apply` 时执行。最后一条会向在线玩家展示示例函数的文本。

要演练更新和回滚，用 `.\publish.cmd pack keys example-v2 summer.ppatch` 生成第二个文件，复制到同一收件目录，依次执行 `/hotpatch apply summer`、`/hotpatch rollback`。第二版期间可立即重生，死亡保留物品恢复为接管前的值。回滚后会恢复第一版的数据和规则。第一次发布也能回到无补丁状态。

### 编写自己的补丁

复制 `example/`，编辑 UTF-8 的 `patch.properties`。使用正整数版本号，必须比该世界已发布的最高版本大。回滚也不会降低最高版本。补丁文件名只用英文字母、数字、下划线和短横线，指令中省略 `.ppatch`。

```properties
revision=3
title=生存服 · 活动调整
notes=活动期间立即重生，禁用幻翼自然生成。
rule.immediate_respawn=true
rule.spawn_phantoms=false
```

- 每次发布是一份完整快照。要保留的文件与规则需要继续放在新版中。移除的规则会恢复为首次接管前的值。纯规则补丁可以省略 `data/`。不必提供 `pack.mcmeta`。
- 规则名使用 26.1.2 原版 `/gamerule` 的短名称。使用布尔值或有效整数，通过原版命令参数检查。当前用主世界的规则对象，不提供分维度独立配置。
- 文件放入 `data/<命名空间>/`，支持 `recipe`、`advancement`、`loot_table`、`predicate`、`item_modifier` 下的 JSON、`function` 下的 `.mcfunction`，以及 `tags` 下的 function、item、block、entity_type、fluid、game_event 标签。使用小写路径。世界生成、维度、客户端资源包和任意可执行文件不在此范围。
- 公告标题最多 48 个 UTF-16 代码单元，正文最多 240 个。单个数据文件最多 2 MiB，最多 2048 个文件，密封后整包最多 16 MiB。发布期间避免同时执行其他数据包重载。
- 回滚保留最近一次成功发布之前的状态，只能连续撤回一次。失败时尝试恢复数据包和规则。如果恢复也失败，会锁定发布并记录异常。**回滚无法撤销函数已执行的命令、已获得的物品、成就或地形变化。** 只签署已审查的函数。其他数据包的加载函数也可能在重载时再次运行。

## 4　从游戏服直接获取模组

### 服主设置

**1.2.0 默认自动分发，无需逐个签名。** 先按第 2 节建立信任。服务端将对纳入清单、已加载、位于 `mods/` 根目录的独立通用 JAR 自动签名。这个变化扩大了服务器持有者的权限。持有受信服务器传输私钥的人可以向该实例分发可执行代码。只使用可信的独立实例，只分发自己有权提供的文件。

1. 升级前检查服务端 `config/pulsepatch/required-mods.txt`。默认 `*` 包含顶层通用模组，排除内嵌依赖、基础运行环境、PulsePatch 和声明为仅服务端的模组。可写 `-模组ID` 排除。部分服务器工具也声明为通用，正式服建议删除星号，改为每行一个允许同步的 ID。
2. 停服后把目标 JAR 放入 `mods/` 再启动。新增或更换 JAR 需要重启服务端。只调整清单时可直接执行 `/hotpatch mods` 刷新。撤销分发时从清单排除对应 ID 再刷新。
3. 查看 `config/pulsepatch/mod-report.txt`。`auto` 表示在认证后的登录连接上自动分发，`signed` 表示有有效的离线签名，`list only` 仅比对。清单刷新失败会保留上一份清单，请检查日志。
4. 玩家使用新客户端连接即可。服务端针对清单创建临时 Ed25519 密钥，私钥无需落盘。公钥只在通过预置信任验证的加密登录响应内传给客户端。安装器通过父进程管道接收本次验签公钥，仍会核对本机发布公钥指纹。玩法包和公告继续要求离线签名。

**可选的严格模式**　在任一端添加 JVM 参数 `-Dpulsepatch.requireOfflineSignatures=true`，仅接受离线签名的文件。需要离线签名时可以使用 `.\publish.cmd signmod keys 模组ID 版本 原始.jar signatures`，把对应的 `.sig` 放进服务端 `config/pulsepatch/signatures/`。已有签名不匹配会停止该项下载，不会回退到自动签名。要改为自动分发，请先确认新文件可信，再移走过期签名并刷新。1.1.0 的客户端只能下载离线签名的文件。

### 玩家首次连接和日常更新

1. 在游戏启动前放好服主的 `config/pulsepatch/verify.der`，只信任你愿意授权安装模组的发布者。点击“加入服务器”后即开始核对，无需输入指令。服务端提供清单，客户端在本地比对，不上传完整模组列表。
2. 完全匹配就继续登录。有差异时在连接界面自动下载，显示模组名、序号、百分比。在传输结束前可以取消连接。版本相同的本地模组不做二进制比对。若本机版本较新、目标仅比对、缺公钥、旧文件属于嵌套依赖或不在标准 mods 目录，客户端会停止整批操作并提示原因。
3. 成功后界面列出新增与更新的版本。“退出游戏并安装”会正常关闭游戏。“稍后退出”会回到主菜单，下一次关闭游戏时仍会安装。暂存文件位于实例的 `pulsepatch-updates/<批次>/`。安装辅助进程来自客户端 JAR，使用当前游戏自带的 Java，等游戏进程结束后再操作文件。
4. 辅助进程重新核验发布公钥、签名、摘要、模组 ID、版本和本地原件。替换时先把旧版临时移出 `mods`，整批新版放入并再次验证成功后，**直接删除临时旧版，不保留 .bak**。其他 ID 不动。修改过程中失败则尝试恢复原件。安装时不要同时启动该实例或手动改动文件。
5. 看到批次目录中的 `installed.txt` 后重新启动游戏，再次连接。无需手动移动 JAR。若未成功，检查同目录的 `install.log`，不要删除可能用于恢复的临时文件。模组依赖冲突等游戏启动问题需人工处理，文件校验不能保证整合包兼容。服务端 `/hotpatch rollback` 只回滚数据和规则。

下载走当前游戏服的连接，无需额外端口。单个 JAR 最大 128 MiB，单批最多 512 MiB，清单最多 1024 项。登录下载最多 8 路并发，单次登录最长 15 分钟，交互间隔超过 25 秒可超时。断线后重新连接会重新核验和下载。

### 进入世界后可用的辅助命令

| 玩家命令 | 用途 |
| --- | --- |
| `/patchmods`、`/patchmods page 2` | 查看差异与可下载状态，每页 6 项 |
| `/patchmods get 模组ID` | 获取一个有差异的指定版本，也允许明确选择服务器较旧的版本 |
| `/patchmods getall` | 批量获取已授权的缺失项和更新项，跳过判断为本地较新的版本 |
| `/patchmods cancel` | 取消当前下载与后续队列，清理临时文件 |
| `/patchlog` | 查看本次连接最近 8 条公告和结果 |

进服后的手动下载只支持离线签名的文件。自动签名文件在重新连接时获取。这些命令保留给已在线的玩家查看清单和手动取文件。手动取出的副本保存在 `pulsepatch-downloads/`，不触发退出后安装。要自动替换，断开后重新连接即可。

## 5　安全边界和维护

- 玩法包用 Ed25519 签名，服务端先验签，再用 AES-256-GCM 解密。补丁文件和历史归档均保留密文，活动数据包驻留内存。独立状态密钥用于保护版本和回滚记录。原版存档中的规则、正常下发给玩家的配方、公告和服务端日志仍可能可见。
- **登录下载连接加密**覆盖自动更新的模组清单、下载请求、确认消息与文件分块。客户端用预置的 Ed25519 公钥验证服主签发的服务器 X25519 证书。每次登录生成临时客户端密钥和随机盐，HKDF-SHA256 为两个方向分别派生 AES-256-GCM 密钥，逐帧认证并核对顺序。握手公有参数、流量大小和时间可见。没有可信密钥或服务器证书时只能进行普通清单比对，禁止下载。进服后的辅助命令另对文件内容做加密，普通聊天、进服后清单和其他游戏流量遵循游戏连接的原有设置。
- 传输保护与文件签名分别检查。Ed25519 文件签名绑定 ID、版本、长度和 SHA-256。非基础版本的公告签名覆盖版本、标题、正文和内容摘要。已安装的 JAR 为普通文件。此模组不能强制未安装 PulsePatch 的客户端接受更新，也不负责反作弊。
- 签名表明文件来自受信发布者，不能保证模组本身安全。此功能不替代玩家身份验证，不限制已授权玩家后续复制文件。生产服务器应启用正版验证。密钥和整个存档同时被控制时，本地状态保护不能防止整体恢复旧备份。
- 同时备份整个世界、`<世界>/pulsepatch/`、`config/pulsepatch/` 和离线密钥。历史密文在 `<世界>/pulsepatch/archive/`，状态在 `ledger.bin`。不要单独删除状态文件。恢复遇到缺失密钥或归档时先还原成套备份。可在维护时将 JVM 参数 `-Dpulsepatch.disabled=true` 放在 `-jar` 前，临时禁用服务端功能进行排查。它不会撤销已写入世界的规则。
- 技术参考可查阅 [Fabric 26.1 迁移说明](https://fabricmc.net/2026/03/14/261.html)、[Java 25 密码算法标准名称](https://docs.oracle.com/en/java/javase/25/docs/specs/security/standard-names.html) 和 [Java KDF 接口](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/javax/crypto/KDF.html)。
