// 真实验证 TrChat 跨服主链路：Velocity 代理 + 两个 Paper 子服 + 三个客户端。
import assert from 'node:assert/strict';
import { after, before, test } from 'node:test';
import { GUEST_NAME, sleep, waitForChat } from './harness.mjs';
import { STRANGER_NAME, TrChatProxyWorld } from './proxy-harness.mjs';

const world = new TrChatProxyWorld();
const marker = (kind) => 'trchat-proxy-' + kind + '-' + Array.from({ length: 12 }, () => 'abcdefghijklmnopqrstuvwxyz'[Math.floor(Math.random() * 26)]).join('');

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
