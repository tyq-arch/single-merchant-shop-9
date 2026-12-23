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
            seedKnowledge(conn);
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

    /**
     * 阶段 4：商家知识库。首次启动写入演示政策；后台修改/删除后不会在重启时被覆盖。
     * 政策以店铺实际规则为准，没有的能力写「不支持」，不要编造。
     */
    private void seedKnowledge(java.sql.Connection conn) throws Exception {
        Map<String, Object> marker = Jdbc.queryOne(conn,
                "SELECT value FROM app_meta WHERE key = ?", "merchant_knowledge_seeded");
        if (marker != null) {
            return;
        }
        Long count = Jdbc.scalarLong(conn, "SELECT COUNT(*) AS c FROM merchant_knowledge");
        if (count == null || count == 0) {
            String now = Utils.nowIso();
            seedKnowledgeItem(conn, "kb-shipping-01", "shipping", "发货与配送",
                    "付款后 48 小时内发货，节假日顺延。默认使用中通或圆通快递，全国包邮；"
                            + "新疆、西藏、内蒙古等偏远地区需补运费 10 元。一般 3-5 天送达。",
                    "发货,快递,物流,几天,偏远,运费,配送", 1, now);
            seedKnowledgeItem(conn, "kb-returns-01", "returns", "退换货政策",
                    "支持 7 天无理由退货，商品需未使用、吊牌和包装完整。拆封影响二次销售的商品不支持无理由退货。"
                            + "质量问题 15 天内可换货，往返运费由商家承担；非质量原因退货运费由买家承担。",
                    "退货,换货,退款,七天,无理由,拆封,运费", 2, now);
            seedKnowledgeItem(conn, "kb-warranty-01", "warranty", "保修与维修",
                    "电子类商品自签收之日起保修 1 年。人为损坏、进水、私自拆修不在保修范围内。"
                            + "寄修前请联系客服并提供订单号；保修期内商家承担寄回运费。",
                    "保修,维修,坏了,故障,寄修,保修期", 3, now);
            seedKnowledgeItem(conn, "kb-custom-01", "custom", "定制服务",
                    "支持刻字定制，最多 12 个字符，每件加收 15 元，定制周期 3-5 个工作日。"
                            + "批量定制 50 件起，需联系客服单独报价。定制商品不支持 7 天无理由退货。",
                    "定制,刻字,刻名,改色,起订量,周期,批量", 4, now);
            seedKnowledgeItem(conn, "kb-invoice-01", "invoice", "发票",
                    "支持开具电子普通发票，订单满 100 元可开。下单后联系客服提供抬头和税号，"
                            + "3 个工作日内开出并发送到预留邮箱。",
                    "发票,开票,抬头,税号,电子发票", 5, now);
            seedKnowledgeItem(conn, "kb-payment-01", "payment", "支付方式",
                    "支持微信支付、支付宝和银行卡支付，不支持货到付款。",
                    "支付,付款,微信,支付宝,银行卡,货到付款", 6, now);
            seedKnowledgeItem(conn, "kb-stock-01", "stock", "库存与补货",
                    "库存实时更新，售罄商品一般 7 天左右补货。本店不支持预售和缺货下单。",
                    "库存,售罄,补货,预售,缺货,什么时候有货", 7, now);
            seedKnowledgeItem(conn, "kb-gift-01", "service", "优惠与赠品",
                    "目前没有赠品活动，优惠以商品页显示价格为准，客服没有改价和额外折扣权限。",
                    "优惠,便宜,折扣,赠品,砍价,改价", 8, now);
            seedKnowledgeItem(conn, "kb-service-01", "service", "客服时间",
                    "在线客服工作时间为周一至周五 9:00-18:00。非工作时间留言，客服会在下一个工作日回复。",
                    "客服,人工,电话,工作时间,联系", 9, now);
            seedKnowledgeItem(conn, "kb-unknown-01", "service", "资料未覆盖的问题",
                    "如果知识库中没有答案，明确告知顾客「这个信息我这边没有」，并建议联系人工客服，不要猜测或编造。",
                    "不知道,没有,未覆盖", 10, now);
        }
        Jdbc.update(conn,
                "INSERT INTO app_meta (key, value) VALUES (?, ?) "
                        + "ON CONFLICT(key) DO UPDATE SET value = excluded.value",
                "merchant_knowledge_seeded", "1");
    }

    private void seedKnowledgeItem(java.sql.Connection conn, String id, String category, String title,
                                   String content, String keywords, int sortOrder, String now)
            throws Exception {
        Jdbc.update(conn,
                "INSERT INTO merchant_knowledge "
                        + "(id, category, title, content, keywords, sort_order, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?) "
                        + "ON CONFLICT(id) DO UPDATE SET category = excluded.category, "
                        + "title = excluded.title, content = excluded.content, "
                        + "keywords = excluded.keywords, sort_order = excluded.sort_order, "
                        + "updated_at = excluded.updated_at",
                id, category, title, content, keywords, sortOrder, now, now);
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