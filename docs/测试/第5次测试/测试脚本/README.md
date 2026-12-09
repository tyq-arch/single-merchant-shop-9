# 测试脚本说明（ACP 阶段1-2）

> 编写人：缪茂锦（测试岗）　日期：2026-12-09
> 被测版本：`main` = `737efb6`
> 语言：Python 3.8+，**仅用标准库**（`urllib` / `json` / `sqlite3` / `threading`），无第三方依赖

---

## 一、目录

```
测试脚本/
├── 01-ACP阶段1-2测试.py       ★ 64 条用例主脚本（可独立运行）
├── README.md
└── 证据/
    └── acp-<时间戳>.json      每条用例的完整请求 + 响应 + 耗时
```

> 每条用例对应的**具体代码行**见 `../02-ACP测试用例.xlsx` 的「测试代码」列。

---

## 二、怎么跑

### 1. 起后端（干净数据目录）

```bash
cd backend-java
mvn -s <你的 settings.xml> -Dmaven.test.skip=true package

# 智能体 token 默认 acp-demo-token-2026
SHOP_AGENT_TOKEN=acp-demo-token-2026 \
SHOP_DATA_DIR=./data-agent \
java -jar target/shop-backend-1.0.0.jar --server.port=8000
```

### 2. 跑测试

```bash
python 测试脚本/01-ACP阶段1-2测试.py
```

### 3. 看结果

- 控制台逐条打印 `PASS / FAIL` 与耗时
- 结尾汇总 `X 条，通过 Y，失败 Z`，并列出失败清单
- 证据写到 `测试脚本/证据/acp-<时间戳>.json`

---

## 三、环境要求

| 项 | 要求 |
| --- | --- |
| 后端 | `127.0.0.1:8000` 已启动 |
| 智能体 token | `acp-demo-token-2026`（默认值，可用 `SHOP_AGENT_TOKEN` 覆盖） |
| 卖家账号 | `seller` / `seller123`（脚本用它建商品） |
| 数据目录 | **建议全新**；脚本自建类别、3 件商品、客户，用唯一后缀隔离，可重复跑 |
| 数据库路径 | 默认 `<工作区>/_runtime/jdata-agent/shop-v2.db`，可用 `SHOP_DATA_DIR` 覆盖 |
| Python | 3.8+，无需 pip 安装任何东西 |

> **为什么要读数据库**：并发用例（P02）要验证「库里只新增 1 条」，
> 只能直接查 `agent_cart` 表；I07 同理。

---

## 四、脚本结构

```python
# 公共封装
http(method, path, body, headers)   # 发请求，记录方法/路径/请求体/头/耗时/响应长度
agent(method, path, body, key)      # 带 agent 三件套头（Authorization / API-Version / Idempotency-Key）
case(cid, module, title, expected, status, raw, ok, note)  # 登记一条用例

# 业务辅助
publish(name, price, stock, attrs)  # 卖家发布商品
db_carts()                          # 直接查 agent_cart 行数
```

---

## 五、用例分布

| 模块 | 编号 | 条数 |
| --- | --- | ---: |
| 契约 Schema | K01~K12 | 12 |
| 发现文档一致性 | D01~D04 | 4 |
| 跨体系鉴权隔离 | S01~S07 | 7 |
| 幂等 | I01~I07 | 7 |
| 并发 | P01~P04 | 4 |
| 金额精度 | M01~M05 | 5 |
| 实时一致性 | R01~R05 | 5 |
| 结构化属性 | A01~A04 | 4 |
| 原商城回归 | G01~G05 | 5 |
| 分页 | F01~F05 | 5 |
| 购物车取消与替换 | C01~C06 | 6 |
| **合计** | | **64** |

---

## 六、预期结果

```
ACP 阶段1-2：64 条，通过 63，失败 1
失败：P02 8 线程同 key 并发 → 库里只新增 1 条（实际 +8，属真实缺陷）
```

> 若与实际不一致，先确认：
> ① 后端是否是新起的干净库；② agent token 是否为默认值；③ 被测版本是否为 `737efb6`。

---

## 七、断言语义提醒（避免误判）

| 现象 | 说明 |
| --- | --- |
| 未传 `buyer` 时响应不返回该字段 | 需求写明可选，正常 |
| `size=200` 返回 400 | 协议规定 size ≤ 100，正常 |
| 取消后检索返回 404 | 协议规定已取消购物车不可再访问，正常 |
| 建购物车后库存不变 | 智能体购物车是估算，不扣库存（AC-009），正常 |

---

## 八、等价命令（Windows PowerShell）

```powershell
$env:SHOP_DATA_DIR = ".\data-agent"
$env:SHOP_AGENT_TOKEN = "acp-demo-token-2026"
java -jar target\shop-backend-1.0.0.jar --server.port=8000

python 测试脚本\01-ACP阶段1-2测试.py
```
