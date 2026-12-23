import { randomUUID } from "node:crypto";
import { complete, getModel, type Context } from "@mariozechner/pi-ai";
import { compactHistory } from "./compact";
import { config } from "./config";
import { getProduct, searchKnowledge } from "./mall";
import { buildCitations, buildSystemPrompt, type Citation } from "./prompt";
import type { MemorySessionStore } from "./session";

export type ChatRequest = {
  v?: number;
  request_id?: string;
  trace_id?: string;
  session_id?: string;
  message: string;
  context?: {
    product_id?: string;
    history?: unknown[];
  };
};

export type ChatResponse = {
  v: 1;
  request_id?: string;
  trace_id?: string;
  session_id: string;
  answer: string;
  citations: Citation[];
  usage?: {
    prompt_tokens: number;
    completion_tokens: number;
  };
};

const model = getModel("deepseek", "deepseek-v4-flash");

/** 请求未带内存会话时（例如 TS 重启），用 Java 透传/落库的历史恢复多轮上下文。 */
function formatInputHistory(raw: unknown): string {
  if (!Array.isArray(raw)) {
    return "";
  }
  const lines: string[] = [];
  for (const item of raw.slice(-20)) {
    if (!item || typeof item !== "object") {
      continue;
    }
    const record = item as { role?: unknown; content?: unknown };
    if (typeof record.content !== "string" || !record.content.trim()) {
      continue;
    }
    const label = record.role === "assistant" ? "商家" : "顾客";
    lines.push(`${label}：${record.content.trim().slice(0, 2000)}`);
  }
  return lines.join("\n");
}

export async function answerChat(
  input: ChatRequest,
  sessions: MemorySessionStore,
): Promise<ChatResponse> {
  const sessionId = input.session_id?.trim() || `sess_${randomUUID()}`;
  const state = sessions.get(sessionId);
  const history = state.messages;
  const inputHistory = history.length === 0 ? formatInputHistory(input.context?.history) : "";
  const summary = [state.summary, inputHistory].filter((part) => part.trim()).join("\n");

  const product = input.context?.product_id
    ? await getProduct(input.context.product_id)
    : null;
  const knowledge = await searchKnowledge(input.message);

  const userMessage = {
    role: "user" as const,
    content: input.message,
    timestamp: Date.now(),
  };

  const context: Context = {
    systemPrompt: buildSystemPrompt(product, knowledge, summary),
    messages: [...history, userMessage],
  };

  const message = await complete(model, context, {
    apiKey: config.llmApiKey,
    maxTokens: 800,
    timeoutMs: 30_000,
  });

  if (message.stopReason === "error" || message.stopReason === "aborted") {
    throw new Error(message.errorMessage || "大模型调用失败");
  }

  const answer = message.content
    .filter((item) => item.type === "text")
    .map((item) => item.text)
    .join("")
    .trim();

  if (!answer) {
    throw new Error("大模型返回了空回答");
  }

  // 写入前压缩：超过阈值就把较早对话摘要掉，只保留最近窗口
  const nextState = await compactHistory({
    summary: state.summary,
    messages: [...state.messages, userMessage, message],
  });
  sessions.set(sessionId, nextState);

  return {
    v: 1,
    request_id: input.request_id,
    trace_id: input.trace_id,
    session_id: sessionId,
    answer,
    citations: buildCitations(product, knowledge),
    usage: {
      prompt_tokens: message.usage.input,
      completion_tokens: message.usage.output,
    },
  };
}
