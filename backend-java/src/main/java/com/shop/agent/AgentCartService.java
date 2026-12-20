package com.shop.agent;

import java.sql.Connection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;

import com.shop.config.AppConfig;
import com.shop.db.Db;
import com.shop.db.Jdbc;
import com.shop.util.Utils;

/**
 * ACP 阶段 2：智能体购物车（FR-014 ~ FR-020）。
 *
 * <p>购物车独立存储、不占用库存、无订单状态机；totals 仅为估算值，不含运费与优惠。
 *
 * <p>Web 购物车映射：请求中提供 {@code buyer.customer_id} 时，写入后会把明细同步到该客户的
 * Web 购物车（{@code cart_item}），实现「智能体加购、Web 端接手」的混合流程；
 * {@code import_web_cart=true} 则反向把客户现有 Web 购物车装入智能体购物车。
 */
@Service
public class AgentCartService {

    private static final int MAX_LINES = 50;
    private static final int MAX_QUANTITY = 99;
    private static final String STATUS_OPEN = "open";
    private static final String STATUS_CANCELLED = "cancelled";

    private final Db db;
    private final AppConfig config;

    public AgentCartService(Db db, AppConfig config) {
        this.db = db;
        this.config = config;
    }

    // --------------------------- 写操作 ---------------------------

    public Map<String, Object> create(String agentId, Map<String, Object> body, String baseUrl) {
        Buyer buyer = parseBuyer(body == null ? null : body.get("buyer"));
        boolean importWeb = boolValue(body == null ? null : body.get("import_web_cart"), "import_web_cart");
        boolean syncWeb = boolValue(body == null ? null : body.get("sync_web_cart"), "sync_web_cart", true);

        return db.transaction(conn -> {
            if (buyer.customerId != null) {
                requireCustomer(conn, buyer.customerId);
            }
            List<ItemInput> items;
            if (importWeb) {
                if (buyer.customerId == null) {
                    throw AgentException.invalidParams(
                            "import_web_cart=true 时必须提供 buyer.customer_id", "buyer.customer_id");
                }
                items = webCartItems(conn, buyer.customerId);
                if (items.isEmpty()) {
                    throw AgentException.invalidParams("该客户的 Web 购物车为空，无法接手", "import_web_cart");
                }
            } else {
                items = parseItems(body == null ? null : body.get("line_items"));
            }
            requireOnSale(conn, items);

            String id = "cart_" + Utils.newId();
            String now = Utils.nowIso();
            Jdbc.update(conn,
                    "INSERT INTO agent_cart (id, agent_id, buyer_id, buyer_name, buyer_email, buyer_phone, "
                            + "buyer_customer_id, status, currency, created_at, updated_at, expires_at) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    id, agentId, buyer.id, buyer.name, buyer.email, buyer.phone, buyer.customerId,
                    STATUS_OPEN, "CNY", now, now,
                    AgentTime.db(Utils.now().plusSeconds(config.getAgentCartTtlSeconds())));
            insertItems(conn, id, items, now);

            boolean synced = false;
            if (buyer.customerId != null && syncWeb) {
                mirrorToWebCart(conn, buyer.customerId, items, now);
                synced = true;
            }
            return finish(conn, loadCart(conn, agentId, id), synced, importWeb, baseUrl);
        });
    }

