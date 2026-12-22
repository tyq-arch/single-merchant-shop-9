package com.shop.agent;

import java.sql.Connection;
import java.time.format.DateTimeFormatter;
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
import com.shop.enums.Enums;
import com.shop.security.SecurityService;
import com.shop.util.Utils;

/**
 * ACP 阶段 3：结算下单（FR-023 ~ FR-029）。
 *
 * <p>结算会话状态机：{@code in_progress → completed / canceled}，与业务层订单 7 态完全分层。
 *
 * <p>创建 / 更新会话不碰库存；complete 校验并直扣 {@code product.stock}（不产生占用记录），
 * 部分缺货整体失败（STOCK_NOT_ENOUGH，session 保持 in_progress 可复用）；成交价以 complete
 * 时商城当前权威价为准。
 *
 * <p>订单归属：complete 以 {@code buyer.phone} 为身份锚，已注册 → 归属既有账号；未注册 →
 * 自动建号（用户名=手机号、随机占位密码），订单进入「待支付」。
 */
@Service
public class AgentCheckoutService {

    private static final int MAX_LINES = 50;
    private static final int MAX_QUANTITY = 99;
    private static final DateTimeFormatter ORDER_DAY = DateTimeFormatter.ofPattern("yyyyMMdd");

    private final Db db;
    private final AppConfig config;
    private final SecurityService security;

    public AgentCheckoutService(Db db, AppConfig config, SecurityService security) {
        this.db = db;
        this.config = config;
        this.security = security;
    }

    // --------------------------- 写操作 ---------------------------

    /** 创建结算会话：buyer + line_items + currency（CNY），不碰库存。 */
    public Map<String, Object> create(String agentId, Map<String, Object> body, String baseUrl) {
        Buyer buyer = parseBuyer(body == null ? null : body.get("buyer"));
        String currency = parseCurrency(body == null ? null : body.get("currency"));
        List<ItemInput> items = parseItems(body == null ? null : body.get("line_items"));

        return db.transaction(conn -> {
            requireOnSale(conn, items);
            String id = "cs_" + Utils.newId();
            String now = Utils.nowIso();
            Jdbc.update(conn,
                    "INSERT INTO checkout_session (id, agent_id, buyer_id, buyer_name, buyer_email, buyer_phone, "
                            + "status, currency, created_at, updated_at, expires_at) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    id, agentId, buyer.id, buyer.name, buyer.email, buyer.phone,
                    Enums.CheckoutSessionStatus.IN_PROGRESS, currency, now, now,
                    AgentTime.db(Utils.now().plusSeconds(config.getAgentCartTtlSeconds())));
            insertItems(conn, id, items, now);
            return view(conn, loadSession(conn, agentId, id), baseUrl);
        });
    }

    /** 更新结算会话：改数量 / 增删商品（全量替换明细），不碰库存。 */
    public Map<String, Object> update(String agentId, String sessionId, Map<String, Object> body,
                                      String baseUrl) {
        List<ItemInput> items = parseItems(body == null ? null : body.get("line_items"));
        return db.transaction(conn -> {
            Map<String, Object> session = loadSession(conn, agentId, sessionId);
            if (Enums.CheckoutSessionStatus.TERMINAL.contains(Jdbc.strOf(session, "status"))) {
                throw AgentException.invalidParams("结算会话已处于终态，无法更新", "checkout_session");
            }
            requireOnSale(conn, items);
            String now = Utils.nowIso();
            Jdbc.update(conn, "DELETE FROM checkout_session_item WHERE session_id = ?", sessionId);
            insertItems(conn, sessionId, items, now);
            Jdbc.update(conn, "UPDATE checkout_session SET updated_at = ? WHERE id = ?", now, sessionId);
            return view(conn, loadSession(conn, agentId, sessionId), baseUrl);
        });
    }

