import { config } from "./config";
import { createServer } from "./server";
import { MemorySessionStore } from "./session";

const sessions = new MemorySessionStore();
const app = createServer(sessions);

app.listen({ port: config.port, host: config.host }).then(() => {
  app.log.info(
    { model: config.llmModel, host: config.host, port: config.port },
    "商家智能体服务已启动",
  );
});
