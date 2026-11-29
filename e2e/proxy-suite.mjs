// 跨服主链路的共用用例：Paper 双服与 Folia 混合服都跑这一套，保证两种后端行为一致。
import assert from 'node:assert/strict';
import { readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { after, before, test } from 'node:test';
import { GUEST_NAME, OP_NAME, sleep, until, waitForChat } from './harness.mjs';
import { STRANGER_NAME } from './proxy-harness.mjs';

export function runProxySuite(world) {
  const marker = (kind) => 'trchat-proxy-' + kind + '-' + Array.from({ length: 12 }, () => 'abcdefghijklmnopqrstuvwxyz'[Math.floor(Math.random() * 26)]).join('');
  // Receive-Server-Permission 在群组端判断，而子服的 OP / LuckPerms 在群组端不可见，
  // 临时关掉它才能单独验证「关闭 Double-Transfer 后由代理直投」这条路径。
  async function setReceiveServerPermission(enabled) {
    for (const server of Object.values(world.servers)) {
      const file = join(server.dir, 'plugins', 'TrChat', 'settings.yml');
      const text = await readFile(file, 'utf8');
      const updated = text
        .split('\n')
        .map((line) => {
          const trimmed = line.trimStart();
          if (!trimmed.startsWith('Receive-Server-Permission:')) return line;
          return line.slice(0, line.length - trimmed.length) + 'Receive-Server-Permission: ' + enabled;
        })
        .join('\n');
      if (updated === text) throw new Error('settings.yml 缺少 Receive-Server-Permission');
      await writeFile(file, updated);
      await server.run('trchat reload', /./, 10_000).catch(() => undefined);
    }
    await sleep(1_500);
  }

  before(async () => world.start(), { timeout: 900_000 });
  after(async () => world.stop(), { timeout: 180_000 });

  test('Velocity 与两个子服均启动并加载 TrChat', () => {
    assert.ok(world.proxy, 'Velocity 代理已启动');
    assert.equal(world.enabled.lobby, true, 'lobby 已启用 TrChat');
    assert.equal(world.enabled.survival, true, 'survival 已启用 TrChat');
    assert.equal(world.startupErrors.length, 0, world.startupErrors.join('\n'));
  });

  test('Global 频道消息从 lobby 跨服送达 survival', async () => {
    const text = marker('broadcast');
    const guestSince = world.guest.lastSeq;
    await world.operator.chat('!all ' + text);
    const line = await waitForChat(world.guest, guestSince, (message) => message.includes(text), 'survival 收到跨服广播');
    assert.ok(line.message.includes('[Global]'), line.message);
    assert.equal(line.message.includes('!all'), false, '频道前缀不会出现在最终消息中');
  });

  test('来源子服权限过滤只放行有权限的接收者', async () => {
    const text = marker('permission');
    const guestSince = world.guest.lastSeq;
    const strangerSince = world.stranger.lastSeq;
    await world.operator.chat('!all ' + text);
    const line = await waitForChat(world.guest, guestSince, (message) => message.includes(text), '管理员跨服收到消息');
    assert.ok(line.message.includes('[Global]'), line.message);
    await sleep(1500);
    const strangerMessages = world.stranger.chatSince(strangerSince).map((entry) => entry.message);
    assert.equal(
      strangerMessages.some((message) => message.includes(text)),
      false,
      '非管理员缺少 trchat.server.lobby，不应收到来自 lobby 的消息；实际收到：' + JSON.stringify(strangerMessages)
    );
  });

  test('跨服私聊送达远端目标玩家', async () => {
    const text = marker('private');
    const guestSince = world.guest.lastSeq;
    await world.operator.command('msg ' + GUEST_NAME + ' ' + text);
    const line = await waitForChat(world.guest, guestSince, (message) => message.includes(text), 'survival 收到跨服私聊');
    assert.ok(line.message.includes(text), line.message);
    assert.ok(!line.message.includes(STRANGER_NAME), '私聊正文不应混入其他玩家名');
  });

  // #419：玩家切服那一瞬间，代理的名单刷新会短暂拿不到他的归属。
  // 以前这里会把人从名单里丢掉，表现为「有时找得到、有时找不到」，私聊直接回「玩家不存在」。
  test('切换子服后立刻私聊仍能找到目标玩家', async () => {
    // 私聊频道需要 trchat.private，所以由 OP 发起：先把他送到 survival，形成 survival → lobby 的跨服私聊
    await world.operator.command('server survival');
    await until(
      () => world.servers.survival.run('list', new RegExp(OP_NAME), 3000).catch(() => false),
      OP_NAME + ' 进入 survival',
      30_000
    );
    await until(() => world.operator.status().phase === 'in_game', OP_NAME + ' 进入游戏', 30_000);

    await world.guest.command('server lobby');
    await until(
      () => world.servers.lobby.run('list', new RegExp(GUEST_NAME), 3000).catch(() => false),
      GUEST_NAME + ' 回到 lobby',
      30_000
    );
    await until(() => world.guest.status().phase === 'in_game', GUEST_NAME + ' 进入游戏', 30_000);
    await sleep(1_500);

    const text = marker('switch');
    const guestSince = world.guest.lastSeq;
    const operatorSince = world.operator.lastSeq;
    await world.operator.command('msg ' + GUEST_NAME + ' ' + text);
    let line;
    try {
      line = await waitForChat(world.guest, guestSince, (message) => message.includes(text), '切服后立刻收到跨服私聊');
    } catch (error) {
      const senderView = world.operator.chatSince(operatorSince).map((entry) => entry.message);
      const interested = world.startupLines.filter((log) => /msg|private|TrChat|Exception|error/i.test(log)).slice(-30);
      throw new Error(error.message + '\n发送端聊天: ' + JSON.stringify(senderView) + '\n相关日志: ' + JSON.stringify(interested));
    }
    assert.ok(line.message.includes(text), line.message);
  });

  // 补全列表以前被当成白名单：参数不在列表里（比如大小写不同）就匹配不到命令节点。
  // 现在私聊节点改成 uncheck，任何输入都会进到解析流程里再判断。
  test('大小写不同的玩家名也能私聊', async () => {
    const text = marker('case');
    const guestSince = world.guest.lastSeq;
    await world.operator.command('msg ' + GUEST_NAME.toUpperCase() + ' ' + text);
    const line = await waitForChat(world.guest, guestSince, (message) => message.includes(text), '大小写不同也能送达');
    assert.ok(line.message.includes(text), line.message);
  });

  // #411：连续快速发送时，部分消息会「卡没」。代理控制台也会打印转发的消息，
  // 所以分两段观察：先看消息有没有到代理，再看代理转发回来的有没有到客户端。
  test('连续快速发送的跨服消息不丢失', async () => {
    const tag = marker('burst');
    const count = Number(process.env.TRCHAT_BURST_COUNT ?? 12);
    const texts = Array.from({ length: count }, (_, index) => tag + '-' + index);
    const guestSince = world.guest.lastSeq;
    for (const text of texts) {
      await world.operator.chat('!all ' + text);
    }
    await sleep(4000);

    const proxyLines = world.startupLines.filter((line) => line.includes('[proxy]') && line.includes(tag));
    const missingOnProxy = texts.filter((text) => !proxyLines.some((line) => line.includes(text)));
    const received = world.guest.chatSince(guestSince).map((entry) => entry.message);
    const missingOnClient = texts.filter((text) => !received.some((line) => line.includes(text)));

    assert.deepEqual(
      missingOnProxy,
      [],
      '这些消息没有到达代理，说明卡在子服 → 代理这一段：' + JSON.stringify(missingOnProxy) + '\n代理日志：' + JSON.stringify(proxyLines)
    );
    assert.deepEqual(
      missingOnClient,
      [],
      '这些消息到了代理但没到客户端，说明卡在代理 → 子服 → 客户端这一段：' + JSON.stringify(missingOnClient) + '\n客户端收到：' + JSON.stringify(received.filter((line) => line.includes(tag)))
    );
  });

  // 大组件（前缀带 36KB 悬停）必然分片，单独验证分片链路
  test('大组件跨服消息能完成分片并送达', async () => {
    const texts = Array.from({ length: 3 }, () => marker('big'));
    const guestSince = world.guest.lastSeq;
    for (const text of texts) {
      await world.operator.command('e2e-big ' + text);
    }
    await sleep(4000);
    const proxyLines = world.startupLines.filter((line) => line.includes('[proxy]') && texts.some((text) => line.includes(text)));
    const received = world.guest.chatSince(guestSince).map((entry) => entry.message);
    const missingOnClient = texts.filter((text) => !received.some((line) => line.includes(text)));
    assert.equal(proxyLines.length >= texts.length, true, '代理应收到全部大消息，实际：' + JSON.stringify(proxyLines));
    assert.deepEqual(missingOnClient, [], '大组件消息未送达：' + JSON.stringify(missingOnClient));
  });

  // 关闭 Double-Transfer 时，消息由代理直接发给客户端，不经过子服，走的是另一条投递分支。
  test('关闭 Double-Transfer 时跨服消息仍送达且不重复', async () => {
    await setReceiveServerPermission(false);
    try {
      const text = marker('nodouble');
      const guestSince = world.guest.lastSeq;
      await world.operator.command('e2e-nodouble ' + text);
      const line = await waitForChat(world.guest, guestSince, (message) => message.includes(text), '关闭 Double-Transfer 后跨服送达');
      assert.ok(line.message.includes('[NoDouble]'), line.message);
      await sleep(1000);
      const received = world.guest.chatSince(guestSince).filter((entry) => entry.message.includes(text));
      assert.equal(received.length, 1, '关闭 Double-Transfer 后不应重复：' + JSON.stringify(received.map((entry) => entry.message)));
    } finally {
      await setReceiveServerPermission(true);
    }
  });
}