    /** 完成下单：校验并直扣库存、按手机号归属/自动建号、生成订单。 */
    public Map<String, Object> complete(String agentId, String sessionId, Map<String, Object> body,
                                        String baseUrl) {
        return db.transaction(conn -> {
            Map<String, Object> session = loadSession(conn, agentId, sessionId);
            String status = Jdbc.strOf(session, "status");
            if (Enums.CheckoutSessionStatus.COMPLETED.equals(status)) {
                // 幂等冲突：会话已完成，返回原订单对象
                throw AgentException.orderAlreadyExists("结算会话已完成，订单已生成",
                        orderObject(sessionId, Jdbc.strOf(session, "order_id"), baseUrl));
            }
            if (Enums.CheckoutSessionStatus.CANCELED.equals(status)) {
                throw AgentException.invalidParams("结算会话已取消，无法完成", "checkout_session");
            }

            Buyer buyer = mergeBuyer(session, body == null ? null : body.get("buyer"));
            String phone = normalizePhone(buyer.phone);
            if (phone == null) {
                throw AgentException.invalidParams(
                        "complete 必须提供合法的 buyer.phone（手机号）作为身份锚", "buyer.phone");
            }
            Shipping shipping = parseShipping(body == null ? null : body.get("shipping_address"));

            List<ItemInput> items = sessionItems(conn, sessionId);
            if (items.isEmpty()) {
                throw AgentException.invalidParams("结算会话没有明细，无法下单", "line_items");
            }

            // 库存整体校验：任一商品缺货即整体失败，不生成订单、不部分扣减（FR-027）
            List<String> shortages = new ArrayList<>();
            for (ItemInput item : items) {
                Map<String, Object> product = Jdbc.queryOne(conn,
                        "SELECT * FROM product WHERE id = ?", item.productId);
                if (product == null) {
                    throw AgentException.notFound("PRODUCT_NOT_FOUND", "商品不存在：" + item.productId);
                }
                if (!Enums.ProductStatus.ON_SALE.equals(Jdbc.strOf(product, "status"))) {
                    throw AgentException.invalidParams(
                            "商品已下架，无法下单：" + item.productId, "line_items");
                }
                int available = available(conn, item.productId);
                if (item.quantity > available) {
                    shortages.add(Jdbc.strOf(product, "name") + "（需 " + item.quantity
                            + " 件，可售 " + available + " 件）");
                }
            }
            if (!shortages.isEmpty()) {
                throw AgentException.stockNotEnough(
                        "库存不足：" + String.join("；", shortages), "$.line_items[0].quantity");
            }

            // 身份锚：已注册归属既有账号，未注册自动建号
            String customerId = resolveCustomerByPhone(conn, phone);

            // 生成订单 + 直扣库存（成交价 = 商城当前权威价）
            String now = Utils.nowIso();
            String orderId = Utils.newId();
            String orderNo = nextOrderNo(conn);
            int totalCents = 0;
            for (ItemInput item : items) {
                Map<String, Object> product = Jdbc.queryOne(conn,
                        "SELECT * FROM product WHERE id = ?", item.productId);
                int priceCents = Jdbc.intOf(product, "price_cents");
                totalCents += priceCents * item.quantity;
                Jdbc.update(conn, "UPDATE product SET stock = stock - ?, updated_at = ? WHERE id = ?",
                        item.quantity, now, item.productId);
                refreshStockStatus(conn, item.productId);
            }

            Jdbc.update(conn,
                    "INSERT INTO shop_order (id, order_no, customer_id, status, total_cents, receiver_name, "
                            + "receiver_phone, receiver_province, receiver_city, receiver_district, "
                            + "receiver_detail, receiver_postal_code, direct_deducted, created_at, updated_at) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    orderId, orderNo, customerId, Enums.OrderStatus.PENDING_PAYMENT, totalCents,
                    shipping == null ? null : shipping.recipient,
                    shipping == null ? null : shipping.phone,
                    null, null, null,
                    shipping == null ? null : shipping.address,
                    null, 1, now, now);

            for (ItemInput item : items) {
                Map<String, Object> product = Jdbc.queryOne(conn,
                        "SELECT * FROM product WHERE id = ?", item.productId);
                int priceCents = Jdbc.intOf(product, "price_cents");
                Jdbc.update(conn,
                        "INSERT INTO order_item (id, order_id, product_id, product_name, price_cents, "
                                + "quantity, subtotal_cents) VALUES (?, ?, ?, ?, ?, ?, ?)",
                        Utils.newId(), orderId, item.productId, Jdbc.strOf(product, "name"),
                        priceCents, item.quantity, priceCents * item.quantity);
            }

            // 会话置 completed，固化 buyer 与收货地址快照
            Jdbc.update(conn,
                    "UPDATE checkout_session SET status = ?, order_id = ?, buyer_id = ?, buyer_name = ?, "
                            + "buyer_email = ?, buyer_phone = ?, shipping_recipient = ?, shipping_phone = ?, "
                            + "shipping_address = ?, updated_at = ? WHERE id = ?",
                    Enums.CheckoutSessionStatus.COMPLETED, orderId, buyer.id, buyer.name, buyer.email, phone,
                    shipping == null ? null : shipping.recipient,
                    shipping == null ? null : shipping.phone,
                    shipping == null ? null : shipping.address,
                    now, sessionId);

            return view(conn, loadSession(conn, agentId, sessionId), baseUrl);
        });
    }

