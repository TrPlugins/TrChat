// 可选 E2E：本地 ItemsAdder + ProtocolLib + TrChat 的字体表情行为。
// IA 是闭源付费插件，jar 不入库；用 TRCHAT_IA_JAR 或工作区根目录的 ItemsAdder_4.0.18.jar 提供。
import assert from 'node:assert/strict';
import { after, before, test } from 'node:test';
import { TrChatIAWorld, waitForChat } from './ia-harness.mjs';

const world = new TrChatIAWorld();
const marker = (kind) => 'trchat-ia-' + kind + '-' + Array.from({ length: 12 }, () => 'abcdefghijklmnopqrstuvwxyz'[Math.floor(Math.random() * 26)]).join('');

before(async () => world.start(), { timeout: 600_000 });
after(async () => world.stop(), { timeout: 180_000 });

test('TrChat、ItemsAdder 与 ProtocolLib 同时启用', () => {
  assert.equal(world.enabled.trchat, true, 'TrChat 已启用');
  assert.equal(world.enabled.itemsadder, true, 'ItemsAdder 已启用');
  assert.equal(world.enabled.protocollib, true, 'ProtocolLib 已启用');
  assert.equal(world.startupErrors.length, 0, world.startupErrors.join('\n'));
});

test('带 IA 表情占位符的聊天消息正常送达且无组件异常', async () => {
  const text = marker('emoji');
  const since = world.guest.lastSeq;
  await world.operator.command('e2e-normal :smile: ' + text);
  const line = await waitForChat(world.guest, since, (message) => message.includes(text), '访客收到含 IA 表情的消息');
  console.log('[IA 表情消息]', JSON.stringify(line.message));
  assert.ok(line.message.includes(text), line.message);
  assert.equal(world.componentErrors().length, 0, world.componentErrors().join('\n'));
});

// #420: 重置颜色码与字体表情组合时曾产生 "Invalid color name: reset"。
test('含重置颜色码与 IA 表情的消息不产生组件异常', async () => {
  const text = marker('reset');
  const since = world.guest.lastSeq;
  await world.operator.command('e2e-normal &r :smile: ' + text);
  const line = await waitForChat(world.guest, since, (message) => message.includes(text), '访客收到含重置码的消息');
  console.log('[IA 重置码消息]', JSON.stringify(line.message));
  assert.ok(line.message.includes(text), line.message);
  assert.equal(world.componentErrors().length, 0, world.componentErrors().join('\n'));
});
