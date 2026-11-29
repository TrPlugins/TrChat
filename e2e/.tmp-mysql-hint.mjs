// 临时脚本：确认数据库连不上时的提示是否可读
import { readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { TrChatWorld, sleep } from './harness.mjs';
import { startMysql } from './mysql-harness.mjs';

const BLOCK = new RegExp(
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

const mysql = await startMysql();
const world = new TrChatWorld({
  dir: '.server-mysql',
  prepare: async (data) => {
    const settingsPath = join(data, 'settings.yml');
    const settings = await readFile(settingsPath, 'utf8');
    const eol = settings.includes('\r\n') ? '\r\n' : '\n';
    const block = [
      'Database:',
      '  Method: SQL',
      '  SQL:',
      '    host: 127.0.0.1',
      '    port: ' + mysql.port,
      '    user: root',
      '    password: wrong-password',
      '    database: ' + mysql.database,
      '',
    ].join(eol);
    await writeFile(settingsPath, settings.replace(BLOCK, () => block));
  },
});

try {
  await world.start().catch((error) => console.log('START_REJECTED', error.message.split('\n')[0]));
  await sleep(500);
  const log = await readFile(join(world.server.dir, 'logs', 'latest.log'), 'utf8');
  console.log((log.match(/.*数据库 \|.*/g) ?? ['<no hint>']).slice(-3));
} finally {
  await world.stop();
  mysql.stop();
}
