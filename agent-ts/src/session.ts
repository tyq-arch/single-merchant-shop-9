import type { Message } from "@mariozechner/pi-ai";

/**
 * 会话状态：
 * - summary：较早对话的压缩摘要（可为空）
 * - messages：最近窗口内原样保留的消息
 */
export type SessionState = {
  summary: string;
  messages: Message[];
};

/**
 * 最小会话存储：内存 Map。
 *
 * 压缩逻辑不放在这里，由 compact.ts 在写入前处理；
 * 阶段 4 先保证单实例可用，重启丢失历史可接受，后续可换 Redis。
 */
export class MemorySessionStore {
  private readonly sessions = new Map<string, SessionState>();

  get(sessionId: string): SessionState {
    return this.sessions.get(sessionId) ?? { summary: "", messages: [] };
  }

  set(sessionId: string, state: SessionState): void {
    this.sessions.set(sessionId, state);
  }
}
