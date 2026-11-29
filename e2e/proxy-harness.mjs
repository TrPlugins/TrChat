// Velocity 双服 E2E：一个 Velocity 代理 + 两个 Paper 子服 + 三个真实客户端。
import { spawn } from 'node:child_process';
import { existsSync } from 'node:fs';
import { copyFile, mkdir, readFile, rename, rm, writeFile } from 'node:fs/promises';
import { createServer } from 'node:net';
import { basename, dirname, join, resolve } from 'node:path';
import { createInterface } from 'node:readline';
import { fileURLToPath } from 'node:url';
import { Client, ensureJava, resolvePaths, startPaperServer } from '@bkm016/calcite';
import { startFoliaServer } from './folia-harness.mjs';
import { GUEST_NAME, OP_NAME, VERSION, placeholderApiJar, pluginJar, sleep, until } from './harness.mjs';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..');
export const STRANGER_NAME = 'TrChatStranger';
const VELOCITY_VERSION = '4.3.1';
const USER_AGENT = 'trchat-e2e/1.0.0 (https://github.com/TrPlugins/TrChat)';
const FORWARDING_SECRET = 'trchat-e2e-modern-forwarding-secret';

async function freePort() {
  return new Promise((resolvePort, reject) => {
    const server = createServer();
    server.once('error', reject);
    server.listen(0, '127.0.0.1', () => {
      const { port } = server.address();
      server.close(() => resolvePort(port));
    });
  });
}

async function fetchBuffer(url, timeoutMs = 60_000) {
  const response = await fetch(url, {
    headers: { 'User-Agent': USER_AGENT },
    signal: AbortSignal.timeout(timeoutMs),
  });
  if (!response.ok) throw new Error('下载失败：HTTP ' + response.status + ' (' + url + ')');
  return Buffer.from(await response.arrayBuffer());
}

export async function velocityJar() {
  if (process.env.TRCHAT_VELOCITY_JAR) {
    const jar = resolve(root, process.env.TRCHAT_VELOCITY_JAR);
    if (!existsSync(jar)) throw new Error('TRCHAT_VELOCITY_JAR 指向的文件不存在：' + jar);
    return jar;
  }
  const cache = join(root, 'e2e', '.cache');
  const jar = join(cache, `velocity-${VELOCITY_VERSION}.jar`);
  if (existsSync(jar)) return jar;
  await mkdir(cache, { recursive: true });

  const buildsUrl = `https://fill.papermc.io/v3/projects/velocity/versions/${VELOCITY_VERSION}/builds`;
  const builds = JSON.parse((await fetchBuffer(buildsUrl)).toString('utf8'));
  if (!Array.isArray(builds) || builds.length === 0) throw new Error('Velocity 构建列表为空');
  const stable = builds.find((build) => build.channel === 'STABLE') ?? builds[0];
  const download = stable.downloads?.['server:default'];
  if (!download?.url) throw new Error('Velocity 构建缺少 server:default 下载地址');

  const bytes = await fetchBuffer(download.url, 180_000);
  if (bytes.length < 1_000_000 || bytes.readUInt32BE(0) !== 0x504b0304) {
    throw new Error('Velocity 下载内容无效；可用 TRCHAT_VELOCITY_JAR 指定本地 jar');
  }
  const temporary = jar + '.tmp-' + process.pid;
  await writeFile(temporary, bytes);
  await rename(temporary, jar);
  return jar;
}

