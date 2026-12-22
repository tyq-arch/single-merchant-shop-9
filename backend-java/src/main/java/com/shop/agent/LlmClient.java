package com.shop.agent;

/**
 * 大模型调用抽象（阶段 4）。
 *
 * <p>本期只提供 DeepSeek/OpenAI 兼容实现 {@link DeepSeekLlmClient}；
 * 如需更换厂商，实现本接口并在装配处替换即可，{@link ChatService} 不感知具体模型。
 */
public interface LlmClient {

    /**
     * 发起一次单轮对话补全。
     *
     * @param systemPrompt 系统提示词（角色约束、商品资料、知识库片段）
     * @param userPrompt   用户问题与历史对话
     * @return 模型回答，非空
     */
    String complete(String systemPrompt, String userPrompt);
}
