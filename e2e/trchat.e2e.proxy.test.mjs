// 跨服主链路：Velocity 代理 + 两个 Paper 子服 + 三个客户端。
// 用例本体在 proxy-suite.mjs，Folia 混合服（trchat.e2e.folia.test.mjs）复用同一套断言。
import { TrChatProxyWorld } from './proxy-harness.mjs';
import { runProxySuite } from './proxy-suite.mjs';

runProxySuite(new TrChatProxyWorld());
