// 真实验证 TrChat 在 Paper/Minecraft 26.2 上对客户端可见的聊天行为。
import assert from 'node:assert/strict';
import { after, before, test } from 'node:test';
import { GUEST_NAME, OP_NAME, TrChatWorld, VERSION, sleep, waitForChat } from './harness.mjs';

const world = new TrChatWorld();
const marker = (kind) => 'trchat-e2e-' + kind + '-' + Array.from({ length: 18 }, () => 'abcdefghijklmnopqrstuvwxyz'[Math.floor(Math.random() * 26)]).join('');

before(async () => world.start(), { timeout: 600_000 });
after(async () => world.stop(), { timeout: 120_000 });

test('TrChat 与必需依赖能在目标版本启动', () => {
  assert.equal(VERSION, '26.2');
  assert.ok(world.server, 'Paper 测试服务器已启动');
  assert.equal(world.enabled, true, '日志确认 TrChat 已启用');
  assert.equal(world.startupErrors.length, 0, world.startupErrors.join('\n'));
});

test('默认频道格式化并广播消息到其他客户端', async () => {
  const text = marker('normal');
  const since = world.operator.lastSeq;
  const guestSince = world.guest.lastSeq;
  await world.guest.command('e2e-normal ' + text);
  let line;
  try {
    line = await waitForChat(world.operator, since, (message) => message.includes(text), '默认频道收到测试消息');
  } catch (error) {
    error.message += '\n发送客户端新收到的聊天: ' + JSON.stringify(world.guest.chatSince(guestSince).map((entry) => entry.message));
    throw error;
  }
  assert.ok(line.message.includes('[E2E]'), line.message);
  assert.ok(line.message.includes(text), line.message);
});

test('Paper 26.2 普通聊天被 TrChat 接管并广播', async () => {
  const text = marker('paperchat');
  const since = world.guest.lastSeq;
  await world.operator.chat(text);
  const line = await waitForChat(world.guest, since, (message) => message.includes(text), '访客收到 Paper AsyncChatEvent 消息');
  assert.ok(line.message.includes('[E2E]'), line.message);
  assert.ok(line.message.includes(text), line.message);
});

test('收件人聊天过滤器替换测试敏感词', async () => {
  const text = 'before-censorword-after';
  const since = world.guest.lastSeq;
  await world.operator.chat(text);
  const redacted = 'before-' + '*'.repeat('censorword'.length) + '-after';
  const line = await waitForChat(world.guest, since, (message) => message.includes(redacted), '访客收到已过滤消息');
  assert.ok(line.message.includes(redacted), line.message);
});

test('Global 频道前缀从 Paper 聊天事件路由并移除前缀', async () => {
  const text = marker('global');
  const since = world.operator.lastSeq;
  await world.guest.chat('!all ' + text);
  const line = await waitForChat(world.operator, since, (message) => message.includes(text), '操作者收到 Global 频道消息');
  assert.ok(line.message.includes('[Global]'), line.message);
  assert.ok(line.message.includes(text), line.message);
  assert.equal(line.message.includes('[E2E]'), false, '消息应由 Global 而非默认频道格式化');
  assert.equal(line.message.includes('!all'), false, '频道前缀不会显示在最终消息中');
});

test('tellsimple 发送传统颜色组件且只送达指定目标', async () => {
  const text = marker('simple');
  const guestSince = world.guest.lastSeq;
  const operatorSince = world.operator.lastSeq;
  await world.operator.command('trchat tellsimple ' + GUEST_NAME + ' &a' + text);
  const line = await waitForChat(world.guest, guestSince, (message) => message.includes(text), '访客收到 tellsimple 消息');
  assert.ok(line.message.includes(text), line.message);
  assert.equal(line.message.includes('&a'), false, '传统色码应解析为聊天组件格式');
  assert.equal(world.operator.chatSince(operatorSince).some((entry) => entry.message.includes(text)), false, '非目标客户端不应收到私发消息');
});

