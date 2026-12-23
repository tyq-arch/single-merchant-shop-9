package com.shop.web;

import com.shop.db.Db;
import com.shop.db.Jdbc;
import com.shop.services.AuthService;
import com.shop.services.KnowledgeService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 卖家后台：商家知识库管理（阶段 4 RAG 知识库）。
 *
 * <p>所有接口都要求卖家登录令牌；修改后智能体下一次检索立即生效
 * （检索按请求实时计算 TF-IDF 向量，不维护额外索引）。
 */
@RestController
@RequestMapping("/api/seller/knowledge")
public class SellerKnowledgeController {

    private final Db db;
    private final AuthService auth;
    private final KnowledgeService knowledge;

    public SellerKnowledgeController(Db db, AuthService auth, KnowledgeService knowledge) {
        this.db = db;
        this.auth = auth;
        this.knowledge = knowledge;
    }

    @GetMapping
    public Map<String, Object> list(
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "page_size", required = false) String pageSize,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        auth.requireSeller(authorization);
        int current = Validation.page(page);
        int size = Validation.pageSize(pageSize, 20, 100);
        return db.read(conn -> knowledge.list(conn, keyword, current, size));
    }

    @PostMapping
    public Map<String, Object> create(
            @RequestBody(required = false) Map<String, Object> body,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        Map<String, Object> seller = auth.requireSeller(authorization);
        return db.transaction(conn -> knowledge.create(conn, Jdbc.strOf(seller, "id"), body));
    }

    @PutMapping("/{id}")
    public Map<String, Object> update(
            @PathVariable String id,
            @RequestBody(required = false) Map<String, Object> body,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        Map<String, Object> seller = auth.requireSeller(authorization);
        return db.transaction(conn -> knowledge.update(conn, Jdbc.strOf(seller, "id"), id, body));
    }

    @DeleteMapping("/{id}")
    public Map<String, Object> delete(
            @PathVariable String id,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        Map<String, Object> seller = auth.requireSeller(authorization);
        return db.transaction(conn -> knowledge.delete(conn, Jdbc.strOf(seller, "id"), id));
    }
}
