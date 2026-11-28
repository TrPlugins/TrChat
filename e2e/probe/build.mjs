// 编译并打包 Calcite 客户端探针扩展。需要本机 JDK（javac / jar 在 PATH 中）。
import { execFileSync } from 'node:child_process';
import { mkdirSync, rmSync, writeFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const e2eRoot = resolve(here, '..');
const apiJar = join(e2eRoot, 'node_modules', '@bkm016', 'calcite', 'vendor', 'calcite-probe.jar');
const outDir = join(here, 'out');
const jarPath = join(here, 'trchat-probe.jar');

rmSync(outDir, { recursive: true, force: true });
mkdirSync(outDir, { recursive: true });

execFileSync('javac', [
  '--release', '8',
  '-encoding', 'UTF-8',
  '-Xlint:-options',
  '-cp', apiJar,
  '-d', outDir,
  join(here, 'ChatProbe.java'),
], { stdio: 'inherit' });

const servicesDir = join(outDir, 'META-INF', 'services');
mkdirSync(servicesDir, { recursive: true });
writeFileSync(join(servicesDir, 'calcite.probe.api.CalciteExtension'), 'trchat.probe.ChatProbe\n');

execFileSync('jar', ['cf', jarPath, '.'], { cwd: outDir, stdio: 'inherit' });
console.log('[probe] built ' + jarPath);
