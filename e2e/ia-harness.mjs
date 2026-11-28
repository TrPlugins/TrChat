// 可选 E2E：加载本地 ItemsAdder + ProtocolLib，验证 TrChat 与 IA 字体表情共存。
import { execFileSync } from 'node:child_process';
import { existsSync } from 'node:fs';
import { copyFile, mkdir, readFile, readdir, rename, rm, writeFile } from 'node:fs/promises';
import { basename, dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { Client, startPaperServer } from '@bkm016/calcite';
import { GUEST_NAME, OP_NAME, VERSION, placeholderApiJar, pluginJar, sleep, waitForChat } from './harness.mjs';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..');
// 客户端聊天组件探针（npm run build:probe 生成）；不存在时不加载，不影响其它用例。
const probeJar = join(root, 'e2e', 'probe', 'trchat-probe.jar');
const PROTOCOLLIB_VERSION = 'dev-build';
const PROTOCOLLIB_URL = `https://github.com/dmulloy2/ProtocolLib/releases/download/${PROTOCOLLIB_VERSION}/ProtocolLib.jar`;
const USER_AGENT = 'trchat-e2e/1.0.0 (https://github.com/TrPlugins/TrChat)';
const SMILE_PNG = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/nJ0AAAAASUVORK5CYII=', 'base64');

async function fetchBuffer(url, timeoutMs = 180_000) {
  const response = await fetch(url, {
    headers: { 'User-Agent': USER_AGENT },
    signal: AbortSignal.timeout(timeoutMs),
  });
  if (!response.ok) throw new Error('下载失败：HTTP ' + response.status + ' (' + url + ')');
  return Buffer.from(await response.arrayBuffer());
}

export async function protocolLibJar() {
  if (process.env.TRCHAT_PROTOCOLLIB_JAR) {
    const jar = resolve(root, process.env.TRCHAT_PROTOCOLLIB_JAR);
    if (!existsSync(jar)) throw new Error('TRCHAT_PROTOCOLLIB_JAR 指向的文件不存在：' + jar);
    return jar;
  }
  const cache = join(root, 'e2e', '.cache');
  const jar = join(cache, `ProtocolLib-${PROTOCOLLIB_VERSION}.jar`);
  if (existsSync(jar)) return jar;
  await mkdir(cache, { recursive: true });
  const bytes = await fetchBuffer(PROTOCOLLIB_URL);
  if (bytes.length < 1_000_000 || bytes.readUInt32BE(0) !== 0x504b0304) {
    throw new Error('ProtocolLib 下载内容无效；可用 TRCHAT_PROTOCOLLIB_JAR 指定本地 jar');
  }
  const temporary = jar + '.tmp-' + process.pid;
  await writeFile(temporary, bytes);
  await rename(temporary, jar);
  return jar;
}

export async function itemsAdderJar() {
  const configured = process.env.TRCHAT_IA_JAR ?? join(root, '..', 'ItemsAdder_4.0.18.jar');
  const jar = resolve(root, configured);
  if (!existsSync(jar)) {
    throw new Error('未找到 ItemsAdder jar：' + jar + '；请设置 TRCHAT_IA_JAR 指向本地文件');
  }
  return jar;
}

/**
 * ItemsAdder 启动时会从 mc-assets-downloader.lonedev.workers.dev 拉取各版本原版资源，
 * 拉取失败或未完成时会一直卡在初始化，字体表情内容也就不会注册。
 *
 * 缓存目录已解压出 assets-list.txt + assets/minecraft 时，补一个 IA 自己的完成标记
 * （.complete-shaders-v1），让它走「已下载」分支直接加载内容。
 * 缓存不完整时不写标记，保持 IA 的原生行为。
 */
async function markVanillaAssetsComplete(iaDir) {
  const cacheRoot = join(iaDir, 'storage', 'cache', 'vanilla_assets');
  if (!existsSync(cacheRoot)) return;
  for (const entry of await readdir(cacheRoot, { withFileTypes: true })) {
    if (!entry.isDirectory()) continue;
    const versionDir = join(cacheRoot, entry.name);
    const hasList = existsSync(join(versionDir, 'assets-list.txt'));
    const hasAssets = existsSync(join(versionDir, 'assets', 'minecraft'));
    if (!hasList || !hasAssets) continue;
    const marker = join(versionDir, '.complete-shaders-v1');
    if (!existsSync(marker)) {
      await writeFile(marker, '');
    }
  }
}

async function writeConfigs(dir, itemsAdderJar) {
  const cachedPaper = join(root, 'e2e', '.server-26.2', 'paper.jar');
  if (existsSync(cachedPaper)) {
    await copyFile(cachedPaper, join(dir, 'paper.jar'));
  }
  const pluginData = join(dir, 'plugins', 'TrChat');
  await rm(pluginData, { recursive: true, force: true });
  await mkdir(join(pluginData, 'channels'), { recursive: true });
  await mkdir(join(pluginData, 'data'), { recursive: true });

  // TabooLib 包内的 env.properties 写死了 debug=false，会覆盖 -Dtaboolib.debug；
  // 但服务端根目录的 env.properties 会覆盖包内默认值，用它打开组件快照输出。
  await writeFile(join(dir, 'env.properties'), 'debug=true\n');

  const sourceSettings = join(root, 'project', 'runtime-bukkit', 'src', 'main', 'resources', 'settings.yml');
  const settings = await readFile(sourceSettings, 'utf8');
  await writeFile(join(pluginData, 'settings.yml'), settings
    .replace('  Check-Update: true', '  Check-Update: false')
    .replace("  Cooldown: '2.0s'", "  Cooldown: '0s'")
    .replace("  Depend-Expansions: ['player', 'server']", '  Depend-Expansions: []'));
  await writeFile(join(pluginData, 'filter.yml'), `Enable:\n  Chat: true\n  Sign: false\n  Anvil: false\nCloud-Thesaurus:\n  Enabled: false\n  Ignored: []\n  Urls: []\nLocal: []\nIgnored-Punctuations: []\nWhiteList: []\nReplacement: '*'\n`);
  const channel = (command, color) => `Options:\n  Target: ALL\n  Always-Listen: true\n  Proxy: false\nBindings:\n  Command: ['${command}']\nFormats:\n  - condition: null\n    priority: 100\n    prefix:\n      channel:\n        text: '&a[E2E] '\n    msg:\n      default-color: '${color}'\n      special-char:\n        enabled: false\n`;
  await writeFile(join(pluginData, 'channels', 'Normal.yml'), channel('e2e-normal', '&c'));
  // 渐变/彩虹是按字符插色码的，用来验证 IA 表情替换与它们的配合。
  await writeFile(join(pluginData, 'channels', 'Gradient.yml'), channel('e2e-gradient', '<gradient:#ff0000:#00ff00>'));
  await writeFile(join(pluginData, 'channels', 'Rainbow.yml'), channel('e2e-rainbow', '<rainbow>'));

  // 不删除 ItemsAdder 目录：其 lib/ 里有后续启动要复用的依赖，且文件数很多。
  const ia = join(dir, 'plugins', 'ItemsAdder');
  // ItemsAdder 4.x 的内容结构（参考官方 DefaultPack）：
  //   contents/<命名空间>/configs/*.yml
  //   contents/<命名空间>/resourcepack/<命名空间>/textures/...
  // 注意资源包目录是 resourcepack/<命名空间>，不是 resourcepack/assets/<命名空间>。
  const iaContent = join(ia, 'contents', 'e2e');
  await rm(join(iaContent, 'e2e.yml'), { force: true });
  await rm(join(iaContent, 'textures'), { recursive: true, force: true });
  await rm(join(iaContent, 'resourcepack', 'assets'), { recursive: true, force: true });
  await mkdir(join(iaContent, 'configs'), { recursive: true });
  await mkdir(join(iaContent, 'resourcepack', 'e2e', 'textures', 'font', 'emoji'), { recursive: true });
  // 从 jar 读取完整默认配置，只覆盖测试需要的几项，避免最小配置让 IA 跳过内容加载。
  const defaultConfig = execFileSync('unzip', ['-p', itemsAdderJar, 'config.yml'], {
    encoding: 'utf8',
    maxBuffer: 4 * 1024 * 1024,
  });
  const iaConfig = defaultConfig
    .replace('  auto_apply:\n    enabled: true', '  auto_apply:\n    enabled: false')
    .replace('    before_join: true', '    before_join: false')
    .replace('  kick-player-on-decline: true', '  kick-player-on-decline: false')
    .replace('  kick-player-on-fail: true', '  kick-player-on-fail: false')
    // 测试不需要压缩音频；FFmpeg 需要联网下载，会拖住启动。
    .replace('  ffmpeg:\n    enabled: true\n    download: true', '  ffmpeg:\n    enabled: false\n    download: false')
    // 默认保持 IA 自己的聊天替换开启（与线上默认一致），验证两条路径共存。
    .replace('font_images:\n  chat:\n    enabled: true', 'font_images:\n  chat:\n    enabled: ' + (process.env.TRCHAT_IA_CHAT_REPLACE ?? 'true'))
    // 打开字体表情加载日志，便于确认测试内容是否真的注册成功。
    .replace('    log-font-images-loading: false', '    log-font-images-loading: true');
  await writeFile(join(ia, 'config.yml'), iaConfig);
  await markVanillaAssetsComplete(ia);
  await writeFile(join(iaContent, 'configs', 'fonts.yml'), `info:\n  namespace: e2e\nfont_images:\n  smile:\n    path: font/emoji/smile\n    suggest_in_command: false\n    scale_ratio: 9\n    y_position: 8\n`);
  await writeFile(join(iaContent, 'resourcepack', 'e2e', 'textures', 'font', 'emoji', 'smile.png'), SMILE_PNG);
}

export class TrChatIAWorld {
  constructor() {
    this.server = null;
    this.operator = null;
    this.guest = null;
    this.enabled = { trchat: false, itemsadder: false, protocollib: false };
    this.startupErrors = [];
    this.startupLines = [];
    // 默认按「是 OP」处理，只有确认 ops.json 中不含 guest 才置 false，避免测试静默假通过。
    this.guestIsOp = true;
    // 服务端视角的组件样式快照：TrChat 在 debug 模式会输出 `Component to send: <json>`。
    this.componentSnapshots = [];
  }

  async start() {
    const jar = await pluginJar();
    const papi = await placeholderApiJar();
    const protocolLib = await protocolLibJar();
    const itemsAdder = await itemsAdderJar();

    const e2eRoot = join(root, 'e2e');
    const dir = resolve(root, 'e2e', '.ia-' + VERSION.replace(/[^a-zA-Z0-9.-]/g, '_'));
    if (dirname(dir) !== e2eRoot || !basename(dir).startsWith('.ia-')) {
      throw new Error('IA 测试目录必须是 e2e/.ia-* 子目录，以防误删服务器数据');
    }
    await writeConfigs(dir, itemsAdder);

    this.server = await startPaperServer({
      dir,
      version: VERSION,
      // 只有管理员是 OP；guest 必须是普通玩家，否则会自动拥有 trchat.color.*，
      // 无法复现 #477「普通玩家发不出 IA 表情」的权限条件。
      operators: [OP_NAME],
      keepWorld: true,
      via: false,
      plugins: [papi, protocolLib, itemsAdder, jar],
      onLine: (line) => {
        this.startupLines.push(line);
        if (this.startupLines.length > 300) this.startupLines.shift();
        if (process.env.TRCHAT_E2E_VERBOSE) console.log('[server] ' + line);
        this.captureComponent(line);
        if (/Enabling TrChat(?:\s|$)/i.test(line)) this.enabled.trchat = true;
        if (/Enabling ItemsAdder(?:\s|$)/i.test(line)) this.enabled.itemsadder = true;
        if (/Enabling ProtocolLib(?:\s|$)/i.test(line)) this.enabled.protocollib = true;
        if (/(Could not load plugin.*(TrChat|ItemsAdder|ProtocolLib)|Error occurred while enabling (TrChat|ItemsAdder|ProtocolLib)|Failed to load.*(TrChat|ItemsAdder|ProtocolLib))/i.test(line)) {
          this.startupErrors.push(line);
        }
      },
    });
    // 校验 #477 的前置条件：guest 不能是 OP，否则会自动拥有 trchat.color.*。
    const ops = JSON.parse(await readFile(join(dir, 'ops.json'), 'utf8'));
    this.guestIsOp = ops.some((op) => op.name === GUEST_NAME);
    const extensions = existsSync(probeJar) ? [probeJar] : [];
    this.operator = new Client({ name: OP_NAME, version: VERSION, server: this.server.address, render: 'off', reconnect: false, extensions, account: { type: 'offline', username: OP_NAME } });
    this.guest = new Client({ name: GUEST_NAME, version: VERSION, server: this.server.address, render: 'off', reconnect: false, extensions, account: { type: 'offline', username: GUEST_NAME } });
    await this.operator.start();
    await this.guest.start();

    if (!this.enabled.trchat || !this.enabled.itemsadder || !this.enabled.protocollib || this.startupErrors.length) {
      await this.stop();
      throw new Error('TrChat / ItemsAdder / ProtocolLib 未能全部启用：\n' + this.startupErrors.join('\n') + '\n' + this.startupLines.join('\n'));
    }
  }

  /**
   * 捕获 TrChat 的 `[DEBUG] Component to send: <json>` 输出，作为服务端组件样式快照。
   * 仅在 JAVA_TOOL_OPTIONS 注入了 -Dtaboolib.debug=true 时才会出现。
   */
  captureComponent(line) {
    const match = /Component to send: (\{.*\})\s*$/.exec(line);
    if (!match) return;
    try {
      this.componentSnapshots.push({ time: Date.now(), component: JSON.parse(match[1]) });
      if (this.componentSnapshots.length > 200) this.componentSnapshots.shift();
    } catch {
      // 控制台可能截断超长 JSON，忽略无法解析的行。
    }
  }

  /** 从最近的快照开始，查找包含指定文本标记的组件。 */
  findComponent(marker) {
    for (let index = this.componentSnapshots.length - 1; index >= 0; index--) {
      const entry = this.componentSnapshots[index];
      // 渐变/彩虹会按字符拆分节点，原始 JSON 里标记不是连续的，需要先扁平化成纯文本再匹配。
      const plain = flattenComponent(entry.component).map((node) => node.text).join('');
      if (plain.includes(marker)) {
        return entry.component;
      }
    }
    return null;
  }

  componentErrors() {
    return this.startupLines.filter((line) => /(Invalid color name|Got an error translating component|IllegalStateException|JsonParseException)/i.test(line));
  }

  /** ItemsAdder 实际注册的字体表情名称（依赖 log-font-images-loading: true）。 */
  detectedFontImages() {
    return this.startupLines
      .map((line) => /Detected font image:\s*(\S+)/.exec(line.replace(/\u001b\[[0-9;]*m/g, ''))?.[1])
      .filter(Boolean);
  }

  async stop() {
    for (const client of [this.guest, this.operator]) {
      if (!client) continue;
      // 启动失败时客户端可能没完全进入游戏，避免 stop() 无限等待拖住整套测试。
      await Promise.race([client.stop(), sleep(8000)]).catch(() => undefined);
    }
    if (this.server) {
      await Promise.race([this.server.stop(), sleep(30000)]).catch(() => undefined);
    }
  }
}

/**
 * 按渲染顺序展开组件树为 [{ text, color }]，颜色沿父节点继承。
 * 同时兼容 Adventure / Bungee 的 `extra` 结构。
 */
export function flattenComponent(component, inherited = {}) {
  if (!component || typeof component !== 'object') return [];
  const style = { ...inherited };
  if (typeof component.color === 'string' && component.color.length > 0) {
    style.color = component.color;
  }
  const nodes = [];
  if (typeof component.text === 'string' && component.text.length > 0) {
    nodes.push({ text: component.text, color: style.color });
  }
  for (const child of component.extra ?? []) {
    nodes.push(...flattenComponent(child, style));
  }
  return nodes;
}

/** 返回包含标记的文本节点的有效颜色；找不到时返回 null。 */
export function colorOf(component, marker) {
  return flattenComponent(component).find((node) => node.text.includes(marker))?.color ?? null;
}

/** 返回标记覆盖到的所有节点颜色（渐变/彩虹会按字符拆分成多个节点）。 */
export function colorRange(component, marker) {
  const nodes = flattenComponent(component).filter((node) => node.text.length > 0);
  const plain = nodes.map((node) => node.text).join('');
  const start = plain.indexOf(marker);
  if (start < 0) return null;
  const end = start + marker.length;
  const colors = [];
  let offset = 0;
  for (const node of nodes) {
    const nodeStart = offset;
    const nodeEnd = offset + node.text.length;
    if (nodeEnd > start && nodeStart < end) {
      colors.push(node.color ?? null);
    }
    offset = nodeEnd;
  }
  return colors;
}

/** 返回标记之后文本的有效颜色；找不到时返回 null。 */
export function colorAfter(component, marker) {
  const nodes = flattenComponent(component);
  const index = nodes.findIndex((node) => node.text.includes(marker));
  if (index < 0) return null;
  const node = nodes[index];
  const offset = node.text.indexOf(marker) + marker.length;
  // 标记后面还有文本时仍处于同一节点内，颜色取该节点（#225 里 reset 会把节点拆开）。
  if (node.text.slice(offset).trim().length > 0) {
    return node.color ?? null;
  }
  const next = nodes.slice(index + 1).find((item) => item.text.trim().length > 0);
  return next?.color ?? null;
}

export { waitForChat };
