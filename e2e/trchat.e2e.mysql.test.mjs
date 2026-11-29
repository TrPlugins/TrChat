// #450 / #508：老安装目录里的 datasource.yml 仍是 Connector/J 5.x 的驱动类名，
// 在 MySQL 8/9 上会直接连不上（认证插件不匹配）。这套用例用真实 MySQL 验证：
// 1. 启动时把旧驱动类名升级掉，并成功建表
// 2. 玩家数据能写进 MySQL，聊天读数据时不再出现 "unavailable"
import assert from 'node:assert/strict';
import { readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { after, before, test } from 'node:test';
import { TrChatWorld, sleep, waitForChat } from './harness.mjs';
import { startMysql } from './mysql-harness.mjs';

const TABLE = 'trchat_user_data_v2';

let mysql;
let world;
let pluginData;

const DATABASE_BLOCK = new RegExp(
  [
    'Database:',
    '  Method: SQLite',
    '  SQL:',
    '    host: [^\\r\\n]*',
    '    port: [^\\r\\n]*',
    '    user: [^\\r\\n]*',
    '    password: [^\\r\\n]*',
    '    database: [^\\r\\n]*',
    '',
  ].join('\\r?\\n'),
);

before(async () => {
  mysql = await startMysql();
  world = new TrChatWorld({
    dir: '.server-mysql',
    prepare: async (data) => {
      pluginData = data;
      const settingsPath = join(data, 'settings.yml');
      const settings = await readFile(settingsPath, 'utf8');
      if (!DATABASE_BLOCK.test(settings)) {
        throw new Error('settings.yml 的 Database 段已变化，无法准备 MySQL 测试环境');
      }
      const eol = settings.includes('\r\n') ? '\r\n' : '\n';
      const block = [
        'Database:',
        '  Method: SQL',
        '  SQL:',
        '    host: 127.0.0.1',
        '    port: ' + mysql.port,
        '    user: root',
        '    password: ' + mysql.password,
        '    database: ' + mysql.database,
        '',
      ].join(eol);
      await writeFile(settingsPath, settings.replace(DATABASE_BLOCK, () => block));
      // 模拟老安装：datasource.yml 由旧版本生成，仍是 5.x 的驱动类名
      await writeFile(join(data, 'datasource.yml'), "DefaultSettings:\n  DriverClassName: 'com.mysql.jdbc.Driver'\n");
    },
  });
  try {
    await world.start();
  } catch (error) {
    mysql.stop();
    throw error;
  }
});

after(async () => {
  await world?.stop();
  mysql?.stop();
});

test('MySQL 9 上启动并把旧的驱动类名升级掉', async () => {
  const datasource = await readFile(join(pluginData, 'datasource.yml'), 'utf8');
  assert.match(datasource, /DriverClassName: '?com\.mysql\.cj\.jdbc\.Driver'?/, datasource);
  assert.ok(!/com\.mysql\.jdbc\.Driver/.test(datasource), '旧驱动类名应已被替换：' + datasource);

  // startupLines 只保留最近若干行，数据库相关的日志在启动早期，直接读完整日志
  const log = await readFile(join(world.server.dir, 'logs', 'latest.log'), 'utf8');
  assert.ok(!/Failed to load database/i.test(log), '数据库加载失败：' + log.slice(-2000));
  assert.ok(/已更新为/.test(log), '缺少驱动升级日志：' + log.slice(-2000));
  assert.ok(!/旧版 MySQL 驱动/.test(log), '新驱动不应被误报成旧驱动：' + log.slice(-2000));
});

test('MySQL 9 上建表并写入玩家数据', async () => {
  assert.deepEqual(mysql.query("show tables like '" + TABLE + "'"), [TABLE]);

  await world.operator.command('trchat color red');
  await sleep(3000);
  const rows = mysql.query('select count(*) from ' + TABLE);
  assert.equal(Number(rows[0]) > 0, true, '玩家数据没有写进 MySQL：' + JSON.stringify(rows));
});

test('聊天读取玩家数据时不会出现 unavailable', async () => {
  const text = 'trchat-mysql-' + Math.random().toString(36).slice(2, 10);
  const since = world.guest.lastSeq;
  await world.operator.chat(text);
  const line = await waitForChat(world.guest, since, (message) => message.includes(text), 'MySQL 后端下聊天送达');
  assert.ok(line.message.includes(text), line.message);

  const log = await readFile(join(world.server.dir, 'logs', 'latest.log'), 'utf8');
  assert.ok(!/unavailable/.test(log), '出现 unavailable，说明数据库容器不可用：' + log.slice(-2000));
});

test('颜色设置写入 MySQL 的玩家数据表', async () => {
  await world.operator.command('trchat color blue');
  await sleep(3000);
  const rows = mysql.query('select count(*) from ' + TABLE + " where `key` = 'color'");
  assert.equal(Number(rows[0]) > 0, true, '颜色设置没有写入 MySQL：' + JSON.stringify(rows));
});
