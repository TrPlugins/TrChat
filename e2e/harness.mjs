// E2E 环境：Paper 测试服、TrChat + PlaceholderAPI，以及两个离线真实客户端。
import { copyFile, mkdir, readFile, rename, rm, writeFile } from 'node:fs/promises';
import { existsSync } from 'node:fs';
import { basename, delimiter, dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { Client, startPaperServer } from '@bkm016/calcite';
import { ProxyAgent, setGlobalDispatcher } from 'undici';

// On Windows Git Bash, its GNU tar does not accept drive-letter paths used by Calcite.
if (process.platform === 'win32') {
  const system32 = join(process.env.SystemRoot ?? process.env.WINDIR ?? 'C:\\Windows', 'System32');
  process.env.PATH = [system32, process.env.PATH].filter(Boolean).join(delimiter);
}

const proxyUrl = process.env.HTTPS_PROXY ?? process.env.https_proxy ?? process.env.HTTP_PROXY ?? process.env.http_proxy;
if (proxyUrl) setGlobalDispatcher(new ProxyAgent(proxyUrl));

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..');
// 默认跟 gradle.properties 的构建目标一致；跨版本回归时可以用 TRCHAT_E2E_VERSION 覆盖（如 1.21.8）
export const VERSION = process.env.TRCHAT_E2E_VERSION ?? '26.2';
export const OP_NAME = 'TrChatTester';
export const GUEST_NAME = 'TrChatGuest';
const PAPI_VERSION = '2.12.3';
const PAPI_URL = 'https://hangar.papermc.io/api/v1/projects/PlaceholderAPI/versions/2.12.3/PAPER/download';

/** 使用环境变量覆盖，否则选择 gradle.properties 对应的插件构件。 */
export async function pluginJar() {
  if (process.env.TRCHAT_JAR) {
    const jar = resolve(root, process.env.TRCHAT_JAR);
    if (!existsSync(jar)) throw new Error('TRCHAT_JAR 指向的文件不存在：' + jar);
    return jar;
  }
  const props = await readFile(join(root, 'gradle.properties'), 'utf8');
  const version = /^version\s*=\s*(.+)$/m.exec(props)?.[1]?.trim();
  const expected = version && join(root, 'plugin', 'build', 'libs', 'TrChat-' + version + '.jar');
  if (expected && existsSync(expected)) return expected;
  throw new Error('未找到 TrChat 构件：先在项目根目录执行 ./gradlew build，或设置 TRCHAT_JAR');
}

/** PlaceholderAPI 是 TrChat 的硬依赖；优先使用本地文件，否则缓存 Hangar 官方构件。 */
export async function placeholderApiJar() {
  if (process.env.TRCHAT_PAPI_JAR) {
    const jar = resolve(root, process.env.TRCHAT_PAPI_JAR);
    if (!existsSync(jar)) throw new Error('TRCHAT_PAPI_JAR 指向的文件不存在：' + jar);
    return jar;
  }
  const cache = join(root, 'e2e', '.cache');
  const jar = join(cache, 'PlaceholderAPI-' + PAPI_VERSION + '.jar');
  if (existsSync(jar)) return jar;
  await mkdir(cache, { recursive: true });
  const response = await fetch(PAPI_URL, { signal: AbortSignal.timeout(30_000) });
  if (!response.ok) throw new Error('下载 PlaceholderAPI 失败：HTTP ' + response.status + ' (' + PAPI_URL + ')');
  const bytes = Buffer.from(await response.arrayBuffer());
  if (bytes.length < 100_000 || bytes.readUInt32BE(0) !== 0x504b0304) {
    throw new Error('PlaceholderAPI 下载内容无效；可用 TRCHAT_PAPI_JAR 指定本地 jar');
  }
  const temporary = jar + '.tmp-' + process.pid;
  await writeFile(temporary, bytes);
  await rename(temporary, jar);
  return jar;
}

export const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

/** 等待异步条件成立，超时时带上最后观察值，避免用固定睡眠猜测服务器状态。 */
export async function until(fn, label, timeoutMs = 10_000) {
  const deadline = Date.now() + timeoutMs;
  let last;
  for (;;) {
    last = await fn();
    if (last) return last;
    if (Date.now() > deadline) {
      throw new Error(label + '：' + timeoutMs + 'ms 内没有满足（最后一次：' + JSON.stringify(last) + '）');
    }
    await sleep(250);
  }
}

export async function waitForChat(client, since, predicate, label, timeoutMs = 15_000) {
  let observed = [];
  try {
    return await until(() => {
      observed = client.chatSince(since);
      return observed.find((line) => predicate(line.message));
    }, label, timeoutMs);
  } catch (error) {
    error.message += '\n客户端新收到的聊天: ' + JSON.stringify(observed.map((line) => line.message));
    throw error;
  }
}

export class TrChatWorld {
  server;
  operator;
  guest;
  enabled = false;
  startupErrors = [];
  startupLines = [];
  channelsDir;

  /**
   * @param {{ dir?: string, prepare?: (pluginData: string, dir: string) => Promise<void> | void }} [options]
   *   dir 为 e2e 下的专用子目录名（如 '.server-mysql'），prepare 在启动服务端前拿到插件目录，
   *   用来替换数据库等与具体场景相关的配置。
   */
  constructor(options = {}) {
    this.options = options;
  }

  async start() {
    const jar = await pluginJar();
    const papi = await placeholderApiJar();
    const e2eRoot = join(root, 'e2e');
    const dir = process.env.TRCHAT_E2E_DIR
      ? resolve(root, process.env.TRCHAT_E2E_DIR)
      : join(e2eRoot, this.options.dir ?? '.server-' + VERSION.replace(/[^a-zA-Z0-9.-]/g, '_'));
    if (dirname(dir) !== e2eRoot || !basename(dir).startsWith('.server-')) {
      throw new Error('TRCHAT_E2E_DIR / dir 必须是专用 e2e/.server-* 子目录，以防误删服务器数据');
    }
    const pluginData = join(dir, 'plugins', 'TrChat');
    const channelData = join(pluginData, 'channels');
    this.channelsDir = channelData;
    await rm(pluginData, { recursive: true, force: true });
    await mkdir(channelData, { recursive: true });
    await mkdir(join(pluginData, 'data'), { recursive: true });
    const settingsSource = join(root, 'project', 'runtime-bukkit', 'src', 'main', 'resources', 'settings.yml');
    const settings = await readFile(settingsSource, 'utf8');
    if (!settings.includes("  Cooldown: '2.0s'") || !settings.includes('  Check-Update: true') || !settings.includes("  Depend-Expansions: ['player', 'server']")) {
      throw new Error('settings.yml 默认值已变化，无法准备测试环境');
    }
    await writeFile(
      join(pluginData, 'settings.yml'),
      settings.replace('  Check-Update: true', '  Check-Update: false')
        .replace("  Cooldown: '2.0s'", "  Cooldown: '0s'")
        .replace("  Depend-Expansions: ['player', 'server']", '  Depend-Expansions: []')
    );
    await writeFile(join(pluginData, 'filter.yml'), `Enable:\n  Chat: true\n  Sign: false\n  Anvil: false\nCloud-Thesaurus:\n  Enabled: false\n  Ignored: []\n  Urls: []\nLocal:\n  - censorword\nNormalize-Fancy-Text: true\nIgnored-Punctuations: []\nWhiteList: []\nReplacement: '*'\n`);
    const sourceChannels = join(root, 'project', 'runtime-bukkit', 'src', 'main', 'resources', 'channels');
    for (const name of ['Normal.yml', 'Global.yml', 'Private.yml', 'Staff.yml']) {
      await copyFile(join(sourceChannels, name), join(channelData, name));
    }
    const normalPath = join(channelData, 'Normal.yml');
    await writeFile(normalPath, `Options:\n  Target: ALL\n  Always-Listen: true\nBindings:\n  Command: ['e2e-normal']\nFormats:\n  - condition: null\n    priority: 100\n    prefix:\n      channel:\n        text: '&a[E2E] '\n    msg:\n      default-color: '&f'\n      special-char:\n        enabled: false\n`);
    const globalPath = join(channelData, 'Global.yml');
    await writeFile(globalPath, `Options:\n  Target: ALL\n  Always-Listen: true\n  Proxy: false\n  Force-Proxy: false\nBindings:\n  Prefix: ['!all']\n  Command: ['global']\nFormats:\n  - condition: null\n    priority: 100\n    prefix:\n      channel:\n        text: '&e[Global] '\n    msg:\n      default-color: '&f'\n      special-char:\n        enabled: false\n`);
    await this.options.prepare?.(pluginData, dir);
    this.server = await startPaperServer({
      dir,
      version: VERSION,
      operators: [OP_NAME, GUEST_NAME],
      keepWorld: true,
      plugins: [papi, jar],
      onLine: (line) => {
        this.startupLines.push(line);
        if (this.startupLines.length > 100) this.startupLines.shift();
        if (process.env.TRCHAT_E2E_VERBOSE) console.log('[server] ' + line);
        if (/Enabling TrChat(?:\s|$)/i.test(line)) this.enabled = true;
        if (/(Could not load plugin.*TrChat|Error occurred while enabling TrChat|Failed to load.*TrChat)/i.test(line)) {
          this.startupErrors.push(line);
        }
      },
    });
    if (!this.enabled || this.startupErrors.length) {
      await this.server.stop();
      throw new Error(
        'TrChat 未能在 Paper ' + VERSION + ' 启用；确认依赖和构建产物。\n' +
        this.startupErrors.join('\n') + '\n' + this.startupLines.join('\n'),
      );
    }
    this.operator = this.#client(OP_NAME);
    this.guest = this.#client(GUEST_NAME);
    await this.operator.start();
    await this.guest.start();
  }

  #client(name) {
    return new Client({
      name,
      version: VERSION,
      server: this.server.address,
      render: 'off',
      reconnect: false,
      account: { type: 'offline', username: name },
    });
  }

  async stop() {
    await this.guest?.stop();
    await this.operator?.stop();
    await this.server?.stop();
  }
}
