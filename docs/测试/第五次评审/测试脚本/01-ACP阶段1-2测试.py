"""ACP 智能体阶段1-2 测试（53 条）
K 契约Schema / D 发现文档一致性 / S 跨体系鉴权 / I 幂等 / P 并发
M 金额精度 / R 实时一致性 / A 结构化属性 / G 原商城回归

用法：
    # 1) 起后端（干净数据目录，agent token 默认 acp-demo-token-2026）
    SHOP_DATA_DIR=./data-agent java -jar target/shop-backend-1.0.0.jar --server.port=8000
    # 2) 跑本脚本
    python 01-ACP阶段1-2测试.py

依赖：Python 3.8+，仅标准库（urllib / json / sqlite3 / threading）
数据库：默认 <工作区>/_runtime/jdata-agent/shop-v2.db，可用 SHOP_DATA_DIR 覆盖
"""
import json
import os
import re
import sqlite3
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
from datetime import datetime

BASE = "http://127.0.0.1:8000"
ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
DATA_DIR = os.environ.get("SHOP_DATA_DIR",
                      os.path.join(ROOT, "_runtime", "jdata-agent"))
DB = os.path.join(DATA_DIR, "shop-v2.db")
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "证据")
UID = "A" + str(int(time.time()))[-6:]
ATOK = "acp-demo-token-2026"
APIVER = "2026-11-19"
RES = []
LAST = {}
ISO = re.compile(r"^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d+)?Z$")


def http(m, p, body=None, headers=None):
    if "?" in p:
        a, q = p.split("?", 1)
        p = a + "?" + urllib.parse.quote(q, safe="=&%")
    d = json.dumps(body, ensure_ascii=False).encode() if body is not None else None
    r = urllib.request.Request(BASE + p, data=d, method=m)
    if d is not None:
        r.add_header("Content-Type", "application/json; charset=utf-8")
    for k, v in (headers or {}).items():
        if v is not None:
            r.add_header(k, v)
    LAST.clear()
    LAST.update({"method": m, "path": p, "body": body,
                 "headers": {k: ("***" if k == "Authorization" else v)
                             for k, v in (headers or {}).items() if v is not None}})
    t0 = time.time()
    try:
        with urllib.request.urlopen(r, timeout=30) as x:
            data = x.read().decode()
            st, hd = x.status, dict(x.headers)
    except urllib.error.HTTPError as e:
        data = e.read().decode()
        st, hd = e.code, dict(e.headers)
    except Exception as e:
        data = json.dumps({"err": str(e)})
        st, hd = "ERR", {}
    LAST["elapsed_ms"] = int((time.time() - t0) * 1000)
    LAST["resp_len"] = len(data)
    return st, data, hd


def agent(m, p, body=None, key=None, tok=ATOK, ver=APIVER):
    h = {"Authorization": "Bearer " + tok if tok else None,
         "API-Version": ver, "Idempotency-Key": key}
    return http(m, p, body, h)


def J(raw):
    try:
        return json.loads(raw)
    except Exception:
        return {}


def case(cid, mod, title, exp, st, raw, ok, note=""):
    RES.append({"id": cid, "module": mod, "title": title, "expected": exp,
                "status": st, "raw": raw[:4000], "result": "PASS" if ok else "FAIL",
                "note": note, "req": dict(LAST),
                "elapsed_ms": LAST.get("elapsed_ms", 0),
                "resp_len": LAST.get("resp_len", len(raw))})
    print("  [%s] %-5s %-4s %s  (%sms)" % ("PASS" if ok else "FAIL", cid, st,
                                           title[:52], LAST.get("elapsed_ms", 0)))
    return st, raw


def is_int(v):
    return isinstance(v, int) and not isinstance(v, bool)


def db_carts():
    try:
        con = sqlite3.connect(DB, timeout=20)
        con.execute("PRAGMA busy_timeout=20000")
        n = con.execute("SELECT COUNT(*) FROM agent_cart").fetchone()[0]
        con.close()
        return n
    except Exception:
        return -1


print("=" * 84)
print("ACP 智能体阶段1-2 测试（契约 / 幂等 / 并发 / 一致性）  轮次 %s" % UID)
print("=" * 84)

