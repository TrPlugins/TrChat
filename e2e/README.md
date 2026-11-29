# TrChat 端到端测试

这套测试借鉴 Adyeshach 的 E2E 组织方式：用 Calcite 启动 Paper 26.2，加载 TrChat 和 PlaceholderAPI，再连接真实的离线客户端。断言读取客户端实际收到的聊天内容，而不只验证命令是否返回。测试分为单服套件、Velocity 双服跨服套件、Folia 混合服套件和 MySQL 数据库套件，按顺序串行运行。

## 覆盖范围

- Paper 与客户端均以 Minecraft 26.2 运行，确认 TrChat 成功启用。
- 默认频道消息广播及 Paper 26.2 聊天事件接管；断言默认频道和 Global 的格式标记、Global !all 前缀路由与剥离。
- tellsimple 传统色码和 tellmini 渐变标签均被解析，私发正文按目标玩家送达且不会发给非目标客户端。
- 本地敏感词过滤、聊天过滤器开关对收件人的真实影响、花体 Unicode 敏感词归一化过滤、配置重载后的频道可用性。
- 跨服套件：Velocity 4.3.1 代理 + 两个 Paper 子服（modern forwarding），三个客户端分别位于 lobby / survival；验证 Global 广播跨服送达、来源子服权限过滤（管理员收到、非管理员被拒）、跨服私聊送达。
- Folia 套件：把跨服套件的 survival 换成真实 Folia（默认 26.2，`TRCHAT_E2E_VERSION=1.21.8` 可跑反馈者的版本），Velocity + Paper lobby 保持不变，复用同一组跨服用例；另外验证 `Proxy: AUTO` 在 Folia 上能识别出 Velocity、`/trchat reload` 连续执行后消息不重复且跨服仍通（#501）。Folia 没有整服 `/reload` 命令，插件外的热重载在 Folia 上不存在。
- MySQL 套件（需要 Docker）：用真实 MySQL 9 容器启动 Paper，模拟老安装里 `datasource.yml` 仍是 `com.mysql.jdbc.Driver` 的情况，验证启动时自动换成新驱动类名、建表成功、玩家数据能写进 MySQL，并且聊天读数据不再出现 `unavailable`（#450 / #508）。
- ItemsAdder 套件（可选）：本地 IA + ProtocolLib + TrChat，验证字体表情占位符、重置颜色码与表情组合的消息正常送达且不产生组件异常（#420 回归），并通过普通玩家 / 管理员对照验证无 `trchat.color.*` 权限时消息仍能发出（#477 回归）。只有管理员是 OP，`guestIsOp` 会在启动时校验，避免权限场景假通过。该套件走 Adventure 组件路径，`color: "reset"` 的规范化由 JVM 检查覆盖。组件样式快照有两条链路：服务端通过 TabooLib debug 的 `Component to send` 捕获组件 JSON；客户端通过 `probe/` 的 Calcite 探针扩展读取 `Gui.hud.chat` 的实际组件树。两者都扁平化成 `{text, color}`，用 `flattenComponent` / `colorAfter` / `colorOf` 断言颜色继承。探针需要本机 JDK，`npm run build:probe` 构建（`test:ia` 会自动执行）。

  测试内容按官方 DefaultPack 的结构生成：`contents/e2e/configs/fonts.yml` + `contents/e2e/resourcepack/e2e/textures/font/emoji/smile.png`，启动后 `:smile:` 会被真正替换为字体字形，因此可以断言 #225「表情之后的文本变成白色」不再出现。另有 `e2e-gradient` / `e2e-rainbow` 两个频道，验证渐变、彩虹这类逐字符着色时占位符仍能被识别并替换。`TRCHAT_IA_CHAT_REPLACE=false` 可关掉 IA 自带的聊天替换，单独验证 TrChat 的替换链路（默认保持开启，与线上一致）。

  IA 4.0.18 启动时会从 `mc-assets-downloader.lonedev.workers.dev` 拉取各版本原版资源；网络不可达时会一直卡在初始化，字体表情不会注册。harness 在缓存已解压完整（存在 `assets-list.txt` 与 `assets/minecraft`）时补写 IA 自己的 `.complete-shaders-v1` 完成标记来跳过下载，并关闭 FFmpeg 下载。缓存缺失时 IA 仍会尝试联网，测试会因 `:smile:` 未被替换而失败，不会静默通过。

