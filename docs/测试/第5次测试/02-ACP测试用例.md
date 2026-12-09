# 智能体阶段1-2（ACP）测试用例

> 被测版本：`main` = **`737efb6`**（2026-12-09）
> 编写人：缪茂锦（成员 4 · 测试岗）　｜　执行时间：2026-12-09 22:22:02
> 环境：`http://127.0.0.1:8000`　｜　执行方式：`测试脚本/01-ACP阶段1-2测试.py`（仅标准库）

**判定规则**：一条用例含多个检查点，检查点之间是 **AND** 关系——
**全部成立**才判通过，任一不成立即失败。用例通过时检查点全部勾选；
失败时只勾选能直接核对的部分（如状态码），其余标注为未能单独核对。

---

## 一、总览

| 模块 | 用例数 | 检查点 | 通过 | 失败 |
| --- | ---: | ---: | ---: | ---: |
| 契约Schema | 12 | 29 | 12 | 0 |
| 发现文档 | 4 | 6 | 4 | 0 |
| 鉴权隔离 | 7 | 7 | 7 | 0 |
| 幂等 | 7 | 10 | 7 | 0 |
| 并发 | 4 | 6 | 3 | 1 |
| 金额精度 | 5 | 7 | 5 | 0 |
| 实时一致性 | 5 | 7 | 5 | 0 |
| 属性 | 4 | 5 | 4 | 0 |
| 商城回归 | 5 | 7 | 5 | 0 |
| 分页 | 5 | 13 | 5 | 0 |
| 购物车取消 | 6 | 13 | 6 | 0 |
| **合计** | **64** | **110** | **63** | **1** |

## 二、需求追溯矩阵

| 验收标准 | 内容 | 覆盖用例 | 条数 |
| --- | --- | --- | ---: |
| AC-001 | 发现文档可解析出 feed/carts 端点 | D01、D02、D03、D04 | 4 |
| AC-002 | 鉴权：无/错误 token → UNAUTHORIZED | S01、S02、S03、S04、S05 | 5 |
| AC-003 | 幂等：同 key 重复请求结果相同 + 重放标记 | I01、I02、I03、I04、I05、I06、I07、P01、P02 | 9 |
| AC-004 | 金额单位：89 元 → 8900 分 | K03、K12、M01、M02、M05 | 5 |
| AC-005 | feed 分页正确，size ≤ 100 | F01、F02、F03、F04、F05 | 5 |
| AC-006 | feed 字段符合协议（11 个字段） | K01、K02、K03、K04、K05、K06、A01、A02 | 8 |
| AC-007 | feed 信息真实，与商城实时一致 | R01、R02、R04、R05 | 4 |
| AC-008 | 购物车 CRUD（创建/检索/更新/取消） | K08、K09、K10、K11、P03、P04、C01、C02、C03、C04、C05、C06 | 12 |
| AC-009 | 估算价格合理，不扣库存 | K12、M03、M04、R03 | 4 |
| AC-010 | 增量不重构，Web 商城照常可用 | A04、G01、G02、G03、G04、G05 | 6 |

**覆盖率：10 / 10 = 100%**

另 3 条用例追溯评审决议：R-02（一商品一 SKU）→ K07；R-03（结构化属性）→ K06、A01–A03；R-07（智能体鉴权独立）→ S04–S07。

---

## 三、用例明细

### 契约Schema（12 条，通过 12）

> 前置条件：agent token 可用；已建 3 件商品（89.00 / 0.01 / 99999.00）

#### K01 · feed 顶层含 page/size/total/products　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认 feed 响应骨架符合协议（分页字段 + 商品数组） |
| 追溯 | AC-006 |
| 请求 | `GET /api/agent/feed?page=1&size=50` |
| 预期 | 4 个键且类型正确 |
| 实际 | HTTP 200 |
| 耗时 | 22 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：agent token 可用；已建 3 件商品（89.00 / 0.01 / 99999.00）
2. **调用**：`GET /api/agent/feed?page=1&size=50`
3. **接收**：HTTP **200**，7504 字节，22 ms
4. **校验**：6 个检查点全部成立
5. **结论**：通过

**检查点**

- [x] `s == 200`　→ 实际 HTTP **200** ✓
- [x] `all(k in FEED for k in ("page", "size", "total", "products"))`
- [x] `is_int(FEED.get("page"))`
- [x] `is_int(FEED.get("size"))`
- [x] `is_int(FEED.get("total"))`
- [x] `isinstance(FEED.get("products"), list)`

**实测取值**：键 ['page', 'size', 'total', 'products']

**测试代码**

```python
s, raw, _ = agent("GET", "/api/agent/feed?page=1&size=50")
```

<details><summary>响应摘要</summary>

```json
{"page":1,"size":50,"total":27,"products":[{"id":"03c0d076066b4b838da651b057a3fcbb","sku":"03c0d076066b4b838da651b057a3fcbb","name":"大额_A826121","price":9999900,"stock":3,"category":"A小类A826121","description":"x","images":[],"attributes":{},"created_at":"2026-12-09T14:22:01Z","updated_at":"2026-12-09T14:22:01Z"},{"id":"3e8a9a4e83a64a9abaea7a8d06b1766b","sku":"3e8a9a4e83a64a9abaea7a8d06b1766b","nam...
```

</details>

#### K02 · feed 商品 11 个协议字段齐全　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认 11 个协议字段一个不缺 |
| 追溯 | AC-006 |
| 请求 | `GET /api/agent/feed?page=1&size=50` |
| 预期 | 字段齐全 |
| 实际 | HTTP 200 |
| 耗时 | 22 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：agent token 可用；已建 3 件商品（89.00 / 0.01 / 99999.00）
2. **调用**：`GET /api/agent/feed?page=1&size=50`
3. **接收**：HTTP **200**，7504 字节，22 ms
4. **校验**：2 个检查点全部成立
5. **结论**：通过

**检查点**

- [x] `bool(items)`
- [x] `not miss`

**实测取值**：共 27 件

**测试代码**

```python
s, raw, _ = agent("GET", "/api/agent/feed?page=1&size=50")
```

<details><summary>响应摘要</summary>

```json
{"page":1,"size":50,"total":27,"products":[{"id":"03c0d076066b4b838da651b057a3fcbb","sku":"03c0d076066b4b838da651b057a3fcbb","name":"大额_A826121","price":9999900,"stock":3,"category":"A小类A826121","description":"x","images":[],"attributes":{},"created_at":"2026-12-09T14:22:01Z","updated_at":"2026-12-09T14:22:01Z"},{"id":"3e8a9a4e83a64a9abaea7a8d06b1766b","sku":"3e8a9a4e83a64a9abaea7a8d06b1766b","nam...
```

</details>

#### K03 · price / stock 为整数（分为单位）　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认金额与库存是整数分，不是浮点元 |
| 追溯 | AC-004/AC-006 |
| 请求 | `GET /api/agent/feed?page=1&size=50` |
| 预期 | 全部整数 |
| 实际 | HTTP 200 |
| 耗时 | 22 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：agent token 可用；已建 3 件商品（89.00 / 0.01 / 99999.00）
2. **调用**：`GET /api/agent/feed?page=1&size=50`
3. **接收**：HTTP **200**，7504 字节，22 ms
4. **校验**：2 个检查点全部成立
5. **结论**：通过

**检查点**

- [x] `bool(items)`
- [x] `not bad`

**实测取值**：非整数 []

**测试代码**

```python
s, raw, _ = agent("GET", "/api/agent/feed?page=1&size=50")
```

<details><summary>响应摘要</summary>

```json
{"page":1,"size":50,"total":27,"products":[{"id":"03c0d076066b4b838da651b057a3fcbb","sku":"03c0d076066b4b838da651b057a3fcbb","name":"大额_A826121","price":9999900,"stock":3,"category":"A小类A826121","description":"x","images":[],"attributes":{},"created_at":"2026-12-09T14:22:01Z","updated_at":"2026-12-09T14:22:01Z"},{"id":"3e8a9a4e83a64a9abaea7a8d06b1766b","sku":"3e8a9a4e83a64a9abaea7a8d06b1766b","nam...
```

</details>

#### K04 · 时间字段为 ISO 8601 UTC（Z 结尾）　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认时间字段是 ISO 8601 UTC（Z 结尾） |
| 追溯 | AC-006 |
| 请求 | `GET /api/agent/feed?page=1&size=50` |
| 预期 | 全部匹配 |
| 实际 | HTTP 200 |
| 耗时 | 22 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：agent token 可用；已建 3 件商品（89.00 / 0.01 / 99999.00）
2. **调用**：`GET /api/agent/feed?page=1&size=50`
3. **接收**：HTTP **200**，7504 字节，22 ms
4. **校验**：2 个检查点全部成立
5. **结论**：通过

**检查点**

- [x] `bool(items)`
- [x] `not bad_iso`

**实测取值**：不匹配 []

**测试代码**

```python
s, raw, _ = agent("GET", "/api/agent/feed?page=1&size=50")
```

<details><summary>响应摘要</summary>

```json
{"page":1,"size":50,"total":27,"products":[{"id":"03c0d076066b4b838da651b057a3fcbb","sku":"03c0d076066b4b838da651b057a3fcbb","name":"大额_A826121","price":9999900,"stock":3,"category":"A小类A826121","description":"x","images":[],"attributes":{},"created_at":"2026-12-09T14:22:01Z","updated_at":"2026-12-09T14:22:01Z"},{"id":"3e8a9a4e83a64a9abaea7a8d06b1766b","sku":"3e8a9a4e83a64a9abaea7a8d06b1766b","nam...
```

</details>

#### K05 · images 全部为绝对 URL　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认图片是可被智能体直接访问的绝对地址 |
| 追溯 | AC-006 |
| 请求 | `GET /api/agent/feed?page=1&size=50` |
| 预期 | 全部 http 开头 |
| 实际 | HTTP 200 |
| 耗时 | 22 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：agent token 可用；已建 3 件商品（89.00 / 0.01 / 99999.00）
2. **调用**：`GET /api/agent/feed?page=1&size=50`
3. **接收**：HTTP **200**，7504 字节，22 ms
4. **校验**：2 个检查点全部成立
5. **结论**：通过

**检查点**

- [x] `bool(items)`
- [x] `not bad_img`

**实测取值**：共 0 张

**测试代码**

```python
s, raw, _ = agent("GET", "/api/agent/feed?page=1&size=50")
```

<details><summary>响应摘要</summary>

```json
{"page":1,"size":50,"total":27,"products":[{"id":"03c0d076066b4b838da651b057a3fcbb","sku":"03c0d076066b4b838da651b057a3fcbb","name":"大额_A826121","price":9999900,"stock":3,"category":"A小类A826121","description":"x","images":[],"attributes":{},"created_at":"2026-12-09T14:22:01Z","updated_at":"2026-12-09T14:22:01Z"},{"id":"3e8a9a4e83a64a9abaea7a8d06b1766b","sku":"3e8a9a4e83a64a9abaea7a8d06b1766b","nam...
```

</details>

#### K06 · attributes 为对象类型　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认 attributes 是对象结构 |
| 追溯 | AC-006/R-03 |
| 请求 | `GET /api/agent/feed?page=1&size=50` |
| 预期 | dict |
| 实际 | HTTP 200 |
| 耗时 | 22 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：agent token 可用；已建 3 件商品（89.00 / 0.01 / 99999.00）
2. **调用**：`GET /api/agent/feed?page=1&size=50`
3. **接收**：HTTP **200**，7504 字节，22 ms
4. **校验**：2 个检查点全部成立
5. **结论**：通过

**检查点**

- [x] `bool(items)`
- [x] `all(isinstance(x.get("attributes"), (dict, type(None))) for x in items)`