    public Map<String, Object> replace(String agentId, String cartId, Map<String, Object> body,
                                       String baseUrl) {
        boolean importWeb = boolValue(body == null ? null : body.get("import_web_cart"), "import_web_cart");
        boolean syncWeb = boolValue(body == null ? null : body.get("sync_web_cart"), "sync_web_cart", true);

        return db.transaction(conn -> {
            Map<String, Object> cart = loadCart(conn, agentId, cartId);
            String customerId = Jdbc.strOf(cart, "buyer_customer_id");

            List<ItemInput> items;
            if (importWeb) {
                if (customerId == null) {
                    throw AgentException.invalidParams(
                            "该购物车未绑定客户，无法接手 Web 购物车", "import_web_cart");
                }
                items = webCartItems(conn, customerId);
                if (items.isEmpty()) {
                    throw AgentException.invalidParams("该客户的 Web 购物车为空，无法接手", "import_web_cart");
                }
            } else {
                items = parseItems(body == null ? null : body.get("line_items"));
            }
            requireOnSale(conn, items);

            String now = Utils.nowIso();
            Jdbc.update(conn, "DELETE FROM agent_cart_item WHERE cart_id = ?", cartId);
            insertItems(conn, cartId, items, now);
            Jdbc.update(conn, "UPDATE agent_cart SET updated_at = ? WHERE id = ?", now, cartId);

            boolean synced = false;
            if (customerId != null && syncWeb) {
                mirrorToWebCart(conn, customerId, items, now);
                synced = true;
            }
            return finish(conn, loadCart(conn, agentId, cartId), synced, importWeb, baseUrl);
        });
    }

    public Map<String, Object> cancel(String agentId, String cartId, String baseUrl) {
        return db.transaction(conn -> {
            Map<String, Object> cart = loadCart(conn, agentId, cartId);
            // 协议要求返回「取消前的最终购物车状态」；取消后再访问该 id 返回 404。
            Map<String, Object> result = finish(conn, cart, false, null, baseUrl);
            String now = Utils.nowIso();
            Jdbc.update(conn, "UPDATE agent_cart SET status = ?, updated_at = ? WHERE id = ?",
                    STATUS_CANCELLED, now, cartId);
            return result;
        });
    }

    // --------------------------- 读操作 ---------------------------

    public Map<String, Object> get(String agentId, String cartId, String baseUrl) {
        return db.read(conn -> view(conn, loadCart(conn, agentId, cartId), baseUrl));
    }

    private Map<String, Object> loadCart(Connection conn, String agentId, String cartId) throws Exception {
        Map<String, Object> cart = Jdbc.queryOne(conn,
                "SELECT * FROM agent_cart WHERE id = ? AND agent_id = ?", cartId, agentId);
        if (cart == null) {
            throw AgentException.notFound("CART_NOT_FOUND", "购物车不存在");
        }
        if (AgentTime.isExpired(Jdbc.strOf(cart, "expires_at"), Utils.nowIso())) {
            throw AgentException.notFound("CART_NOT_FOUND", "购物车已过期");
        }
        if (STATUS_CANCELLED.equals(Jdbc.strOf(cart, "status"))) {
            throw AgentException.notFound("CART_NOT_FOUND", "购物车已取消");
        }
        return cart;
    }

    private Map<String, Object> finish(Connection conn, Map<String, Object> cart,
                                       boolean synced, Boolean imported, String baseUrl) throws Exception {
        Map<String, Object> result = view(conn, cart, baseUrl);
        Object webCart = result.get("web_cart");
        if (webCart instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> detail = (Map<String, Object>) webCart;
            detail.put("synced", synced);
            if (imported != null) {
                detail.put("imported", imported);
            }
        }
        return result;
    }