async function startVelocity({ dir, port, backendPorts, jar, pluginJar, javaPath, onLine }) {
  await mkdir(dir, { recursive: true });
  await mkdir(join(dir, 'plugins'), { recursive: true });
  await writeFile(join(dir, 'forwarding.secret'), FORWARDING_SECRET, 'utf8');
  await copyFile(jar, join(dir, 'velocity.jar'));
  await copyFile(pluginJar, join(dir, 'plugins', 'TrChat.jar'));

  const [lobbyPort, survivalPort] = backendPorts;
  await writeFile(join(dir, 'velocity.toml'), `config-version = "2.9"
bind = "127.0.0.1:${port}"
motd = "TrChat E2E"
show-max-players = 20
online-mode = false
force-key-authentication = false
player-info-forwarding-mode = "modern"
forwarding-secret-file = "forwarding.secret"
announce-forge = false
kick-existing-players = false
enable-player-address-logging = true

[servers]
lobby = "127.0.0.1:${lobbyPort}"
survival = "127.0.0.1:${survivalPort}"
try = ["lobby"]

[forced-hosts]
"lobby" = ["lobby"]
"survival" = ["survival"]

[advanced]
compression-threshold = 256
login-ratelimit = 0
connection-timeout = 5000
read-timeout = 30000
bungee-plugin-message-channel = true
show-ping-requests = false
announce-proxy-commands = true
log-command-executions = false
log-player-connections = true
accepts-transfers = false

[query]
enabled = false
`);

  const proc = spawn(javaPath, ['-Xmx512M', '-jar', 'velocity.jar'], {
    cwd: dir,
    stdio: ['pipe', 'pipe', 'pipe'],
  });
  const lines = [];
  let exited = false;
  let done = false;

  const ready = new Promise((resolveReady, rejectReady) => {
    const timer = setTimeout(() => {
      rejectReady(new Error('Velocity 启动超时：' + lines.join('\n')));
    }, 120_000);
    const finish = (error) => {
      clearTimeout(timer);
      if (error) rejectReady(error);
      else resolveReady();
    };
    for (const stream of [proc.stdout, proc.stderr]) {
      createInterface({ input: stream }).on('line', (line) => {
        lines.push(line);
        if (lines.length > 200) lines.shift();
        onLine?.(line);
        if (!done && /Done \(/i.test(line)) {
          done = true;
          finish();
        }
        if (!done && /(Could not load plugin.*TrChat|Failed to load.*TrChat|Failed to bind|Exception in thread)/i.test(line)) {
          done = true;
          finish(new Error('Velocity 启动失败：' + line + '\n' + lines.join('\n')));
        }
      });
    }
    proc.once('exit', (code) => {
      exited = true;
      if (!done) {
        done = true;
        finish(new Error('Velocity 提前退出，code=' + code + '\n' + lines.join('\n')));
      }
    });
  });

  return {
    address: `127.0.0.1:${port}`,
    port,
    dir,
    ready,
    command(line) {
      proc.stdin.write(line + '\n');
    },
    async stop() {
      if (exited) return;
      const exit = new Promise((resolveExit) => proc.once('exit', resolveExit));
      proc.stdin.write('end\n');
      const timer = setTimeout(() => proc.kill(), 10_000);
      await exit;
      clearTimeout(timer);
    },
  };
}

async function writeBackendConfig(dir, serverName, options = {}) {
  await mkdir(join(dir, 'config'), { recursive: true });
  await writeFile(join(dir, 'config', 'paper-global.yml'), `proxies:
  velocity:
    enabled: true
    online-mode: false
    secret: '${FORWARDING_SECRET}'
`);
  const pluginData = join(dir, 'plugins', 'TrChat');
  await rm(pluginData, { recursive: true, force: true });
  await mkdir(join(pluginData, 'channels'), { recursive: true });
  await mkdir(join(pluginData, 'data'), { recursive: true });

  const source = join(root, 'project', 'runtime-bukkit', 'src', 'main', 'resources', 'settings.yml');
  const settings = await readFile(source, 'utf8');
  for (const marker of ["  Cooldown: '2.0s'", '  Check-Update: true', "  Depend-Expansions: ['player', 'server']", '  Proxy: AUTO', "  Server-Name: ''", '  Receive-Server-Permission: false', '  Component-Max-Length: 32700']) {
    if (!settings.includes(marker)) throw new Error('settings.yml 默认值已变化，无法准备跨服测试环境：缺少 ' + marker);
  }
  let prepared = settings
    .replace('  Check-Update: true', '  Check-Update: false')
    .replace("  Cooldown: '2.0s'", "  Cooldown: '0s'")
    .replace("  Depend-Expansions: ['player', 'server']", '  Depend-Expansions: []')
    .replace("  Server-Name: ''", `  Server-Name: '${serverName}'`)
    .replace('  Receive-Server-Permission: false', '  Receive-Server-Permission: true')
    // #411 的反馈里把上限调到了 327660 才发得出消息，说明他们的消息体很大（跨服要分片）
    .replace('  Component-Max-Length: 32700', '  Component-Max-Length: 327660');
  // 保留 AUTO 时让插件自己识别代理（#501 的反馈就是 AUTO，Folia 上识别失败会直接变成「无跨服」）
  if (!options.autoProxy) prepared = prepared.replace('  Proxy: AUTO', '  Proxy: true');
  await writeFile(join(pluginData, 'settings.yml'), prepared);
  await writeFile(join(pluginData, 'filter.yml'), `Enable:\n  Chat: true\n  Sign: false\n  Anvil: false\nCloud-Thesaurus:\n  Enabled: false\n  Ignored: []\n  Urls: []\nLocal:\n  - censorword\nNormalize-Fancy-Text: false\nIgnored-Punctuations: []\nWhiteList: []\nReplacement: '*'\n`);

  const sourceChannels = join(root, 'project', 'runtime-bukkit', 'src', 'main', 'resources', 'channels');
  for (const name of ['Normal.yml', 'Global.yml', 'Private.yml', 'Staff.yml']) {
    await copyFile(join(sourceChannels, name), join(pluginData, 'channels', name));
  }
  await writeFile(join(pluginData, 'channels', 'Normal.yml'), `Options:\n  Target: ALL\n  Always-Listen: true\n  Proxy: false\nBindings:\n  Command: ['e2e-normal']\nFormats:\n  - condition: null\n    priority: 100\n    prefix:\n      channel:\n        text: '&a[E2E] '\n    msg:\n      default-color: '&f'\n      special-char:\n        enabled: false\n`);
  await writeFile(join(pluginData, 'channels', 'Global.yml'), `Options:\n  Proxy: true\n  Force-Proxy: true\n  Double-Transfer: true\n  Always-Listen: true\nBindings:\n  Prefix: ['!all']\n  Command: ['global', 'all', 'shout']\nFormats:\n  - condition: null\n    priority: 100\n    prefix:\n      channel:\n        text: '&e[Global] '\n    msg:\n      default-color: '&f'\n      special-char:\n        enabled: false\n`);
  // 关闭 Double-Transfer：由代理直接把消息发给客户端，不经过子服（#282 的代理直投分支）
  await writeFile(join(pluginData, 'channels', 'NoDouble.yml'), `Options:\n  Proxy: true\n  Force-Proxy: true\n  Double-Transfer: false\nBindings:\n  Command: ['e2e-nodouble']\nFormats:\n  - condition: null\n    priority: 100\n    prefix:\n      channel:\n        text: '&d[NoDouble] '\n    msg:\n      default-color: '&f'\n      special-char:\n        enabled: false\n`);
  // 大组件频道：prefix 带一个约 36KB 的悬停，跨服发送时必然要走分片（#411）
  await writeFile(join(pluginData, 'channels', 'Big.yml'), `Options:\n  Proxy: true\n  Force-Proxy: true\n  Double-Transfer: true\nBindings:\n  Command: ['e2e-big']\nFormats:\n  - condition: null\n    priority: 100\n    prefix:\n      channel:\n        text: '&e[Big] '\n        hover: '${'x'.repeat(36000)}'\n    msg:\n      default-color: '&f'\n      special-char:\n        enabled: false\n`);
}

export class TrChatProxyWorld {
  /**
   * @param {{ folia?: string[], autoProxy?: string[] }} [options] `folia` 指定哪些子服用 Folia 启动（如 ['survival']），
   *   也可以用环境变量 `TRCHAT_PROXY_FOLIA=survival` 或 `=1`（两个子服都用 Folia）；
   *   `autoProxy` 让指定的子服保留 `Proxy: AUTO`，由插件自己识别代理。
   */
  constructor(options = {}) {
    this.servers = {};
    this.clients = {};
    this.proxy = null;
    this.enabled = { lobby: false, survival: false, proxy: false };
    this.startupErrors = [];
    this.startupLines = [];
    // startupLines 会在跑用例时被后续日志挤掉，启动阶段的关键行单独留一份
    this.backendLines = { lobby: [], survival: [] };
    // 代理类型识别行可能出现在很后面（TabooLib 运行时要先下载依赖），单独收集
    this.proxyLines = { lobby: [], survival: [] };
    this.foliaBackends = new Set(
      options.folia ??
        (process.env.TRCHAT_PROXY_FOLIA === '1'
          ? ['lobby', 'survival']
          : (process.env.TRCHAT_PROXY_FOLIA ?? '').split(',').map((name) => name.trim()).filter(Boolean))
    );
    this.autoProxy = new Set(options.autoProxy ?? []);
  }

  async start() {
    const jar = await pluginJar();
    const papi = await placeholderApiJar();
    const velocity = await velocityJar();

    const e2eRoot = join(root, 'e2e');
    const suffix = this.foliaBackends.size ? '.folia-' + VERSION.replace(/[^a-zA-Z0-9.-]/g, '_') : '.proxy-' + VERSION.replace(/[^a-zA-Z0-9.-]/g, '_');
    const dir = process.env.TRCHAT_PROXY_E2E_DIR
      ? resolve(root, process.env.TRCHAT_PROXY_E2E_DIR)
      : join(e2eRoot, suffix);
    if (dirname(dir) !== e2eRoot || !/^\.(proxy|folia)-/.test(basename(dir))) {
      throw new Error('TRCHAT_PROXY_E2E_DIR 必须是专用 e2e/.proxy-* 或 e2e/.folia-* 子目录，以防误删服务器数据');
    }

    const lobbyPort = await freePort();
    const survivalPort = await freePort();
    const proxyPort = await freePort();
    // Calcite 与 Folia 启动器在「版本标记缺失/不匹配」时会删掉 config/，而 Velocity 的转发密钥
    // 就写在 config/paper-global.yml 里；目录是我们专用的、版本号已经体现在目录名上，先写标记跳过这次清理。
    for (const name of ['lobby', 'survival']) {
      const backendDir = join(dir, name);
      await mkdir(backendDir, { recursive: true });
      await writeFile(join(backendDir, this.foliaBackends.has(name) ? '.folia-version' : '.calcite-version'), VERSION);
    }
    await writeBackendConfig(join(dir, 'lobby'), 'lobby', { autoProxy: this.autoProxy.has('lobby') });
    await writeBackendConfig(join(dir, 'survival'), 'survival', { autoProxy: this.autoProxy.has('survival') });

    const onBackendLine = (name, line) => {
      this.startupLines.push(`[${name}] ${line}`);
      if (this.startupLines.length > 300) this.startupLines.shift();
      if (this.backendLines[name]?.length < 120) this.backendLines[name].push(line);
      if (/已支持 .*通讯|无跨服支持|Hooked .*chat support|No proxy support/i.test(line)) {
        this.proxyLines[name].push(line);
      }
      if (process.env.TRCHAT_E2E_VERBOSE) console.log(`[${name}] ${line}`);
      if (/Enabling TrChat(?:\s|$)/i.test(line)) this.enabled[name] = true;
      if (/(Could not load plugin.*TrChat|Error occurred while enabling TrChat|Failed to load.*TrChat)/i.test(line)) {
        this.startupErrors.push(`[${name}] ${line}`);
      }
    };
    const start = (name, port) => {
      const common = {
        dir: join(dir, name),
        version: VERSION,
        port,
        operators: [OP_NAME, GUEST_NAME],
        keepWorld: true,
        plugins: [papi, jar],
        onLine: (line) => onBackendLine(name, line),
      };
      return this.foliaBackends.has(name)
        ? startFoliaServer(common)
        : startPaperServer({ ...common, via: false });
    };
    const [lobby, survival] = await Promise.all([start('lobby', lobbyPort), start('survival', survivalPort)]);
    this.servers = { lobby, survival };

    const java = await ensureJava(resolvePaths(), 25);
    const proxy = await startVelocity({
      dir: join(dir, 'proxy'),
      port: proxyPort,
      backendPorts: [lobbyPort, survivalPort],
      jar: velocity,
      pluginJar: jar,
      javaPath: java.path,
      onLine: (line) => {
        this.startupLines.push('[proxy] ' + line);
        if (this.startupLines.length > 300) this.startupLines.shift();
        if (process.env.TRCHAT_E2E_VERBOSE) console.log('[proxy] ' + line);
        if (/trchat/i.test(line) && /(loading|loaded|enabling)/i.test(line)) this.enabled.proxy = true;
        if (/(Could not load plugin.*TrChat|Failed to load.*TrChat)/i.test(line)) {
          this.startupErrors.push('[proxy] ' + line);
        }
      },
    });
    await proxy.ready;
    this.proxy = proxy;

    this.clients.operator = this.#client(OP_NAME, proxy.address);
    this.clients.guest = this.#client(GUEST_NAME, proxy.address);
    this.clients.stranger = this.#client(STRANGER_NAME, proxy.address);
    await Promise.all(Object.values(this.clients).map((client) => client.start()));
    await this.#placeClients();

    if (!this.enabled.lobby || !this.enabled.survival || this.startupErrors.length) {
      await this.stop();
      throw new Error('TrChat 未能在双服环境启用：\n' + this.startupErrors.join('\n') + '\n' + this.startupLines.join('\n'));
    }
  }

  async #placeClients() {
    await this.clients.guest.command('server survival');
    await this.clients.stranger.command('server survival');
    for (const name of [GUEST_NAME, STRANGER_NAME]) {
      await until(
        async () => {
          try {
            return await this.servers.survival.run('list', new RegExp(name), 3000);
          } catch {
            return false;
          }
        },
        name + ' 切换到 survival',
        30_000
      );
    }
    await until(
      async () => {
        try {
          return await this.servers.lobby.run('list', new RegExp(OP_NAME), 3000);
        } catch {
          return false;
        }
      },
      OP_NAME + ' 留在 lobby',
      30_000
    );
    // 子服 list 里有玩家不代表客户端已完成切服：刚切换的客户端会重建聊天界面，
    // 此时送达的消息可能被丢弃（跨服广播用例会随机超时）。等客户端进入 in_game 再稳定一下。
    for (const [name, client] of Object.entries(this.clients)) {
      await until(() => client.status().phase === 'in_game', name + ' 进入游戏', 30_000);
    }
    await sleep(1_500);
  }

  #client(name, server) {
    return new Client({
      name,
      version: VERSION,
      server,
      render: 'off',
      reconnect: false,
      account: { type: 'offline', username: name },
    });
  }

  get operator() {
    return this.clients.operator;
  }

  get guest() {
    return this.clients.guest;
  }

  get stranger() {
    return this.clients.stranger;
  }

  async stop() {
    for (const client of Object.values(this.clients)) await client?.stop();
    await this.proxy?.stop();
    for (const server of Object.values(this.servers)) await server?.stop();
  }
}
