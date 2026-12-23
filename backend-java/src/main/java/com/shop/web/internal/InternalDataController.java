package com.shop.web.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shop.agent.AgentException;
import com.shop.db.Db;
import com.shop.db.Jdbc;
import com.shop.services.KnowledgeService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 商家智能体内部只读接口：商品详情 + 商家知识库。
 *
 * <p>只允许 TS 智能体服务通过 {@code X-Internal-Token} 调用，不对外暴露。
 */
@RestController
@RequestMapping("/internal/v1")
public class InternalDataController {

    private final Db db;
    private final ObjectMapper json;
    private final KnowledgeService knowledge;

    public InternalDataController(Db db, ObjectMapper json, KnowledgeService knowledge) {
        this.db = db;
        this.json = json;
        this.knowledge = knowledge;
    }

    /** 商品详情：在售商品 + 结构化属性 + 图片，字段口径与 feed 一致。 */
    @GetMapping("/products/{id}")
    public Map<String, Object> product(@PathVariable String id) {
        return db.read(conn -> {
            Map<String, Object> row = Jdbc.queryOne(conn,
                    "SELECT p.*, c.name AS category_name, "
                            + "(SELECT COALESCE(SUM(sr.quantity), 0) FROM stock_reservation sr "
                            + "WHERE sr.product_id = p.id AND sr.status = 'ACTIVE') AS reserved_stock "
                            + "FROM product p JOIN category c ON c.id = p.category_id "
                            + "WHERE p.id = ? AND p.status = 'ON_SALE'", id);
            if (row == null) {
                throw AgentException.notFound("PRODUCT_NOT_FOUND", "商品不存在或未上架");
            }

            int reserved = Jdbc.intOf(row, "reserved_stock");
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", Jdbc.strOf(row, "id"));
            item.put("name", Jdbc.strOf(row, "name"));
            item.put("price", Jdbc.intOf(row, "price_cents"));
            item.put("stock", Math.max(0, Jdbc.intOf(row, "stock") - reserved));
            item.put("category", Jdbc.strOf(row, "category_name"));
            item.put("description", Jdbc.strOf(row, "description"));
            item.put("is_custom", Jdbc.intOf(row, "is_custom") == 1);
            item.put("attributes", attributes(conn, id));
            item.put("images", images(conn, id));
            return item;
        });
    }

    /** 商家知识库：q 为空返回全部，否则按 TF-IDF 向量余弦 + 关键词加权排序，最多返回 limit 条。 */
    @GetMapping("/knowledge")
    public Map<String, Object> knowledge(@RequestParam(required = false) String q,
                                         @RequestParam(defaultValue = "8") int limit) {
        final int capped = Math.max(1, Math.min(limit, 20));
        return db.read(conn -> {
            List<Map<String, Object>> items = knowledge.retrieve(conn, q, capped);
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("items", items);
            return result;
        });
    }

    private Map<String, Object> attributes(java.sql.Connection conn, String productId) throws Exception {
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map<String, Object> row : Jdbc.query(conn,
                "SELECT attr_key, attr_value FROM product_attribute "
                        + "WHERE product_id = ? ORDER BY sort_order ASC, rowid ASC", productId)) {
            String raw = Jdbc.strOf(row, "attr_value");
            Object value = raw;
            try {
                value = json.readValue(raw, Object.class);
            } catch (Exception ignore) {
                // 非 JSON 时按原始字符串返回
            }
            result.put(Jdbc.strOf(row, "attr_key"), value);
        }
        return result;
    }

    private List<String> images(java.sql.Connection conn, String productId) throws Exception {
        List<String> result = new ArrayList<>();
        for (Map<String, Object> row : Jdbc.query(conn,
                "SELECT url FROM product_image WHERE product_id = ? "
                        + "ORDER BY sort_order ASC, rowid ASC", productId)) {
            result.add(Jdbc.strOf(row, "url"));
        }
        return result;
    }
}
