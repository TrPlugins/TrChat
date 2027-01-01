<!--suppress HtmlDeprecatedAttribute -->
<div align="center">

<img src="https://user-images.githubusercontent.com/34670283/160282372-a048a12c-911a-40da-8dce-a737c9596055.png" alt="TrChat" width="520" />

### 面向现代 Minecraft 服务端的全平台聊天引擎

*Advanced Cross-Platform Chat Control for Minecraft `1.8 – 26.3`*

<p>
  <a href="https://github.com/TrPlugins/TrChat/releases"><img src="https://img.shields.io/github/v/release/TrPlugins/TrChat?style=flat-square&color=2563eb&label=Release" alt="Release" /></a>
  <a href="https://github.com/TrPlugins/TrChat/releases"><img src="https://img.shields.io/github/downloads/TrPlugins/TrChat/total?style=flat-square&color=0f766e&label=Downloads" alt="Downloads" /></a>
  <a href="https://github.com/TrPlugins/TrChat/actions/workflows/build.yml"><img src="https://img.shields.io/github/actions/workflow/status/TrPlugins/TrChat/build.yml?branch=v2&style=flat-square&label=Build" alt="Build" /></a>
  <img src="https://img.shields.io/badge/Minecraft-1.8%20--%2026.3-475569?style=flat-square" alt="Minecraft 1.8 - 26.3" />
  <a href="LICENSE"><img src="https://img.shields.io/github/license/TrPlugins/TrChat?style=flat-square&color=475569&label=License" alt="License" /></a>
</p>

<p>
  <a href="https://trchat.trixey.cc/"><b>使用文档</b></a> ·
  <a href="https://github.com/TrPlugins/TrChat/releases">发行版本</a> ·
  <a href="https://github.com/TrPlugins/TrChat/actions">开发构建</a> ·
  <a href="https://github.com/TrPlugins/TrChat/issues">问题反馈</a> ·
  <a href="README_EN.md">English</a>
</p>

</div>

---

## 核心特点

| 维度 | 能力概览 |
| :--- | :--- |
| **单包全栈** | 单一 JAR 同时运行于 **Spigot / Paper / Purpur / Folia** 与 **BungeeCord / Velocity**，横跨 `1.8 – 26.3`，基于 TabooLib 6 自动按需拉取运行库，零前置依赖 |
| **组件与频道** | 声明式无限频道（前缀 / 指令 / 范围 / 条件路由）、JSON 悬停与点击动作、HEX / 渐变 / 彩虹 / 文字阴影 / **MiniMessage**，内嵌 **Kether** & **JavaScript** 双脚本引擎 |
| **集群通信网** | 原生插件通道与 **Redis** 桥接、`Double-Transfer` 双模式投递、大消息自动分片与去重、跨版本混搭子服物品悬停安全降级、按来源子服权限过滤 |
| **交互与展示** | 物品 `[i]` / 背包 `[inv]` / 末影箱 `[ender]` 跨服实时 GUI 预览、`@提及` / `@全体`、图片预览、命令控制器，以及基于正则与组件的自定义功能模块 |
| **立体风控** | 相似度防刷屏 / 高频限流 / 句内重复词组剪枝、本地 + 云端敏感词库、花体 Unicode 归一化防绕过、`/shadowmute` 隐形禁言、消息撤回，同步覆盖铁砧、告示牌与书本 |
| **生态级兼容** | 样式优先的组件管线（完整保留 **ItemsAdder / CraftEngine** 表情字体与颜色继承）、**CMI** 字节码级防冲突（无需改动 CMI 配置）、多数据库持久化 |

---

## 消息处理管线

```mermaid
flowchart LR
    In["消息入口<br/>Chat · Sign · Anvil · Book"]
    Guard["风控拦截<br/>防刷屏 · 云端词库 · Unicode 归一化"]
    Engine["频道与组件引擎<br/>Kether / JS · 渐变 / MiniMessage · 展示功能"]
    Mesh["跨服路由层<br/>Local · BungeeCord · Velocity · Redis"]
    Deliver["版本安全投递<br/>分片重组 · 来源权限 · 悬停版本降级"]

    In --> Guard --> Engine --> Mesh --> Deliver
```

---

## 兼容性矩阵

| 类别 | 支持范围 |
| :--- | :--- |
| **服务端** | Spigot · Paper · Purpur · Folia · CatServer · Arclight · Mohist |
| **群组与桥接** | BungeeCord · Velocity (3.x / 4.x) · Redis Pub/Sub |
| **数据存储** | SQLite · MySQL (含 MySQL 8 / 9 自动驱动适配) · PostgreSQL · 自定义数据库 API |
| **生态集成** | PlaceholderAPI · ItemsAdder · CraftEngine · EcoEnchants · Nova · DiscordSRV · CMI · SayanVanish · Geyser |

---

## 快速开始

