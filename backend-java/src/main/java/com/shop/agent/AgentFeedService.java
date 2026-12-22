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
            "SELECT p.*, c.name AS category_name, "
                    + "(SELECT COALESCE(SUM(sr.quantity), 0) FROM stock_reservation sr "
                    + "WHERE sr.product_id = p.id AND sr.status = 'ACTIVE') AS reserved_stock "
                    + "FROM product p JOIN category c ON c.id = p.category_id "
                    + "WHERE p.status = 'ON_SALE' "
                    + "ORDER BY p.published_at DESC, p.rowid DESC LIMIT ? OFFSET ?";

    private final Db db;
    private final ObjectMapper json;

    public AgentFeedService(Db db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    /** 分页读取在售商品。page 从 1 开始，size 由调用方保证在 1~100 之间。 */
    public Map<String, Object> feed(int page, int size, String baseUrl) {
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
                item.put("category", Jdbc.strOf(row, "category_name"));
                boolean custom = Jdbc.intOf(row, "is_custom") == 1;
                String description = Jdbc.strOf(row, "description");
                Map<String, Object> attr = new LinkedHashMap<>(attributes.getOrDefault(productId,
                        Collections.<String, Object>emptyMap()));
                if (custom) {
                    // FR-036：定制商品照常可发现，但明确标注需回 Web 端下单
                    String hint = "【定制商品】需回 Web 商城下单定制，智能体仅提供咨询。";
                    description = description == null || description.trim().isEmpty()
                            ? hint : description + "\n" + hint;
                    attr.put("custom", true);
                    attr.put("order_channel", "web");
                }
                item.put("description", description);
                item.put("images", absoluteUrls(
                        images.getOrDefault(productId, Collections.<String>emptyList()), baseUrl));
                item.put("attributes", attr);
                item.put("custom_order_only", custom);
                item.put("created_at", AgentTime.iso(Jdbc.strOf(row, "created_at")));
                item.put("updated_at", AgentTime.iso(Jdbc.strOf(row, "updated_at")));
                items.add(item);
            }

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("page", page);
            result.put("size", size);
            result.put("total", totalCount);
            result.put("products", items);
            return result;
        });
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

    /** 把站内相对图片地址补全为平台可访问的绝对 URL。 */
    private List<String> absoluteUrls(List<String> urls, String baseUrl) {
        List<String> result = new ArrayList<>();
        for (String url : urls) {
            if (url != null && url.startsWith("/")) {
                result.add(baseUrl + url);
            } else {
                result.add(url);
            }
        }
        return result;
    }
}
