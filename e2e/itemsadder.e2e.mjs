// 可选 E2E：本地 ItemsAdder + ProtocolLib + TrChat 的字体表情行为。
// IA 是闭源付费插件，jar 不入库；用 TRCHAT_IA_JAR 或工作区根目录的 ItemsAdder_4.0.18.jar 提供。
import assert from 'node:assert/strict';
import { after, before, test } from 'node:test';
import { TrChatIAWorld, colorAfter, waitForChat } from './ia-harness.mjs';

const world = new TrChatIAWorld();
const marker = (kind) => 'trchat-ia-' + kind + '-' + Array.from({ length: 12 }, () => 'abcdefghijklmnopqrstuvwxyz'[Math.floor(Math.random() * 26)]).join('');

before(async () => world.start(), { timeout: 600_000 });
after(async () => world.stop(), { timeout: 180_000 });

test('TrChat、ItemsAdder 与 ProtocolLib 同时启用', () => {
  assert.equal(world.enabled.trchat, true, 'TrChat 已启用');
  assert.equal(world.enabled.itemsadder, true, 'ItemsAdder 已启用');
  assert.equal(world.enabled.protocollib, true, 'ProtocolLib 已启用');
  assert.equal(world.startupErrors.length, 0, world.startupErrors.join('\n'));
  assert.equal(world.guestIsOp, false, 'guest 必须是非 OP，否则 #477 的权限条件不成立');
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

// #477: 普通玩家（无 trchat.color.*）发送 IA 表情时曾出现「发不出去」，只有给了颜色通配权限才行。
// 本套件中只有 OP_NAME 是 OP，guest 是普通玩家；&#RRGGBB 正是 IA 字体表情替换后需要 trchat.color.hex 的格式。
test('普通玩家无需颜色权限即可发送含 IA 表情与 hex 颜色的消息', async () => {
  const text = marker('noperm');
  const since = world.operator.lastSeq;
  await world.guest.command('e2e-normal &#ff8800 :smile: ' + text);
  const line = await waitForChat(world.operator, since, (message) => message.includes(text), '管理员收到普通玩家的消息');
  console.log('[普通玩家 IA 消息]', JSON.stringify(line.message));
  assert.ok(line.message.includes(text), line.message);
  assert.equal(world.componentErrors().length, 0, world.componentErrors().join('\n'));
});

test('管理员发送相同内容的行为与普通玩家一致', async () => {
  const text = marker('withperm');
  const since = world.guest.lastSeq;
  await world.operator.command('e2e-normal &#ff8800 :smile: ' + text);
  const line = await waitForChat(world.guest, since, (message) => message.includes(text), '访客收到管理员的消息');
  console.log('[管理员 IA 消息]', JSON.stringify(line.message));
  assert.ok(line.message.includes(text), line.message);
  assert.equal(world.componentErrors().length, 0, world.componentErrors().join('\n'));
});

// 组件样式快照（服务端视角）：验证 debug 输出可被解析为组件树，并用它断言颜色。
test('服务端组件快照可捕获最终组件与颜色继承', async () => {
  const text = marker('snapshot');
  const since = world.guest.lastSeq;
  await world.operator.command('e2e-normal &cRED ' + text + ' AFTER');
  await waitForChat(world.guest, since, (message) => message.includes(text), '访客收到快照测试消息');

  const component = world.findComponent(text);
  assert.ok(component, '应捕获到含标记的组件快照');
  console.log('[组件快照]', JSON.stringify(component));
  const color = colorAfter(component, text);
  console.log('[快照颜色]', color);
  assert.equal(color, 'red', '标记之后的文本应继承红色');
});

// 客户端探针（B 路线）：验证客户端实际收到的组件颜色，与服务端快照相互印证。
test('客户端探针可读取聊天组件颜色', async () => {
  const text = marker('client');
  const since = world.guest.lastSeq;
  await world.operator.command('e2e-normal &cRED ' + text + ' AFTER');
  await waitForChat(world.guest, since, (message) => message.includes(text), '访客收到客户端快照消息');

  const info = await world.guest.call('trchatprobe.components');
  const messages = info?.messages ?? [];
  const target = messages.find((nodes) => nodes.some((node) => node.text.includes(text)));
  assert.ok(target, '客户端应收到含标记的组件');
  console.log('[客户端组件]', JSON.stringify(target));
  const after = target.find((node) => node.text.includes('AFTER'));
  assert.ok(after, '应能定位标记之后的文本节点');
  assert.equal(after.color, '#ff5555', '客户端收到的文本应继承红色');
});
