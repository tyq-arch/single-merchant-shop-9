package com.shop.services;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.stereotype.Service;

import com.shop.config.AppConfig;
import com.shop.db.Db;
import com.shop.db.Jdbc;
import com.shop.enums.Enums;
import com.shop.errors.ConflictException;
import com.shop.errors.UnauthorizedException;
import com.shop.security.SecurityService;
import com.shop.util.Utils;

/**
 * 鉴权与账号：卖家固定账号登录/改密，客户注册/登录/改密。
 */
@Service
public class AuthService {

    /** 验证码有效期（秒）；无真实短信通道，开发环境可在响应中回显，生产通过配置关闭。 */
    private static final int SMS_CODE_TTL_SECONDS = 5 * 60;

    private final Db db;
    private final SecurityService security;
    private final LogService logs;
    private final AppConfig config;
    private final java.security.SecureRandom random = new java.security.SecureRandom();

    public AuthService(Db db, SecurityService security, LogService logs, AppConfig config) {
        this.db = db;
        this.security = security;
        this.logs = logs;
        this.config = config;
    }

    // --------------------------- 卖家 ---------------------------

    public Map<String, Object> loginSeller(String username, String password) {
        Map<String, Object> seller = db.read(conn ->
                Jdbc.queryOne(conn, "SELECT * FROM seller WHERE username = ?", username));
        if (seller == null || !security.verifyPassword(password, Jdbc.strOf(seller, "password_hash"))) {
            throw new UnauthorizedException("用户名或密码错误");
        }
        SecurityService.Token token = security.createToken(
                SecurityService.ROLE_SELLER, Jdbc.strOf(seller, "id"));
        db.transaction(conn -> {
            logs.logAction(conn, Jdbc.strOf(seller, "id"), Enums.LogAction.LOGIN,
                    "卖家 " + username + " 登录后台");
            return null;
        });

        Map<String, Object> sellerInfo = new LinkedHashMap<>();
        sellerInfo.put("id", Jdbc.strOf(seller, "id"));
        sellerInfo.put("username", Jdbc.strOf(seller, "username"));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("token", token.getToken());
        result.put("token_type", "Bearer");
        result.put("expires_at", token.getExpiresAt());
        result.put("seller", sellerInfo);
        return result;
    }

    public void changeSellerPassword(String sellerId, String oldPassword, String newPassword) {
        Map<String, Object> seller = db.read(conn ->
                Jdbc.queryOne(conn, "SELECT * FROM seller WHERE id = ?", sellerId));
        if (seller == null) {
            throw new UnauthorizedException("卖家账号不存在");
        }
        if (!security.verifyPassword(oldPassword, Jdbc.strOf(seller, "password_hash"))) {
            throw new UnauthorizedException("旧密码不正确");
        }
        db.transaction(conn -> {
            Jdbc.update(conn, "UPDATE seller SET password_hash = ?, updated_at = ? WHERE id = ?",
                    security.hashPassword(newPassword), Utils.nowIso(), sellerId);
            logs.logAction(conn, sellerId, Enums.LogAction.CHANGE_PASSWORD, "修改登录密码");
            return null;
        });
    }

    public Map<String, Object> requireSeller(String authorization) {
        SecurityService.Principal principal = principal(authorization, SecurityService.ROLE_SELLER);
        Map<String, Object> seller = db.read(conn ->
                Jdbc.queryOne(conn, "SELECT * FROM seller WHERE id = ?", principal.getSubjectId()));
        if (seller == null) {
            throw new UnauthorizedException("卖家账号不存在");
        }
        return seller;
    }

    // --------------------------- 客户 ---------------------------