    /** 取消结算会话：仅 in_progress 可取消；终态 → 405 SESSION_NOT_CANCELABLE。 */
    public Map<String, Object> cancel(String agentId, String sessionId, String baseUrl) {
        return db.transaction(conn -> {
            Map<String, Object> session = loadSession(conn, agentId, sessionId);
            if (Enums.CheckoutSessionStatus.TERMINAL.contains(Jdbc.strOf(session, "status"))) {
                throw AgentException.sessionNotCancelable("结算会话已处于终态，无法取消");
            }
            String now = Utils.nowIso();
            Jdbc.update(conn, "UPDATE checkout_session SET status = ?, updated_at = ? WHERE id = ?",
                    Enums.CheckoutSessionStatus.CANCELED, now, sessionId);
            return view(conn, loadSession(conn, agentId, sessionId), baseUrl);
        });
    }

    // --------------------------- 读操作 ---------------------------

    public Map<String, Object> get(String agentId, String sessionId, String baseUrl) {
        return db.read(conn -> view(conn, loadSession(conn, agentId, sessionId), baseUrl));
    }

    private Map<String, Object> loadSession(Connection conn, String agentId, String sessionId)
            throws Exception {
        Map<String, Object> session = Jdbc.queryOne(conn,
                "SELECT * FROM checkout_session WHERE id = ? AND agent_id = ?", sessionId, agentId);
        if (session == null) {
            throw AgentException.notFound("SESSION_NOT_FOUND", "结算会话不存在");
        }
        // 终态会话不设过期；in_progress 超时视为失效
        if (Enums.CheckoutSessionStatus.IN_PROGRESS.equals(Jdbc.strOf(session, "status"))
                && AgentTime.isExpired(Jdbc.strOf(session, "expires_at"), Utils.nowIso())) {
            throw AgentException.notFound("SESSION_NOT_FOUND", "结算会话已过期");
        }
        return session;
    }

    /** 序列化结算会话权威状态（line_items、totals、messages、links、shipping_address）。 */
    private Map<String, Object> view(Connection conn, Map<String, Object> session, String baseUrl)
            throws Exception {
        String sessionId = Jdbc.strOf(session, "id");
        String status = Jdbc.strOf(session, "status");
        List<Map<String, Object>> rows = Jdbc.query(conn,
                "SELECT i.*, p.name AS product_name, p.price_cents AS current_price, p.status AS product_status "
                        + "FROM checkout_session_item i LEFT JOIN product p ON p.id = i.product_id "
                        + "WHERE i.session_id = ? ORDER BY i.rowid ASC", sessionId);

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

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", sessionId);
        result.put("status", status);
        result.put("currency", Jdbc.strOf(session, "currency"));
        result.put("line_items", lineItems);
        result.put("totals", Arrays.asList(subtotalEntry, totalEntry));

        String buyerId = Jdbc.strOf(session, "buyer_id");
        String buyerName = Jdbc.strOf(session, "buyer_name");
        String email = Jdbc.strOf(session, "buyer_email");
        String buyerPhone = Jdbc.strOf(session, "buyer_phone");
        if (buyerId != null || buyerName != null || email != null || buyerPhone != null) {
            Map<String, Object> buyer = new LinkedHashMap<>();
            buyer.put("id", buyerId);
            buyer.put("name", buyerName);
            buyer.put("email", email);
            buyer.put("phone", buyerPhone);
            result.put("buyer", buyer);
        }

        String recipient = Jdbc.strOf(session, "shipping_recipient");
        String shippingPhone = Jdbc.strOf(session, "shipping_phone");
        String address = Jdbc.strOf(session, "shipping_address");
        if (recipient != null || shippingPhone != null || address != null) {
            Map<String, Object> shipping = new LinkedHashMap<>();
            shipping.put("recipient", recipient);
            shipping.put("phone", shippingPhone);
            shipping.put("address", address);
            result.put("shipping_address", shipping);
        }

        result.put("messages", messages(status));

        Map<String, Object> links = new LinkedHashMap<>();
        links.put("self", baseUrl + "/checkout_sessions/" + sessionId);
        links.put("complete", baseUrl + "/checkout_sessions/" + sessionId + "/complete");
        links.put("cancel", baseUrl + "/checkout_sessions/" + sessionId + "/cancel");
        links.put("web", baseUrl + "/my/orders");
        result.put("links", links);

        result.put("expires_at", AgentTime.iso(Jdbc.strOf(session, "expires_at")));
        result.put("created_at", AgentTime.iso(Jdbc.strOf(session, "created_at")));
        result.put("updated_at", AgentTime.iso(Jdbc.strOf(session, "updated_at")));

        if (Enums.CheckoutSessionStatus.COMPLETED.equals(status)) {
            String orderId = Jdbc.strOf(session, "order_id");
            if (orderId != null) {
                result.put("order", orderObject(sessionId, orderId, baseUrl));
            }
        }
        return result;
    }