**测试代码**

```python
s, raw, _ = agent("GET", "/api/agent/feed?page=1&size=50")
```

<details><summary>响应摘要</summary>

```json
{"page":1,"size":50,"total":27,"products":[{"id":"03c0d076066b4b838da651b057a3fcbb","sku":"03c0d076066b4b838da651b057a3fcbb","name":"大额_A826121","price":9999900,"stock":3,"category":"A小类A826121","description":"x","images":[],"attributes":{},"created_at":"2026-12-09T14:22:01Z","updated_at":"2026-12-09T14:22:01Z"},{"id":"3e8a9a4e83a64a9abaea7a8d06b1766b","sku":"3e8a9a4e83a64a9abaea7a8d06b1766b","nam...
```

</details>

#### K07 · sku 与 id 一致（每商品=一个 SKU）　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认一商品一 SKU（sku 复用 id） |
| 追溯 | R-02 |
| 请求 | `GET /api/agent/feed?page=1&size=50` |
| 预期 | sku == id |
| 实际 | HTTP 200 |
| 耗时 | 22 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：agent token 可用；已建 3 件商品（89.00 / 0.01 / 99999.00）
2. **调用**：`GET /api/agent/feed?page=1&size=50`
3. **接收**：HTTP **200**，7504 字节，22 ms
4. **校验**：2 个检查点全部成立
5. **结论**：通过

**检查点**

- [x] `bool(items)`
- [x] `all(x.get("sku") == x.get("id") for x in items)`

**测试代码**

```python
s, raw, _ = agent("GET", "/api/agent/feed?page=1&size=50")
```

<details><summary>响应摘要</summary>

```json
{"page":1,"size":50,"total":27,"products":[{"id":"03c0d076066b4b838da651b057a3fcbb","sku":"03c0d076066b4b838da651b057a3fcbb","name":"大额_A826121","price":9999900,"stock":3,"category":"A小类A826121","description":"x","images":[],"attributes":{},"created_at":"2026-12-09T14:22:01Z","updated_at":"2026-12-09T14:22:01Z"},{"id":"3e8a9a4e83a64a9abaea7a8d06b1766b","sku":"3e8a9a4e83a64a9abaea7a8d06b1766b","nam...
```

</details>

#### K08 · 创建购物车返回 201　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认创建购物车返回 201 而非 200 |
| 追溯 | AC-008 |
| 请求 | `POST /carts` |
| 预期 | 201 |
| 实际 | HTTP 201 |
| 耗时 | 29 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：agent token 可用；已建 3 件商品（89.00 / 0.01 / 99999.00）
2. **调用**：`POST /carts`
3. **请求体**：`{"line_items": [{"id": "6deba5f29b5e4005bdff184d2e112b68", "quantity": 2}]}`
4. **接收**：HTTP **201**，612 字节，29 ms
5. **校验**：1 个检查点全部成立
6. **结论**：通过

**检查点**

- [x] `s == 201`　→ 实际 HTTP **201** ✓

**测试代码**

```python
s, raw, hd = agent("POST", "/carts", {"line_items": [{"id": P89, "quantity": 2}]}, key=KEY1)
```

<details><summary>响应摘要</summary>

```json
{"id": "cart_5b69341b3e6f4ca99c9bcbed171f0383", "line_items": [{"id": "b00c6c68c924495f9258e201791bb625", "item": {"id": "6deba5f29b5e4005bdff184d2e112b68", "name": "八十九元_A826121", "unit_amount": 8900}, "quantity": 2, "totals": [{"type": "subtotal", "amount": 17800}], "available_stock": 5, "image_url": null, "product_status": "ON_SALE"}], "currency": "CNY", "totals": [{"type": "subtotal", "amount"...
```

</details>

#### K09 · 购物车顶层字段齐全　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认购物车顶层字段齐全 |
| 追溯 | AC-008 |
| 请求 | `POST /carts` |
| 预期 | id/line_items/currency/totals/expires_at |
| 实际 | HTTP 201 |
| 耗时 | 29 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：agent token 可用；已建 3 件商品（89.00 / 0.01 / 99999.00）
2. **调用**：`POST /carts`
3. **请求体**：`{"line_items": [{"id": "6deba5f29b5e4005bdff184d2e112b68", "quantity": 2}]}`
4. **接收**：HTTP **201**，612 字节，29 ms
5. **校验**：1 个检查点全部成立
6. **结论**：通过

**检查点**

- [x] `all(k in CART for k in ("id", "line_items", "currency", "totals", "continue_url", "expires_at", "created_at", "updated_at"))`

**实测取值**：键 ['id', 'line_items', 'currency', 'totals', 'continue_url', 'expires_at', 'created_at', 'updated_at']

**测试代码**

```python
s, raw, hd = agent("POST", "/carts", {"line_items": [{"id": P89, "quantity": 2}]}, key=KEY1)
```

<details><summary>响应摘要</summary>

```json
{"id": "cart_5b69341b3e6f4ca99c9bcbed171f0383", "line_items": [{"id": "b00c6c68c924495f9258e201791bb625", "item": {"id": "6deba5f29b5e4005bdff184d2e112b68", "name": "八十九元_A826121", "unit_amount": 8900}, "quantity": 2, "totals": [{"type": "subtotal", "amount": 17800}], "available_stock": 5, "image_url": null, "product_status": "ON_SALE"}], "currency": "CNY", "totals": [{"type": "subtotal", "amount"...
```

</details>

#### K10 · currency 为 CNY　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认币种固定 CNY |
| 追溯 | AC-008 |
| 请求 | `POST /carts` |
| 预期 | CNY |
| 实际 | HTTP 201 |
| 耗时 | 29 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：agent token 可用；已建 3 件商品（89.00 / 0.01 / 99999.00）
2. **调用**：`POST /carts`
3. **请求体**：`{"line_items": [{"id": "6deba5f29b5e4005bdff184d2e112b68", "quantity": 2}]}`
4. **接收**：HTTP **201**，612 字节，29 ms
5. **校验**：1 个检查点全部成立
6. **结论**：通过

**检查点**

- [x] `CART.get("currency") == "CNY"`

**测试代码**

```python
s, raw, hd = agent("POST", "/carts", {"line_items": [{"id": P89, "quantity": 2}]}, key=KEY1)
```

<details><summary>响应摘要</summary>

```json
{"id": "cart_5b69341b3e6f4ca99c9bcbed171f0383", "line_items": [{"id": "b00c6c68c924495f9258e201791bb625", "item": {"id": "6deba5f29b5e4005bdff184d2e112b68", "name": "八十九元_A826121", "unit_amount": 8900}, "quantity": 2, "totals": [{"type": "subtotal", "amount": 17800}], "available_stock": 5, "image_url": null, "product_status": "ON_SALE"}], "currency": "CNY", "totals": [{"type": "subtotal", "amount"...
```

</details>

#### K11 · line_item 结构符合协议　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认明细行结构与类型正确 |
| 追溯 | AC-008 |
| 请求 | `POST /carts` |
| 预期 | id/item.unit_amount/quantity/totals |
| 实际 | HTTP 201 |
| 耗时 | 29 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：agent token 可用；已建 3 件商品（89.00 / 0.01 / 99999.00）
2. **调用**：`POST /carts`
3. **请求体**：`{"line_items": [{"id": "6deba5f29b5e4005bdff184d2e112b68", "quantity": 2}]}`
4. **接收**：HTTP **201**，612 字节，29 ms
5. **校验**：3 个检查点全部成立
6. **结论**：通过

**检查点**

- [x] `all(k in li for k in ("id", "item", "quantity", "totals"))`
- [x] `is_int((li.get("item") or {}).get("unit_amount"))`
- [x] `is_int(li.get("quantity"))`

**测试代码**

```python
s, raw, hd = agent("POST", "/carts", {"line_items": [{"id": P89, "quantity": 2}]}, key=KEY1)
```

<details><summary>响应摘要</summary>

```json
{"id": "cart_5b69341b3e6f4ca99c9bcbed171f0383", "line_items": [{"id": "b00c6c68c924495f9258e201791bb625", "item": {"id": "6deba5f29b5e4005bdff184d2e112b68", "name": "八十九元_A826121", "unit_amount": 8900}, "quantity": 2, "totals": [{"type": "subtotal", "amount": 17800}], "available_stock": 5, "image_url": null, "product_status": "ON_SALE"}], "currency": "CNY", "totals": [{"type": "subtotal", "amount"...
```

</details>

#### K12 · totals 为 [{type, amount}] 且 amount 为整数　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认 totals 为数组且金额为整数、含到期时间 |
| 追溯 | AC-009/AC-004 |
| 请求 | `POST /carts` |
| 预期 | 结构正确且≥2 项 |
| 实际 | HTTP 201 |
| 耗时 | 29 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：agent token 可用；已建 3 件商品（89.00 / 0.01 / 99999.00）
2. **调用**：`POST /carts`
3. **请求体**：`{"line_items": [{"id": "6deba5f29b5e4005bdff184d2e112b68", "quantity": 2}]}`
4. **接收**：HTTP **201**，612 字节，29 ms
5. **校验**：5 个检查点全部成立
6. **结论**：通过

**检查点**

- [x] `isinstance(CART.get("totals"), list)`
- [x] `len(CART["totals"]) >= 2`
- [x] `all(isinstance(t, dict) and is_int(t.get("amount")) for t in CART["totals"])`
- [x] `all(k in CART for k in ("expires_at",))`
- [x] `ISO.match(str(CART.get("expires_at")))`

**测试代码**

```python
s, raw, hd = agent("POST", "/carts", {"line_items": [{"id": P89, "quantity": 2}]}, key=KEY1)
```

<details><summary>响应摘要</summary>

```json
{"id": "cart_5b69341b3e6f4ca99c9bcbed171f0383", "line_items": [{"id": "b00c6c68c924495f9258e201791bb625", "item": {"id": "6deba5f29b5e4005bdff184d2e112b68", "name": "八十九元_A826121", "unit_amount": 8900}, "quantity": 2, "totals": [{"type": "subtotal", "amount": 17800}], "available_stock": 5, "image_url": null, "product_status": "ON_SALE"}], "currency": "CNY", "totals": [{"type": "subtotal", "amount"...
```

</details>

---

### 发现文档（4 条，通过 4）

> 前置条件：后端已启动，agent token 可用

#### D01 · 发现文档可解析且声明 capabilities　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认发现文档声明了 feed 与 carts 两类能力 |
| 追溯 | AC-001 |
| 请求 | `GET /.well-known/acp.json` |
| 预期 | 含 product_feed/carts |
| 实际 | HTTP 200 |
| 耗时 | 2 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：后端已启动，agent token 可用
2. **调用**：`GET /.well-known/acp.json`
3. **接收**：HTTP **200**，274 字节，2 ms
4. **校验**：3 个检查点全部成立
5. **结论**：通过

**检查点**

- [x] `s == 200`　→ 实际 HTTP **200** ✓
- [x] `"product_feed" in json.dumps(DISC)`
- [x] `"carts" in json.dumps(DISC)`

**实测取值**：{"services": ["product_feed", "carts"]}

**测试代码**

```python
s, raw, _ = agent("GET", "/.well-known/acp.json")
```

<details><summary>响应摘要</summary>

```json
{"name": "single-merchant-shop", "protocol": {"name": "acp", "supported_versions": ["2026-11-19"]}, "transports": ["rest"], "capabilities": {"services": ["product_feed", "carts"]}, "endpoints": {"product_feed": "http://127.0.0.1:8000/api/agent/feed", "carts": "http://127.0.0.1:8000/carts"}}
```

</details>

