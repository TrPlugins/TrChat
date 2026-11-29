// Folia 混合群组服：#501 反馈「Paper 子服能与主服互通，Folia 子服收不到消息」，
// 以及「Folia 端用 Reload 之后会出两条消息」。
//
// survival 换成真实 Folia，并且保留 `Proxy: AUTO`（反馈者的配置），由插件自己识别代理；
// 主链路复用 Paper 套件的同一组断言，这里再补 Folia 特有的识别与 reload 场景。
import assert from 'node:assert/strict';
import { test } from 'node:test';
import { GUEST_NAME, OP_NAME, sleep, until, waitForChat } from './harness.mjs';
import { TrChatProxyWorld } from './proxy-harness.mjs';
import { runProxySuite } from './proxy-suite.mjs';

const world = new TrChatProxyWorld({ folia: ['survival'], autoProxy: ['survival'] });

runProxySuite(world);

const marker = (kind) => 'trchat-folia-' + kind + '-' + Math.random().toString(36).slice(2, 12);

/** 把两个客户端都放到 Folia 子服上，reload 的影响才能直接观察到。 */
async function gatherOnFolia() {
  for (const [name, client] of [
    [OP_NAME, world.operator],
    [GUEST_NAME, world.guest],
  ]) {
    await client.command('server survival');
    await until(
      () => world.servers.survival.run('list', new RegExp(name), 3000).catch(() => false),
      name + ' 进入 survival（Folia）',
      30_000
    );
    await until(() => client.status().phase === 'in_game', name + ' 进入游戏', 30_000);
  }
  await sleep(1_000);
}

const countLines = (client, since, text) =>
  client.chatSince(since).filter((entry) => entry.message.includes(text)).length;

// Proxy: AUTO 依赖 paper-global.yml 里的 velocity 配置来判断代理类型；
// 判定失败时插件会退回「无跨服支持」，表现就是子服完全收不到别的服的消息。
test('Folia 子服在 Proxy: AUTO 下能识别出 Velocity', () => {
  const detected = world.proxyLines.survival.filter((line) => /已支持 .*通讯|Hooked .*chat support/i.test(line));
  assert.equal(detected.length > 0, true, 'survival 未识别出代理：' + JSON.stringify(world.proxyLines.survival));
  const none = world.proxyLines.survival.filter((line) => /无跨服支持|No proxy support/i.test(line));
  assert.deepEqual(none, [], 'survival 被判定为无跨服支持：' + JSON.stringify(none));
});

test('Folia 子服本服聊天只显示一次', async () => {
  await gatherOnFolia();
  const text = marker('local');
  const since = world.guest.lastSeq;
  await world.operator.chat('e2e-normal ' + text);
  const line = await waitForChat(world.guest, since, (message) => message.includes(text), 'Folia 本服聊天送达');
  assert.ok(line.message.includes('[E2E]'), line.message);
  await sleep(1_000);
  assert.equal(countLines(world.guest, since, text), 1, '本服聊天不应重复：' + JSON.stringify(world.guest.chatSince(since).map((e) => e.message)));
});

// 反馈里「Folia 端 Reload 之后有问题/出现两条消息」：Folia 没有整服 /reload 命令，
// 所以这里反复执行插件自己的 /trchat reload（这是 Folia 上唯一能做的 reload），
// 每次都要不重复、跨服仍通。
test('Folia 子服连续执行 /trchat reload 不重复、跨服仍通', async () => {
  const sessionStart = world.startupLines.length;
  for (let round = 0; round < 3; round++) {
    await world.servers.survival.run('trchat reload', /./, 10_000).catch(() => undefined);
    await sleep(1_500);
  }

  // 1) 本服消息仍然只出现一次（重复注册监听器就会变成两条）
  const local = marker('reload-local');
  const localSince = world.guest.lastSeq;
  await world.operator.chat('e2e-normal ' + local);
  await waitForChat(world.guest, localSince, (message) => message.includes(local), 'reload 后本服聊天送达');
  await sleep(1_000);
  assert.equal(
    countLines(world.guest, localSince, local),
    1,
    'reload 后本服聊天重复：' + JSON.stringify(world.guest.chatSince(localSince).map((e) => e.message))
  );

  // 2) 从 Folia 发起的跨服广播，接收端只收到一次
  const cross = marker('reload-cross');
  const guestSince = world.guest.lastSeq;
  await world.operator.chat('!all ' + cross);
  await waitForChat(world.guest, guestSince, (message) => message.includes(cross), 'reload 后跨服消息送达');
  await sleep(1_500);
  assert.equal(
    countLines(world.guest, guestSince, cross),
    1,
    'reload 后跨服消息重复：' + JSON.stringify(world.guest.chatSince(guestSince).map((e) => e.message))
  );

  const errors = world.startupLines
    .slice(sessionStart)
    .filter((line) => /(Exception|Error occurred|UnsupportedOperationException)/i.test(line));
  assert.deepEqual(errors, [], 'reload 期间不应有异常：' + JSON.stringify(errors));
});
