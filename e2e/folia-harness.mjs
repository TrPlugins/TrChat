// Folia 子服 E2E 支持：Calcite 只会拉起 Paper，这里复用它的 JDK/控制台管线自己启动 Folia。
// #501 反馈里有「Paper 子服能与主服互通，Folia 子服收不到」的情况，必须有真实 Folia 才能验证。
import { spawn } from 'node:child_process';
import { createHash } from 'node:crypto';
import { once } from 'node:events';
import { existsSync } from 'node:fs';
import { copyFile, mkdir, readdir, readFile, rename, rm, writeFile } from 'node:fs/promises';
import { createServer } from 'node:net';
import { basename, dirname, join, resolve } from 'node:path';
import { createInterface } from 'node:readline';
import { fileURLToPath } from 'node:url';
import { ensureJava, offlineUuid, resolvePaths } from '@bkm016/calcite';

const FILL_API = 'https://fill.papermc.io/v3/projects/folia/versions';
const USER_AGENT = 'trchat-e2e/1.0.0 (https://github.com/TrPlugins/TrChat)';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..');

const UTF8_CONSOLE_PROPS = {
  'file.encoding': 'UTF-8',
  'stdout.encoding': 'UTF-8',
  'stderr.encoding': 'UTF-8',
  'sun.stdout.encoding': 'UTF-8',
  'sun.stderr.encoding': 'UTF-8',
};

/** 版本升级后旧服务端读不了的状态，与 Calcite 的处理保持一致。 */
const VERSIONED_STATE = [
  'config',
  'bukkit.yml',
  'spigot.yml',
  'commands.yml',
  'help.yml',
  'permissions.yml',
  'version_history.json',
  'world',
  'world_nether',
  'world_the_end',
];
const VERSION_FILE = '.folia-version';

async function freePort() {
  const server = createServer();
  server.listen(0, '127.0.0.1');
  await once(server, 'listening');
  const { port } = server.address();
  server.close();
  return port;
}

function serverProperties(port, overrides = {}) {
  const props = {
    'server-port': String(port),
    'online-mode': 'false',
    'enforce-secure-profile': 'false',
    'level-type': 'minecraft\\:flat',
    'generate-structures': 'false',
    'spawn-protection': '0',
    difficulty: 'peaceful',
    'view-distance': '6',
    'simulation-distance': '4',
    motd: 'TrChat Folia test server',
    ...overrides,
  };
  return `${Object.entries(props).map(([k, v]) => `${k}=${v}`).join('\n')}\n`;
}

async function fetchJson(url) {
  const response = await fetch(url, { headers: { 'User-Agent': USER_AGENT }, signal: AbortSignal.timeout(60_000) });
  if (!response.ok) throw new Error('请求失败：HTTP ' + response.status + ' (' + url + ')');
  return response.json();
}

/** 查询并缓存 Folia 构件；版本号与 Paper 一致（如 26.2）。 */
export async function foliaJar(version) {
  if (process.env.TRCHAT_FOLIA_JAR) {
    const jar = resolve(root, process.env.TRCHAT_FOLIA_JAR);
    if (!existsSync(jar)) throw new Error('TRCHAT_FOLIA_JAR 指向的文件不存在：' + jar);
    return jar;
  }
  const cache = join(root, 'e2e', '.cache');
  await mkdir(cache, { recursive: true });
  const hit = (await readdir(cache)).find((name) => name.startsWith(`folia-${version}-`) && name.endsWith('.jar'));
  if (hit) return join(cache, hit);

  const builds = await fetchJson(`${FILL_API}/${encodeURIComponent(version)}/builds`);
  if (!Array.isArray(builds) || builds.length === 0) throw new Error('Folia 构建列表为空：' + version);
  const build = builds.find((entry) => entry.channel === 'STABLE') ?? builds[0];
  const download = build.downloads?.['server:default'];
  if (!download?.url) throw new Error('Folia 构建缺少 server:default 下载地址');

  const response = await fetch(download.url, {
    headers: { 'User-Agent': USER_AGENT },
    signal: AbortSignal.timeout(300_000),
  });
  if (!response.ok) throw new Error('下载 Folia 失败：HTTP ' + response.status);
  const bytes = Buffer.from(await response.arrayBuffer());
  if (bytes.length < 1_000_000 || bytes.readUInt32BE(0) !== 0x504b0304) {
    throw new Error('Folia 下载内容无效；可用 TRCHAT_FOLIA_JAR 指定本地 jar');
  }
  const sha256 = download.checksums?.sha256;
  if (sha256 && createHash('sha256').update(bytes).digest('hex') !== sha256) {
    throw new Error('Folia 下载内容校验失败（sha256 不匹配）');
  }
  const jar = join(cache, `folia-${version}-${build.id}.jar`);
  const temporary = jar + '.tmp-' + process.pid;
  await writeFile(temporary, bytes);
  await rename(temporary, jar);
  return jar;
}

