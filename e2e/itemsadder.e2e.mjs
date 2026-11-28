// 可选 E2E：本地 ItemsAdder + ProtocolLib + TrChat 的字体表情行为。
// IA 是闭源付费插件，jar 不入库；用 TRCHAT_IA_JAR 或工作区根目录的 ItemsAdder_4.0.18.jar 提供。
import assert from 'node:assert/strict';
import { after, before, test } from 'node:test';
import { TrChatIAWorld, colorAfter, colorOf, colorRange, waitForChat } from './ia-harness.mjs';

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
  assert.ok(world.detectedFontImages().includes('smile'), 'IA 应注册测试字体表情 smile，实际：' + world.detectedFontImages().join(','));
});

test('带 IA 表情占位符的聊天消息正常送达且无组件异常', async () => {
  const text = marker('emoji');
  const since = world.guest.lastSeq;
  await world.operator.command('e2e-normal :smile: ' + text);
  const line = await waitForChat(world.guest, since, (message) => message.includes(text), '访客收到含 IA 表情的消息');
  console.log('[IA 表情消息]', JSON.stringify(line.message));
  assert.ok(line.message.includes(text), line.message);
  assert.equal(line.message.includes(':smile:'), false, 'IA 表情占位符应被替换为字体字符');
  assert.equal(world.componentErrors().length, 0, world.componentErrors().join('\n'));
});

// #225: 表情之后的文本曾变成默认白色，而不是继承前面设置的颜色。
// 现在 IA 表情已真正注册（:smile: 会被替换为字体字符），可以复现该场景。
test('IA 表情之后的文本仍继承前面的颜色', async () => {
  const text = marker('afteremoji');
  const since = world.guest.lastSeq;
  await world.operator.command('e2e-normal &cRED :smile: ' + text);
  const line = await waitForChat(world.guest, since, (message) => message.includes(text), '访客收到表情颜色测试消息');
  console.log('[表情后颜色消息]', JSON.stringify(line.message));
  assert.equal(line.message.includes(':smile:'), false, 'IA 表情应已被替换');

  const component = world.findComponent(text);
  assert.ok(component, '应捕获到含标记的组件快照');
  console.log('[#225 服务端组件]', JSON.stringify(component));
  // 只断言「表情之后的文字」：表情节点自身通常是白色，不影响后面的文字颜色。
  const serverColor = colorOf(component, text);
  console.log('[#225 服务端颜色]', serverColor);
  assert.equal(serverColor, 'red', '服务端组件中，表情之后的文本应继承红色');

  const info = await world.guest.call('trchatprobe.components');
  const target = (info?.messages ?? []).find((nodes) => nodes.some((node) => node.text.includes(text)));
  assert.ok(target, '客户端应收到含标记的组件');
  console.log('[#225 客户端组件]', JSON.stringify(target));
  const node = target.find((entry) => entry.text.includes(text));
  assert.equal(node.color, '#ff5555', '客户端组件中，表情之后的文本应继承红色');
  assert.equal(world.componentErrors().length, 0, world.componentErrors().join('\n'));
});

// #225 的原始报告场景：普通玩家用频道默认颜色（本套件 Normal 频道默认 &c）发带表情的消息。
test('普通玩家的表情之后文本保持频道默认颜色', async () => {
  const text = marker('nopermafter');
  const since = world.operator.lastSeq;
  await world.guest.command('e2e-normal :smile: ' + text);
  const line = await waitForChat(world.operator, since, (message) => message.includes(text), '管理员收到普通玩家的表情消息');
  console.log('[普通玩家表情消息]', JSON.stringify(line.message));
  assert.equal(line.message.includes(':smile:'), false, 'IA 表情应已被替换');

  const component = world.findComponent(text);
  assert.ok(component, '应捕获到含标记的组件快照');
  console.log('[#225 普通玩家组件]', JSON.stringify(component));
  const color = colorOf(component, text);
  console.log('[#225 普通玩家颜色]', color);
  assert.equal(color, 'red', '表情之后的文本应保持频道默认颜色');
});

// 渐变/彩虹颜色是按字符插色码的，表情占位符必须在这种上色之后仍能被识别并替换。
test('渐变频道中的 IA 表情仍能被替换并保持渐变色', async () => {
  const text = marker('gradient');
  const since = world.guest.lastSeq;
  await world.operator.command('e2e-gradient :smile: ' + text);
  const line = await waitForChat(world.guest, since, (message) => message.includes(text), '访客收到渐变频道消息');
  console.log('[渐变频道消息]', JSON.stringify(line.message));
  assert.equal(line.message.includes(':smile:'), false, '渐变频道中 IA 表情也应被替换');

  const component = world.findComponent(text);
  assert.ok(component, '应捕获到渐变频道的组件快照');
  console.log('[渐变频道组件]', JSON.stringify(component));
  // 渐变逐字符着色，节点会被拆开；断言标记覆盖到的颜色都是 hex 且不是白色。
  const colors = colorRange(component, text) ?? [];
  console.log('[渐变频道颜色]', JSON.stringify(colors));
  assert.ok(colors.length > 0, '应能取到表情之后文本的颜色');
  assert.ok(colors.every((color) => /^#[0-9a-f]{6}$/i.test(color ?? '')), '表情之后的文本应保留渐变的 hex 颜色，实际：' + JSON.stringify(colors));
  assert.ok(colors.every((color) => (color ?? '').toLowerCase() !== '#ffffff'), '表情之后的文本不应被重置成白色');
});

test('彩虹频道中的 IA 表情仍能被替换', async () => {
  const text = marker('rainbow');
  const since = world.guest.lastSeq;
  await world.operator.command('e2e-rainbow :smile: ' + text);
  const line = await waitForChat(world.guest, since, (message) => message.includes(text), '访客收到彩虹频道消息');
  console.log('[彩虹频道消息]', JSON.stringify(line.message));
  assert.equal(line.message.includes(':smile:'), false, '彩虹频道中 IA 表情也应被替换');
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