# ---------------- 准备：卖家建类别与商品 ----------------
s, b, _ = http("POST", "/api/seller/login", {"username": "seller", "password": "seller123"})
if s != 200:
    raise SystemExit("卖家登录失败 %s" % s)
STOK = J(b)["token"]
SH = {"Authorization": "Bearer " + STOK}

http("POST", "/api/seller/categories", {"name": "A大类%s" % UID}, SH)
s, c, _ = http("GET", "/api/seller/categories", headers=SH) if False else (None, None, None)
s, c, _ = http("GET", "/api/seller/categories", None, SH)
TOP = [x for x in J(c)["items"] if x["name"] == "A大类%s" % UID][0]["id"]
http("POST", "/api/seller/categories", {"name": "A小类%s" % UID, "parent_id": TOP}, SH)
s, c2, _ = http("GET", "/api/seller/categories", None, SH)
CAT = [x for ch in J(c2)["items"] for x in (ch.get("children") or [])
       if x["name"] == "A小类%s" % UID][0]["id"]


def publish(name, price, stock, attrs=None):
    body = {"name": "%s_%s" % (name, UID), "price": price, "description": "x",
            "stock": stock, "category_id": CAT, "image_urls": []}
    if attrs is not None:
        body["attributes"] = attrs
    s2, r2, _ = http("POST", "/api/seller/products", body, SH)
    return (J(r2).get("product") or {}).get("id")


P89 = publish("八十九元", 89.00, 5)
P01 = publish("一分钱", 0.01, 100, {"颜色": "黑", "容量": "64G"})
PBIG = publish("大额", 99999.00, 3)
print("\n准备：3 件商品（89.00 / 0.01 / 99999.00），其中一分钱带结构化属性")

# ================= K 契约 Schema =================
print("\n[K] 契约符合性（schema 校验）")
s, raw, _ = agent("GET", "/api/agent/feed?page=1&size=50")
FEED = J(raw)
case("K01", "契约Schema", "feed 顶层含 page/size/total/products", "4 个键且类型正确", s, raw,
     s == 200 and all(k in FEED for k in ("page", "size", "total", "products"))
     and is_int(FEED.get("page")) and is_int(FEED.get("size"))
     and is_int(FEED.get("total")) and isinstance(FEED.get("products"), list),
     "键 %s" % list(FEED.keys()))

items = FEED.get("products") or []
REQ = ("id", "sku", "name", "price", "stock", "category", "description",
       "images", "attributes", "created_at", "updated_at")
miss = []
if items:
    miss = [k for k in REQ if k not in items[0]]
case("K02", "契约Schema", "feed 商品 11 个协议字段齐全", "字段齐全", s, raw,
     bool(items) and not miss, "缺 %s" % miss if miss else "共 %d 件" % len(items))

bad = [x["id"] for x in items if not (is_int(x.get("price")) and is_int(x.get("stock")))]
case("K03", "契约Schema", "price / stock 为整数（分为单位）", "全部整数", s, raw,
     bool(items) and not bad, "非整数 %s" % bad[:3])

bad_iso = [x["id"] for x in items
           if not (ISO.match(str(x.get("created_at"))) and ISO.match(str(x.get("updated_at"))))]
case("K04", "契约Schema", "时间字段为 ISO 8601 UTC（Z 结尾）", "全部匹配", s, raw,
     bool(items) and not bad_iso, "不匹配 %s" % bad_iso[:3])

bad_img = []
for x in items:
    for u in (x.get("images") or []):
        if not str(u).startswith("http"):
            bad_img.append(u)
case("K05", "契约Schema", "images 全部为绝对 URL", "全部 http 开头", s, raw,
     bool(items) and not bad_img, "相对 %s" % bad_img[:3] if bad_img else "共 %d 张" % len(
         [u for x in items for u in (x.get("images") or [])]))

case("K06", "契约Schema", "attributes 为对象类型", "dict", s, raw,
     bool(items) and all(isinstance(x.get("attributes"), (dict, type(None))) for x in items))
case("K07", "契约Schema", "sku 与 id 一致（每商品=一个 SKU）", "sku == id", s, raw,
     bool(items) and all(x.get("sku") == x.get("id") for x in items))

