import { loadEnvFile } from "node:process";

// 从 agent-ts/.env 读取配置；文件不存在时继续用进程环境变量
try {
  loadEnvFile();
} catch {
  // 没有 .env 时忽略，生产环境直接注入环境变量
}

function required(name: string): string {
  const value = process.env[name];
  if (!value || !value.trim()) {
    throw new Error(`缺少环境变量 ${name}`);
  }
  return value.trim();
}

export const config = {
  port: Number(process.env.PORT ?? "7001"),
  host: process.env.HOST ?? "127.0.0.1",
  javaBaseUrl: (process.env.SHOP_API_BASE ?? "http://127.0.0.1:8000").replace(/\/+$/, ""),
  internalToken: process.env.SHOP_INTERNAL_TOKEN ?? "dev-internal-token-change-me",
  llmApiKey: required("SHOP_LLM_API_KEY"),
  llmModel: process.env.SHOP_LLM_MODEL ?? "deepseek-v4-flash",
};