1. 从 [Releases](https://github.com/TrPlugins/TrChat/releases) 或 [GitHub Actions](https://github.com/TrPlugins/TrChat/actions) 下载最新构建（非 `sources` 包）。
2. 将 `TrChat.jar` 放入服务端（以及 BungeeCord / Velocity 代理端）的 `plugins/` 目录。
3. 重启服务端，按 [官方文档](https://trchat.trixey.cc/) 调整 `channels/`、`function.yml` 与 `settings.yml`。

> [!NOTE]
> - 群组服部署时，请确保**代理端与所有子服安装相同版本**的 TrChat。
> - 首次启动需联网自动拉取运行库，无需手动安装 TabooLib。
> - Folia 服务端支持完整跨服通信；热重载配置请使用 `/trchat reload`。

<details>
<summary><b>配置预览：声明式频道格式（条件分支 + 悬停 + 阴影 + 点击交互）</b></summary>

```yaml
Options:
  Speak-Condition: 'perm "trchat.global"'
  Proxy: true
  Double-Transfer: true

Bindings:
  Prefix: ['!all']
  Command: ['global', 'shout']

Formats:
  - priority: 100
    prefix:
      server:
        text: '&8[&3%server_name%&8] '
        shadow: '#000000:0.25'
        hover: '&7TPS: &b%server_tps% &8| &7Online: &a%server_online%'
      player:
        - condition: 'player op'
          text: '&4%player_name%&7: '
          suggest: '/tell %player_name% '
        - text: '&7%player_name%&7: '
          suggest: '/tell %player_name% '
    msg:
      default-color: '&f'
      hover: '&7%server_time_HH:mm:ss%'
```

</details>

---

## 开发者 API

TrChat 提供覆盖消息全生命周期的组件级事件与服务入口，可直接操作 `ComponentText` 而避免重建丢失自定义字体与表情样式：

```kotlin
import me.arasple.mc.trchat.TrChat
import me.arasple.mc.trchat.api.event.TrChatEvent
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener

class ChatHook : Listener {

    @EventHandler
    fun onChat(event: TrChatEvent) {
        val channel = event.channel         // 当前路由频道
        val component = event.component     // 玩家消息组件（可直接编辑以保留样式）
        val filter = TrChat.api().getFilterManager()

        if (filter.filter(event.getMessage()).sensitiveWords > 0) {
            event.isCancelled = true
        }
    }
}
```

<details>
<summary><b>事件与服务速查</b></summary>

| 入口 / 事件 | 触发时机与用途 |
| :--- | :--- |
| `TrChat.api()` | 获取 `ChannelManager` / `ComponentManager` / `FilterManager` / `ClientMessageManager` / `ProxyMessageManager` |
| `TrChatEvent` | 玩家发送聊天时触发（位于频道脚本之前，可编辑 `component` 或取消发送） |
| `TrChatPrivateEvent` | 私聊发送时触发，支持修改接收者与私聊内容 |
| `TrChatSendEvent` | 完整消息链构建完成后触发（区分 `COMMON` / `SENDER` / `RECEIVER`） |
| `TrChatReceiveEvent` | 接收端收到消息前触发，可用于按玩家定制最终组件 |
| `TrChatMentionEvent` | 玩家被 `@` 提及时触发，取消后不触发高亮与提示 |
| `TrChatItemShowEvent` | 展示物品时触发，可替换或加工展示的 `ItemStack` |
| `TrChatReloadEvent` | 重载频道或功能列表时触发，支持动态注册 |
| `CustomDatabaseEvent` | 注入自定义玩家数据存储实现 |

完整 API 说明请参阅 [API 文档](https://trchat.trixey.cc/guide/api)。

</details>

---

## 构建与验证

```bash
./gradlew build      # 构建插件产物 (plugin/build/libs/)
./gradlew runChecks  # 运行独立逻辑检查
```

仓库内置基于真实客户端的端到端回归测试套件（`e2e/`），持续验证单服、Velocity 跨服、Folia 混合集群、MySQL 与 ItemsAdder 等场景。

---

<details>
<summary><b>运行统计 (bStats)</b></summary>

<br />

| Bukkit | BungeeCord | Velocity |
| :---: | :---: | :---: |
| ![Bukkit](https://bstats.org/signatures/bukkit/TrChat.svg) | ![BungeeCord](https://bstats.org/signatures/bungeecord/TrChat.svg) | ![Velocity](https://bstats.org/signatures/velocity/TrChat.svg) |

</details>

<!--suppress HtmlDeprecatedAttribute -->
<div align="center">

<sub>Powered by <a href="https://github.com/TabooLib/taboolib">TabooLib</a> · Created by <a href="https://github.com/Arasple">Arasple</a> &amp; <a href="https://github.com/ItsFlicker">ItsFlicker</a> · Released under the <a href="LICENSE">MIT License</a></sub>

</div>
