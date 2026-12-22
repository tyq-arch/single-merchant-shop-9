package com.shop.web;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.shop.config.AppConfig;
import com.shop.db.Db;
import com.shop.db.Jdbc;
import com.shop.dto.AfterSaleRejectRequest;
import com.shop.dto.AfterSaleResolveRequest;
import com.shop.dto.CategoryRequest;
import com.shop.dto.ChangePasswordRequest;
import com.shop.dto.ProductCreateRequest;
import com.shop.dto.SellerLoginRequest;
import com.shop.dto.ShipRequest;
import com.shop.dto.ShipmentUpdateRequest;
import com.shop.dto.StockUpdateRequest;
import com.shop.dto.TransactionMarkRequest;
import com.shop.enums.Enums;
import com.shop.serializers.Serializers;
import com.shop.services.AfterSaleService;
import com.shop.services.AuthService;
import com.shop.services.CategoryService;
import com.shop.services.CustomerService;
import com.shop.services.IntentService;
import com.shop.services.LogService;
import com.shop.services.OrderService;
import com.shop.services.ProductService;
import com.shop.services.TransactionService;

/** 卖家接口：登录、类别、多商品与库存、队列交易、历史、客户台账、日志。 */
@RestController
@RequestMapping("/api/seller")
public class SellerController {

    private final Db db;
    private final AppConfig config;
    private final AuthService auth;
    private final CategoryService categories;
    private final ProductService products;
    private final IntentService intents;
    private final TransactionService transactions;
    private final OrderService orders;
    private final CustomerService customers;
    private final LogService logs;
    private final AfterSaleService afterSales;

    public SellerController(Db db, AppConfig config, AuthService auth, CategoryService categories,
                            ProductService products, IntentService intents, TransactionService transactions,
                            OrderService orders, CustomerService customers, LogService logs,
                            AfterSaleService afterSales) {
        this.db = db;
        this.config = config;
        this.auth = auth;
        this.categories = categories;
        this.products = products;
        this.intents = intents;
        this.transactions = transactions;
        this.orders = orders;
        this.customers = customers;
        this.logs = logs;
        this.afterSales = afterSales;
    }

    // --------------------------- 账号 ---------------------------

    @PostMapping("/login")
    public Map<String, Object> login(@RequestBody SellerLoginRequest body) {
        String username = Validation.text(body.username, "body", "username", 1, 64, "用户名");
        String password = Validation.text(body.password, "body", "password", 1, 128, "密码");
        return auth.loginSeller(username, password);
    }

    /** 卖家新密码至少 8 位且满足强度要求（FR-037 / C-29）。 */
    @PostMapping("/password")
    public Map<String, Object> changePassword(@RequestBody ChangePasswordRequest body,
                                              @RequestHeader(value = "Authorization", required = false) String authorization) {
        Map<String, Object> seller = auth.requireSeller(authorization);
        String oldPassword = Validation.text(body.oldPassword, "body", "old_password", 1, 128, "旧密码");
        String newPassword = Validation.password(body.newPassword, "body", "new_password");
        auth.changeSellerPassword(Jdbc.strOf(seller, "id"), oldPassword, newPassword);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("message", "密码修改成功");
        return result;
    }

    // --------------------------- 类别 ---------------------------

    @GetMapping("/categories")
    public Map<String, Object> listCategories(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        auth.requireSeller(authorization);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("items", db.read(categories::tree));
        return result;
    }

    @PostMapping("/categories")
    public Map<String, Object> createCategory(@RequestBody CategoryRequest body,
                                              @RequestHeader(value = "Authorization", required = false) String authorization) {
        Map<String, Object> seller = auth.requireSeller(authorization);
        String name = Validation.text(body.name, "body", "name", 1, 60, "类别名称");
        Map<String, Object> category = db.transaction(conn ->
                categories.create(conn, Jdbc.strOf(seller, "id"), name, body.parentId));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("category", Serializers.category(category));
        result.put("message", "类别创建成功");
        return result;
    }