    public Map<String, Object> registerCustomer(String username, String password, String phone,
                                                String tradeLocation) {
        String id = Utils.newId();
        String now = Utils.nowIso();
        // 口令哈希较慢，放在写锁之外计算，避免长时间占用全局写锁。
        String passwordHash = security.hashPassword(password);
        // 查重与插入必须在同一写事务内，避免并发注册时唯一约束冲突被当作 500。
        Map<String, Object> customer = db.transaction(conn -> {
            Map<String, Object> existing = Jdbc.queryOne(conn,
                    "SELECT id FROM customer WHERE username = ?", username);
            if (existing != null) {
                throw new ConflictException("用户名已被注册");
            }
            Jdbc.update(conn,
                    "INSERT INTO customer (id, username, password_hash, phone, trade_location, created_at, updated_at) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?)",
                    id, username, passwordHash, phone, tradeLocation, now, now);
            return Jdbc.queryOne(conn, "SELECT * FROM customer WHERE id = ?", id);
        });
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("customer", com.shop.serializers.Serializers.customer(customer, false));
        result.put("message", "注册成功，请登录");
        return result;
    }

    public Map<String, Object> loginCustomer(String username, String password) {
        Map<String, Object> customer = db.read(conn ->
                Jdbc.queryOne(conn, "SELECT * FROM customer WHERE username = ?", username));
        if (customer == null || !security.verifyPassword(password, Jdbc.strOf(customer, "password_hash"))) {
            throw new UnauthorizedException("用户名或密码错误");
        }
        SecurityService.Token token = security.createToken(
                SecurityService.ROLE_CUSTOMER, Jdbc.strOf(customer, "id"));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("token", token.getToken());
        result.put("token_type", "Bearer");
        result.put("expires_at", token.getExpiresAt());
        result.put("customer", com.shop.serializers.Serializers.customer(customer, false));
        return result;
    }

    // --------------------------- 手机号 + 验证码登录（FR-034 / FR-035） ---------------------------

    /** 发送验证码：无真实短信通道，验证码随响应回显；同一手机号仅保留最新一条有效验证码。 */
    public Map<String, Object> sendSmsCode(String phone) {
        String code = String.format("%06d", random.nextInt(1_000_000));
        String now = Utils.nowIso();
        String expiresAt = Utils.toIso(Utils.now().plusSeconds(SMS_CODE_TTL_SECONDS));
        db.transaction(conn -> {
            Jdbc.update(conn, "DELETE FROM sms_code WHERE phone = ?", phone);
            Jdbc.update(conn,
                    "INSERT INTO sms_code (id, phone, code, used, created_at, expires_at) "
                            + "VALUES (?, ?, ?, 0, ?, ?)",
                    Utils.newId(), phone, code, now, expiresAt);
            return null;
        });

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("phone", phone);
        // 仅开发环境回显；生产设置 SHOP_SMS_ECHO_CODE=false 后响应不再包含验证码
        if (config.isSmsEchoCode()) {
            result.put("code", code);
        }
        result.put("expires_at", expiresAt);
        result.put("expires_in_seconds", SMS_CODE_TTL_SECONDS);
        result.put("message", config.isSmsEchoCode() ? "验证码已生成（开发模式回显）" : "验证码已发送");
        return result;
    }

