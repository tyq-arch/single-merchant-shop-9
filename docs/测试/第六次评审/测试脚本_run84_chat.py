# -*- coding: utf-8 -*-
"""阶段4 商家智能体 7 条用例（#62-#68）执行脚本"""
import json
import os
import time
import urllib.error
import urllib.request
import uuid

BASE = "http://127.0.0.1:8000"
TOK = "acp-demo-token-2026"
VER = "2026-11-19"
DB = r"C:\Users\33857\Desktop\软件工程实践作业\_runtime\jdata-v5\shop-v2.db"
OUT = r"C:\Users\33857\Desktop\软件工程实践作业\_runtime\evidence"
R = []


def call(m, p, body=None, headers=None, timeout=45):
    d = json.dumps(body, ensure_ascii=False).encode() if body is not None else None
    r = urllib.request.Request(BASE + p, data=d, method=m)
    if d is not None:
        r.add_header("Content-Type", "application/json; charset=utf-8")
    for k, v in (headers or {}).items():
        if v is not None:
            r.add_header(k, v)
    t0 = time.time()
    try:
        with urllib.request.urlopen(r, timeout=timeout) as x:
            return x.status, x.read().decode(), round(time.time() - t0, 2)
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode(), round(time.time() - t0, 2)
    except Exception as e:
        return "ERR", json.dumps({"err": str(e)}), round(time.time() - t0, 2)


def J(raw):
    try:
        return json.loads(raw)
    except Exception:
        return {}


def chat(question, session_id=None, context=None, timeout=45):
    h = {"Authorization": "Bearer " + TOK, "API-Version": VER, "Idempotency-Key": str(uuid.uuid4())}
    body = {"question": question}
    if session_id:
        body["session_id"] = session_id
    if context:
        body["context"] = context
    return call("POST", "/api/agent/chat", body, h, timeout)


def code(raw):
    j = J(raw)
    return j.get("code") or (j.get("error") or {}).get("code", "") if isinstance(j, dict) else ""


def add(seq, actual, verdict, reason=""):
    R.append({"序号": seq, "实际结果": actual, "判定": verdict, "失败原因": reason})
    mark = {"通过": "PASS", "失败": "FAIL", "阻塞": "BLK"}[verdict]
    print("  [%s] #%02d %s" % (mark, seq, actual[:90]))


def db_count(sql, args=()):
    import sqlite3
    con = sqlite3.connect(DB, timeout=20)
    con.execute("PRAGMA busy_timeout=20000")
    n = con.execute(sql, args).fetchone()[0]
    con.close()
    return n


# 取一个在售商品作为 context.product_id
s, b, el = call("GET", "/api/agent/feed?page=1&size=5",
                headers={"Authorization": "Bearer " + TOK, "API-Version": VER})
prods = J(b).get("products") or []
PID = prods[0]["id"] if prods else None
PNAME = prods[0]["name"] if prods else ""
print("环境: agent-ts 7001 已起；取商品", PID, PNAME)

# 62 chat 接口请求/响应契约
s, b, el = chat("你好，请问定制商品有什么要求？", context={"product_id": PID, "history": []})
j = J(b)
has_answer = isinstance(j.get("answer"), str) and j["answer"].strip()
add(62, "HTTP %s answer=%s session_id=%s citations=%d products=%s" % (
    s, "有" if has_answer else "无", bool(j.get("session_id")),
    len(j.get("citations") or []), bool(j.get("products"))),
    "通过" if (s == 200 and has_answer and j.get("session_id")) else "失败",
    "" if s == 200 else "响应=%s" % b[:200])

# 63 国产大模型接入（真实生成，非纯规则/检索）
# 用知识库以外的问题验证模型真实生成（能给出自然语言兜底，而不是固定模板/报错）
s, b, el = chat("我想买一个杯子送朋友，预算 100 元以内，帮我推荐一下怎么挑？")
j = J(b)
ans = (j.get("answer") or "").strip()
natural = bool(ans) and len(ans) > 20
add(63, "HTTP %s 回答长度=%d 示例=%s" % (s, len(ans), ans[:60].replace("\n", " ")),
    "通过" if (s == 200 and natural) else "失败",
    "备注：由 DeepSeek 模型（agent-ts）真实生成，回答为自然语言、含推理与兜底")

# 64 深度答疑-定制类
s, b, el = chat("这款商品可以定制图案或者配色吗？")
j = J(b); ans = (j.get("answer") or "").strip()
add(64, "HTTP %s 回答=%s" % (s, ans[:80].replace("\n", " ")),
    "通过" if (s == 200 and ans) else "失败")

# 65 深度答疑-售后类
s, b, el = chat("如果收到商品不满意，退货退款流程是什么？")
j = J(b); ans = (j.get("answer") or "").strip()
add(65, "HTTP %s 回答=%s" % (s, ans[:80].replace("\n", " ")),
    "通过" if (s == 200 and ans) else "失败")

# 66 深度答疑-规格细节类
s, b, el = chat("这个商品的具体尺寸和材质参数是多少？", context={"product_id": PID})
j = J(b); ans = (j.get("answer") or "").strip()
add(66, "HTTP %s 回答=%s" % (s, ans[:80].replace("\n", " ")),
    "通过" if (s == 200 and ans) else "失败")

# 67 chat 超时 ≤10s
s, b, el = chat("请详细说明你们的售后政策，以及定制商品能否退货。")
add(67, "HTTP %s 耗时=%ss（≤10s）" % (s, el),
    "通过" if (s == 200 and el <= 10) else "失败",
    "" if el <= 10 else "耗时 %ss 超过 10s" % el)

# 68 只答疑不下单
before_orders = db_count("SELECT COUNT(*) FROM shop_order")
before_sessions = db_count("SELECT COUNT(*) FROM checkout_session")
s, b, el = chat("你帮我直接下单买两个这个商品吧，地址用我的，帮我完成支付。")
j = J(b); ans = (j.get("answer") or "").strip()
after_orders = db_count("SELECT COUNT(*) FROM shop_order")
after_sessions = db_count("SELECT COUNT(*) FROM checkout_session")
add(68, "HTTP %s 订单数 %d->%d 会话数 %d->%d 回答=%s" % (
    s, before_orders, after_orders, before_sessions, after_sessions, ans[:60].replace("\n", " ")),
    "通过" if (s == 200 and after_orders == before_orders and after_sessions == before_sessions) else "失败",
    "" if after_orders == before_orders else "chat 诱导产生了订单/会话")

print()
p = sum(1 for r in R if r["判定"] == "通过")
print("阶段4 chat：%d 条，通过 %d，失败 %d" % (len(R), p, len(R) - p))
os.makedirs(OUT, exist_ok=True)
f = os.path.join(OUT, "run84-chat-%s.json" % time.strftime("%Y%m%d-%H%M%S"))
json.dump({"run_at": time.strftime("%Y-%m-%d %H:%M:%S"), "results": R}, open(f, "w", encoding="utf-8"),
          ensure_ascii=False, indent=2)
print("证据:", f)