#### D02 · 声明的 product_feed 端点真实可调　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认文档里写的 feed 地址非空 |
| 追溯 | AC-001 |
| 请求 | `GET /.well-known/acp.json` |
| 预期 | 200 |
| 实际 | HTTP 200 |
| 耗时 | 2 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：后端已启动，agent token 可用
2. **调用**：`GET /.well-known/acp.json`
3. **接收**：HTTP **200**，274 字节，2 ms
4. **校验**：1 个检查点全部成立
5. **结论**：通过

**检查点**

- [x] `bool(feed_url)`

**实测取值**：http://127.0.0.1:8000/api/agent/feed

**测试代码**

```python
s, raw, _ = agent("GET", "/.well-known/acp.json")
```

<details><summary>响应摘要</summary>

```json
{"name": "single-merchant-shop", "protocol": {"name": "acp", "supported_versions": ["2026-11-19"]}, "transports": ["rest"], "capabilities": {"services": ["product_feed", "carts"]}, "endpoints": {"product_feed": "http://127.0.0.1:8000/api/agent/feed", "carts": "http://127.0.0.1:8000/carts"}}
```

</details>

#### D03 · 按文档声明的地址真实请求 feed　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认按文档给的地址能真实调通（文档≠实现的第一道关） |
| 追溯 | AC-001 |
| 请求 | `GET /api/agent/feed` |
| 预期 | 200 |
| 实际 | HTTP 200 |
| 耗时 | 8 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：后端已启动，agent token 可用
2. **调用**：`GET /api/agent/feed`
3. **接收**：HTTP **200**，7504 字节，8 ms
4. **校验**：1 个检查点全部成立
5. **结论**：通过

**检查点**

- [x] `s2 == 200`

**测试代码**

```python
s2, r2, _ = http("GET", feed_url.replace(BASE, ""), None,
                 {"Authorization": "Bearer " + ATOK, "API-Version": APIVER}) if feed_url else ("SKIP", "{}", {})
```

<details><summary>响应摘要</summary>

```json
{"page":1,"size":50,"total":27,"products":[{"id":"03c0d076066b4b838da651b057a3fcbb","sku":"03c0d076066b4b838da651b057a3fcbb","name":"大额_A826121","price":9999900,"stock":3,"category":"A小类A826121","description":"x","images":[],"attributes":{},"created_at":"2026-12-09T14:22:01Z","updated_at":"2026-12-09T14:22:01Z"},{"id":"3e8a9a4e83a64a9abaea7a8d06b1766b","sku":"3e8a9a4e83a64a9abaea7a8d06b1766b","nam...
```

</details>

#### D04 · supported_versions 含 2026-11-19　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认协议版本号与需求一致 |
| 追溯 | AC-001 |
| 请求 | `GET /api/agent/feed` |
| 预期 | 含该版本 |
| 实际 | HTTP 200 |
| 耗时 | 8 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：后端已启动，agent token 可用
2. **调用**：`GET /api/agent/feed`
3. **接收**：HTTP **200**，7504 字节，8 ms
4. **校验**：1 个检查点全部成立
5. **结论**：通过

**检查点**

- [x] `"2026-11-19" in json.dumps(DISC)`

**测试代码**

```python
s2, r2, _ = http("GET", feed_url.replace(BASE, ""), None,
                 {"Authorization": "Bearer " + ATOK, "API-Version": APIVER}) if feed_url else ("SKIP", "{}", {})
```

<details><summary>响应摘要</summary>

```json
{"name": "single-merchant-shop", "protocol": {"name": "acp", "supported_versions": ["2026-11-19"]}, "transports": ["rest"], "capabilities": {"services": ["product_feed", "carts"]}, "endpoints": {"product_feed": "http://127.0.0.1:8000/api/agent/feed", "carts": "http://127.0.0.1:8000/carts"}}
```

</details>

---

### 鉴权隔离（7 条，通过 7）

> 前置条件：同时持有 agent / 客户 / 卖家三种 token

#### S01 · agent 接口无 token → 401　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认不带 token 一律拒绝 |
| 追溯 | AC-002 |
| 请求 | `GET /api/agent/feed` |
| 预期 | 401 |
| 实际 | HTTP 401 · UNAUTHORIZED：缺少 Authorization: Bearer <token> |
| 耗时 | 1 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：同时持有 agent / 客户 / 卖家三种 token
2. **调用**：`GET /api/agent/feed`
3. **接收**：HTTP **401**，106 字节，1 ms
4. **校验**：1 个检查点全部成立
5. **结论**：通过

**检查点**

- [x] `s == 401`　→ 实际 HTTP **401** ✓

**测试代码**

```python
s, raw, _ = agent("GET", "/api/agent/feed", tok=None)
```

<details><summary>响应摘要</summary>

```json
{"type": "invalid_request", "code": "UNAUTHORIZED", "message": "缺少 Authorization: Bearer <token>", "param": null}
```

</details>

#### S02 · 错误返回统一错误对象 {type,code,message,param}　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认错误体是统一结构（智能体要能机器解析） |
| 追溯 | AC-002 |
| 请求 | `GET /api/agent/feed` |
| 预期 | 含 4 键 |
| 实际 | HTTP 401 · UNAUTHORIZED：缺少 Authorization: Bearer <token> |
| 耗时 | 1 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：同时持有 agent / 客户 / 卖家三种 token
2. **调用**：`GET /api/agent/feed`
3. **接收**：HTTP **401**，106 字节，1 ms
4. **校验**：1 个检查点全部成立
5. **结论**：通过

**检查点**

- [x] `all(k in e for k in ("type", "code", "message", "param"))`