test('tellmini 发送 MiniMessage 组件到指定目标', async () => {
  const text = marker('mini');
  const guestSince = world.guest.lastSeq;
  const operatorSince = world.operator.lastSeq;
  await world.operator.command('trchat tellmini ' + GUEST_NAME + ' <gradient:#ff0000:#0000ff>' + text + '</gradient>');
  const line = await waitForChat(world.guest, guestSince, (message) => message.includes(text), '访客收到 tellmini 消息');
  assert.ok(line.message.includes(text), line.message);
  assert.equal(line.message.includes('<gradient:'), false, 'MiniMessage 标签不应作为字面文本发送');
  assert.equal(line.message.includes('</gradient>'), false, 'MiniMessage 结束标签不应泄漏');
  assert.equal(world.operator.chatSince(operatorSince).some((entry) => entry.message.includes(text)), false, '非目标客户端不应收到私发消息');
});

test('聊天过滤器开关控制收件人的实际消息过滤', async () => {
  let since = world.guest.lastSeq;
  await world.guest.command('trchat chatfilter off');
  let line = await waitForChat(world.guest, since, (message) => message.includes('关闭聊天过滤器'), '聊天过滤器关闭确认');
  assert.ok(line.message.includes('关闭聊天过滤器'), line.message);

  const rawText = 'before-censorword-' + marker('filteroff');
  since = world.guest.lastSeq;
  await world.operator.chat(rawText);
  line = await waitForChat(world.guest, since, (message) => message.includes(rawText), '关闭过滤后收到原始敏感词');
  assert.ok(line.message.includes(rawText), line.message);

  since = world.guest.lastSeq;
  await world.guest.command('trchat chatfilter on');
  line = await waitForChat(world.guest, since, (message) => message.includes('开启聊天过滤器'), '聊天过滤器开启确认');
  assert.ok(line.message.includes('开启聊天过滤器'), line.message);

  const onText = 'before-censorword-' + marker('filteron');
  const redacted = onText.replace('censorword', '*'.repeat('censorword'.length));
  since = world.guest.lastSeq;
  await world.operator.chat(onText);
  line = await waitForChat(world.guest, since, (message) => message.includes(redacted), '开启过滤后收到脱敏消息');
  assert.ok(line.message.includes(redacted), line.message);
});

test('花体 Unicode 敏感词被归一化后过滤', async () => {
  const fancy = '𝕔𝕖𝕟𝕤𝕠𝕣𝕨𝕠𝕣𝕕';
  const since = world.guest.lastSeq;
  await world.operator.chat(fancy);
  const line = await waitForChat(world.guest, since, (message) => message.includes('**********'), '访客收到花体敏感词脱敏消息');
  assert.ok(line.message.includes('**********'), line.message);
  assert.equal(line.message.includes(fancy), false, '花体敏感词不应原样送达');
});

test('重载频道配置后客户端仍在线且频道可用', async () => {
  await world.operator.command('trchat reload');
  const text = marker('reload');
  await world.operator.command('e2e-normal ' + text);
  const line = await waitForChat(world.guest, world.guest.lastSeq, (message) => message.includes(text), '重载后访客收到频道消息');
  assert.ok(line.message.includes(text), line.message);
  assert.ok((await world.operator.state()).player, '操作者仍在线');
  assert.ok((await world.guest.state()).player, '访客仍在线');
});

// #282：展示物品的悬停组件在混版本群组服里会让收件客户端断线（1.8 解析不了新格式）。
// 这里确认现代版本下功能正常、且两端客户端都不会被踢。
test('空手展示物品不踢人', async () => {
  // 测试服复用世界，先清空背包，确保真的空手
  await world.server.command('clear ' + OP_NAME);
  await sleep(500);
  const text = marker('itemair');
  const since = world.guest.lastSeq;
  await world.operator.chat('[i] ' + text);
  const line = await waitForChat(world.guest, since, (message) => message.includes(text), '空手展示消息送达');
  assert.ok(line.message.includes('Air'), line.message);
  assert.ok((await world.operator.state()).player, '发起者仍在线');
  assert.ok((await world.guest.state()).player, '接收者仍在线');
});

test('展示真实物品不踢人', async () => {
  await world.server.command('give ' + OP_NAME + ' minecraft:diamond_sword');
  await sleep(1000);
  const text = marker('itemheld');
  const since = world.guest.lastSeq;
  await world.operator.chat('[i] ' + text);
  const line = await waitForChat(world.guest, since, (message) => message.includes(text), '物品展示消息送达');
  assert.ok(line.message.toLowerCase().includes('diamond sword'), line.message);
  assert.ok((await world.operator.state()).player, '发起者仍在线');
  assert.ok((await world.guest.state()).player, '接收者仍在线');
});
