package com.shop.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shop.db.Db;
import com.shop.db.Jdbc;
import org.springframework.stereotype.Service;

import java.sql.Connection;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * ACP 阶段 1：商品 feed（FR-009 ~ FR-013）。
 *
 * <p>只返回在售商品，直接实时读取商城的商品、库存与图片数据；每个商品天然是一个 SKU，
 * 商品 id 同时作为 {@code id} 与 {@code sku}。价格统一为整数「分」，时间为 ISO 8601 UTC。
 */
@Service
public class AgentFeedService {

    public static final int MAX_PAGE_SIZE = 100;

    private static final String SELECT_PRODUCTS =
            "SELECT p.*, c.name AS category_name, c.parent_id AS parent_category_id, "
                    + "pc.name AS parent_category_name, "
                    + "(SELECT COALESCE(SUM(sr.quantity), 0) FROM stock_reservation sr "
                    + "WHERE sr.product_id = p.id AND sr.status = 'ACTIVE') AS reserved_stock "
                    + "FROM product p JOIN category c ON c.id = p.category_id "
                    + "LEFT JOIN category pc ON pc.id = c.parent_id "
                    + "WHERE p.status = 'ON_SALE' "
                    + "ORDER BY p.published_at DESC, p.rowid DESC LIMIT ? OFFSET ?";

    private final Db db;
    private final ObjectMapper json;

    public AgentFeedService(Db db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    /** 分页读取在售商品。page 从 1 开始，size 由调用方保证在 1~100 之间。 */
    public Map<String, Object> feed(int page, int size) {
        return db.read(conn -> {
            Long total = Jdbc.scalarLong(conn,
                    "SELECT COUNT(*) AS c FROM product p WHERE p.status = 'ON_SALE'");
            long totalCount = total == null ? 0L : total;
            long offset = (long) (page - 1) * size;
            List<Map<String, Object>> rows = Jdbc.query(conn, SELECT_PRODUCTS, size, offset);

            List<String> productIds = new ArrayList<>();
            for (Map<String, Object> row : rows) {
                productIds.add(Jdbc.strOf(row, "id"));
            }
            Map<String, List<String>> images = images(conn, productIds);
            Map<String, Map<String, Object>> attributes = attributes(conn, productIds);

            List<Map<String, Object>> items = new ArrayList<>();
            for (Map<String, Object> row : rows) {
                String productId = Jdbc.strOf(row, "id");
                int reserved = Jdbc.intOf(row, "reserved_stock");
                int available = Math.max(0, Jdbc.intOf(row, "stock") - reserved);

                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", productId);
                item.put("sku", productId);
                item.put("name", Jdbc.strOf(row, "name"));
                item.put("price", Jdbc.intOf(row, "price_cents"));
                item.put("stock", available);
                item.put("category", category(row));
                item.put("description", Jdbc.strOf(row, "description"));
                item.put("images", images.getOrDefault(productId, Collections.<String>emptyList()));
                item.put("attributes", attributes.getOrDefault(productId,
                        Collections.<String, Object>emptyMap()));
                item.put("created_at", AgentTime.iso(Jdbc.strOf(row, "created_at")));
                item.put("updated_at", AgentTime.iso(Jdbc.strOf(row, "updated_at")));
                items.add(item);
            }

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("object", "list");
            result.put("items", items);
            result.put("page", page);
            result.put("size", size);
            result.put("total", totalCount);
            result.put("has_more", (long) page * size < totalCount);
            return result;
        });
    }

    /** 类别信息：商品挂在二级类别下，同时给出父类别便于智能体归类。 */
    private Map<String, Object> category(Map<String, Object> row) {
        String name = Jdbc.strOf(row, "category_name");
        String parentName = Jdbc.strOf(row, "parent_category_name");
        Map<String, Object> category = new LinkedHashMap<>();
        category.put("id", Jdbc.strOf(row, "category_id"));
        category.put("name", name);
        category.put("parent_id", Jdbc.strOf(row, "parent_category_id"));
        category.put("parent_name", parentName);
        category.put("path", parentName == null ? name : parentName + " / " + name);
        return category;
    }

    /** 批量读取商品图片，保持上架时的排序。 */
    private Map<String, List<String>> images(Connection conn, List<String> productIds) throws Exception {
        Map<String, List<String>> result = new LinkedHashMap<>();
        if (productIds.isEmpty()) {
            return result;
        }
        List<Map<String, Object>> rows = Jdbc.query(conn,
                "SELECT product_id, url FROM product_image WHERE product_id IN ("
                        + placeholders(productIds.size()) + ") "
                        + "ORDER BY product_id ASC, sort_order ASC, rowid ASC",
                productIds.toArray());
        for (Map<String, Object> row : rows) {
            result.computeIfAbsent(Jdbc.strOf(row, "product_id"), key -> new ArrayList<>())
                    .add(Jdbc.strOf(row, "url"));
        }
        return result;
    }

    /** 批量读取结构化属性；attr_value 为 JSON，解析失败时按原始字符串返回。 */
    private Map<String, Map<String, Object>> attributes(Connection conn, List<String> productIds)
            throws Exception {
        Map<String, Map<String, Object>> result = new LinkedHashMap<>();
        if (productIds.isEmpty()) {
            return result;
        }
        List<Map<String, Object>> rows = Jdbc.query(conn,
                "SELECT product_id, attr_key, attr_value FROM product_attribute WHERE product_id IN ("
                        + placeholders(productIds.size()) + ") "
                        + "ORDER BY product_id ASC, sort_order ASC, rowid ASC",
                productIds.toArray());
        for (Map<String, Object> row : rows) {
            Map<String, Object> target = result.computeIfAbsent(
                    Jdbc.strOf(row, "product_id"), key -> new LinkedHashMap<>());
            target.put(Jdbc.strOf(row, "attr_key"), parseAttributeValue(Jdbc.strOf(row, "attr_value")));
        }
        return result;
    }

    private Object parseAttributeValue(String raw) {
        if (raw == null || raw.isEmpty()) {
            return raw;
        }
        try {
            return json.readValue(raw, Object.class);
        } catch (Exception e) {
            return raw;
        }
    }

    private String placeholders(int count) {
        return String.join(",", Collections.nCopies(count, "?"));
    }
}