    @PatchMapping("/categories/{categoryId}")
    public Map<String, Object> renameCategory(@PathVariable String categoryId,
                                              @RequestBody CategoryRequest body,
                                              @RequestHeader(value = "Authorization", required = false) String authorization) {
        Map<String, Object> seller = auth.requireSeller(authorization);
        String name = Validation.text(body.name, "body", "name", 1, 60, "类别名称");
        Map<String, Object> category = db.transaction(conn ->
                categories.rename(conn, Jdbc.strOf(seller, "id"), categoryId, name));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("category", Serializers.category(category));
        result.put("message", "类别重命名成功");
        return result;
    }

    @DeleteMapping("/categories/{categoryId}")
    public Map<String, Object> deleteCategory(@PathVariable String categoryId,
                                              @RequestHeader(value = "Authorization", required = false) String authorization) {
        Map<String, Object> seller = auth.requireSeller(authorization);
        db.transaction(conn -> {
            categories.delete(conn, Jdbc.strOf(seller, "id"), categoryId);
            return null;
        });
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("message", "类别已删除");
        return result;
    }

    // --------------------------- 商品 ---------------------------

    @PostMapping("/products")
    public Map<String, Object> publishProduct(@RequestBody ProductCreateRequest body,
                                              @RequestHeader(value = "Authorization", required = false) String authorization) {
        Map<String, Object> seller = auth.requireSeller(authorization);
        String name = Validation.text(body.name, "body", "name", 1, 120, "商品名称");
        int cents = Validation.priceCents(body.price, "body", "price");
        int stock = Validation.stock(body.stock, "body", "stock");
        Validation.optionalLength(body.description, "body", "description", 20000, "商品描述");
        if (body.categoryId == null || body.categoryId.trim().isEmpty()) {
            throw Validation.error("body", "category_id", "商品必须选择二级类别");
        }
        Map<String, Object> attributes = normalizeAttributes(body.attributes);
        boolean custom = Boolean.TRUE.equals(body.isCustom);
        Map<String, Object> product = db.transaction(conn ->
                products.publish(conn, Jdbc.strOf(seller, "id"), name, body.description,
                        cents, stock, body.categoryId.trim(), body.imageUrls, attributes, custom));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("product", product);
        result.put("message", "商品发布成功");
        return result;
    }

    @GetMapping("/products")
    public Map<String, Object> listProducts(@RequestParam(value = "page", required = false) String page,
                                            @RequestParam(value = "page_size", required = false) String pageSize,
                                            @RequestParam(value = "keyword", required = false) String keyword,
                                            @RequestParam(value = "status", required = false) String status,
                                            @RequestParam(value = "category_id", required = false) String categoryId,
                                            @RequestHeader(value = "Authorization", required = false) String authorization) {
        auth.requireSeller(authorization);
        int current = Validation.page(page);
        int size = Validation.pageSize(pageSize, config.getDefaultPageSize(), config.getMaxPageSize());
        return db.read(conn -> products.listSeller(conn, current, size, keyword, status, categoryId));
    }

    @GetMapping("/products/{productId}")
    public Map<String, Object> productDetail(@PathVariable String productId,
                                             @RequestHeader(value = "Authorization", required = false) String authorization) {
        auth.requireSeller(authorization);
        return db.read(conn -> {
            Map<String, Object> product = products.fullById(conn, productId);
            if (product == null) {
                throw new com.shop.errors.NotFoundException("商品不存在");
            }
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("product", product);
            result.put("queue_count", queueCount(conn, productId));
            return result;
        });
    }

    private int queueCount(java.sql.Connection conn, String productId) throws Exception {
        Long count = Jdbc.scalarLong(conn,
                "SELECT COUNT(*) AS c FROM queue_item WHERE product_id = ?", productId);
        return count == null ? 0 : count.intValue();
    }

