package com.shop.agent;

import java.util.List;
import java.util.Map;

/**
 * RAG 知识库检索抽象（阶段 4，占位）。
 *
 * <p>本期返回空片段，由知识库负责人实现本接口后替换 {@link EmptyKnowledgeBase}。
 * 返回的每个字符串会作为「参考资料」拼进系统提示词，因此只需保证片段本身可读，
 * 不需要关心提示词格式。
 */
public interface KnowledgeBaseRetriever {

    /**
     * 根据问题与上下文检索知识片段。
     *
     * @param question 顾客问题
     * @param context  请求上下文（可能包含 product_id、history，未做业务校验）
     * @return 知识片段列表，允许为空
     */
    List<String> retrieve(String question, Map<String, Object> context);
}