## 运行

在项目根目录构建插件，再运行测试：

    ./gradlew build
    cd e2e
    npm install
    npm test

也可以只跑其中一套：

    npm run test:single
    npm run test:proxy
    npm run test:folia
    npm run test:mysql
    npm run test:ia

`test:ia` 会先执行 `npm run build:probe` 编译客户端探针扩展，需要本机 JDK 的 `javac` / `jar` 在 PATH 中；产物在 `e2e/probe/`，不入库。

首次运行会下载 Calcite 需要的 Paper、Minecraft 客户端、PlaceholderAPI，以及跨服套件的 Velocity 4.3.1（约 42 MB）和 Java 25；后续使用缓存。单服套件默认共享 e2e/.server-26.2，跨服套件使用 e2e/.proxy-26.2/{lobby,survival,proxy}，Folia 套件使用 e2e/.folia-26.2/{lobby,survival,proxy} 并会下载 Folia 构件（约 65 MB）；MySQL 套件使用 e2e/.server-mysql，需要本机 Docker 并已 `docker pull mysql:9`。每次启动都会重置 TrChat 数据目录并使用隔离的频道配置，保留世界和下载缓存。为避免额外下载 PAPI eCloud 扩展，测试配置关闭 Depend-Expansions 校验和云端词库更新，并配置单个本地敏感词供确定性过滤用例使用；频道格式刻意不含动态占位符。跨服套件使用固定 secret 开启 Velocity modern forwarding，关闭登录限速以便三个客户端并发加入，并把 Global 频道设为 `Double-Transfer: true`，让来源子服权限过滤在子服 Bukkit 权限侧生效。

## 环境变量

| 变量 | 说明 | 默认 |
| --- | --- | --- |
| TRCHAT_JAR | 指定待测 TrChat jar | plugin/build/libs/TrChat-<version>.jar |
| TRCHAT_PAPI_JAR | 使用已有 PlaceholderAPI jar | 自动下载兼容版本 2.12.3 |
| TRCHAT_E2E_DIR | 单服套件目录，必须是 e2e/.server-* 的直接子目录 | e2e/.server-26.2 |
| TRCHAT_E2E_VERSION | 服务端与客户端版本，跨版本回归用（如 1.21.8） | 26.2 |
| TRCHAT_PROXY_E2E_DIR | 跨服 / Folia 套件目录，必须是 e2e/.proxy-* 或 e2e/.folia-* 的直接子目录 | e2e/.proxy-26.2、e2e/.folia-26.2 |
| TRCHAT_PROXY_FOLIA | 让哪些子服用 Folia 启动（如 survival，1 表示两个都用） | 未设置 |
| TRCHAT_FOLIA_JAR | 使用已有 Folia jar | 按版本自动下载稳定构建 |
| TRCHAT_VELOCITY_JAR | 使用已有 Velocity jar | 自动下载 4.3.1 稳定构建 |
| TRCHAT_IA_JAR | 使用已有 ItemsAdder jar | 工作区根目录 `ItemsAdder_4.0.18.jar` |
| TRCHAT_PROTOCOLLIB_JAR | 使用已有 ProtocolLib jar | 自动下载 dev-build（IA 4.0.18 要求） |
| TRCHAT_MYSQL_IMAGE | MySQL 套件使用的镜像 | mysql:9 |
| TRCHAT_E2E_VERBOSE | 打印 Paper 与 Velocity 控制台日志 | 未设置 |

`npm run test:smoke` 是单服套件的旧别名。`npm test` 会运行单服、跨服、Folia 与 MySQL 四套；IA 套件文件名不以 `.test.mjs` 结尾，只能通过 `npm run test:ia` 按需运行。ItemsAdder 是闭源付费插件，jar 不入库。

## JVM 逻辑检查

在项目根目录运行 ./gradlew runChecks：执行过滤器、跨服消息编解码与 MiniMessage 检查。E2E 依赖真实 Paper 客户端，和该快速检查分开运行。