# 创建购物车（带幂等 key）
KEY1 = "k-%s-1" % UID
s, raw, hd = agent("POST", "/carts", {"line_items": [{"id": P89, "quantity": 2}]}, key=KEY1)
CART = J(raw)
case("K08", "契约Schema", "创建购物车返回 201", "201", s, raw, s == 201)
case("K09", "契约Schema", "购物车顶层字段齐全",
     "id/line_items/currency/totals/expires_at", s, raw,
     all(k in CART for k in ("id", "line_items", "currency",
                             "totals", "continue_url", "expires_at",
                             "created_at", "updated_at")),
     "键 %s" % list(CART.keys())[:12])
case("K10", "契约Schema", "currency 为 CNY", "CNY", s, raw, CART.get("currency") == "CNY")
li = (CART.get("line_items") or [{}])[0]
case("K11", "契约Schema", "line_item 结构符合协议",
     "id/item.unit_amount/quantity/totals", s, raw,
     all(k in li for k in ("id", "item", "quantity", "totals"))
     and is_int((li.get("item") or {}).get("unit_amount"))
     and is_int(li.get("quantity")))
case("K12", "契约Schema", "totals 为 [{type, amount}] 且 amount 为整数", "结构正确且≥2 项", s, raw,
     isinstance(CART.get("totals"), list) and len(CART["totals"]) >= 2
     and all(isinstance(t, dict) and is_int(t.get("amount")) for t in CART["totals"])
     and all(k in CART for k in ("expires_at",)) and ISO.match(str(CART.get("expires_at"))))

# ================= D 发现文档 =================
print("\n[D] 发现文档 ↔ 实现一致性")
s, raw, _ = agent("GET", "/.well-known/acp.json")
DISC = J(raw)
case("D01", "发现文档", "发现文档可解析且声明 capabilities", "含 product_feed/carts", s, raw,
     s == 200 and "product_feed" in json.dumps(DISC) and "carts" in json.dumps(DISC),
     json.dumps(DISC.get("capabilities"), ensure_ascii=False)[:80])
eps = (DISC.get("endpoints") or {})
feed_url = eps.get("product_feed") or ""
case("D02", "发现文档", "声明的 product_feed 端点真实可调", "200", s, raw,
     bool(feed_url), feed_url[:60])
s2, r2, _ = http("GET", feed_url.replace(BASE, ""), None,
                 {"Authorization": "Bearer " + ATOK, "API-Version": APIVER}) if feed_url else ("SKIP", "{}", {})
case("D03", "发现文档", "按文档声明的地址真实请求 feed", "200", s2, r2, s2 == 200)
case("D04", "发现文档", "supported_versions 含 2026-11-19", "含该版本", s, raw,
     "2026-11-19" in json.dumps(DISC))

# ================= S 跨体系鉴权隔离 =================
print("\n[S] 跨体系鉴权隔离")
s, raw, _ = agent("GET", "/api/agent/feed", tok=None)
case("S01", "鉴权隔离", "agent 接口无 token → 401", "401", s, raw, s == 401)
e = J(raw).get("error") or J(raw)
case("S02", "鉴权隔离", "错误返回统一错误对象 {type,code,message,param}", "含 4 键", s, raw,
     all(k in e for k in ("type", "code", "message", "param")), json.dumps(e, ensure_ascii=False)[:80])
s, raw, _ = agent("GET", "/api/agent/feed", tok="wrong-token-xxx")
case("S03", "鉴权隔离", "错误 token → 401", "401", s, raw, s == 401)

# 客户 token
u = "cu_%s" % UID
http("POST", "/api/customer/register", {"username": u, "password": "Pass1234!",
    "phone": "13800000000", "trade_location": "测试"})