    private List<Map<String, Object>> messages(String status) {
        List<Map<String, Object>> messages = new ArrayList<>();
        Map<String, Object> message = new LinkedHashMap<>();
        if (Enums.CheckoutSessionStatus.COMPLETED.equals(status)) {
            message.put("type", "notice");
            message.put("content", "订单已生成，请回 Web 端完成支付与物流跟踪");
        } else if (Enums.CheckoutSessionStatus.CANCELED.equals(status)) {
            message.put("type", "notice");
            message.put("content", "结算会话已取消");
        } else {
            message.put("type", "notice");
            message.put("content", "成交价以 complete 时商城当前权威价为准；请提供 buyer.phone 与可选 shipping_address");
        }
        messages.add(message);
        return messages;
    }

    private Map<String, Object> orderObject(String sessionId, String orderId, String baseUrl) {
        Map<String, Object> order = new LinkedHashMap<>();
        order.put("id", orderId);
        order.put("checkout_session_id", sessionId);
        // from=agent 供 Web 落地页识别智能体订单并给出核对提示
        order.put("permalink_url", baseUrl + "/my/orders/" + orderId + "?from=agent");
        return order;
    }

    private List<ItemInput> sessionItems(Connection conn, String sessionId) throws Exception {
        List<Map<String, Object>> rows = Jdbc.query(conn,
                "SELECT product_id, quantity FROM checkout_session_item WHERE session_id = ? "
                        + "ORDER BY rowid ASC", sessionId);
        List<ItemInput> items = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            items.add(new ItemInput(Jdbc.strOf(row, "product_id"), Jdbc.intOf(row, "quantity")));
        }
        return items;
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

    /** 直扣后刷新商品在售/售罄状态（与 Web 下单口径一致）。 */
    private void refreshStockStatus(Connection conn, String productId) throws Exception {
        Map<String, Object> product = Jdbc.queryOne(conn, "SELECT * FROM product WHERE id = ?", productId);
        if (product == null) {
            return;
        }
        String status = Jdbc.strOf(product, "status");
        int stock = Jdbc.intOf(product, "stock");
        if (stock <= 0 && Enums.ProductStatus.ON_SALE.equals(status)) {
            Jdbc.update(conn, "UPDATE product SET status = ?, updated_at = ? WHERE id = ?",
                    Enums.ProductStatus.SOLD_OUT, Utils.nowIso(), productId);
        } else if (stock > 0 && Enums.ProductStatus.SOLD_OUT.equals(status)) {
            Jdbc.update(conn, "UPDATE product SET status = ?, updated_at = ? WHERE id = ?",
                    Enums.ProductStatus.ON_SALE, Utils.nowIso(), productId);
        }
    }

    private String nextOrderNo(Connection conn) throws Exception {
        String day = Utils.now().format(ORDER_DAY);
        Long count = Jdbc.scalarLong(conn,
                "SELECT COUNT(*) AS c FROM shop_order WHERE order_no LIKE ?", day + "-%");
        int sequence = (count == null ? 0 : count.intValue()) + 1;
        return day + "-" + String.format("%04d", sequence);
    }

    // --------------------------- 身份锚 / 自动建号 ---------------------------

    private String resolveCustomerByPhone(Connection conn, String phone) throws Exception {
        Map<String, Object> existing = Jdbc.queryOne(conn, "SELECT id FROM customer WHERE phone = ?", phone);
        if (existing != null) {
            return Jdbc.strOf(existing, "id");
        }
        String id = Utils.newId();
        String now = Utils.nowIso();
        // 用户名=手机号、随机占位密码；真实登录走「手机号 + 验证码」
        Jdbc.update(conn,
                "INSERT INTO customer (id, username, password_hash, phone, trade_location, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?)",
                id, phone, security.hashPassword(Utils.newId()), phone, "", now, now);
        return id;
    }

