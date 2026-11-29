// 临时脚本：确认 2.6.3（不做驱动类名迁移）在 MySQL 9 上到底能不能连
import { readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { TrChatWorld, sleep } from './harness.mjs';
import { startMysql } from './mysql-harness.mjs';

const mysql = await startMysql();
const world = new TrChatWorld({
  dir: '.server-mysql',
  prepare: async (data) => {
    const settingsPath = join(data, 'settings.yml');
    let settings = await readFile(settingsPath, 'utf8');
    settings = settings.replace(/  Method: SQLite/, '  Method: SQL')
      .replace(/    database: trixey/, '    database: ' + mysql.database)
      .replace(/    password: root(?=\r?\n)/, '    password: ' + mysql.password);
    await writeFile(settingsPath, settings);
    await writeFile(join(data, 'datasource.yml'), "DefaultSettings:\n  DriverClassName: 'com.mysql.jdbc.Driver'\n");
  },
});

try {
  await world.start();
  console.log('STARTED');
  await sleep(1000);
  console.log('TABLES', JSON.stringify(mysql.query("show tables like 'trchat_user_data_v2'")));
  const log = await readFile(join(world.server.dir, 'logs', 'latest.log'), 'utf8');
  console.log('DB_ERROR', /Failed to load database/i.test(log));
  console.log('DRIVER_LINE', (log.match(/.*Loading class.*|.*deprecated.*/gi) ?? []).slice(0, 3));
} catch (error) {
  console.log('FAILED', error.message.split('\n').slice(0, 6).join(' | '));
} finally {
  await world.stop();
  mysql.stop();
}