/**
 * 启动一个一次性 Folia 服务端，接口与 Calcite 的 `startPaperServer` 兼容，
 * 这样跨服测试的其余部分（配置写入、用例）可以完全复用。
 */
export async function startFoliaServer(opts) {
  const dir = resolve(opts.dir);
  const paths = opts.paths ?? resolvePaths();
  const port = opts.port ?? (await freePort());
  // Folia 26.x 需要 Java 25；Calcite 的 pickJava 允许用更新的运行时跑 17+ 的服务端
  const java = await ensureJava(paths, 25, { javaPath: opts.javaPath });
  await mkdir(dir, { recursive: true });

  const previousVersion = await readFile(join(dir, VERSION_FILE), 'utf8').catch(() => null);
  if (previousVersion !== opts.version) {
    for (const entry of VERSIONED_STATE) await rm(join(dir, entry), { recursive: true, force: true });
  }
  await writeFile(join(dir, VERSION_FILE), opts.version);
  await copyFile(await foliaJar(opts.version), join(dir, 'folia.jar'));

  const pluginDir = join(dir, 'plugins');
  await mkdir(pluginDir, { recursive: true });
  for (const plugin of opts.plugins ?? []) {
    await copyFile(resolve(plugin), join(pluginDir, basename(plugin)));
  }
  if (!opts.keepWorld) {
    for (const world of ['world', 'world_nether', 'world_the_end']) {
      await rm(join(dir, world), { recursive: true, force: true });
    }
    for (const entry of await readdir(pluginDir, { withFileTypes: true }).catch(() => [])) {
      // 只清插件数据目录，jar 保留
      if (entry.isDirectory() && entry.name !== '.paper-remapped') {
        await rm(join(pluginDir, entry.name), { recursive: true, force: true });
      }
    }
  }

  await writeFile(join(dir, 'eula.txt'), 'eula=true\n');
  await writeFile(join(dir, 'server.properties'), serverProperties(port, opts.properties));
  const ops = (opts.operators ?? []).map((name) => ({
    uuid: offlineUuid(name),
    name,
    level: 4,
    bypassesPlayerLimit: false,
  }));
  await writeFile(join(dir, 'ops.json'), JSON.stringify(ops, null, 2));

  const args = [
    `-Xmx${opts.memory ?? '1G'}`,
    ...Object.entries(UTF8_CONSOLE_PROPS).map(([k, v]) => `-D${k}=${v}`),
    '-jar',
    'folia.jar',
    '--nogui',
  ];
  const proc = spawn(java.path, args, { cwd: dir, stdio: ['pipe', 'pipe', 'pipe'] });

  const waiters = new Set();
  const tail = [];
  for (const stream of [proc.stdout, proc.stderr]) {
    createInterface({ input: stream }).on('line', (line) => {
      tail.push(line);
      if (tail.length > 200) tail.shift();
      opts.onLine?.(line);
      for (const waiter of waiters) {
        if (waiter.pattern.test(line)) {
          waiters.delete(waiter);
          waiter.resolve(line);
        }
      }
    });
  }

  const exited = once(proc, 'exit');
  const killOnExit = () => proc.kill('SIGKILL');
  process.once('exit', killOnExit);
  void exited.then(() => process.removeListener('exit', killOnExit));

  const waitForLine = (pattern, timeoutMs = 10_000) =>
    new Promise((resolveLine, reject) => {
      const waiter = {
        pattern,
        resolve: (line) => {
          clearTimeout(timer);
          resolveLine(line);
        },
      };
      const timer = setTimeout(() => {
        waiters.delete(waiter);
        reject(new Error(`没有匹配 ${pattern} 的控制台输出（${timeoutMs}ms）：\n${tail.slice(-15).join('\n')}`));
      }, timeoutMs);
      waiters.add(waiter);
    });

  const command = (line) => proc.stdin.write(`${line}\n`);
  const stop = async () => {
    if (proc.exitCode !== null) return;
    command('stop');
    const timer = setTimeout(() => proc.kill('SIGKILL'), 60_000);
    await exited;
    clearTimeout(timer);
  };

  const timeoutMs = opts.timeoutMs ?? 300_000;
  const done = waitForLine(/Done \(/, timeoutMs);
  done.catch(() => undefined);
  const failure = await Promise.race([
    done.then(() => null, (error) => error),
    exited.then(([code]) => new Error(`Folia 提前退出，code=${String(code)}：\n${tail.join('\n')}`)),
  ]);
  if (failure) {
    proc.kill('SIGKILL');
    throw failure;
  }

  return {
    address: `127.0.0.1:${port}`,
    port,
    dir,
    command,
    run: (line, expect, ms) => {
      const matched = waitForLine(expect, ms);
      command(line);
      return matched;
    },
    waitForLine,
    stop,
  };
}