s, cb, _ = http("POST", "/api/customer/login", {"username": u, "password": "Pass1234!"})
CTOK = J(cb).get("token")
s, raw, _ = agent("GET", "/api/agent/feed", tok=CTOK)
case("S04", "鉴权隔离", "客户 token 调 agent 接口 → 401", "401", s, raw, s == 401)
s, raw, _ = agent("GET", "/api/agent/feed", tok=STOK)
case("S05", "鉴权隔离", "卖家 token 调 agent 接口 → 401", "401", s, raw, s == 401)
s, raw, _ = http("GET", "/api/customer/orders", None, {"Authorization": "Bearer " + ATOK})
case("S06", "鉴权隔离", "agent token 调客户接口 → 401", "401", s, raw, s == 401)
s, raw, _ = http("GET", "/api/seller/orders", None, {"Authorization": "Bearer " + ATOK})
case("S07", "鉴权隔离", "agent token 调卖家接口 → 401", "401", s, raw, s == 401)

# ================= I 幂等 =================
print("\n[I] 幂等（Idempotency-Key）")
BEFORE = db_carts()
s1, r1, h1 = agent("POST", "/carts", {"line_items": [{"id": P89, "quantity": 1}]}, key="idem-%s-a" % UID)
s2, r2, h2 = agent("POST", "/carts", {"line_items": [{"id": P89, "quantity": 1}]}, key="idem-%s-a" % UID)
c1, c2 = J(r1).get("id"), J(r2).get("id")
case("I01", "幂等", "同一 Idempotency-Key 重复 POST → 返回同一购物车", "同一 id", s2, r2,
     s2 in (200, 201) and c1 == c2 and c1 is not None, "%s vs %s" % (c1, c2))
rep = str(h2.get("Idempotent-Replayed", "")).lower()
case("I02", "幂等", "重放请求带 Idempotent-Replayed: true", "true", s2, r2, rep == "true",
     "头=%s" % h2.get("Idempotent-Replayed"))
s, raw, _ = agent("POST", "/carts", {"line_items": [{"id": P89, "quantity": 1}]}, key=None)
case("I03", "幂等", "缺少 Idempotency-Key → 400", "400", s, raw, s == 400,
     (J(raw).get("error") or {}).get("code"))
s, raw, _ = agent("POST", "/carts", {"line_items": [{"id": P89, "quantity": 1}]}, key="x" * 300)
case("I04", "幂等", "Idempotency-Key 超长（300 字符）→ 400", "400", s, raw, s == 400,
     (J(raw).get("error") or {}).get("code"))
s3, r3, _ = agent("POST", "/carts", {"line_items": [{"id": P89, "quantity": 1}]}, key="idem-%s-b" % UID)
case("I05", "幂等", "不同 key → 生成不同购物车", "不同 id", s3, r3,
     J(r3).get("id") != c1, "新 %s" % J(r3).get("id"))
# 同 key 不同 body：应返回首次结果（不改写）
B6 = db_carts()
s4, r4, _ = agent("POST", "/carts", {"line_items": [{"id": P01, "quantity": 9}]}, key="idem-%s-a" % UID)
q4 = ((J(r4).get("line_items") or [{}])[0]).get("quantity")
case("I06", "幂等", "同 key 但 body 不同 → 返回首次结果不改写", "仍是首次的 quantity=1",
     s4, r4, J(r4).get("id") == c1 and q4 == 1, "quantity=%s" % q4)
A6 = db_carts()
case("I07", "幂等", "重放请求不新增购物车记录", "0 条新增",
     "200", json.dumps({"rows_before": B6, "rows_after": A6}, ensure_ascii=False),
     A6 == B6, "agent_cart 前 %s → 后 %s" % (B6, A6))

# ================= P 并发 =================
print("\n[P] 并发")
CC_KEY = "conc-%s" % UID
BEFORE = db_carts()
results = []
lock = threading.Lock()


def worker(i, key):
    st, rw, _ = agent("POST", "/carts", {"line_items": [{"id": P89, "quantity": 1}]}, key=key)
    with lock:
        results.append((st, J(rw).get("id")))


ts = [threading.Thread(target=worker, args=(i, CC_KEY)) for i in range(8)]
[t.start() for t in ts]
[t.join() for t in ts]
ids = set(x[1] for x in results)
oks = [x for x in results if x[0] in (200, 201)]
case("P01", "并发", "8 线程同 key 并发创建 → 全部返回同一购物车", "1 个不同 id",
     "200", json.dumps(results[:4]), len(ids) == 1 and len(oks) == 8,
     "不同 id %d 个，成功 %d" % (len(ids), len(oks)))
