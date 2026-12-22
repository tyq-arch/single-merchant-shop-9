package com.shop.agent;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

/**
 * 知识库占位实现：当前不检索任何内容。
 *
 * <p>RAG 负责人接入时：新增一个实现 {@link KnowledgeBaseRetriever} 的 Bean，
 * 并移除本类的 {@code @Component}（或给新实现加 {@code @Primary}），
 * {@link ChatService} 无需改动。
 */
@Component
public class EmptyKnowledgeBase implements KnowledgeBaseRetriever {

    @Override
    public List<String> retrieve(String question, Map<String, Object> context) {
        return Collections.emptyList();
    }
}
