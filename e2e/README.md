# TrChat 端到端测试

这套测试借鉴 Adyeshach 的 E2E 组织方式：用 Calcite 启动 Paper 26.2，加载 TrChat 和 PlaceholderAPI，再连接两个真实的离线客户端。断言读取客户端实际收到的聊天内容，而不只验证命令是否返回。

## 覆盖范围

- Paper 与客户端均以 Minecraft 26.2 运行，确认 TrChat 成功启用。
- 默认频道消息广播及 Paper 26.2 聊天事件接管；断言默认频道和 Global 的格式标记、Global !all 前缀路由与剥离。
- tellsimple 传统色码和 tellmini 渐变标签均被解析，私发正文按目标玩家送达且不会发给非目标客户端。
- 本地敏感词过滤、聊天过滤器开关对收件人的真实影响、花体 Unicode 敏感词归一化过滤、配置重载后的频道可用性。

## 运行

在项目根目录构建插件，再运行测试：

    ./gradlew build
    cd e2e
    npm install
    npm test

首次运行会下载 Calcite 需要的 Paper、Minecraft 客户端和 PlaceholderAPI，耗时较长；后续使用缓存。测试默认共享 e2e/.server-26.2，每次启动会重置 TrChat 数据目录并使用隔离的 Normal/Global 频道配置，保留世界和下载缓存。为避免额外下载 PAPI eCloud 扩展，测试配置关闭 Depend-Expansions 校验和云端词库更新，并配置单个本地敏感词供确定性过滤用例使用；频道格式刻意不含动态占位符。两个客户端共享同一服务器，测试按顺序运行。

## 环境变量

| 变量 | 说明 | 默认 |
| --- | --- | --- |
| TRCHAT_JAR | 指定待测 TrChat jar | plugin/build/libs/TrChat-<version>.jar |
| TRCHAT_PAPI_JAR | 使用已有 PlaceholderAPI jar | 自动下载兼容版本 2.12.3 |
| TRCHAT_E2E_DIR | 专用测试服务器目录，必须是 e2e/.server-* 的直接子目录 | e2e/.server-26.2 |
| TRCHAT_E2E_VERBOSE | 打印 Paper 控制台日志 | 未设置 |

运行单独的 E2E 文件：npm run test:smoke。当前完整测试由这一组串行用例组成。

## JVM 逻辑检查

在项目根目录运行 ./gradlew runChecks：执行过滤器、跨服消息编解码与 MiniMessage 检查。E2E 依赖真实 Paper 客户端，和该快速检查分开运行。
