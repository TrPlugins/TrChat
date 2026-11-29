// 数据库端到端环境：用 Docker 起一个真实的 MySQL 实例，验证 TrChat 在 MySQL 8/9 上的连接与数据读写。
import { execFileSync } from 'node:child_process';
import { createServer } from 'node:net';

const ROOT_PASSWORD = 'trchat-e2e';
const DATABASE = 'trchat';

function docker(args, options = {}) {
  return execFileSync('docker', args, { encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'], ...options });
}

/** 让系统分配一个空闲端口，避免和本机已有服务撞车。 */
export function freePort() {
  return new Promise((resolve, reject) => {
    const server = createServer();
    server.once('error', reject);
    server.listen(0, '127.0.0.1', () => {
      const { port } = server.address();
      server.close(() => resolve(port));
    });
  });
}

/**
 * 启动一个临时 MySQL 容器。
 *
 * @param {{ image?: string }} [options] 默认 mysql:9（报告者使用的版本）
 */
export async function startMysql(options = {}) {
  const image = options.image ?? process.env.TRCHAT_MYSQL_IMAGE ?? 'mysql:9';
  const name = 'trchat-e2e-mysql-' + process.pid;
  const port = await freePort();

  try {
    docker(['image', 'inspect', image]);
  } catch {
    throw new Error('缺少 ' + image + ' 镜像，请先执行 docker pull ' + image);
  }

  // 上一次异常退出可能留下同名容器
  try {
    docker(['rm', '-f', name]);
  } catch {
    // 没有同名容器时会失败，忽略
  }

  docker([
    'run', '-d', '--rm', '--name', name,
    '-e', 'MYSQL_ROOT_PASSWORD=' + ROOT_PASSWORD,
    '-e', 'MYSQL_DATABASE=' + DATABASE,
    '-p', '127.0.0.1:' + port + ':3306',
    image,
  ]);

  const instance = {
    name,
    port,
    password: ROOT_PASSWORD,
    database: DATABASE,
    /** 执行一条 SQL，返回去掉表头的行（每行是以制表符分隔的字符串） */
    query(sql) {
      return docker(['exec', name, 'mysql', '-uroot', '-p' + ROOT_PASSWORD, '-N', '-B', DATABASE, '-e', sql])
        .split('\n')
        .map((line) => line.trim())
        .filter(Boolean);
    },
    stop() {
      try {
        docker(['stop', '-t', '1', name]);
      } catch {
        // 容器可能已经退出
      }
    },
  };

  // MySQL 首次启动要初始化数据目录，通常 15~40 秒
  const deadline = Date.now() + 240_000;
  for (;;) {
    try {
      if (instance.query('select 1').join('') === '1') return instance;
    } catch {
      // 还没起来
    }
    if (Date.now() > deadline) {
      instance.stop();
      throw new Error('MySQL 容器在 240s 内没有就绪：' + image);
    }
    await new Promise((resolve) => setTimeout(resolve, 1_000));
  }
}
