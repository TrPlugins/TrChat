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

before(async () => {
  mysql = await startMysql();
  world = new TrChatWorld({
    dir: '.server-mysql',
    prepare: async (data) => {
      pluginData = data;
      const settingsPath = join(data, 'settings.yml');
      const settings = await readFile(settingsPath, 'utf8');
      const block =
        'Database:\n  Method: SQLite\n  SQL:\n    host: localhost\n    port: 3306\n' +
        '    user: root\n    password: root\n    database: trixey\n    table: trchat_user_data\n';
      if (!settings.includes(block)) {
        throw new Error('settings.yml 的 Database 段已变化，无法准备 MySQL 测试环境');
      }
      await writeFile(
        settingsPath,
        settings.replace(
          block,
          'Database:\n  Method: SQL\n  SQL:\n    host: 127.0.0.1\n    port: ' + mysql.port + '\n' +
            '    user: root\n    password: ' + mysql.password + '\n    database: ' + mysql.database + '\n' +
            '    table: trchat_user_data\n',
        ),
      );
      // 模拟老安装：datasource.yml 由旧版本生成，仍是 5.x 的驱动类名
      await writeFile(join(data, 'datasource.yml'), "DefaultSettings:\n  DriverClassName: 'com.mysql.jdbc.Driver'\n");
    },
  });
  await world.start();
});

after(async () => {
  await world?.stop();
  mysql?.stop();
});

test('MySQL 9 上启动并把旧的驱动类名升级掉', async () => {
  const datasource = await readFile(join(pluginData, 'datasource.yml'), 'utf8');
  assert.match(datasource, /DriverClassName:\s*'?com\.mysql\.cj\.jdbc\.Driver'?/, datasource);
  assert.ok(!/com\.mysql\.jdbc\.Driver/.test(datasource), '旧驱动类名应已被替换：' + datasource);

  const lines = world.startupLines.join('\n');
  assert.ok(!/Failed to load database/i.test(lines), '数据库加载失败：' + lines);
  assert.ok(/已更新为/.test(lines), '缺少驱动升级日志：' + lines);
});

test('MySQL 9 上建表并写入玩家数据', async () => {
  assert.deepEqual(mysql.query("show tables like '" + TABLE + "'"), [TABLE]);

  await world.operator.command('trchat color red');
  await sleep(3000);
  const rows = mysql.query("select count(*) from " + TABLE);
  assert.equal(Number(rows[0]) > 0, true, '玩家数据没有写进 MySQL：' + JSON.stringify(rows));
});

test('聊天读取玩家数据时不会出现 unavailable', async () => {
  const text = 'trchat-mysql-' + Math.random().toString(36).slice(2, 10);
  const since = world.guest.lastSeq;
  await world.operator.chat(text);
  const line = await waitForChat(world.guest, since, (message) => message.includes(text), 'MySQL 后端下聊天送达');
  assert.ok(line.message.includes(text), line.message);

  const lines = world.startupLines.join('\n');
  assert.ok(!/unavailable/.test(lines), '出现 unavailable，说明数据库容器不可用：' + lines);
});

test('颜色设置写入 MySQL 的玩家数据表', async () => {
  await world.operator.command('trchat color blue');
  await sleep(3000);
  const rows = mysql.query("select count(*) from " + TABLE + " where `key` = 'color'");
  assert.equal(Number(rows[0]) > 0, true, '颜色设置没有写入 MySQL：' + JSON.stringify(rows));
});