    @PatchMapping("/products/{productId}/stock")
    public Map<String, Object> adjustStock(@PathVariable String productId,
                                           @RequestBody StockUpdateRequest body,
                                           @RequestHeader(value = "Authorization", required = false) String authorization) {
        Map<String, Object> seller = auth.requireSeller(authorization);
        int stock = Validation.stock(body.stock, "body", "stock");
        return db.transaction(conn ->
                products.adjustStock(conn, Jdbc.strOf(seller, "id"), productId, stock));
    }

    @PostMapping("/products/{productId}/off-shelf")
    public Map<String, Object> offShelf(@PathVariable String productId,
                                        @RequestHeader(value = "Authorization", required = false) String authorization) {
        Map<String, Object> seller = auth.requireSeller(authorization);
        return db.transaction(conn ->
                products.offShelf(conn, Jdbc.strOf(seller, "id"), productId));
    }

    @PostMapping("/products/{productId}/on-shelf")
    public Map<String, Object> onShelf(@PathVariable String productId,
                                       @RequestHeader(value = "Authorization", required = false) String authorization) {
        Map<String, Object> seller = auth.requireSeller(authorization);
        return db.transaction(conn ->
                products.onShelf(conn, Jdbc.strOf(seller, "id"), productId));
    }

    @PostMapping("/products/{productId}/freeze")
    public Map<String, Object> freeze(@PathVariable String productId,
                                      @RequestHeader(value = "Authorization", required = false) String authorization) {
        Map<String, Object> seller = auth.requireSeller(authorization);
        return db.transaction(conn ->
                products.freeze(conn, Jdbc.strOf(seller, "id"), productId));
    }

    @PostMapping("/products/{productId}/unfreeze")
    public Map<String, Object> unfreeze(@PathVariable String productId,
                                        @RequestHeader(value = "Authorization", required = false) String authorization) {
        Map<String, Object> seller = auth.requireSeller(authorization);
        return db.transaction(conn ->
                products.unfreeze(conn, Jdbc.strOf(seller, "id"), productId));
    }

    // --------------------------- 队列与交易 ---------------------------

    @PostMapping("/products/{productId}/start-transaction")
    public Map<String, Object> startTransaction(@PathVariable String productId,
                                                @RequestHeader(value = "Authorization", required = false) String authorization) {
        Map<String, Object> seller = auth.requireSeller(authorization);
        return db.transaction(conn ->
                transactions.start(conn, Jdbc.strOf(seller, "id"), productId));
    }

    /** 标记交易结果；失败时在同一请求内选择失败者作废或重新排队。 */
    @PostMapping("/intents/{intentId}/transaction")
    public Map<String, Object> markTransaction(@PathVariable String intentId,
                                               @RequestBody TransactionMarkRequest body,
                                               @RequestHeader(value = "Authorization", required = false) String authorization) {
        Map<String, Object> seller = auth.requireSeller(authorization);
        if (body.result == null
                || !("SUCCESS".equals(body.result) || "FAILED".equals(body.result))) {
            throw Validation.error("body", "result", "交易结果必须为 SUCCESS 或 FAILED");
        }
        Validation.optionalLength(body.note, "body", "note", 500, "备注");
        if ("FAILED".equals(body.result) && (body.failedAction == null || body.failedAction.trim().isEmpty())) {
            throw Validation.error("body", "failed_action", "交易失败时必须选择 VOID 或 REQUEUE");
        }
        return db.transaction(conn -> transactions.mark(
                conn, Jdbc.strOf(seller, "id"), intentId, body.result, body.note, body.failedAction));
    }

    @GetMapping("/products/{productId}/intents")
    public Map<String, Object> listIntents(@PathVariable String productId,
                                           @RequestParam(value = "page", required = false) String page,
                                           @RequestParam(value = "page_size", required = false) String pageSize,
                                           @RequestParam(value = "status", required = false) String status,
                                           @RequestHeader(value = "Authorization", required = false) String authorization) {
        auth.requireSeller(authorization);
        int current = Validation.page(page);
        int size = Validation.pageSize(pageSize, config.getDefaultPageSize(), config.getMaxPageSize());
        return db.read(conn -> intents.listProductQueue(conn, productId, current, size, status));
    }