    /** 手机号 + 验证码登录：未注册手机号首次登录自动建号（隐形注册）。 */
    public Map<String, Object> loginCustomerByPhone(String phone, String code) {
        Map<String, Object> sms = db.read(conn -> Jdbc.queryOne(conn,
                "SELECT * FROM sms_code WHERE phone = ? AND code = ? AND used = 0 "
                        + "ORDER BY created_at DESC LIMIT 1",
                phone, code));
        if (sms == null) {
            throw new UnauthorizedException("验证码错误");
        }
        String expiresAt = Jdbc.strOf(sms, "expires_at");
        if (expiresAt != null && expiresAt.compareTo(Utils.nowIso()) <= 0) {
            throw new UnauthorizedException("验证码已过期，请重新获取");
        }
        db.transaction(conn -> {
            Jdbc.update(conn, "UPDATE sms_code SET used = 1 WHERE id = ?", Jdbc.strOf(sms, "id"));
            return null;
        });

        // 身份锚：已注册归属既有账号，未注册自动建号（用户名=手机号、随机占位密码）
        Map<String, Object> existing = db.read(conn ->
                Jdbc.queryOne(conn, "SELECT * FROM customer WHERE phone = ?", phone));
        Map<String, Object> customer = existing;
        if (customer == null) {
            String placeholderHash = security.hashPassword(Utils.newId());
            customer = db.transaction(conn -> {
                // 并发下可能已建号：再查一次，避免唯一约束冲突
                Map<String, Object> raced = Jdbc.queryOne(conn,
                        "SELECT * FROM customer WHERE phone = ?", phone);
                if (raced != null) {
                    return raced;
                }
                String id = Utils.newId();
                String now = Utils.nowIso();
                Jdbc.update(conn,
                        "INSERT INTO customer (id, username, password_hash, phone, trade_location, password_set, created_at, updated_at) "
                                + "VALUES (?, ?, ?, ?, '', 0, ?, ?)",
                        id, phone, placeholderHash, phone, now, now);
                return Jdbc.queryOne(conn, "SELECT * FROM customer WHERE id = ?", id);
            });
        }

        SecurityService.Token token = security.createToken(
                SecurityService.ROLE_CUSTOMER, Jdbc.strOf(customer, "id"));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("token", token.getToken());
        result.put("token_type", "Bearer");
        result.put("expires_at", token.getExpiresAt());
        result.put("customer", com.shop.serializers.Serializers.customer(customer, false));
        result.put("is_new", existing == null);
        return result;
    }

    /** 设置登录密码：仅限尚未设置密码的账号（手机号验证码登录后引导补设）。 */
    public void setCustomerPassword(String customerId, String newPassword) {
        Map<String, Object> customer = db.read(conn ->
                Jdbc.queryOne(conn, "SELECT * FROM customer WHERE id = ?", customerId));
        if (customer == null) {
            throw new UnauthorizedException("客户账号不存在");
        }
        if (Jdbc.intOf(customer, "password_set") != 0) {
            throw new ConflictException("账号已设置登录密码，请使用修改密码");
        }
        db.transaction(conn -> {
            Jdbc.update(conn,
                    "UPDATE customer SET password_hash = ?, password_set = 1, updated_at = ? WHERE id = ?",
                    security.hashPassword(newPassword), Utils.nowIso(), customerId);
            return null;
        });
    }

    public void changeCustomerPassword(String customerId, String oldPassword, String newPassword) {
        Map<String, Object> customer = db.read(conn ->
                Jdbc.queryOne(conn, "SELECT * FROM customer WHERE id = ?", customerId));
        if (customer == null) {
            throw new UnauthorizedException("客户账号不存在");
        }
        if (!security.verifyPassword(oldPassword, Jdbc.strOf(customer, "password_hash"))) {
            throw new UnauthorizedException("旧密码不正确");
        }
        db.transaction(conn -> {
            Jdbc.update(conn,
                    "UPDATE customer SET password_hash = ?, password_set = 1, updated_at = ? WHERE id = ?",
                    security.hashPassword(newPassword), Utils.nowIso(), customerId);
            return null;
        });
    }

    public Map<String, Object> requireCustomer(String authorization) {
        SecurityService.Principal principal = principal(authorization, SecurityService.ROLE_CUSTOMER);
        Map<String, Object> customer = db.read(conn ->
                Jdbc.queryOne(conn, "SELECT * FROM customer WHERE id = ?", principal.getSubjectId()));
        if (customer == null) {
            throw new UnauthorizedException("客户账号不存在");
        }
        return customer;
    }

    private SecurityService.Principal principal(String authorization, String expectedRole) {
        if (authorization == null || !authorization.toLowerCase().startsWith("bearer ")) {
            throw new UnauthorizedException("未登录或凭证缺失");
        }
        SecurityService.Principal principal = security.verifyToken(authorization.substring(7).trim());
        if (principal == null) {
            throw new UnauthorizedException("登录已失效，请重新登录");
        }
        if (!expectedRole.equals(principal.getRole())) {
            throw new UnauthorizedException("当前登录身份无权访问该接口");
        }
        return principal;
    }
}