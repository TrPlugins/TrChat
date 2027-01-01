<!--suppress HtmlDeprecatedAttribute -->
<div align="center">

<img src="https://user-images.githubusercontent.com/34670283/160282372-a048a12c-911a-40da-8dce-a737c9596055.png" alt="TrChat" width="520" />

### Advanced Cross-Platform Chat Control for Minecraft

*One unified engine across `1.8 – 26.3`, Bukkit / Folia, BungeeCord, Velocity & Redis*

<p>
  <a href="https://github.com/TrPlugins/TrChat/releases"><img src="https://img.shields.io/github/v/release/TrPlugins/TrChat?style=flat-square&color=2563eb&label=Release" alt="Release" /></a>
  <a href="https://github.com/TrPlugins/TrChat/releases"><img src="https://img.shields.io/github/downloads/TrPlugins/TrChat/total?style=flat-square&color=0f766e&label=Downloads" alt="Downloads" /></a>
  <a href="https://github.com/TrPlugins/TrChat/actions/workflows/build.yml"><img src="https://img.shields.io/github/actions/workflow/status/TrPlugins/TrChat/build.yml?branch=v2&style=flat-square&label=Build" alt="Build" /></a>
  <img src="https://img.shields.io/badge/Minecraft-1.8%20--%2026.3-475569?style=flat-square" alt="Minecraft 1.8 - 26.3" />
  <a href="LICENSE"><img src="https://img.shields.io/github/license/TrPlugins/TrChat?style=flat-square&color=475569&label=License" alt="License" /></a>
</p>

<p>
  <a href="https://trchat.trixey.cc/"><b>Documentation</b></a> ·
  <a href="https://github.com/TrPlugins/TrChat/releases">Releases</a> ·
  <a href="https://github.com/TrPlugins/TrChat/actions">Dev Builds</a> ·
  <a href="https://github.com/TrPlugins/TrChat/issues">Issues</a> ·
  <a href="README.md">简体中文</a>
</p>

</div>

---

## Highlights

| Pillar | Capabilities |
| :--- | :--- |
| **Single-JAR Full Stack** | Runs on **Spigot / Paper / Purpur / Folia** and **BungeeCord / Velocity** from one artifact across `1.8 – 26.3`, with zero manual runtime dependencies via TabooLib 6 |
| **Declarative Channels** | Unlimited channels with prefix/command/range/condition routing, rich JSON hover & click actions, HEX / gradients / rainbow / text shadow / **MiniMessage**, and embedded **Kether** & **JavaScript** scripting |
| **Cross-Server Mesh** | Native proxy messaging & **Redis** bridge, `Double-Transfer` delivery modes, chunked & deduplicated large payloads, version-safe item hover stripping on mixed-version networks, and per-source-server receive permissions |
| **Interactive Functions** | Cross-server GUI previews for items `[i]`, inventories `[inv]`, and ender chests `[ender]`, `@mentions`, image previews, command controller, and regex-driven custom component functions |
| **Multi-Layer Moderation** | Similarity anti-repeat, high-frequency rate limiting, inline duplicate-phrase detection, local & cloud filters, **fancy Unicode normalization**, `/shadowmute`, message recall, plus sign/anvil/book protection |
| **Deep Ecosystem Fit** | Component-first pipeline preserving **ItemsAdder / CraftEngine** custom fonts & color inheritance, bytecode-level **CMI** conflict prevention (no CMI config edits required), and multi-backend storage |

---

## Message Pipeline

```mermaid
flowchart LR
    In["Ingress<br/>Chat · Sign · Anvil · Book"]
    Guard["Moderation<br/>Anti-Spam · Cloud Filter · Unicode Norm"]
    Engine["Channel & Component Engine<br/>Kether / JS · Gradient / MiniMessage · Functions"]
    Mesh["Routing Mesh<br/>Local · BungeeCord · Velocity · Redis"]
    Deliver["Version-Safe Delivery<br/>Chunk Reassembly · Server Perms · Hover Safety"]

    In --> Guard --> Engine --> Mesh --> Deliver
```

---

## Compatibility