    private String normalizePhone(String value) {
        if (value == null) {
            return null;
        }
        String raw = value.trim();
        String digits = raw.replaceAll("[\\s\\-()（）\\u00A0\\u3000]", "");
        if (digits.startsWith("+86")) {
            digits = digits.substring(3);
        } else if (digits.startsWith("86") && digits.length() > 11) {
            digits = digits.substring(2);
        }
        if (!digits.matches("^1[3-9]\\d{9}$")) {
            return null;
        }
        return digits;
    }

    // --------------------------- 入参校验 ---------------------------

    private void requireOnSale(Connection conn, List<ItemInput> items) throws Exception {
        for (ItemInput item : items) {
            Map<String, Object> product = Jdbc.queryOne(conn,
                    "SELECT id, status FROM product WHERE id = ?", item.productId);
            if (product == null) {
                throw AgentException.notFound("PRODUCT_NOT_FOUND", "商品不存在：" + item.productId);
            }
            if (!Enums.ProductStatus.ON_SALE.equals(Jdbc.strOf(product, "status"))) {
                throw AgentException.invalidParams(
                        "商品已下架，无法加入结算会话：" + item.productId, "line_items");
            }
        }
    }

    private void insertItems(Connection conn, String sessionId, List<ItemInput> items, String now)
            throws Exception {
        for (ItemInput item : items) {
            Map<String, Object> product = Jdbc.queryOne(conn,
                    "SELECT price_cents FROM product WHERE id = ?", item.productId);
            int price = product == null ? 0 : Jdbc.intOf(product, "price_cents");
            Jdbc.update(conn,
                    "INSERT INTO checkout_session_item (id, session_id, product_id, quantity, unit_price_cents, "
                            + "created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?)",
                    Utils.newId(), sessionId, item.productId, item.quantity, price, now, now);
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

    private String parseCurrency(Object raw) {
        if (raw == null) {
            return "CNY";
        }
        if (!(raw instanceof String)) {
            throw AgentException.invalidParams("currency 必须是字符串", "currency");
        }
        String value = ((String) raw).trim();
        if (value.isEmpty()) {
            return "CNY";
        }
        if (!"CNY".equals(value)) {
            throw AgentException.invalidParams("仅支持 CNY", "currency");
        }
        return value;
    }

    private Buyer parseBuyer(Object raw) {
        if (raw == null) {
            return new Buyer(null, null, null, null);
        }
        if (!(raw instanceof Map)) {
            throw AgentException.invalidParams("buyer 必须是对象", "buyer");
        }
        Map<?, ?> map = (Map<?, ?>) raw;
        String id = optString(map, "id", "buyer.id");
        String name = optString(map, "name", "buyer.name");
        String email = optEmail(map);
        String phone = optString(map, "phone", "buyer.phone");
        return new Buyer(id, name, email, phone);
    }

    private Buyer mergeBuyer(Map<String, Object> session, Object raw) {
        if (raw == null) {
            return new Buyer(Jdbc.strOf(session, "buyer_id"), Jdbc.strOf(session, "buyer_name"),
                    Jdbc.strOf(session, "buyer_email"), Jdbc.strOf(session, "buyer_phone"));
        }
        return parseBuyer(raw);
    }

    private Shipping parseShipping(Object raw) {
        if (raw == null) {
            return null;
        }
        if (!(raw instanceof Map)) {
            throw AgentException.invalidParams("shipping_address 必须是对象", "shipping_address");
        }
        Map<?, ?> map = (Map<?, ?>) raw;
        String recipient = optString(map, "recipient", "shipping_address.recipient");
        String phone = optString(map, "phone", "shipping_address.phone");
        String address = optString(map, "address", "shipping_address.address");
        if (recipient == null && phone == null && address == null) {
            return null;
        }
        return new Shipping(recipient, phone, address);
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

    // --------------------------- 内部数据结构 ---------------------------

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

        private Buyer(String id, String name, String email, String phone) {
            this.id = id;
            this.name = name;
            this.email = email;
            this.phone = phone;
        }
    }

    private static final class Shipping {

        private final String recipient;
        private final String phone;
        private final String address;

        private Shipping(String recipient, String phone, String address) {
            this.recipient = recipient;
            this.phone = phone;
            this.address = address;
        }
    }
}