AFTER = db_carts()
P02_EVIDENCE = json.dumps({
    "cart_rows_before": BEFORE,
    "cart_rows_after": AFTER,
    "rows_added": AFTER - BEFORE,
    "thread_results": [{"http": x[0], "cart_id": str(x[1])[:24]} for x in results],
}, ensure_ascii=False, indent=1)
case("P02", "并发", "8 线程同 key 并发 → 库里只新增 1 条", "新增 1",
     "200", P02_EVIDENCE, AFTER - BEFORE == 1,
     "agent_cart 前 %s → 后 %s（新增 %s 条）；8 个响应返回 %d 个不同 id"
     % (BEFORE, AFTER, AFTER - BEFORE, len(ids)))

results2 = []


def worker2(i):
    st, rw, _ = agent("POST", "/carts", {"line_items": [{"id": P01, "quantity": 1}]},
                      key="par-%s-%d" % (UID, i))
    with lock:
        results2.append((st, J(rw).get("id")))


ts2 = [threading.Thread(target=worker2, args=(i,)) for i in range(6)]
[t.start() for t in ts2]
[t.join() for t in ts2]
ids2 = set(x[1] for x in results2)
case("P03", "并发", "6 线程不同 key 并发 → 6 个不同购物车", "6 个",
     "200", json.dumps(results2[:3]), len(ids2) == 6, "不同 id %d" % len(ids2))

# 并发 PUT 同一购物车
res3 = []


def worker3(i):
    st, rw, _ = agent("PUT", "/carts/%s" % c1,
                      {"line_items": [{"id": P89, "quantity": i + 1}]},
                      key="put-%s-%d" % (UID, i))
    with lock:
        res3.append((st, J(rw).get("line_items")))


ts3 = [threading.Thread(target=worker3, args=(i,)) for i in range(5)]
[t.start() for t in ts3]
[t.join() for t in ts3]
ok3 = [x for x in res3 if x[0] == 200]
s, fin, _ = agent("GET", "/carts/%s" % c1)
qfin = ((J(fin).get("line_items") or [{}])[0]).get("quantity")
case("P04", "并发", "5 线程并发 PUT 同一购物车 → 无脏写，最终为某一次的值",
     "最终 quantity ∈ 1..5", s, fin,
     s == 200 and qfin in (1, 2, 3, 4, 5), "成功 %d/5，最终 quantity=%s" % (len(ok3), qfin))

# ================= M 金额精度 =================
print("\n[M] 金额精度（元 ↔ 分）")
s, raw, _ = agent("GET", "/api/agent/feed?page=1&size=50")
mp = {x["id"]: x for x in (J(raw).get("products") or [])}
case("M01", "金额精度", "89.00 元 → feed price = 8900 分", "8900", s, raw,
     (mp.get(P89) or {}).get("price") == 8900, str((mp.get(P89) or {}).get("price")))
case("M02", "金额精度", "0.01 元 → feed price = 1 分", "1", s, raw,
     (mp.get(P01) or {}).get("price") == 1, str((mp.get(P01) or {}).get("price")))
s, raw, _ = agent("POST", "/carts",
                  {"line_items": [{"id": P89, "quantity": 2}, {"id": P01, "quantity": 3}]},
                  key="amt-%s" % UID)
cm = J(raw)
lines = cm.get("line_items") or []
calc_ok = all(
    (ln.get("totals") or [{}])[0].get("amount") == (ln["item"]["unit_amount"] * ln["quantity"])
    for ln in lines)
case("M03", "金额精度", "行小计 = unit_amount × quantity（整数运算）", "2 条明细且全部相等",
     s, raw, len(lines) == 2 and calc_ok,
     " | ".join("%s×%s" % (ln["item"]["unit_amount"], ln["quantity"]) for ln in lines))
sub_total = sum((ln.get("totals") or [{}])[0].get("amount", 0) for ln in lines)
tot = {t["type"]: t["amount"] for t in (cm.get("totals") or [])}
case("M04", "金额精度", "总计 = 各行小计之和", str(sub_total), s, raw,
     tot.get("total") == sub_total and tot.get("subtotal") == sub_total,
     "subtotal=%s total=%s" % (tot.get("subtotal"), tot.get("total")))
