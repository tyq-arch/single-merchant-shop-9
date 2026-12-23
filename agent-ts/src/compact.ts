import { complete, getModel, type Context, type Message } from "@mariozechner/pi-ai";
import { config } from "./config";
import type { SessionState } from "./session";

/** 超过这个条数就触发压缩。 */
const TRIGGER_MESSAGES = 20;
/** 压缩后原样保留的最近消息条数（约 5 轮）。 */
const KEEP_RECENT = 10;
/** 摘要最大字符数。 */
const MAX_SUMMARY_CHARS = 600;
/** 送给摘要模型的历史正文上限，避免摘要请求本身超长。 */
const MAX_SUMMARY_INPUT_CHARS = 6000;

const model = getModel("deepseek", "deepseek-v4-flash");

export type Summarizer = (previousSummary: string, older: Message[]) => Promise<string>;

/**
 * 把较早的对话压成摘要，保留最近 KEEP_RECENT 条原文。
 *
 * 摘要失败时退回「只保留最近窗口」，不阻断主流程。
 */
export async function compactHistory(
  state: SessionState,
  summarize: Summarizer = summarizeHistory,
): Promise<SessionState> {
  if (state.messages.length <= TRIGGER_MESSAGES) {
    return state;
  }

  const cut = state.messages.length - KEEP_RECENT;
  const older = state.messages.slice(0, cut);
  const recent = state.messages.slice(cut);

  try {
    const summary = (await summarize(state.summary, older)).slice(0, MAX_SUMMARY_CHARS);
    return { summary, messages: recent };
  } catch (error) {
    console.warn("[compact] 摘要失败，退回截断：", (error as Error).message);
    return { summary: state.summary, messages: recent };
  }
}

/** 用 DeepSeek 生成摘要；只保留事实，不允许编造。 */
export async function summarizeHistory(
  previousSummary: string,
  older: Message[],
): Promise<string> {
  const transcript = older
    .map((message) => `${message.role}: ${messageText(message)}`)
    .join("\n")
    .slice(-MAX_SUMMARY_INPUT_CHARS);

  const context: Context = {
    systemPrompt:
      "你是对话摘要器。把历史对话压缩成不超过 200 字的中文摘要。"
      + "保留：用户关注点、商品 id、已确认的事实、未解决的问题。"
      + "不要编造，不要加入对话中没有的信息。只输出摘要正文。",
    messages: [
      {
        role: "user",
        content: `${previousSummary ? `已有摘要：\n${previousSummary}\n\n` : ""}新增对话：\n${transcript}`,
        timestamp: Date.now(),
      },
    ],
  };

  const message = await complete(model, context, {
    apiKey: config.llmApiKey,
    maxTokens: 300,
    timeoutMs: 20_000,
  });

  if (message.stopReason === "error" || message.stopReason === "aborted") {
    throw new Error(message.errorMessage || "摘要生成失败");
  }

  const summary = message.content
    .filter((item) => item.type === "text")
    .map((item) => item.text)
    .join("")
    .trim();

  if (!summary) {
    throw new Error("摘要模型返回空内容");
  }
  return summary;
}

function messageText(message: Message): string {
  if (typeof message.content === "string") {
    return message.content;
  }
  const parts: string[] = [];
  for (const item of message.content) {
    if (item.type === "text") {
      parts.push(item.text);
    }
  }
  return parts.join("");
}
