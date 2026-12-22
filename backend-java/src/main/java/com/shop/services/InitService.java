package com.shop.services;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import javax.annotation.PostConstruct;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import com.shop.config.AppConfig;
import com.shop.db.Db;
import com.shop.db.Jdbc;
import com.shop.security.SecurityService;
import com.shop.util.Utils;

/**
 * 启动初始化：建表（幂等）+ 写入唯一固定卖家账号。
 */
@Component
public class InitService {

    private static final String AGENT_CLIENT_ID = "agent_demo";

    private final AppConfig config;
    private final Db db;
    private final SecurityService security;

    public InitService(AppConfig config, Db db, SecurityService security) {
        this.config = config;
        this.db = db;
        this.security = security;
    }

    @PostConstruct
    public void init() {
        db.executeScript(readSchema());
        db.transaction(conn -> {
            migrateOrderColumns(conn);
            Map<String, Object> existing = Jdbc.queryOne(conn,
                    "SELECT id FROM seller WHERE username = ?", config.getSellerUsername());
            if (existing == null) {
                String now = Utils.nowIso();
                Jdbc.update(conn,
                        "INSERT INTO seller (id, username, password_hash, created_at, updated_at) "
                                + "VALUES (?, ?, ?, ?, ?)",
                        Utils.newId(), config.getSellerUsername(),
                        security.hashPassword(config.getSellerPassword()), now, now);
            }
            seedAgentClient(conn);
            return null;
        });
    }

    /** 登记演示智能体：明文 Token 只来自配置，库中存 SHA-256 摘要（NFR-003）。 */
    private void seedAgentClient(java.sql.Connection conn) throws Exception {
        String hash = security.sha256Hex(config.getAgentToken());
        Map<String, Object> existing = Jdbc.queryOne(conn,
                "SELECT id FROM agent_client WHERE id = ?", AGENT_CLIENT_ID);
        String now = Utils.nowIso();
        if (existing == null) {
            Jdbc.update(conn,
                    "INSERT INTO agent_client (id, name, api_key_hash, capabilities, status, created_at) "
                            + "VALUES (?, ?, ?, ?, ?, ?)",
                    AGENT_CLIENT_ID, "demo-shopping-agent", hash, "product_feed,carts,checkout,chat", "ACTIVE", now);
        } else {
            Jdbc.update(conn,
                    "UPDATE agent_client SET api_key_hash = ?, capabilities = ?, status = 'ACTIVE' WHERE id = ?",
                    hash, "product_feed,carts,checkout,chat", AGENT_CLIENT_ID);
        }
    }

    /** 挑战C：为已存在的订单表补充收货地址快照与支付/取消时间字段，并迁移旧状态。 */
    private void migrateOrderColumns(java.sql.Connection conn) throws Exception {
        ensureColumn(conn, "shop_order", "receiver_name", "TEXT");
        ensureColumn(conn, "shop_order", "receiver_phone", "TEXT");
        ensureColumn(conn, "shop_order", "receiver_province", "TEXT");
        ensureColumn(conn, "shop_order", "receiver_city", "TEXT");
        ensureColumn(conn, "shop_order", "receiver_district", "TEXT");
        ensureColumn(conn, "shop_order", "receiver_detail", "TEXT");
        ensureColumn(conn, "shop_order", "receiver_postal_code", "TEXT");
        ensureColumn(conn, "shop_order", "paid_at", "TEXT");
        ensureColumn(conn, "shop_order", "cancelled_at", "TEXT");
        ensureColumn(conn, "shop_order", "cancel_by", "TEXT");
        ensureColumn(conn, "shop_order", "cancel_reason", "TEXT");
        // 智能体阶段 3：标记订单为直扣库存模式，取消时按明细回补 product.stock
        ensureColumn(conn, "shop_order", "direct_deducted", "INTEGER DEFAULT 0");
        // 智能体阶段 2：购物车 buyer 四字段（老库补列）
        ensureColumn(conn, "agent_cart", "buyer_id", "TEXT");
        ensureColumn(conn, "agent_cart", "buyer_name", "TEXT");
        ensureColumn(conn, "agent_cart", "buyer_phone", "TEXT");
        ensureColumn(conn, "after_sale", "refund_id", "TEXT");
        ensureColumn(conn, "after_sale", "refund_amount_cents", "INTEGER");
        ensureColumn(conn, "after_sale", "handled_at", "TEXT");
        // 智能体阶段 4：定制商品标记（老库补列，默认非定制）
        ensureColumn(conn, "product", "is_custom", "INTEGER NOT NULL DEFAULT 0");
        // 智能体阶段 3：自动建号账号尚未设置登录密码；老库补列后按建号特征回填一次
        if (ensureColumn(conn, "customer", "password_set", "INTEGER NOT NULL DEFAULT 1")) {
            Jdbc.update(conn,
                    "UPDATE customer SET password_set = 0 WHERE username = phone AND trade_location = ''");
        }
        Jdbc.update(conn, "UPDATE shop_order SET status = 'PENDING_PAYMENT' WHERE status = 'CUSTOMER_PLACED'");
    }

    private boolean ensureColumn(java.sql.Connection conn, String table, String column, String definition)
            throws Exception {
        for (Map<String, Object> info : Jdbc.query(conn, "PRAGMA table_info(" + table + ")")) {
            if (column.equals(Jdbc.strOf(info, "name"))) {
                return false;
            }
        }
        Jdbc.update(conn, "ALTER TABLE " + table + " ADD COLUMN " + column + " " + definition);
        return true;
    }

    private String readSchema() {
        try (InputStream in = new ClassPathResource("schema.sql").getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("无法读取 schema.sql", e);
        }
    }
}