    private Map<String, Object> view(Connection conn, Map<String, Object> cart, String baseUrl)
            throws Exception {
        String cartId = Jdbc.strOf(cart, "id");
        List<Map<String, Object>> rows = Jdbc.query(conn,
                "SELECT i.*, p.name AS product_name, p.price_cents AS current_price, p.status AS product_status "
                        + "FROM agent_cart_item i LEFT JOIN product p ON p.id = i.product_id "
                        + "WHERE i.cart_id = ? ORDER BY i.rowid ASC", cartId);

        List<Map<String, Object>> lineItems = new ArrayList<>();
        int subtotal = 0;
        for (Map<String, Object> row : rows) {
            String productId = Jdbc.strOf(row, "product_id");
            int quantity = Jdbc.intOf(row, "quantity");
            Integer current = Jdbc.integerOrNull(row, "current_price");
            int unitPrice = current == null ? Jdbc.intOf(row, "unit_price_cents") : current;
            int lineTotal = unitPrice * quantity;
            subtotal += lineTotal;

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", productId);
            item.put("name", Jdbc.strOf(row, "product_name"));
            item.put("unit_amount", unitPrice);

            Map<String, Object> lineTotalEntry = new LinkedHashMap<>();
            lineTotalEntry.put("type", "subtotal");
            lineTotalEntry.put("amount", lineTotal);

            Map<String, Object> line = new LinkedHashMap<>();
            line.put("id", Jdbc.strOf(row, "id"));
            line.put("item", item);
            line.put("quantity", quantity);
            line.put("totals", Arrays.asList(lineTotalEntry));
            line.put("available_stock", available(conn, productId));
            String imageUrl = primaryImage(conn, productId);
            if (imageUrl != null && imageUrl.startsWith("/")) {
                imageUrl = baseUrl + imageUrl;
            }
            line.put("image_url", imageUrl);
            line.put("product_status", Jdbc.strOf(row, "product_status"));
            lineItems.add(line);
        }

        Map<String, Object> subtotalEntry = new LinkedHashMap<>();
        subtotalEntry.put("type", "subtotal");
        subtotalEntry.put("amount", subtotal);
        Map<String, Object> totalEntry = new LinkedHashMap<>();
        totalEntry.put("type", "total");
        totalEntry.put("amount", subtotal);

        String buyerId = Jdbc.strOf(cart, "buyer_id");
        String buyerName = Jdbc.strOf(cart, "buyer_name");
        String email = Jdbc.strOf(cart, "buyer_email");
        String buyerPhone = Jdbc.strOf(cart, "buyer_phone");
        String customerId = Jdbc.strOf(cart, "buyer_customer_id");
        Map<String, Object> buyer = null;
        if (buyerId != null || buyerName != null || email != null || buyerPhone != null || customerId != null) {
            buyer = new LinkedHashMap<>();
            buyer.put("id", buyerId);
            buyer.put("name", buyerName);
            buyer.put("email", email);
            buyer.put("phone", buyerPhone);
            buyer.put("customer_id", customerId);
        }

        Map<String, Object> webCart = null;
        if (customerId != null) {
            webCart = new LinkedHashMap<>();
            webCart.put("customer_id", customerId);
            webCart.put("item_count", webCartItemCount(conn, customerId));
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", cartId);
        result.put("line_items", lineItems);
        if (buyer != null) {
            result.put("buyer", buyer);
        }
        result.put("currency", "CNY");
        result.put("totals", Arrays.asList(subtotalEntry, totalEntry));
        result.put("continue_url", baseUrl + "/cart?agent_cart=" + cartId);
        result.put("expires_at", AgentTime.iso(Jdbc.strOf(cart, "expires_at")));
        result.put("created_at", AgentTime.iso(Jdbc.strOf(cart, "created_at")));
        result.put("updated_at", AgentTime.iso(Jdbc.strOf(cart, "updated_at")));
        if (webCart != null) {
            result.put("web_cart", webCart);
        }
        return result;
    }

    private int available(Connection conn, String productId) throws Exception {
        Long reserved = Jdbc.scalarLong(conn,
                "SELECT COALESCE(SUM(quantity), 0) AS c FROM stock_reservation "
                        + "WHERE product_id = ? AND status = 'ACTIVE'", productId);
        Map<String, Object> product = Jdbc.queryOne(conn, "SELECT stock FROM product WHERE id = ?", productId);
        int stock = product == null ? 0 : Jdbc.intOf(product, "stock");
        int used = reserved == null ? 0 : reserved.intValue();
        return Math.max(0, stock - used);
    }

    private String primaryImage(Connection conn, String productId) throws Exception {
        Map<String, Object> row = Jdbc.queryOne(conn,
                "SELECT url FROM product_image WHERE product_id = ? ORDER BY sort_order ASC LIMIT 1", productId);
        return row == null ? null : Jdbc.strOf(row, "url");
    }

    // --------------------------- Web 购物车映射 ---------------------------

    private void requireCustomer(Connection conn, String customerId) throws Exception {
        Map<String, Object> customer = Jdbc.queryOne(conn,
                "SELECT id FROM customer WHERE id = ?", customerId);
        if (customer == null) {
            throw AgentException.invalidParams("buyer.customer_id 对应的客户不存在", "buyer.customer_id");
        }
    }

    /** 读取客户现有 Web 购物车（仅可售商品），用于智能体接手。 */
    private List<ItemInput> webCartItems(Connection conn, String customerId) throws Exception {
        List<Map<String, Object>> rows = Jdbc.query(conn,
                "SELECT ci.product_id, ci.quantity FROM cart_item ci JOIN product p ON p.id = ci.product_id "
                        + "WHERE ci.customer_id = ? AND p.status = 'ON_SALE' ORDER BY ci.rowid ASC", customerId);
        List<ItemInput> items = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            String productId = Jdbc.strOf(row, "product_id");
            int quantity = Jdbc.intOf(row, "quantity");
            items.add(new ItemInput(productId, Math.min(quantity, MAX_QUANTITY)));
        }
        return items;
    }