    @GetMapping("/products/{productId}/intents/export")
    public ResponseEntity<String> exportIntents(@PathVariable String productId,
                                                @RequestHeader(value = "Authorization", required = false) String authorization) {
        auth.requireSeller(authorization);
        String csv = db.read(conn -> intents.exportCsv(conn, productId));
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"intents_" + productId + ".csv\"")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(csv);
    }

    // --------------------------- 订单管理（挑战B：FR-026 / FR-029 / FR-031） ---------------------------

    @GetMapping("/orders")
    public Map<String, Object> listOrders(@RequestParam(value = "page", required = false) String page,
                                          @RequestParam(value = "page_size", required = false) String pageSize,
                                          @RequestParam(value = "status", required = false) String status,
                                          @RequestParam(value = "keyword", required = false) String keyword,
                                          @RequestHeader(value = "Authorization", required = false) String authorization) {
        auth.requireSeller(authorization);
        int current = Validation.page(page);
        int size = Validation.pageSize(pageSize, config.getDefaultPageSize(), config.getMaxPageSize());
        return db.read(conn -> orders.listSeller(conn, current, size, status, keyword));
    }

    @GetMapping("/orders/{orderId}")
    public Map<String, Object> orderDetail(@PathVariable String orderId,
                                           @RequestHeader(value = "Authorization", required = false) String authorization) {
        auth.requireSeller(authorization);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("order", db.read(conn -> orders.sellerDetail(conn, orderId)));
        return result;
    }

    /** 单向推进：已支付→商家确认→备货完成→（发货填物流）→交易完成；交易完成时实际扣减库存。 */
    @PostMapping("/orders/{orderId}/advance")
    public Map<String, Object> advanceOrder(@PathVariable String orderId,
                                            @RequestHeader(value = "Authorization", required = false) String authorization) {
        Map<String, Object> seller = auth.requireSeller(authorization);
        return db.transaction(conn -> orders.advance(conn, Jdbc.strOf(seller, "id"), orderId));
    }

    /** 商家取消：交易完成前可取消，占用库存回补。 */
    @PostMapping("/orders/{orderId}/cancel")
    public Map<String, Object> cancelOrder(@PathVariable String orderId,
                                           @RequestHeader(value = "Authorization", required = false) String authorization) {
        Map<String, Object> seller = auth.requireSeller(authorization);
        return db.transaction(conn -> orders.cancelBySeller(conn, Jdbc.strOf(seller, "id"), orderId));
    }

    /** 开始发货（FR-049）：填写物流服务商与运单号，订单由「备货完成」进入「开始发货」。 */
    @PostMapping("/orders/{orderId}/ship")
    public Map<String, Object> shipOrder(@PathVariable String orderId, @RequestBody ShipRequest body,
                                         @RequestHeader(value = "Authorization", required = false) String authorization) {
        Map<String, Object> seller = auth.requireSeller(authorization);
        String carrier = Validation.text(body.carrier, "body", "carrier", 1, 20, "物流服务商").toUpperCase();
        if (!Enums.Carrier.ALL.contains(carrier)) {
            throw Validation.error("body", "carrier", "物流服务商需为 SF / JD / ZTO / YTO / YD / EMS / OTHER");
        }
        String trackingNo = Validation.text(body.trackingNo, "body", "tracking_no", 1, 64, "运单号");
        return db.transaction(conn ->
                orders.ship(conn, Jdbc.strOf(seller, "id"), orderId, carrier, trackingNo));
    }

    /** 商家手动更新物流状态（TBD-09）：单向流转到下一节点。 */
    @PatchMapping("/orders/{orderId}/shipment")
    public Map<String, Object> updateShipment(@PathVariable String orderId, @RequestBody ShipmentUpdateRequest body,
                                              @RequestHeader(value = "Authorization", required = false) String authorization) {
        Map<String, Object> seller = auth.requireSeller(authorization);
        String status = Validation.text(body.status, "body", "status", 1, 32, "物流状态").toUpperCase();
        if (!Enums.ShipmentStatus.ALL.contains(status)) {
            throw Validation.error("body", "status", "物流状态需为 SHIPPED / IN_TRANSIT / DELIVERING / DELIVERED");
        }
        return db.transaction(conn ->
                orders.updateShipmentStatus(conn, Jdbc.strOf(seller, "id"), orderId, status));
    }

    // --------------------------- 售后服务（挑战C：FR-053） ---------------------------

    @GetMapping("/aftersales")
    public Map<String, Object> listAfterSales(@RequestParam(value = "page", required = false) String page,
                                              @RequestParam(value = "page_size", required = false) String pageSize,
                                              @RequestParam(value = "status", required = false) String status,
                                              @RequestParam(value = "keyword", required = false) String keyword,
                                              @RequestHeader(value = "Authorization", required = false) String authorization) {
        auth.requireSeller(authorization);
        int current = Validation.page(page);
        int size = Validation.pageSize(pageSize, config.getDefaultPageSize(), config.getMaxPageSize());
        return db.read(conn -> afterSales.listForSeller(conn, status, keyword, current, size));
    }

    @GetMapping("/aftersales/{afterSaleId}")
    public Map<String, Object> afterSaleDetail(@PathVariable String afterSaleId,
                                               @RequestHeader(value = "Authorization", required = false) String authorization) {
        auth.requireSeller(authorization);
        return db.read(conn -> afterSales.sellerDetail(conn, afterSaleId));
    }

    /** 受理售后：待处理 → 协商中。 */
    @PostMapping("/aftersales/{afterSaleId}/accept")
    public Map<String, Object> acceptAfterSale(@PathVariable String afterSaleId,
                                               @RequestHeader(value = "Authorization", required = false) String authorization) {
        auth.requireSeller(authorization);
        return db.transaction(conn -> afterSales.accept(conn, afterSaleId));
    }

    /** 拒绝售后：待处理 → 已拒绝，需填写拒绝原因。 */
    @PostMapping("/aftersales/{afterSaleId}/reject")
    public Map<String, Object> rejectAfterSale(@PathVariable String afterSaleId, @RequestBody AfterSaleRejectRequest body,
                                               @RequestHeader(value = "Authorization", required = false) String authorization) {
        auth.requireSeller(authorization);
        return db.transaction(conn -> afterSales.reject(conn, afterSaleId, body == null ? null : body.reason));
    }

    /** 记录售后结果：协商中 → 已解决；退款结果原路退款。 */
    @PostMapping("/aftersales/{afterSaleId}/resolve")
    public Map<String, Object> resolveAfterSale(@PathVariable String afterSaleId, @RequestBody AfterSaleResolveRequest body,
                                                @RequestHeader(value = "Authorization", required = false) String authorization) {
        auth.requireSeller(authorization);
        return db.transaction(conn -> afterSales.resolve(conn, afterSaleId, body));
    }

    // --------------------------- 历史与台账 ---------------------------

    @GetMapping("/history")
    public Map<String, Object> history(@RequestParam(value = "page", required = false) String page,
                                       @RequestParam(value = "page_size", required = false) String pageSize,
                                       @RequestParam(value = "keyword", required = false) String keyword,
                                       @RequestHeader(value = "Authorization", required = false) String authorization) {
        auth.requireSeller(authorization);
        int current = Validation.page(page);
        int size = Validation.pageSize(pageSize, config.getDefaultPageSize(), config.getMaxPageSize());
        return db.read(conn -> products.listHistory(conn, current, size, keyword));
    }

    @GetMapping("/history/{productId}")
    public Map<String, Object> historyDetail(@PathVariable String productId,
                                             @RequestHeader(value = "Authorization", required = false) String authorization) {
        auth.requireSeller(authorization);
        return db.read(conn -> products.historyDetail(conn, productId));
    }

    @GetMapping("/customers")
    public Map<String, Object> listCustomers(@RequestParam(value = "page", required = false) String page,
                                             @RequestParam(value = "page_size", required = false) String pageSize,
                                             @RequestParam(value = "keyword", required = false) String keyword,
                                             @RequestHeader(value = "Authorization", required = false) String authorization) {
        auth.requireSeller(authorization);
        int current = Validation.page(page);
        int size = Validation.pageSize(pageSize, config.getDefaultPageSize(), config.getMaxPageSize());
        return db.read(conn -> customers.list(conn, current, size, keyword));
    }

    @GetMapping("/customers/{customerId}")
    public Map<String, Object> customerDetail(@PathVariable String customerId,
                                              @RequestHeader(value = "Authorization", required = false) String authorization) {
        auth.requireSeller(authorization);
        return db.read(conn -> customers.detail(conn, customerId));
    }

    @GetMapping("/logs")
    public Map<String, Object> listLogs(@RequestParam(value = "page", required = false) String page,
                                        @RequestParam(value = "page_size", required = false) String pageSize,
                                        @RequestHeader(value = "Authorization", required = false) String authorization) {
        auth.requireSeller(authorization);
        int current = Validation.page(page);
        int size = Validation.pageSize(pageSize, config.getDefaultPageSize(), config.getMaxPageSize());
        Map<String, Object> data = db.read(conn -> logs.listLogs(conn, current, size));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("items", data.get("items"));
        result.put("total", data.get("total"));
        result.put("page", current);
        result.put("page_size", size);
        return result;
    }

    // --------------------------- 商品结构化属性 ---------------------------

    /** 校验并归一化商品属性：键去空白且唯一，值支持标量或标量数组（FR-012）。 */
    private Map<String, Object> normalizeAttributes(Map<String, Object> raw) {
        Map<String, Object> normalized = new LinkedHashMap<>();
        if (raw == null || raw.isEmpty()) {
            return normalized;
        }
        if (raw.size() > 20) {
            throw Validation.error("body", "attributes", "商品属性最多 20 项");
        }
        for (Map.Entry<String, Object> entry : raw.entrySet()) {
            String key = entry.getKey() == null ? "" : entry.getKey().trim();
            if (key.isEmpty()) {
                throw Validation.error("body", "attributes", "属性名不能为空");
            }
            if (key.length() > 64) {
                throw Validation.error("body", "attributes", "属性名长度不能超过 64 个字符");
            }
            if (normalized.containsKey(key)) {
                throw Validation.error("body", "attributes", "属性名重复：" + key);
            }
            normalized.put(key, normalizeAttributeValue(entry.getValue(), key));
        }
        return normalized;
    }

    private Object normalizeAttributeValue(Object value, String key) {
        if (value instanceof String || value instanceof Number || value instanceof Boolean) {
            return checkScalar(value, key);
        }
        if (value instanceof List) {
            List<?> list = (List<?>) value;
            if (list.isEmpty() || list.size() > 20) {
                throw Validation.error("body", "attributes", "属性「" + key + "」的取值数量应为 1~20 个");
            }
            List<Object> values = new ArrayList<>();
            for (Object element : list) {
                if (!(element instanceof String || element instanceof Number || element instanceof Boolean)) {
                    throw Validation.error("body", "attributes",
                            "属性「" + key + "」仅支持字符串、数字或布尔值");
                }
                values.add(checkScalar(element, key));
            }
            return values;
        }
        throw Validation.error("body", "attributes",
                "属性「" + key + "」仅支持字符串、数字、布尔值或它们的数组");
    }

    private Object checkScalar(Object value, String key) {
        if (value instanceof String) {
            String text = ((String) value).trim();
            if (text.isEmpty()) {
                throw Validation.error("body", "attributes", "属性「" + key + "」的取值不能为空");
            }
            if (text.length() > 200) {
                throw Validation.error("body", "attributes",
                        "属性「" + key + "」的单个取值不能超过 200 个字符");
            }
            return text;
        }
        return value;
    }
}