| Category | Supported |
| :--- | :--- |
| **Server Cores** | Spigot · Paper · Purpur · Folia · CatServer · Arclight · Mohist |
| **Proxy & Bridge** | BungeeCord · Velocity (3.x / 4.x) · Redis Pub/Sub |
| **Databases** | SQLite · MySQL (including MySQL 8 / 9 driver auto-migration) · PostgreSQL · Custom Database API |
| **Integrations** | PlaceholderAPI · ItemsAdder · CraftEngine · EcoEnchants · Nova · DiscordSRV · CMI · SayanVanish · Geyser |

---

## Quick Start

1. Download the latest jar (not the `-sources` jar) from [Releases](https://github.com/TrPlugins/TrChat/releases) or [GitHub Actions](https://github.com/TrPlugins/TrChat/actions).
2. Drop `TrChat.jar` into `plugins/` on your backend servers (and on BungeeCord / Velocity if running a network).
3. Restart your server and customize `channels/`, `function.yml`, and `settings.yml` using the [Documentation](https://trchat.trixey.cc/).

> [!NOTE]
> - On proxy networks, ensure **proxies and all backend servers run the exact same version** of TrChat.
> - First startup downloads required runtime libraries automatically; no separate TabooLib installation is needed.
> - Folia servers support full cross-server messaging; use `/trchat reload` to reload configuration.

<details>
<summary><b>Config Preview: Declarative Channel Format (Conditions + Hover + Shadow + Click)</b></summary>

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

## Developer API

TrChat exposes component-level lifecycle events and service managers so integrations can inspect or transform `ComponentText` directly without losing custom fonts or emoji styling:

```kotlin
import me.arasple.mc.trchat.TrChat
import me.arasple.mc.trchat.api.event.TrChatEvent
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener

class ChatHook : Listener {

    @EventHandler
    fun onChat(event: TrChatEvent) {
        val channel = event.channel         // Target chat channel
        val component = event.component     // Player message component (editable in-place)
        val filter = TrChat.api().getFilterManager()

        if (filter.filter(event.getMessage()).sensitiveWords > 0) {
            event.isCancelled = true
        }
    }
}
```

<details>
<summary><b>Events &amp; Services Reference</b></summary>

| Entrypoint / Event | Purpose |
| :--- | :--- |
| `TrChat.api()` | Access `ChannelManager`, `ComponentManager`, `FilterManager`, `ClientMessageManager`, `ProxyMessageManager` |
| `TrChatEvent` | Fired on chat before channel scripts; edit `component` or cancel delivery |
| `TrChatPrivateEvent` | Fired on private messages; supports modifying receiver and content |
| `TrChatSendEvent` | Fired after the full component chain is built (`COMMON` / `SENDER` / `RECEIVER`) |
| `TrChatReceiveEvent` | Fired per recipient before packet dispatch |
| `TrChatMentionEvent` | Fired when a player is `@mentioned`; cancel to suppress highlight/notification |
| `TrChatItemShowEvent` | Fired when showcasing an item; swap or decorate the displayed `ItemStack` |
| `TrChatReloadEvent` | Fired when channels or functions reload for dynamic registration |
| `CustomDatabaseEvent` | Plug in a custom database backend |

See the [API Guide](https://trchat.trixey.cc/guide/api) for full details.

</details>

---

## Building & Verification

```bash
./gradlew build      # Build plugin jar (plugin/build/libs/)
./gradlew runChecks  # Run standalone JVM logic checks
```

An end-to-end test suite (`e2e/`) validates real client chat flows across Paper, Velocity multi-server clusters, Folia, MySQL, and ItemsAdder.

---

<details>
<summary><b>Metrics (bStats)</b></summary>

<br />

| Bukkit | BungeeCord | Velocity |
| :---: | :---: | :---: |
| ![Bukkit](https://bstats.org/signatures/bukkit/TrChat.svg) | ![BungeeCord](https://bstats.org/signatures/bungeecord/TrChat.svg) | ![Velocity](https://bstats.org/signatures/velocity/TrChat.svg) |

</details>

<!--suppress HtmlDeprecatedAttribute -->
<div align="center">

<sub>Powered by <a href="https://github.com/TabooLib/taboolib">TabooLib</a> · Created by <a href="https://github.com/Arasple">Arasple</a> &amp; <a href="https://github.com/ItsFlicker">ItsFlicker</a> · Released under the <a href="LICENSE">MIT License</a></sub>

</div>