    /** 把智能体购物车明细覆盖写入客户 Web 购物车，实现「智能体加购、Web 端接手」。 */
    private void mirrorToWebCart(Connection conn, String customerId, List<ItemInput> items, String now)
            throws Exception {
        Jdbc.update(conn, "DELETE FROM cart_item WHERE customer_id = ?", customerId);
        for (ItemInput item : items) {
            Jdbc.update(conn,
                    "INSERT INTO cart_item (id, customer_id, product_id, quantity, created_at, updated_at) "
                            + "VALUES (?, ?, ?, ?, ?, ?)",
                    Utils.newId(), customerId, item.productId, item.quantity, now, now);
        }
    }

    private int webCartItemCount(Connection conn, String customerId) throws Exception {
        Long count = Jdbc.scalarLong(conn,
                "SELECT COUNT(*) AS c FROM cart_item WHERE customer_id = ?", customerId);
        return count == null ? 0 : count.intValue();
    }

    // --------------------------- 入参校验 ---------------------------

    private void requireOnSale(Connection conn, List<ItemInput> items) throws Exception {
        for (ItemInput item : items) {
            Map<String, Object> product = Jdbc.queryOne(conn,
                    "SELECT id, status FROM product WHERE id = ?", item.productId);
            if (product == null) {
                throw AgentException.notFound("PRODUCT_NOT_FOUND", "商品不存在：" + item.productId);
            }
            if (!"ON_SALE".equals(Jdbc.strOf(product, "status"))) {
                throw AgentException.invalidParams("商品已下架，无法加入购物车：" + item.productId, "line_items");
            }
        }
    }

    private void insertItems(Connection conn, String cartId, List<ItemInput> items, String now)
            throws Exception {
        for (ItemInput item : items) {
            Map<String, Object> product = Jdbc.queryOne(conn,
                    "SELECT price_cents FROM product WHERE id = ?", item.productId);
            int price = product == null ? 0 : Jdbc.intOf(product, "price_cents");
            Jdbc.update(conn,
                    "INSERT INTO agent_cart_item (id, cart_id, product_id, quantity, unit_price_cents, "
                            + "created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?)",
                    Utils.newId(), cartId, item.productId, item.quantity, price, now, now);
        }
    }