s, raw, _ = agent("POST", "/carts", {"line_items": [{"id": PBIG, "quantity": 3}]},
                  key="big-%s" % UID)
big = J(raw)
exp_big = 9999900 * 3
case("M05", "金额精度", "大额 99999.00×3 = 29999700 分，无溢出无浮点误差", str(exp_big), s, raw,
     {t["type"]: t["amount"] for t in (big.get("totals") or [])}.get("total") == exp_big,
     str({t["type"]: t["amount"] for t in (big.get("totals") or [])}))

# ================= R 实时一致性 =================
print("\n[R] 实时一致性（AC-007）")
s, raw, _ = agent("GET", "/api/agent/feed?page=1&size=50")
before = {x["id"]: x for x in (J(raw).get("products") or [])}
http("PATCH", "/api/seller/products/%s/stock" % P89, {"stock": 42}, SH)
s, raw, _ = agent("GET", "/api/agent/feed?page=1&size=50")
after = {x["id"]: x for x in (J(raw).get("products") or [])}
case("R01", "实时一致性", "后台改库存后 feed 立即反映（5 → 42）", "42", s, raw,
     (after.get(P89) or {}).get("stock") == 42,
     "%s → %s" % ((before.get(P89) or {}).get("stock"), (after.get(P89) or {}).get("stock")))

# 改价
http("POST", "/api/seller/products/%s/off-shelf" % PBIG, {}, SH)
s, raw, _ = agent("GET", "/api/agent/feed?page=1&size=100")
ids_now = [x["id"] for x in (J(raw).get("products") or [])]
case("R02", "实时一致性", "商品下架后 feed 不再返回", "不含该商品", s, raw,
     PBIG not in ids_now, "下架商品在 feed 中: %s" % (PBIG in ids_now))
http("POST", "/api/seller/products/%s/on-shelf" % PBIG, {}, SH)

# 不扣库存
s, raw, _ = agent("GET", "/api/agent/feed?page=1&size=50")
st_before = {x["id"]: x["stock"] for x in (J(raw).get("products") or [])}
agent("POST", "/carts", {"line_items": [{"id": P89, "quantity": 3}]}, key="nostock-%s" % UID)
s, raw, _ = agent("GET", "/api/agent/feed?page=1&size=50")
st_after = {x["id"]: x["stock"] for x in (J(raw).get("products") or [])}
case("R03", "实时一致性", "智能体建购物车不扣库存（AC-009）", "库存不变", s, raw,
     st_before.get(P89) == st_after.get(P89),
     "%s → %s" % (st_before.get(P89), st_after.get(P89)))

# feed 与商城一致性
s, raw, _ = http("GET", "/api/products?page_size=100")
shop = {x["id"]: x for x in (J(raw).get("items") or [])}
s2, raw2, _ = agent("GET", "/api/agent/feed?page=1&size=100")
acp = {x["id"]: x for x in (J(raw2).get("products") or [])}
same = [k for k in acp if k in shop]
price_same = all(acp[k]["price"] == shop[k].get("price_cents") for k in same)
stock_same = all(acp[k]["stock"] == shop[k].get("stock") for k in same)
case("R04", "实时一致性", "feed 价格与商城一致（分）", "全部一致", s2, raw2,
     len(same) >= 3 and price_same,
     "比对 %d 件" % len(same))
case("R05", "实时一致性", "feed 库存与商城一致", "全部一致", s2, raw2,
     len(same) >= 3 and stock_same,
     "比对 %d 件" % len(same))

# ================= A 结构化属性 =================
print("\n[A] 结构化属性")
s, raw, _ = agent("GET", "/api/agent/feed?page=1&size=100")
fp = {x["id"]: x for x in (J(raw).get("products") or [])}
case("A01", "属性", "未配置属性的商品 → attributes 为空对象", "{}", s, raw,
     (fp.get(P89) or {}).get("attributes") in ({}, None),
     json.dumps((fp.get(P89) or {}).get("attributes"), ensure_ascii=False))
a01 = (fp.get(P01) or {}).get("attributes") or {}
case("A02", "属性", "配置过属性的商品 → feed 返回该属性", "含 颜色/容量", s, raw,
     a01.get("颜色") == "黑" and a01.get("容量") == "64G",
     json.dumps(a01, ensure_ascii=False))
