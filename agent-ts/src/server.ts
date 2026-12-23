import Fastify, { type FastifyInstance } from "fastify";
import { answerChat, type ChatRequest } from "./chat";
import { config } from "./config";
import type { MemorySessionStore } from "./session";

function errorBody(code: string, message: string) {
  return { type: "processing_error", code, message, param: null };
}

export function createServer(sessions: MemorySessionStore): FastifyInstance {
  const app = Fastify({ logger: true });

  // 内部接口只接受 Java 服务调用
  app.addHook("onRequest", async (request, reply) => {
    if (!request.url.startsWith("/internal/")) {
      return;
    }
    if (request.headers["x-internal-token"] !== config.internalToken) {
      return reply.code(401).send({
        type: "invalid_request",
        code: "UNAUTHORIZED",
        message: "内部接口鉴权失败",
        param: null,
      });
    }
  });

  app.get("/healthz", async () => ({ ok: true, service: "shop-agent-ts" }));

  app.post("/internal/v1/chat", async (request, reply) => {
    const body = request.body as ChatRequest | null;
    if (!body || typeof body.message !== "string" || !body.message.trim()) {
      return reply.code(400).send({
        type: "invalid_request",
        code: "INVALID_PARAMS",
        message: "message 不能为空",
        param: "message",
      });
    }
    if (body.message.length > 2000) {
      return reply.code(400).send({
        type: "invalid_request",
        code: "INVALID_PARAMS",
        message: "message 不能超过 2000 个字符",
        param: "message",
      });
    }

    try {
      return await answerChat(body, sessions);
    } catch (error) {
      request.log.error({ err: error }, "商家智能体处理失败");
      return reply.code(502).send(errorBody("LLM_UNAVAILABLE", "商家智能体暂不可用，请稍后再试"));
    }
  });

  return app;
}