    private List<ItemInput> parseItems(Object raw) {
        if (!(raw instanceof List) || ((List<?>) raw).isEmpty()) {
            throw AgentException.invalidParams("line_items 必须是非空数组", "line_items");
        }
        List<?> list = (List<?>) raw;
        if (list.size() > MAX_LINES) {
            throw AgentException.invalidParams("line_items 最多 " + MAX_LINES + " 条", "line_items");
        }
        List<ItemInput> items = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (Object element : list) {
            if (!(element instanceof Map)) {
                throw AgentException.invalidParams("line_items 的每一项必须是对象", "line_items");
            }
            Map<?, ?> line = (Map<?, ?>) element;
            Object idValue = line.get("id");
            if (!(idValue instanceof String) || ((String) idValue).trim().isEmpty()) {
                throw AgentException.invalidParams("line_items[].id 不能为空", "line_items");
            }
            String productId = ((String) idValue).trim();
            Object quantityValue = line.get("quantity");
            if (!(quantityValue instanceof Number)) {
                throw AgentException.invalidParams("line_items[].quantity 必须是整数", "line_items");
            }
            int quantity = ((Number) quantityValue).intValue();
            if (quantity < 1 || quantity > MAX_QUANTITY) {
                throw AgentException.invalidParams(
                        "line_items[].quantity 取值范围为 1~" + MAX_QUANTITY, "line_items");
            }
            if (!seen.add(productId)) {
                throw AgentException.invalidParams("line_items 中存在重复商品：" + productId, "line_items");
            }
            items.add(new ItemInput(productId, quantity));
        }
        return items;
    }

    private Buyer parseBuyer(Object raw) {
        if (raw == null) {
            return new Buyer(null, null, null, null, null);
        }
        if (!(raw instanceof Map)) {
            throw AgentException.invalidParams("buyer 必须是对象", "buyer");
        }
        Map<?, ?> map = (Map<?, ?>) raw;
        String id = optString(map, "id", "buyer.id");
        String name = optString(map, "name", "buyer.name");
        String email = optEmail(map);
        String phone = optString(map, "phone", "buyer.phone");
        String customerId = optString(map, "customer_id", "buyer.customer_id");
        if (customerId != null && customerId.isEmpty()) {
            throw AgentException.invalidParams("buyer.customer_id 必须是非空字符串", "buyer.customer_id");
        }
        return new Buyer(id, name, email, phone, customerId);
    }

    private String optEmail(Map<?, ?> map) {
        Object emailValue = map.get("email");
        if (emailValue == null) {
            return null;
        }
        if (!(emailValue instanceof String)) {
            throw AgentException.invalidParams("buyer.email 必须是字符串", "buyer.email");
        }
        String value = ((String) emailValue).trim();
        if (value.isEmpty()) {
            return null;
        }
        if (value.length() > 254 || !value.contains("@")) {
            throw AgentException.invalidParams("buyer.email 格式不正确", "buyer.email");
        }
        return value;
    }

    private String optString(Map<?, ?> map, String key, String param) {
        Object value = map.get(key);
        if (value == null) {
            return null;
        }
        if (!(value instanceof String)) {
            throw AgentException.invalidParams(param + " 必须是字符串", param);
        }
        String text = ((String) value).trim();
        return text.isEmpty() ? null : text;
    }

    private boolean boolValue(Object raw, String param) {
        return boolValue(raw, param, false);
    }

    private boolean boolValue(Object raw, String param, boolean fallback) {
        if (raw == null) {
            return fallback;
        }
        if (!(raw instanceof Boolean)) {
            throw AgentException.invalidParams(param + " 必须是布尔值", param);
        }
        return (Boolean) raw;
    }

    private static final class ItemInput {

        private final String productId;
        private final int quantity;

        private ItemInput(String productId, int quantity) {
            this.productId = productId;
            this.quantity = quantity;
        }
    }

    private static final class Buyer {

        private final String id;
        private final String name;
        private final String email;
        private final String phone;
        private final String customerId;

        private Buyer(String id, String name, String email, String phone, String customerId) {
            this.id = id;
            this.name = name;
            this.email = email;
            this.phone = phone;
            this.customerId = customerId;
        }
    }
}