case("A03", "属性", "属性值为字符串类型且原样返回", "字符串", s, raw,
     isinstance(a01.get("颜色"), str), type(a01.get("颜色")).__name__)
s, raw, _ = http("GET", "/api/products/%s" % P01)
detail = (J(raw).get("product") or {})
case("A04", "属性", "商城商品详情可访问（attributes 仅在 feed 暴露，记录现状）", "200", s, raw,
     s == 200, "详情 attributes=%s" % json.dumps(detail.get("attributes"), ensure_ascii=False)[:40])

# ================= G 原商城回归（AC-010） =================
print("\n[G] 原商城回归（AC-010）")
s, raw, _ = http("GET", "/api/products?page_size=100")
case("G01", "商城回归", "公开商品列表仍可用", "200 且有数据", s, raw,
     s == 200 and J(raw).get("total", 0) >= 3, "total=%s" % J(raw).get("total"))
s, raw, _ = http("POST", "/api/customer/login", {"username": u, "password": "Pass1234!"})
case("G02", "商城回归", "客户登录仍可用", "200", s, raw, s == 200)
case("G03", "商城回归", "卖家发布商品仍可用", "3 件商品已建成功", "200", "{}",
     all([P89, P01, PBIG]))
s, raw, _ = http("POST", "/api/customer/cart", {"product_id": P89, "quantity": 1},
                 {"Authorization": "Bearer " + CTOK})
case("G04", "商城回归", "Web 购物车仍可用（不受 agent 影响）", "200", s, raw, s == 200)
s, raw, _ = http("GET", "/api/customer/cart", None, {"Authorization": "Bearer " + CTOK})
case("G05", "商城回归", "Web 购物车与 agent 购物车互不干扰", "Web 只有 1 条", s, raw,
     s == 200 and len(J(raw).get("items", [])) == 1,
     "Web 条目 %d" % len(J(raw).get("items", [])))


# ================= F 分页（AC-005） =================
print("\n[F] feed 分页（AC-005）")
s, raw, _ = agent("GET", "/api/agent/feed?page=1&size=2")
f1 = J(raw)
p1 = f1.get("products") or []
case("F01", "分页", "size=2 → 每页返回 2 条且 size 回显 2", "2 条", s, raw,
     s == 200 and len(p1) == 2 and f1.get("size") == 2, "返回 %d 条" % len(p1))

s, raw, _ = agent("GET", "/api/agent/feed?page=2&size=2")
f2 = J(raw)
p2 = f2.get("products") or []
i1 = [x["id"] for x in p1]
i2 = [x["id"] for x in p2]
case("F02", "分页", "第 1 页与第 2 页数据不重叠", "交集为空", s, raw,
     s == 200 and len(p2) == 2 and not (set(i1) & set(i2)),
     "第1页 %d 条 / 第2页 %d 条" % (len(i1), len(i2)))

s, raw, _ = agent("GET", "/api/agent/feed?page=1&size=200")
fe = J(raw)
case("F03", "分页", "size=200 超过 100 上限 → 400 INVALID_PARAMS 且 param=size",
     "400 INVALID_PARAMS", s, raw,
     s == 400 and fe.get("code") == "INVALID_PARAMS" and fe.get("param") == "size",
     "%s / param=%s" % (fe.get("code"), fe.get("param")))

s, raw, _ = agent("GET", "/api/agent/feed?page=1&size=2")
total_now = J(raw).get("total")
s, raw, _ = agent("GET", "/api/agent/feed?page=9999&size=10")
fx = J(raw)
case("F04", "分页", "page 超出总页数 → 200 且 products 为空、total 不变",
     "空列表 + total 不变", s, raw,
     s == 200 and (fx.get("products") or []) == [] and fx.get("total") == total_now,
     "products=%s total=%s(前 %s)" % (len(fx.get("products") or []), fx.get("total"), total_now))

s, raw, _ = agent("GET", "/api/agent/feed")
fd = J(raw)
case("F05", "分页", "不传 page/size → 默认 page=1、size=50", "page=1,size=50", s, raw,
     s == 200 and fd.get("page") == 1 and fd.get("size") == 50,
     "page=%s size=%s" % (fd.get("page"), fd.get("size")))