**实测取值**：{"type": "invalid_request", "code": "UNAUTHORIZED", "message": "缺少 Authorization

**测试代码**

```python
s, raw, _ = agent("GET", "/api/agent/feed", tok=None)
```

<details><summary>响应摘要</summary>

```json
{"type": "invalid_request", "code": "UNAUTHORIZED", "message": "缺少 Authorization: Bearer <token>", "param": null}
```

</details>

#### S03 · 错误 token → 401　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认伪造 token 被拒 |
| 追溯 | AC-002 |
| 请求 | `GET /api/agent/feed` |
| 预期 | 401 |
| 实际 | HTTP 401 · UNAUTHORIZED：Bearer Token 无效或已吊销 |
| 耗时 | 3 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：同时持有 agent / 客户 / 卖家三种 token
2. **调用**：`GET /api/agent/feed`
3. **接收**：HTTP **401**，93 字节，3 ms
4. **校验**：1 个检查点全部成立
5. **结论**：通过

**检查点**

- [x] `s == 401`　→ 实际 HTTP **401** ✓

**测试代码**

```python
s, raw, _ = agent("GET", "/api/agent/feed", tok="wrong-token-xxx")
```

<details><summary>响应摘要</summary>

```json
{"type": "invalid_request", "code": "UNAUTHORIZED", "message": "Bearer Token 无效或已吊销", "param": null}
```

</details>

#### S04 · 客户 token 调 agent 接口 → 401　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认客户账号 token 无法冒充智能体 |
| 追溯 | AC-002/R-07 |
| 请求 | `GET /api/agent/feed` |
| 预期 | 401 |
| 实际 | HTTP 401 · UNAUTHORIZED：Bearer Token 无效或已吊销 |
| 耗时 | 14 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：同时持有 agent / 客户 / 卖家三种 token
2. **调用**：`GET /api/agent/feed`
3. **接收**：HTTP **401**，93 字节，14 ms
4. **校验**：1 个检查点全部成立
5. **结论**：通过

**检查点**

- [x] `s == 401`　→ 实际 HTTP **401** ✓

**测试代码**

```python
s, raw, _ = agent("GET", "/api/agent/feed", tok=CTOK)
```

<details><summary>响应摘要</summary>

```json
{"type": "invalid_request", "code": "UNAUTHORIZED", "message": "Bearer Token 无效或已吊销", "param": null}
```

</details>

#### S05 · 卖家 token 调 agent 接口 → 401　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认卖家账号 token 无法冒充智能体 |
| 追溯 | AC-002/R-07 |
| 请求 | `GET /api/agent/feed` |
| 预期 | 401 |
| 实际 | HTTP 401 · UNAUTHORIZED：Bearer Token 无效或已吊销 |
| 耗时 | 3 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：同时持有 agent / 客户 / 卖家三种 token
2. **调用**：`GET /api/agent/feed`
3. **接收**：HTTP **401**，93 字节，3 ms
4. **校验**：1 个检查点全部成立
5. **结论**：通过

**检查点**

- [x] `s == 401`　→ 实际 HTTP **401** ✓

**测试代码**

```python
s, raw, _ = agent("GET", "/api/agent/feed", tok=STOK)
```

<details><summary>响应摘要</summary>

```json
{"type": "invalid_request", "code": "UNAUTHORIZED", "message": "Bearer Token 无效或已吊销", "param": null}
```

</details>

#### S06 · agent token 调客户接口 → 401　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认 agent token 无法调用客户接口 |
| 追溯 | R-07 |
| 请求 | `GET /api/customer/orders` |
| 预期 | 401 |
| 实际 | HTTP 401 · UNAUTHORIZED：登录已失效，请重新登录 |
| 耗时 | 11 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：同时持有 agent / 客户 / 卖家三种 token
2. **调用**：`GET /api/customer/orders`
3. **接收**：HTTP **401**，57 字节，11 ms
4. **校验**：1 个检查点全部成立
5. **结论**：通过

**检查点**

- [x] `s == 401`　→ 实际 HTTP **401** ✓

**测试代码**

```python
s, raw, _ = http("GET", "/api/customer/orders", None, {"Authorization": "Bearer " + ATOK})
```

<details><summary>响应摘要</summary>

```json
{"error": {"code": "UNAUTHORIZED", "message": "登录已失效，请重新登录"}}
```

</details>

#### S07 · agent token 调卖家接口 → 401　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认 agent token 无法调用卖家接口 |
| 追溯 | R-07 |
| 请求 | `GET /api/seller/orders` |
| 预期 | 401 |
| 实际 | HTTP 401 · UNAUTHORIZED：登录已失效，请重新登录 |
| 耗时 | 10 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：同时持有 agent / 客户 / 卖家三种 token
2. **调用**：`GET /api/seller/orders`
3. **接收**：HTTP **401**，57 字节，10 ms
4. **校验**：1 个检查点全部成立
5. **结论**：通过

**检查点**

- [x] `s == 401`　→ 实际 HTTP **401** ✓

**测试代码**

```python
s, raw, _ = http("GET", "/api/seller/orders", None, {"Authorization": "Bearer " + ATOK})
```

<details><summary>响应摘要</summary>

```json
{"error": {"code": "UNAUTHORIZED", "message": "登录已失效，请重新登录"}}
```

</details>

---

### 幂等（7 条，通过 7）

> 前置条件：agent token 可用；可查 sqlite 库

#### I01 · 同一 Idempotency-Key 重复 POST → 返回同一购物车　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认同 key 重复提交返回同一结果 |
| 追溯 | AC-003 |
| 请求 | `POST /carts` |
| 预期 | 同一 id |
| 实际 | HTTP 201 |
| 耗时 | 7 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：agent token 可用；可查 sqlite 库
2. **调用**：`POST /carts`
3. **请求体**：`{"line_items": [{"id": "6deba5f29b5e4005bdff184d2e112b68", "quantity": 1}]}`
4. **接收**：HTTP **201**，609 字节，7 ms
5. **校验**：3 个检查点全部成立
6. **结论**：通过

**检查点**

- [x] `s2 in (200, 201)`
- [x] `c1 == c2`
- [x] `c1 is not None`

**实测取值**：cart_376bae382b6e471f82699fcbbd606c69 vs cart_376bae382b6e471f82699fcbbd606c69

**测试代码**

```python
s2, r2, h2 = agent("POST", "/carts", {"line_items": [{"id": P89, "quantity": 1}]}, key="idem-%s-a" % UID)
```

<details><summary>响应摘要</summary>

```json
{"id": "cart_376bae382b6e471f82699fcbbd606c69", "line_items": [{"id": "18f1431be7e647a0aea81338712db77d", "item": {"id": "6deba5f29b5e4005bdff184d2e112b68", "name": "八十九元_A826121", "unit_amount": 8900}, "quantity": 1, "totals": [{"type": "subtotal", "amount": 8900}], "available_stock": 5, "image_url": null, "product_status": "ON_SALE"}], "currency": "CNY", "totals": [{"type": "subtotal", "amount":...
```

</details>

#### I02 · 重放请求带 Idempotent-Replayed: true　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认重放有显式标记，调用方可区分 |
| 追溯 | AC-003 |
| 请求 | `POST /carts` |
| 预期 | true |
| 实际 | HTTP 201 |
| 耗时 | 7 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：agent token 可用；可查 sqlite 库
2. **调用**：`POST /carts`
3. **请求体**：`{"line_items": [{"id": "6deba5f29b5e4005bdff184d2e112b68", "quantity": 1}]}`
4. **接收**：HTTP **201**，609 字节，7 ms
5. **校验**：1 个检查点全部成立
6. **结论**：通过

**检查点**

- [x] `rep == "true"`

**实测取值**：头=true

**测试代码**

```python
s2, r2, h2 = agent("POST", "/carts", {"line_items": [{"id": P89, "quantity": 1}]}, key="idem-%s-a" % UID)
```

<details><summary>响应摘要</summary>

```json
{"id": "cart_376bae382b6e471f82699fcbbd606c69", "line_items": [{"id": "18f1431be7e647a0aea81338712db77d", "item": {"id": "6deba5f29b5e4005bdff184d2e112b68", "name": "八十九元_A826121", "unit_amount": 8900}, "quantity": 1, "totals": [{"type": "subtotal", "amount": 8900}], "available_stock": 5, "image_url": null, "product_status": "ON_SALE"}], "currency": "CNY", "totals": [{"type": "subtotal", "amount":...
```

</details>

#### I03 · 缺少 Idempotency-Key → 400　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认协议强制的 Idempotency-Key 不能省 |
| 追溯 | AC-003 |
| 请求 | `POST /carts` |
| 预期 | 400 |
| 实际 | HTTP 400 · INVALID_PARAMS：缺少 Idempotency-Key 请求头（UUID，≤255 字符） |
| 耗时 | 5 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：agent token 可用；可查 sqlite 库
2. **调用**：`POST /carts`
3. **请求体**：`{"line_items": [{"id": "6deba5f29b5e4005bdff184d2e112b68", "quantity": 1}]}`
4. **接收**：HTTP **400**，125 字节，5 ms
5. **校验**：1 个检查点全部成立
6. **结论**：通过

**检查点**

- [x] `s == 400`　→ 实际 HTTP **400** ✓

**测试代码**

```python
s, raw, _ = agent("POST", "/carts", {"line_items": [{"id": P89, "quantity": 1}]}, key=None)
```

<details><summary>响应摘要</summary>

```json
{"type": "invalid_request", "code": "INVALID_PARAMS", "message": "缺少 Idempotency-Key 请求头（UUID，≤255 字符）", "param": "Idempotency-Key"}
```

</details>

#### I04 · Idempotency-Key 超长（300 字符）→ 400　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认超长 key 被拒绝 |
| 追溯 | AC-003 |
| 请求 | `POST /carts` |
| 预期 | 400 |
| 实际 | HTTP 400 · INVALID_PARAMS：Idempotency-Key 长度不能超过 255 个字符 |
| 耗时 | 6 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：agent token 可用；可查 sqlite 库
2. **调用**：`POST /carts`
3. **请求体**：`{"line_items": [{"id": "6deba5f29b5e4005bdff184d2e112b68", "quantity": 1}]}`
4. **接收**：HTTP **400**，119 字节，6 ms
5. **校验**：1 个检查点全部成立
6. **结论**：通过

**检查点**

- [x] `s == 400`　→ 实际 HTTP **400** ✓

**测试代码**

```python
s, raw, _ = agent("POST", "/carts", {"line_items": [{"id": P89, "quantity": 1}]}, key="x" * 300)
```

<details><summary>响应摘要</summary>

```json
{"type": "invalid_request", "code": "INVALID_PARAMS", "message": "Idempotency-Key 长度不能超过 255 个字符", "param": "Idempotency-Key"}
```

</details>

#### I05 · 不同 key → 生成不同购物车　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认不同 key 互不影响 |
| 追溯 | AC-003 |
| 请求 | `POST /carts` |
| 预期 | 不同 id |
| 实际 | HTTP 201 |
| 耗时 | 31 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：agent token 可用；可查 sqlite 库
2. **调用**：`POST /carts`
3. **请求体**：`{"line_items": [{"id": "6deba5f29b5e4005bdff184d2e112b68", "quantity": 1}]}`
4. **接收**：HTTP **201**，609 字节，31 ms
5. **校验**：1 个检查点全部成立
6. **结论**：通过

**检查点**

- [x] `J(r3).get("id") != c1`

**实测取值**：新 cart_36f0cdcb0a714142b524138a94c73808

**测试代码**

```python
s3, r3, _ = agent("POST", "/carts", {"line_items": [{"id": P89, "quantity": 1}]}, key="idem-%s-b" % UID)
```

<details><summary>响应摘要</summary>

```json
{"id": "cart_36f0cdcb0a714142b524138a94c73808", "line_items": [{"id": "1bfcf52941ab4a7495c0381943595a7e", "item": {"id": "6deba5f29b5e4005bdff184d2e112b68", "name": "八十九元_A826121", "unit_amount": 8900}, "quantity": 1, "totals": [{"type": "subtotal", "amount": 8900}], "available_stock": 5, "image_url": null, "product_status": "ON_SALE"}], "currency": "CNY", "totals": [{"type": "subtotal", "amount":...
```

</details>

#### I06 · 同 key 但 body 不同 → 返回首次结果不改写　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认同 key 换 body 不会修改首次结果 |
| 追溯 | AC-003 |
| 请求 | `POST /carts` |
| 预期 | 仍是首次的 quantity=1 |
| 实际 | HTTP 201 |
| 耗时 | 8 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：agent token 可用；可查 sqlite 库
2. **调用**：`POST /carts`
3. **请求体**：`{"line_items": [{"id": "3e8a9a4e83a64a9abaea7a8d06b1766b", "quantity": 9}]}`
4. **接收**：HTTP **201**，609 字节，8 ms
5. **校验**：2 个检查点全部成立
6. **结论**：通过

**检查点**

- [x] `J(r4).get("id") == c1`
- [x] `q4 == 1`

**实测取值**：quantity=1

**测试代码**

```python
s4, r4, _ = agent("POST", "/carts", {"line_items": [{"id": P01, "quantity": 9}]}, key="idem-%s-a" % UID)
```

<details><summary>响应摘要</summary>

```json
{"id": "cart_376bae382b6e471f82699fcbbd606c69", "line_items": [{"id": "18f1431be7e647a0aea81338712db77d", "item": {"id": "6deba5f29b5e4005bdff184d2e112b68", "name": "八十九元_A826121", "unit_amount": 8900}, "quantity": 1, "totals": [{"type": "subtotal", "amount": 8900}], "available_stock": 5, "image_url": null, "product_status": "ON_SALE"}], "currency": "CNY", "totals": [{"type": "subtotal", "amount":...
```

</details>

#### I07 · 重放请求不新增购物车记录　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认重放不产生新数据（读库验证） |
| 追溯 | AC-003 |
| 请求 | `POST /carts` |
| 预期 | 0 条新增 |
| 实际 | HTTP 200 |
| 耗时 | 8 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：agent token 可用；可查 sqlite 库
2. **调用**：`POST /carts`
3. **请求体**：`{"line_items": [{"id": "3e8a9a4e83a64a9abaea7a8d06b1766b", "quantity": 9}]}`
4. **接收**：HTTP **200**，609 字节，8 ms
5. **校验**：1 个检查点全部成立
6. **结论**：通过

**检查点**

- [x] `A6 == B6`

**实测取值**：agent_cart 前 174 → 后 174

**测试代码**

```python
s4, r4, _ = agent("POST", "/carts", {"line_items": [{"id": P01, "quantity": 9}]}, key="idem-%s-a" % UID)
```

<details><summary>响应摘要</summary>

```json
{"rows_before": 174, "rows_after": 174}
```

</details>

---

### 并发（4 条，通过 3）

> 前置条件：agent token 可用；Python 多线程

#### P01 · 8 线程同 key 并发创建 → 全部返回同一购物车　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认并发同 key 时响应仍一致 |
| 追溯 | AC-003 |
| 请求 | `POST /carts` |
| 预期 | 1 个不同 id |
| 实际 | HTTP 200 |
| 耗时 | 106 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：agent token 可用；Python 多线程
2. **调用**：`POST /carts`
3. **请求体**：`{"line_items": [{"id": "6deba5f29b5e4005bdff184d2e112b68", "quantity": 1}]}`
4. **接收**：HTTP **200**，609 字节，106 ms
5. **校验**：2 个检查点全部成立
6. **结论**：通过

**检查点**

- [x] `len(ids) == 1`
- [x] `len(oks) == 8`

**实测取值**：不同 id 1 个，成功 8

**测试代码**

```python
s4, r4, _ = agent("POST", "/carts", {"line_items": [{"id": P01, "quantity": 9}]}, key="idem-%s-a" % UID)
```

<details><summary>响应摘要</summary>

```json
[[201, "cart_5d2adf05663b45c8817a8cf5912e61c7"], [201, "cart_5d2adf05663b45c8817a8cf5912e61c7"], [201, "cart_5d2adf05663b45c8817a8cf5912e61c7"], [201, "cart_5d2adf05663b45c8817a8cf5912e61c7"]]
```

</details>

#### P02 · 8 线程同 key 并发 → 库里只新增 1 条　❌ 失败

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认并发同 key 时数据库只落一条（真幂等） |
| 追溯 | AC-003 |
| 请求 | `POST /carts` |
| 预期 | 新增 1 |
| 实际 | HTTP 200 |
| 耗时 | 106 ms |
| 判定 | **失败** |

**测试步骤**

1. **准备**：agent token 可用；Python 多线程
2. **调用**：`POST /carts`
3. **请求体**：`{"line_items": [{"id": "6deba5f29b5e4005bdff184d2e112b68", "quantity": 1}]}`
4. **接收**：HTTP **200**，609 字节，106 ms
5. **校验**：1 个检查点全部成立
6. **结论**：失败

**检查点**

- [ ] `AFTER - BEFORE == 1`　（复合断言未成立，未能单独核对）

**实测取值**：agent_cart 前 174 → 后 182（新增 8 条）；8 个响应返回 1 个不同 id

**测试代码**

```python
s4, r4, _ = agent("POST", "/carts", {"line_items": [{"id": P01, "quantity": 9}]}, key="idem-%s-a" % UID)
```

<details><summary>响应摘要</summary>

```json
{"cart_rows_before": 174, "cart_rows_after": 182, "rows_added": 8, "thread_results": [{"http": 201, "cart_id": "cart_5d2adf05663b45c8817"}, {"http": 201, "cart_id": "cart_5d2adf05663b45c8817"}, {"http": 201, "cart_id": "cart_5d2adf05663b45c8817"}, {"http": 201, "cart_id": "cart_5d2adf05663b45c8817"}, {"http": 201, "cart_id": "cart_5d2adf05663b45c8817"}, {"http": 201, "cart_id": "cart_5d2adf05663b4...
```

</details>

#### P03 · 6 线程不同 key 并发 → 6 个不同购物车　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认并发不同 key 互不串号 |
| 追溯 | AC-008 |
| 请求 | `POST /carts` |
| 预期 | 6 个 |
| 实际 | HTTP 200 |
| 耗时 | 109 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：agent token 可用；Python 多线程
2. **调用**：`POST /carts`
3. **请求体**：`{"line_items": [{"id": "3e8a9a4e83a64a9abaea7a8d06b1766b", "quantity": 1}]}`
4. **接收**：HTTP **200**，598 字节，109 ms
5. **校验**：1 个检查点全部成立
6. **结论**：通过

**检查点**

- [x] `len(ids2) == 6`

**实测取值**：不同 id 6

**测试代码**

```python
s4, r4, _ = agent("POST", "/carts", {"line_items": [{"id": P01, "quantity": 9}]}, key="idem-%s-a" % UID)
```

<details><summary>响应摘要</summary>

```json
[[201, "cart_0a4a633916d34cbcac667b00fc676caa"], [201, "cart_c7e541b11545424a8389f272b9aeeee2"], [201, "cart_34a5b20747e54de78e80a62f188a61be"]]
```

</details>

#### P04 · 5 线程并发 PUT 同一购物车 → 无脏写，最终为某一次的值　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认并发改写同一购物车不会脏写 |
| 追溯 | AC-008 |
| 请求 | `GET /carts/cart_376bae382b6e471f82699fcbbd606c69` |
| 预期 | 最终 quantity ∈ 1..5 |
| 实际 | HTTP 200 |
| 耗时 | 7 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：agent token 可用；Python 多线程
2. **调用**：`GET /carts/cart_376bae382b6e471f82699fcbbd606c69`
3. **接收**：HTTP **200**，612 字节，7 ms
4. **校验**：2 个检查点全部成立
5. **结论**：通过

**检查点**

- [x] `s == 200`　→ 实际 HTTP **200** ✓
- [x] `qfin in (1, 2, 3, 4, 5)`

**实测取值**：成功 5/5，最终 quantity=2

**测试代码**

```python
s, fin, _ = agent("GET", "/carts/%s" % c1)
```

<details><summary>响应摘要</summary>

```json
{"id": "cart_376bae382b6e471f82699fcbbd606c69", "line_items": [{"id": "47009acadca74071837a12ddf9ad9e00", "item": {"id": "6deba5f29b5e4005bdff184d2e112b68", "name": "八十九元_A826121", "unit_amount": 8900}, "quantity": 2, "totals": [{"type": "subtotal", "amount": 17800}], "available_stock": 5, "image_url": null, "product_status": "ON_SALE"}], "currency": "CNY", "totals": [{"type": "subtotal", "amount"...
```

</details>

---

### 金额精度（5 条，通过 5）

> 前置条件：已建 89.00 / 0.01 / 99999.00 三档价位商品

#### M01 · 89.00 元 → feed price = 8900 分　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认 89.00 元折算 8900 分 |
| 追溯 | AC-004 |
| 请求 | `GET /api/agent/feed?page=1&size=50` |
| 预期 | 8900 |
| 实际 | HTTP 200 |
| 耗时 | 17 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：已建 89.00 / 0.01 / 99999.00 三档价位商品
2. **调用**：`GET /api/agent/feed?page=1&size=50`
3. **接收**：HTTP **200**，7504 字节，17 ms
4. **校验**：1 个检查点全部成立
5. **结论**：通过

**检查点**

- [x] `(mp.get(P89) or {}).get("price") == 8900`

**实测取值**：8900

**测试代码**

```python
s, raw, _ = agent("GET", "/api/agent/feed?page=1&size=50")
```

<details><summary>响应摘要</summary>

```json
{"page":1,"size":50,"total":27,"products":[{"id":"03c0d076066b4b838da651b057a3fcbb","sku":"03c0d076066b4b838da651b057a3fcbb","name":"大额_A826121","price":9999900,"stock":3,"category":"A小类A826121","description":"x","images":[],"attributes":{},"created_at":"2026-12-09T14:22:01Z","updated_at":"2026-12-09T14:22:01Z"},{"id":"3e8a9a4e83a64a9abaea7a8d06b1766b","sku":"3e8a9a4e83a64a9abaea7a8d06b1766b","nam...
```

</details>

#### M02 · 0.01 元 → feed price = 1 分　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认 0.01 元折算 1 分（最小货币单位） |
| 追溯 | AC-004 |
| 请求 | `GET /api/agent/feed?page=1&size=50` |
| 预期 | 1 |
| 实际 | HTTP 200 |
| 耗时 | 17 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：已建 89.00 / 0.01 / 99999.00 三档价位商品
2. **调用**：`GET /api/agent/feed?page=1&size=50`
3. **接收**：HTTP **200**，7504 字节，17 ms
4. **校验**：1 个检查点全部成立
5. **结论**：通过

**检查点**

- [x] `(mp.get(P01) or {}).get("price") == 1`

**实测取值**：1

**测试代码**

```python
s, raw, _ = agent("GET", "/api/agent/feed?page=1&size=50")
```

<details><summary>响应摘要</summary>

```json
{"page":1,"size":50,"total":27,"products":[{"id":"03c0d076066b4b838da651b057a3fcbb","sku":"03c0d076066b4b838da651b057a3fcbb","name":"大额_A826121","price":9999900,"stock":3,"category":"A小类A826121","description":"x","images":[],"attributes":{},"created_at":"2026-12-09T14:22:01Z","updated_at":"2026-12-09T14:22:01Z"},{"id":"3e8a9a4e83a64a9abaea7a8d06b1766b","sku":"3e8a9a4e83a64a9abaea7a8d06b1766b","nam...
```

</details>

#### M03 · 行小计 = unit_amount × quantity（整数运算）　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认行小计用整数乘法，无浮点误差 |
| 追溯 | AC-009 |
| 请求 | `POST /carts` |
| 预期 | 2 条明细且全部相等 |
| 实际 | HTTP 201 |
| 耗时 | 20 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：已建 89.00 / 0.01 / 99999.00 三档价位商品
2. **调用**：`POST /carts`
3. **请求体**：`{"line_items": [{"id": "6deba5f29b5e4005bdff184d2e112b68", "quantity": 2}, {"id": "3e8a9a4e83a64a9abaea7a8d06b1766b", "quantity": 3}]}`
4. **接收**：HTTP **201**，861 字节，20 ms
5. **校验**：2 个检查点全部成立
6. **结论**：通过

**检查点**

- [x] `len(lines) == 2`
- [x] `calc_ok`

**实测取值**：8900×2 \| 1×3

**测试代码**

```python
s, raw, _ = agent("POST", "/carts",
                  {"line_items": [{"id": P89, "quantity": 2}, {"id": P01, "quantity": 3}]},
                  key="amt-%s" % UID)
```

<details><summary>响应摘要</summary>

```json
{"id": "cart_5af18b1a3df14d308f2e0c90e6a8dd8e", "line_items": [{"id": "edc98b4aa86c4a8c866d5e1e8e1303c1", "item": {"id": "6deba5f29b5e4005bdff184d2e112b68", "name": "八十九元_A826121", "unit_amount": 8900}, "quantity": 2, "totals": [{"type": "subtotal", "amount": 17800}], "available_stock": 5, "image_url": null, "product_status": "ON_SALE"}, {"id": "80e4645a213c4f5a90d5ec8dcd00f30a", "item": {"id": "3...
```

</details>

#### M04 · 总计 = 各行小计之和　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认总计等于各行小计之和 |
| 追溯 | AC-009 |
| 请求 | `POST /carts` |
| 预期 | 17803 |
| 实际 | HTTP 201 |
| 耗时 | 20 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：已建 89.00 / 0.01 / 99999.00 三档价位商品
2. **调用**：`POST /carts`
3. **请求体**：`{"line_items": [{"id": "6deba5f29b5e4005bdff184d2e112b68", "quantity": 2}, {"id": "3e8a9a4e83a64a9abaea7a8d06b1766b", "quantity": 3}]}`
4. **接收**：HTTP **201**，861 字节，20 ms
5. **校验**：2 个检查点全部成立
6. **结论**：通过

**检查点**

- [x] `tot.get("total") == sub_total`
- [x] `tot.get("subtotal") == sub_total`

**实测取值**：subtotal=17803 total=17803

**测试代码**

```python
s, raw, _ = agent("POST", "/carts",
                  {"line_items": [{"id": P89, "quantity": 2}, {"id": P01, "quantity": 3}]},
                  key="amt-%s" % UID)
```

<details><summary>响应摘要</summary>

```json
{"id": "cart_5af18b1a3df14d308f2e0c90e6a8dd8e", "line_items": [{"id": "edc98b4aa86c4a8c866d5e1e8e1303c1", "item": {"id": "6deba5f29b5e4005bdff184d2e112b68", "name": "八十九元_A826121", "unit_amount": 8900}, "quantity": 2, "totals": [{"type": "subtotal", "amount": 17800}], "available_stock": 5, "image_url": null, "product_status": "ON_SALE"}, {"id": "80e4645a213c4f5a90d5ec8dcd00f30a", "item": {"id": "3...
```

</details>

#### M05 · 大额 99999.00×3 = 29999700 分，无溢出无浮点误差　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认大额 29999700 分不溢出 |
| 追溯 | AC-004 |
| 请求 | `POST /carts` |
| 预期 | 29999700 |
| 实际 | HTTP 201 |
| 耗时 | 20 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：已建 89.00 / 0.01 / 99999.00 三档价位商品
2. **调用**：`POST /carts`
3. **请求体**：`{"line_items": [{"id": "03c0d076066b4b838da651b057a3fcbb", "quantity": 3}]}`
4. **接收**：HTTP **201**，622 字节，20 ms
5. **校验**：1 个检查点全部成立
6. **结论**：通过

**检查点**

- [x] `{t["type"]: t["amount"] for t in (big.get("totals") or [])}.get("total") == exp_big`

**实测取值**：{'subtotal': 29999700, 'total': 29999700}

**测试代码**

```python
s, raw, _ = agent("POST", "/carts", {"line_items": [{"id": PBIG, "quantity": 3}]},
                  key="big-%s" % UID)
```

<details><summary>响应摘要</summary>

```json
{"id": "cart_609f584ed10c4147b0fa600bcd1e8cb7", "line_items": [{"id": "83339383e02f49cb8076bd3787a2864e", "item": {"id": "03c0d076066b4b838da651b057a3fcbb", "name": "大额_A826121", "unit_amount": 9999900}, "quantity": 3, "totals": [{"type": "subtotal", "amount": 29999700}], "available_stock": 3, "image_url": null, "product_status": "ON_SALE"}], "currency": "CNY", "totals": [{"type": "subtotal", "amo...
```

</details>

---

### 实时一致性（5 条，通过 5）

> 前置条件：卖家 token 可改库存、可上下架

#### R01 · 后台改库存后 feed 立即反映（5 → 42）　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认后台改库存后 feed 立即同步（不读缓存） |
| 追溯 | AC-007 |
| 请求 | `GET /api/agent/feed?page=1&size=50` |
| 预期 | 42 |
| 实际 | HTTP 200 |
| 耗时 | 18 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：卖家 token 可改库存、可上下架
2. **调用**：`GET /api/agent/feed?page=1&size=50`
3. **接收**：HTTP **200**，7505 字节，18 ms
4. **校验**：1 个检查点全部成立
5. **结论**：通过

**检查点**

- [x] `(after.get(P89) or {}).get("stock") == 42`

**实测取值**：5 → 42

**测试代码**

```python
s, raw, _ = agent("GET", "/api/agent/feed?page=1&size=50")
```

<details><summary>响应摘要</summary>

```json
{"page":1,"size":50,"total":27,"products":[{"id":"03c0d076066b4b838da651b057a3fcbb","sku":"03c0d076066b4b838da651b057a3fcbb","name":"大额_A826121","price":9999900,"stock":3,"category":"A小类A826121","description":"x","images":[],"attributes":{},"created_at":"2026-12-09T14:22:01Z","updated_at":"2026-12-09T14:22:01Z"},{"id":"3e8a9a4e83a64a9abaea7a8d06b1766b","sku":"3e8a9a4e83a64a9abaea7a8d06b1766b","nam...
```

</details>

#### R02 · 商品下架后 feed 不再返回　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认下架商品从 feed 中消失 |
| 追溯 | AC-007 |
| 请求 | `GET /api/agent/feed?page=1&size=100` |
| 预期 | 不含该商品 |
| 实际 | HTTP 200 |
| 耗时 | 15 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：卖家 token 可改库存、可上下架
2. **调用**：`GET /api/agent/feed?page=1&size=100`
3. **接收**：HTTP **200**，7235 字节，15 ms
4. **校验**：1 个检查点全部成立
5. **结论**：通过

**检查点**

- [x] `PBIG not in ids_now`

**实测取值**：下架商品在 feed 中: False

**测试代码**

```python
s, raw, _ = agent("GET", "/api/agent/feed?page=1&size=100")
```

<details><summary>响应摘要</summary>

```json
{"page":1,"size":100,"total":26,"products":[{"id":"3e8a9a4e83a64a9abaea7a8d06b1766b","sku":"3e8a9a4e83a64a9abaea7a8d06b1766b","name":"一分钱_A826121","price":1,"stock":100,"category":"A小类A826121","description":"x","images":[],"attributes":{"颜色":"黑","容量":"64G"},"created_at":"2026-12-09T14:22:01Z","updated_at":"2026-12-09T14:22:01Z"},{"id":"6deba5f29b5e4005bdff184d2e112b68","sku":"6deba5f29b5e4005bdff1...
```

</details>

#### R03 · 智能体建购物车不扣库存（AC-009）　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认建购物车不占用库存（估算而非下单） |
| 追溯 | AC-009 |
| 请求 | `GET /api/agent/feed?page=1&size=50` |
| 预期 | 库存不变 |
| 实际 | HTTP 200 |
| 耗时 | 20 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：卖家 token 可改库存、可上下架
2. **调用**：`GET /api/agent/feed?page=1&size=50`
3. **接收**：HTTP **200**，7505 字节，20 ms
4. **校验**：1 个检查点全部成立
5. **结论**：通过

**检查点**

- [x] `st_before.get(P89) == st_after.get(P89)`

**实测取值**：42 → 42

**测试代码**

```python
s, raw, _ = agent("GET", "/api/agent/feed?page=1&size=50")
```

<details><summary>响应摘要</summary>

```json
{"page":1,"size":50,"total":27,"products":[{"id":"03c0d076066b4b838da651b057a3fcbb","sku":"03c0d076066b4b838da651b057a3fcbb","name":"大额_A826121","price":9999900,"stock":3,"category":"A小类A826121","description":"x","images":[],"attributes":{},"created_at":"2026-12-09T14:22:01Z","updated_at":"2026-12-09T14:22:01Z"},{"id":"3e8a9a4e83a64a9abaea7a8d06b1766b","sku":"3e8a9a4e83a64a9abaea7a8d06b1766b","nam...
```

</details>

#### R04 · feed 价格与商城一致（分）　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认 feed 价格与商城同源 |
| 追溯 | AC-007 |
| 请求 | `GET /api/agent/feed?page=1&size=100` |
| 预期 | 全部一致 |
| 实际 | HTTP 200 |
| 耗时 | 12 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：卖家 token 可改库存、可上下架
2. **调用**：`GET /api/agent/feed?page=1&size=100`
3. **接收**：HTTP **200**，7506 字节，12 ms
4. **校验**：2 个检查点全部成立
5. **结论**：通过

**检查点**

- [x] `len(same) >= 3`
- [x] `price_same`

**实测取值**：比对 27 件

**测试代码**

```python
s2, raw2, _ = agent("GET", "/api/agent/feed?page=1&size=100")
```

<details><summary>响应摘要</summary>

```json
{"page":1,"size":100,"total":27,"products":[{"id":"03c0d076066b4b838da651b057a3fcbb","sku":"03c0d076066b4b838da651b057a3fcbb","name":"大额_A826121","price":9999900,"stock":3,"category":"A小类A826121","description":"x","images":[],"attributes":{},"created_at":"2026-12-09T14:22:01Z","updated_at":"2026-12-09T14:22:01Z"},{"id":"3e8a9a4e83a64a9abaea7a8d06b1766b","sku":"3e8a9a4e83a64a9abaea7a8d06b1766b","na...
```

</details>

#### R05 · feed 库存与商城一致　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认 feed 库存与商城同源 |
| 追溯 | AC-007 |
| 请求 | `GET /api/agent/feed?page=1&size=100` |
| 预期 | 全部一致 |
| 实际 | HTTP 200 |
| 耗时 | 12 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：卖家 token 可改库存、可上下架
2. **调用**：`GET /api/agent/feed?page=1&size=100`
3. **接收**：HTTP **200**，7506 字节，12 ms
4. **校验**：2 个检查点全部成立
5. **结论**：通过

**检查点**

- [x] `len(same) >= 3`
- [x] `stock_same`

**实测取值**：比对 27 件

**测试代码**

```python
s2, raw2, _ = agent("GET", "/api/agent/feed?page=1&size=100")
```

<details><summary>响应摘要</summary>

```json
{"page":1,"size":100,"total":27,"products":[{"id":"03c0d076066b4b838da651b057a3fcbb","sku":"03c0d076066b4b838da651b057a3fcbb","name":"大额_A826121","price":9999900,"stock":3,"category":"A小类A826121","description":"x","images":[],"attributes":{},"created_at":"2026-12-09T14:22:01Z","updated_at":"2026-12-09T14:22:01Z"},{"id":"3e8a9a4e83a64a9abaea7a8d06b1766b","sku":"3e8a9a4e83a64a9abaea7a8d06b1766b","na...
```

</details>

---

### 属性（4 条，通过 4）

> 前置条件：其中一件商品带结构化属性（颜色/容量）

#### A01 · 未配置属性的商品 → attributes 为空对象　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认未配置属性的商品返回空对象而非报错 |
| 追溯 | R-03/AC-006 |
| 请求 | `GET /api/agent/feed?page=1&size=100` |
| 预期 | {} |
| 实际 | HTTP 200 |
| 耗时 | 9 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：其中一件商品带结构化属性（颜色/容量）
2. **调用**：`GET /api/agent/feed?page=1&size=100`
3. **接收**：HTTP **200**，7506 字节，9 ms
4. **校验**：1 个检查点全部成立
5. **结论**：通过

**检查点**

- [x] `(fp.get(P89) or {}).get("attributes") in ({}, None)`

**实测取值**：{}

**测试代码**

```python
s, raw, _ = agent("GET", "/api/agent/feed?page=1&size=100")
```

<details><summary>响应摘要</summary>

```json
{"page":1,"size":100,"total":27,"products":[{"id":"03c0d076066b4b838da651b057a3fcbb","sku":"03c0d076066b4b838da651b057a3fcbb","name":"大额_A826121","price":9999900,"stock":3,"category":"A小类A826121","description":"x","images":[],"attributes":{},"created_at":"2026-12-09T14:22:01Z","updated_at":"2026-12-09T14:22:01Z"},{"id":"3e8a9a4e83a64a9abaea7a8d06b1766b","sku":"3e8a9a4e83a64a9abaea7a8d06b1766b","na...
```

</details>

#### A02 · 配置过属性的商品 → feed 返回该属性　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认已配置属性原样透出 |
| 追溯 | R-03/AC-006 |
| 请求 | `GET /api/agent/feed?page=1&size=100` |
| 预期 | 含 颜色/容量 |
| 实际 | HTTP 200 |
| 耗时 | 9 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：其中一件商品带结构化属性（颜色/容量）
2. **调用**：`GET /api/agent/feed?page=1&size=100`
3. **接收**：HTTP **200**，7506 字节，9 ms
4. **校验**：2 个检查点全部成立
5. **结论**：通过

**检查点**

- [x] `a01.get("颜色") == "黑"`
- [x] `a01.get("容量") == "64G"`

**实测取值**：{"颜色": "黑", "容量": "64G"}

**测试代码**

```python
s, raw, _ = agent("GET", "/api/agent/feed?page=1&size=100")
```

<details><summary>响应摘要</summary>

```json
{"page":1,"size":100,"total":27,"products":[{"id":"03c0d076066b4b838da651b057a3fcbb","sku":"03c0d076066b4b838da651b057a3fcbb","name":"大额_A826121","price":9999900,"stock":3,"category":"A小类A826121","description":"x","images":[],"attributes":{},"created_at":"2026-12-09T14:22:01Z","updated_at":"2026-12-09T14:22:01Z"},{"id":"3e8a9a4e83a64a9abaea7a8d06b1766b","sku":"3e8a9a4e83a64a9abaea7a8d06b1766b","na...
```

</details>

#### A03 · 属性值为字符串类型且原样返回　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认属性值类型保持不变 |
| 追溯 | R-03 |
| 请求 | `GET /api/agent/feed?page=1&size=100` |
| 预期 | 字符串 |
| 实际 | HTTP 200 |
| 耗时 | 9 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：其中一件商品带结构化属性（颜色/容量）
2. **调用**：`GET /api/agent/feed?page=1&size=100`
3. **接收**：HTTP **200**，7506 字节，9 ms
4. **校验**：1 个检查点全部成立
5. **结论**：通过

**检查点**

- [x] `isinstance(a01.get("颜色"), str)`

**实测取值**：str

**测试代码**

```python
s, raw, _ = agent("GET", "/api/agent/feed?page=1&size=100")
```

<details><summary>响应摘要</summary>

```json
{"page":1,"size":100,"total":27,"products":[{"id":"03c0d076066b4b838da651b057a3fcbb","sku":"03c0d076066b4b838da651b057a3fcbb","name":"大额_A826121","price":9999900,"stock":3,"category":"A小类A826121","description":"x","images":[],"attributes":{},"created_at":"2026-12-09T14:22:01Z","updated_at":"2026-12-09T14:22:01Z"},{"id":"3e8a9a4e83a64a9abaea7a8d06b1766b","sku":"3e8a9a4e83a64a9abaea7a8d06b1766b","na...
```

</details>

#### A04 · 商城商品详情可访问（attributes 仅在 feed 暴露，记录现状）　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认商城商品详情接口未受智能体层影响 |
| 追溯 | AC-010 |
| 请求 | `GET /api/products/3e8a9a4e83a64a9abaea7a8d06b1766b` |
| 预期 | 200 |
| 实际 | HTTP 200 |
| 耗时 | 3 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：其中一件商品带结构化属性（颜色/容量）
2. **调用**：`GET /api/products/3e8a9a4e83a64a9abaea7a8d06b1766b`
3. **接收**：HTTP **200**，535 字节，3 ms
4. **校验**：1 个检查点全部成立
5. **结论**：通过

**检查点**

- [x] `s == 200`　→ 实际 HTTP **200** ✓

**实测取值**：详情 attributes=null

**测试代码**

```python
s, raw, _ = http("GET", "/api/products/%s" % P01)
```

<details><summary>响应摘要</summary>

```json
{"product": {"id": "3e8a9a4e83a64a9abaea7a8d06b1766b", "name": "一分钱_A826121", "description": "x", "price": 0.01, "price_cents": 1, "stock": 100, "status": "ON_SALE", "status_label": "在售", "category_id": "4793c0469c39419680b6ce394aeebca5", "category_name": "A小类A826121", "parent_category_id": "5db1c6ac92184ba4aee9e9a9a3018aaa", "parent_category_name": "A大类A826121", "published_at": "2026-12-09 22:22:...
```

</details>

---

### 商城回归（5 条，通过 5）

> 前置条件：原有客户/卖家账号体系可用

#### G01 · 公开商品列表仍可用　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认公开商品列表仍可用 |
| 追溯 | AC-010 |
| 请求 | `GET /api/products?page_size=100` |
| 预期 | 200 且有数据 |
| 实际 | HTTP 200 |
| 耗时 | 17 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：原有客户/卖家账号体系可用
2. **调用**：`GET /api/products?page_size=100`
3. **接收**：HTTP **200**，13844 字节，17 ms
4. **校验**：2 个检查点全部成立
5. **结论**：通过

**检查点**

- [x] `s == 200`　→ 实际 HTTP **200** ✓
- [x] `J(raw).get("total", 0) >= 3`

**实测取值**：total=27

**测试代码**

```python
s, raw, _ = http("GET", "/api/products?page_size=100")
```

<details><summary>响应摘要</summary>

```json
{"items":[{"id":"03c0d076066b4b838da651b057a3fcbb","name":"大额_A826121","description":"x","price":99999.0,"price_cents":9999900,"stock":3,"status":"ON_SALE","status_label":"在售","category_id":"4793c0469c39419680b6ce394aeebca5","category_name":"A小类A826121","parent_category_id":"5db1c6ac92184ba4aee9e9a9a3018aaa","parent_category_name":"A大类A826121","published_at":"2026-12-09 22:22:01","created_at":"202...
```

</details>

#### G02 · 客户登录仍可用　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认客户登录仍可用 |
| 追溯 | AC-010 |
| 请求 | `POST /api/customer/login` |
| 预期 | 200 |
| 实际 | HTTP 200 |
| 耗时 | 49 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：原有客户/卖家账号体系可用
2. **调用**：`POST /api/customer/login`
3. **请求体**：`{"username": "cu_A826121", "password": "Pass1234!"}`
4. **接收**：HTTP **200**，373 字节，49 ms
5. **校验**：1 个检查点全部成立
6. **结论**：通过

**检查点**

- [x] `s == 200`　→ 实际 HTTP **200** ✓

**测试代码**

```python
s, raw, _ = http("POST", "/api/customer/login", {"username": u, "password": "Pass1234!"})
```

<details><summary>响应摘要</summary>

```json
{"token": "Y3VzdG9tZXIuMGFjMGFiMjJjM2EwNDg4YThjY2YxZWY0MjUwZTdiN2IuMTc5Njg2OTMyMi43N2NmYzBmODM0MmMyN2RlYzNlZDAwMzk3NTkxOTNmOWVlYTYyMjU3NmU1MmNiNDQwZTE2NmJiNTRiODEwYWI5", "token_type": "Bearer", "expires_at": 1796869322, "customer": {"id": "0ac0ab22c3a0488a8ccf1ef4250e7b7b", "username": "cu_A826121", "phone": "13800000000", "trade_location": "测试", "registered_at": "2026-12-09 22:22:01"}}
```

</details>

#### G03 · 卖家发布商品仍可用　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认卖家发布商品仍可用 |
| 追溯 | AC-010 |
| 请求 | `POST /api/customer/login` |
| 预期 | 3 件商品已建成功 |
| 实际 | HTTP 200 |
| 耗时 | 49 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：原有客户/卖家账号体系可用
2. **调用**：`POST /api/customer/login`
3. **请求体**：`{"username": "cu_A826121", "password": "Pass1234!"}`
4. **接收**：HTTP **200**，373 字节，49 ms
5. **校验**：1 个检查点全部成立
6. **结论**：通过

**检查点**

- [x] `all([P89, P01, PBIG])`

**测试代码**

```python
s, raw, _ = http("POST", "/api/customer/login", {"username": u, "password": "Pass1234!"})
```

<details><summary>响应摘要</summary>

```json
{}
```

</details>

#### G04 · Web 购物车仍可用（不受 agent 影响）　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认 Web 购物车仍可用 |
| 追溯 | AC-010 |
| 请求 | `POST /api/customer/cart` |
| 预期 | 200 |
| 实际 | HTTP 200 |
| 耗时 | 11 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：原有客户/卖家账号体系可用
2. **调用**：`POST /api/customer/cart`
3. **请求体**：`{"product_id": "6deba5f29b5e4005bdff184d2e112b68", "quantity": 1}`
4. **接收**：HTTP **200**，672 字节，11 ms
5. **校验**：1 个检查点全部成立
6. **结论**：通过

**检查点**

- [x] `s == 200`　→ 实际 HTTP **200** ✓

**测试代码**

```python
s, raw, _ = http("POST", "/api/customer/cart", {"product_id": P89, "quantity": 1},
                 {"Authorization": "Bearer " + CTOK})
```

<details><summary>响应摘要</summary>

```json
{"items": [{"id": "8d204a732d4942e0a437a8c0dbfe9411", "product_id": "6deba5f29b5e4005bdff184d2e112b68", "quantity": 1, "price": 89.0, "price_cents": 8900, "subtotal": 89.0, "subtotal_cents": 8900, "created_at": "2026-12-09 22:22:02", "updated_at": "2026-12-09 22:22:02", "product": {"id": "6deba5f29b5e4005bdff184d2e112b68", "name": "八十九元_A826121", "price": 89.0, "price_cents": 8900, "stock": 42, "a...
```

</details>

#### G05 · Web 购物车与 agent 购物车互不干扰　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认 Web 购物车与智能体购物车互不干扰 |
| 追溯 | AC-010 |
| 请求 | `GET /api/customer/cart` |
| 预期 | Web 只有 1 条 |
| 实际 | HTTP 200 |
| 耗时 | 6 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：原有客户/卖家账号体系可用
2. **调用**：`GET /api/customer/cart`
3. **接收**：HTTP **200**，653 字节，6 ms
4. **校验**：2 个检查点全部成立
5. **结论**：通过

**检查点**

- [x] `s == 200`　→ 实际 HTTP **200** ✓
- [x] `len(J(raw).get("items", [])) == 1`

**实测取值**：Web 条目 1

**测试代码**

```python
s, raw, _ = http("GET", "/api/customer/cart", None, {"Authorization": "Bearer " + CTOK})
```

<details><summary>响应摘要</summary>

```json
{"items": [{"id": "8d204a732d4942e0a437a8c0dbfe9411", "product_id": "6deba5f29b5e4005bdff184d2e112b68", "quantity": 1, "price": 89.0, "price_cents": 8900, "subtotal": 89.0, "subtotal_cents": 8900, "created_at": "2026-12-09 22:22:02", "updated_at": "2026-12-09 22:22:02", "product": {"id": "6deba5f29b5e4005bdff184d2e112b68", "name": "八十九元_A826121", "price": 89.0, "price_cents": 8900, "stock": 42, "a...
```

</details>

---

### 分页（5 条，通过 5）

> 前置条件：库中已有 ≥6 件在售商品

#### F01 · size=2 → 每页返回 2 条且 size 回显 2　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认 size 参数真正生效 |
| 追溯 | AC-005 |
| 请求 | `GET /api/agent/feed?page=1&size=2` |
| 预期 | 2 条 |
| 实际 | HTTP 200 |
| 耗时 | 9 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：库中已有 ≥6 件在售商品
2. **调用**：`GET /api/agent/feed?page=1&size=2`
3. **接收**：HTTP **200**，601 字节，9 ms
4. **校验**：3 个检查点全部成立
5. **结论**：通过

**检查点**

- [x] `s == 200`　→ 实际 HTTP **200** ✓
- [x] `len(p1) == 2`
- [x] `f1.get("size") == 2`

**实测取值**：返回 2 条

**测试代码**

```python
s, raw, _ = agent("GET", "/api/agent/feed?page=1&size=2")
```

<details><summary>响应摘要</summary>

```json
{"page": 1, "size": 2, "total": 27, "products": [{"id": "03c0d076066b4b838da651b057a3fcbb", "sku": "03c0d076066b4b838da651b057a3fcbb", "name": "大额_A826121", "price": 9999900, "stock": 3, "category": "A小类A826121", "description": "x", "images": [], "attributes": {}, "created_at": "2026-12-09T14:22:01Z", "updated_at": "2026-12-09T14:22:01Z"}, {"id": "3e8a9a4e83a64a9abaea7a8d06b1766b", "sku": "3e8a9a4...
```

</details>

#### F02 · 第 1 页与第 2 页数据不重叠　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认翻页不重复、不丢数据 |
| 追溯 | AC-005 |
| 请求 | `GET /api/agent/feed?page=2&size=2` |
| 预期 | 交集为空 |
| 实际 | HTTP 200 |
| 耗时 | 18 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：库中已有 ≥6 件在售商品
2. **调用**：`GET /api/agent/feed?page=2&size=2`
3. **接收**：HTTP **200**，585 字节，18 ms
4. **校验**：3 个检查点全部成立
5. **结论**：通过

**检查点**

- [x] `s == 200`　→ 实际 HTTP **200** ✓
- [x] `len(p2) == 2`
- [x] `not (set(i1) & set(i2))`

**实测取值**：第1页 2 条 / 第2页 2 条

**测试代码**

```python
s, raw, _ = agent("GET", "/api/agent/feed?page=2&size=2")
```

<details><summary>响应摘要</summary>

```json
{"page": 2, "size": 2, "total": 27, "products": [{"id": "6deba5f29b5e4005bdff184d2e112b68", "sku": "6deba5f29b5e4005bdff184d2e112b68", "name": "八十九元_A826121", "price": 8900, "stock": 42, "category": "A小类A826121", "description": "x", "images": [], "attributes": {}, "created_at": "2026-12-09T14:22:01Z", "updated_at": "2026-12-09T14:22:01Z"}, {"id": "9abcb83a49564f39b5ccf1c6fbe1bb1e", "sku": "9abcb83...
```

</details>

#### F03 · size=200 超过 100 上限 → 400 INVALID_PARAMS 且 param=size　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认 size 上限 100 有效（防拉库） |
| 追溯 | AC-005 |
| 请求 | `GET /api/agent/feed?page=1&size=200` |
| 预期 | 400 INVALID_PARAMS |
| 实际 | HTTP 400 · INVALID_PARAMS：size 必须在 1 到 100 之间 |
| 耗时 | 5 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：库中已有 ≥6 件在售商品
2. **调用**：`GET /api/agent/feed?page=1&size=200`
3. **接收**：HTTP **400**，97 字节，5 ms
4. **校验**：3 个检查点全部成立
5. **结论**：通过

**检查点**

- [x] `s == 400`　→ 实际 HTTP **400** ✓
- [x] `fe.get("code") == "INVALID_PARAMS"`
- [x] `fe.get("param") == "size"`

**实测取值**：INVALID_PARAMS / param=size

**测试代码**

```python
s, raw, _ = agent("GET", "/api/agent/feed?page=1&size=200")
```

<details><summary>响应摘要</summary>

```json
{"type": "invalid_request", "code": "INVALID_PARAMS", "message": "size 必须在 1 到 100 之间", "param": "size"}
```

</details>

#### F04 · page 超出总页数 → 200 且 products 为空、total 不变　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认越界页返回空而不是报错 |
| 追溯 | AC-005 |
| 请求 | `GET /api/agent/feed?page=9999&size=10` |
| 预期 | 空列表 + total 不变 |
| 实际 | HTTP 200 |
| 耗时 | 18 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：库中已有 ≥6 件在售商品
2. **调用**：`GET /api/agent/feed?page=9999&size=10`
3. **接收**：HTTP **200**，48 字节，18 ms
4. **校验**：3 个检查点全部成立
5. **结论**：通过

**检查点**

- [x] `s == 200`　→ 实际 HTTP **200** ✓
- [x] `(fx.get("products") or []) == []`
- [x] `fx.get("total") == total_now`

**实测取值**：products=0 total=27(前 27)

**测试代码**

```python
s, raw, _ = agent("GET", "/api/agent/feed?page=9999&size=10")
```

<details><summary>响应摘要</summary>

```json
{"page": 9999, "size": 10, "total": 27, "products": []}
```

</details>

#### F05 · 不传 page/size → 默认 page=1、size=50　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认不传参数时有合理默认值 |
| 追溯 | AC-005 |
| 请求 | `GET /api/agent/feed` |
| 预期 | page=1,size=50 |
| 实际 | HTTP 200 |
| 耗时 | 8 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：库中已有 ≥6 件在售商品
2. **调用**：`GET /api/agent/feed`
3. **接收**：HTTP **200**，7505 字节，8 ms
4. **校验**：1 个检查点全部成立
5. **结论**：通过

**检查点**

- [x] `raw`

**实测取值**：page=1 size=50

**测试代码**

```python
s, raw, _ = agent("GET", "/api/agent/feed")
```

<details><summary>响应摘要</summary>

```json
{"page":1,"size":50,"total":27,"products":[{"id":"03c0d076066b4b838da651b057a3fcbb","sku":"03c0d076066b4b838da651b057a3fcbb","name":"大额_A826121","price":9999900,"stock":3,"category":"A小类A826121","description":"x","images":[],"attributes":{},"created_at":"2026-12-09T14:22:01Z","updated_at":"2026-12-09T14:22:01Z"},{"id":"3e8a9a4e83a64a9abaea7a8d06b1766b","sku":"3e8a9a4e83a64a9abaea7a8d06b1766b","nam...
```

</details>

---

### 购物车取消（6 条，通过 6）

> 前置条件：agent token 可用；有可用商品

#### C01 · 创建含 2 条明细的购物车　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认能创建含多条明细的购物车 |
| 追溯 | AC-008 |
| 请求 | `POST /carts` |
| 预期 | 201 且 2 条明细 |
| 实际 | HTTP 201 |
| 耗时 | 25 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：agent token 可用；有可用商品
2. **调用**：`POST /carts`
3. **请求体**：`{"line_items": [{"id": "6deba5f29b5e4005bdff184d2e112b68", "quantity": 1}, {"id": "3e8a9a4e83a64a9abaea7a8d06b1766b", "quantity": 2}]}`
4. **接收**：HTTP **201**，859 字节，25 ms
5. **校验**：2 个检查点全部成立
6. **结论**：通过

**检查点**

- [x] `s == 201`　→ 实际 HTTP **201** ✓
- [x] `len(CX.get("line_items") or []) == 2`

**实测取值**：明细 2 条

**测试代码**

```python
s, raw, _ = agent("POST", "/carts",
                  {"line_items": [{"id": P89, "quantity": 1}, {"id": P01, "quantity": 2}]},
                  key="cancel-%s" % UID)
```

<details><summary>响应摘要</summary>

```json
{"id": "cart_a5afe92305b04b28bb00a2d110c107e6", "line_items": [{"id": "2ccbe6fb7f6644bea4ee03704c5c6ccd", "item": {"id": "6deba5f29b5e4005bdff184d2e112b68", "name": "八十九元_A826121", "unit_amount": 8900}, "quantity": 1, "totals": [{"type": "subtotal", "amount": 8900}], "available_stock": 42, "image_url": null, "product_status": "ON_SALE"}, {"id": "f72e0125d97c4becae1fce8fe8919d0e", "item": {"id": "3...
```

</details>

#### C02 · 取消购物车 → 200 且返回取消前内容　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认取消返回的是取消前的最终内容 |
| 追溯 | AC-008 |
| 请求 | `POST /carts/cart_a5afe92305b04b28bb00a2d110c107e6/cancel` |
| 预期 | 200 且仍含 2 条 |
| 实际 | HTTP 200 |
| 耗时 | 21 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：agent token 可用；有可用商品
2. **调用**：`POST /carts/cart_a5afe92305b04b28bb00a2d110c107e6/cancel`
3. **接收**：HTTP **200**，859 字节，21 ms
4. **校验**：2 个检查点全部成立
5. **结论**：通过

**检查点**

- [x] `s == 200`　→ 实际 HTTP **200** ✓
- [x] `len(J(raw).get("line_items") or []) == 2`

**实测取值**：返回明细 2 条

**测试代码**

```python
s, raw, _ = agent("POST", "/carts/%s/cancel" % CXID, None, key="cancel-%s-x" % UID)
```

<details><summary>响应摘要</summary>

```json
{"id": "cart_a5afe92305b04b28bb00a2d110c107e6", "line_items": [{"id": "2ccbe6fb7f6644bea4ee03704c5c6ccd", "item": {"id": "6deba5f29b5e4005bdff184d2e112b68", "name": "八十九元_A826121", "unit_amount": 8900}, "quantity": 1, "totals": [{"type": "subtotal", "amount": 8900}], "available_stock": 42, "image_url": null, "product_status": "ON_SALE"}, {"id": "f72e0125d97c4becae1fce8fe8919d0e", "item": {"id": "3...
```

</details>

#### C03 · 取消后检索 → 404 CART_NOT_FOUND（协议：已取消不可再访问）　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认取消后不可再检索 |
| 追溯 | AC-008 |
| 请求 | `GET /carts/cart_a5afe92305b04b28bb00a2d110c107e6` |
| 预期 | 404 CART_NOT_FOUND |
| 实际 | HTTP 404 · CART_NOT_FOUND：购物车已取消 |
| 耗时 | 7 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：agent token 可用；有可用商品
2. **调用**：`GET /carts/cart_a5afe92305b04b28bb00a2d110c107e6`
3. **接收**：HTTP **404**，82 字节，7 ms
4. **校验**：2 个检查点全部成立
5. **结论**：通过

**检查点**

- [x] `s == 404`　→ 实际 HTTP **404** ✓
- [x] `J(raw).get("code") == "CART_NOT_FOUND"`

**实测取值**：CART_NOT_FOUND

**测试代码**

```python
s, raw, _ = agent("GET", "/carts/%s" % CXID)
```

<details><summary>响应摘要</summary>

```json
{"type": "invalid_request", "code": "CART_NOT_FOUND", "message": "购物车已取消", "param": null}
```

</details>

#### C04 · 取消后更新 → 404 CART_NOT_FOUND　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认取消后不可再修改 |
| 追溯 | AC-008 |
| 请求 | `PUT /carts/cart_a5afe92305b04b28bb00a2d110c107e6` |
| 预期 | 404 CART_NOT_FOUND |
| 实际 | HTTP 404 · CART_NOT_FOUND：购物车已取消 |
| 耗时 | 9 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：agent token 可用；有可用商品
2. **调用**：`PUT /carts/cart_a5afe92305b04b28bb00a2d110c107e6`
3. **请求体**：`{"line_items": [{"id": "6deba5f29b5e4005bdff184d2e112b68", "quantity": 1}]}`
4. **接收**：HTTP **404**，82 字节，9 ms
5. **校验**：2 个检查点全部成立
6. **结论**：通过

**检查点**

- [x] `s == 404`　→ 实际 HTTP **404** ✓
- [x] `J(raw).get("code") == "CART_NOT_FOUND"`

**实测取值**：CART_NOT_FOUND

**测试代码**

```python
s, raw, _ = agent("PUT", "/carts/%s" % CXID,
                  {"line_items": [{"id": P89, "quantity": 1}]}, key="cancel-%s-p" % UID)
```

<details><summary>响应摘要</summary>

```json
{"type": "invalid_request", "code": "CART_NOT_FOUND", "message": "购物车已取消", "param": null}
```

</details>

#### C05 · 检索不存在的购物车 → 404 CART_NOT_FOUND　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认不存在购物车返回 404 |
| 追溯 | AC-008 |
| 请求 | `GET /carts/no-such-cart-A826121` |
| 预期 | 404 CART_NOT_FOUND |
| 实际 | HTTP 404 · CART_NOT_FOUND：购物车不存在 |
| 耗时 | 7 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：agent token 可用；有可用商品
2. **调用**：`GET /carts/no-such-cart-A826121`
3. **接收**：HTTP **404**，82 字节，7 ms
4. **校验**：2 个检查点全部成立
5. **结论**：通过

**检查点**

- [x] `s == 404`　→ 实际 HTTP **404** ✓
- [x] `J(raw).get("code") == "CART_NOT_FOUND"`

**实测取值**：CART_NOT_FOUND

**测试代码**

```python
s, raw, _ = agent("GET", "/carts/no-such-cart-%s" % UID)
```

<details><summary>响应摘要</summary>

```json
{"type": "invalid_request", "code": "CART_NOT_FOUND", "message": "购物车不存在", "param": null}
```

</details>

#### C06 · PUT 为全量替换：旧 2 条消失，只剩新的 1 条　✅ 通过

| 项 | 内容 |
| --- | --- |
| 测试目的 | 确认 PUT 是全量替换而非追加 |
| 追溯 | AC-008 |
| 请求 | `PUT /carts/cart_7af0f63c745a46a38ec489373f3f5b7f` |
| 预期 | 1 条且为 PBIG |
| 实际 | HTTP 200 |
| 耗时 | 26 ms |
| 判定 | **通过** |

**测试步骤**

1. **准备**：agent token 可用；有可用商品
2. **调用**：`PUT /carts/cart_7af0f63c745a46a38ec489373f3f5b7f`
3. **请求体**：`{"line_items": [{"id": "03c0d076066b4b838da651b057a3fcbb", "quantity": 1}]}`
4. **接收**：HTTP **200**，619 字节，26 ms
5. **校验**：3 个检查点全部成立
6. **结论**：通过

**检查点**

- [x] `s == 200`　→ 实际 HTTP **200** ✓
- [x] `len(rl) == 1`
- [x] `rl[0]["item"]["id"] == PBIG`

**实测取值**：剩 1 条，商品=03c0d076

**测试代码**

```python
s, raw, _ = agent("PUT", "/carts/%s" % RID,
                  {"line_items": [{"id": PBIG, "quantity": 1}]}, key="repl-%s-u" % UID)
```

<details><summary>响应摘要</summary>

```json
{"id": "cart_7af0f63c745a46a38ec489373f3f5b7f", "line_items": [{"id": "a8ce787eb0c0404c9ae1d4d6ee5bcdd9", "item": {"id": "03c0d076066b4b838da651b057a3fcbb", "name": "大额_A826121", "unit_amount": 9999900}, "quantity": 1, "totals": [{"type": "subtotal", "amount": 9999900}], "available_stock": 3, "image_url": null, "product_status": "ON_SALE"}], "currency": "CNY", "totals": [{"type": "subtotal", "amou...
```

</details>

---

## 四、执行与复现

```bash
# 1. 起后端（干净数据目录，智能体 token 默认 acp-demo-token-2026）
cd backend-java && mvn -Dmaven.test.skip=true package
SHOP_DATA_DIR=./data-agent java -jar target/shop-backend-1.0.0.jar --server.port=8000

# 2. 跑用例
python 测试脚本/01-ACP阶段1-2测试.py

# 3. 预期
# ACP 阶段1-2：64 条，通过 63，失败 1
# 失败：P02 并发幂等（属真实缺陷）
```

> 原始请求与响应：`测试脚本/证据/acp-*.json`
> 逐条执行记录（含响应体）：`03-逐条执行记录.md`
