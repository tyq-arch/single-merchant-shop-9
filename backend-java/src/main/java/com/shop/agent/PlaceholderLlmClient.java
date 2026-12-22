package com.shop.agent;

import org.springframework.stereotype.Component;

/**
 * 大模型客户端占位实现（阶段 4 框架期）。
 *
 * <p>本期不接入真实模型：调用一律返回 503 LLM_NOT_CONFIGURED，
 * 保证 chat 端点、鉴权、幂等、错误结构可以先联调。
 * 模型负责人新增实现 {@link LlmClient} 的 Bean（如 DeepSeek），
 * 同时移除本类的 {@code @Component}（或给新实现加 {@code @Primary}）即可，
 * {@link ChatService} 无需改动。
 */
@Component
public class PlaceholderLlmClient implements LlmClient {

    @Override
    public String complete(String systemPrompt, String userPrompt) {
        throw new AgentException(503, "LLM_NOT_CONFIGURED",
                "商家智能体的大模型尚未接入，请联系管理员或稍后再试", null);
    }
}