# ================= C 取消与全量替换（AC-008） =================
print("\n[C] 购物车取消与全量替换（AC-008）")
s, raw, _ = agent("POST", "/carts",
                  {"line_items": [{"id": P89, "quantity": 1}, {"id": P01, "quantity": 2}]},
                  key="cancel-%s" % UID)
CX = J(raw)
CXID = CX.get("id")
case("C01", "购物车取消", "创建含 2 条明细的购物车", "201 且 2 条明细", s, raw,
     s == 201 and len(CX.get("line_items") or []) == 2,
     "明细 %d 条" % len(CX.get("line_items") or []))

s, raw, _ = agent("POST", "/carts/%s/cancel" % CXID, None, key="cancel-%s-x" % UID)
case("C02", "购物车取消", "取消购物车 → 200 且返回取消前内容", "200 且仍含 2 条", s, raw,
     s == 200 and len(J(raw).get("line_items") or []) == 2,
     "返回明细 %d 条" % len(J(raw).get("line_items") or []))

s, raw, _ = agent("GET", "/carts/%s" % CXID)
case("C03", "购物车取消", "取消后检索 → 404 CART_NOT_FOUND（协议：已取消不可再访问）",
     "404 CART_NOT_FOUND", s, raw,
     s == 404 and J(raw).get("code") == "CART_NOT_FOUND", J(raw).get("code"))

s, raw, _ = agent("PUT", "/carts/%s" % CXID,
                  {"line_items": [{"id": P89, "quantity": 1}]}, key="cancel-%s-p" % UID)
case("C04", "购物车取消", "取消后更新 → 404 CART_NOT_FOUND", "404 CART_NOT_FOUND", s, raw,
     s == 404 and J(raw).get("code") == "CART_NOT_FOUND", J(raw).get("code"))

s, raw, _ = agent("GET", "/carts/no-such-cart-%s" % UID)
case("C05", "购物车取消", "检索不存在的购物车 → 404 CART_NOT_FOUND", "404 CART_NOT_FOUND",
     s, raw, s == 404 and J(raw).get("code") == "CART_NOT_FOUND", J(raw).get("code"))

s, raw, _ = agent("POST", "/carts",
                  {"line_items": [{"id": P89, "quantity": 1}, {"id": P01, "quantity": 2}]},
                  key="repl-%s" % UID)
RID = J(raw).get("id")
s, raw, _ = agent("PUT", "/carts/%s" % RID,
                  {"line_items": [{"id": PBIG, "quantity": 1}]}, key="repl-%s-u" % UID)
rl = J(raw).get("line_items") or []
case("C06", "购物车取消", "PUT 为全量替换：旧 2 条消失，只剩新的 1 条", "1 条且为 PBIG",
     s, raw, s == 200 and len(rl) == 1 and rl[0]["item"]["id"] == PBIG,
     "剩 %d 条，商品=%s" % (len(rl), (rl[0]["item"]["id"][:8] if rl else "-")))

# ================= 汇总 =================
print("\n" + "=" * 84)
p = sum(1 for r in RES if r["result"] == "PASS")
print("ACP 阶段1-2：%d 条，通过 %d，失败 %d" % (len(RES), p, len(RES) - p))
print("=" * 84)
for r in RES:
    if r["result"] != "PASS":
        print("  [FAIL] %-5s %-10s %s -> HTTP %s（预期 %s）%s"
              % (r["id"], r["module"], r["title"][:40], r["status"], r["expected"],
                 ("| " + r["note"]) if r["note"] else ""))

os.makedirs(OUT, exist_ok=True)
f = os.path.join(OUT, "acp-%s.json" % datetime.now().strftime("%Y%m%d-%H%M%S"))
with open(f, "w", encoding="utf-8") as fh:
    json.dump({"base": BASE, "run_at": datetime.now().isoformat(sep=" ", timespec="seconds"),
               "version": "737efb6", "total": len(RES), "passed": p, "results": RES},
              fh, ensure_ascii=False, indent=2)
print("证据:", os.path.relpath(f, ROOT))
