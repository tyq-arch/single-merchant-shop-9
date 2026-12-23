# 单商家在线购物系统（挑战A升级版）

单卖家、多商品同时在售的在线购物系统。买家注册登录后对商品提交购买意向，按商品独立排队、先到先得；卖家在后台管理商品、库存、类别并完成线下交易确认。

- 后端：Java 8 + Spring Boot 2.7.18 + SQLite
- 前端：Vue 3 + Vite + Element Plus
- 接口风格：REST / JSON，OpenAPI 3 文档

## 功能概览

| 模块 | 能力 |
|---|---|
| 商品浏览 | 多商品列表、商品详情、关键词搜索、二级类别筛选 |
| 客户账号 | 注册、登录、登出、修改密码、个人资料 |
| 购买意向 | 登录后提交意向；每个商品独立队列、先到先得；同一客户同一商品仅一个有效意向 |
| 库存 | 库存非负整数；成交扣 1；库存归零自动售罄下架，排队意向同步售罄作废；补货后恢复在售 |
| 交易 | 卖家与队首进入交易（商品自动冻结）；成交或失败；失败时选择作废或重新排队到队尾 |
| 商家后台 | 商品发布（不可编辑）、多图与富媒体描述、类别维护、库存调整、上下架、冻结/解冻 |
| 历史与台账 | 客户历史下单、商家历史商品交易链路、客户台账与 CSV 导出 |
| 操作日志 | 登录、改密、商品、类别、库存、交易等关键操作留痕 |
| 知识库管理 | 卖家后台维护商家政策知识库，供阶段 4 商家智能体 RAG 检索答疑 |
| 商家智能体 | 阶段 4 ACP `/api/agent/chat`：DeepSeek Flash + RAG 知识库检索 + 多轮上下文，只答疑不下单 |

商品不提供编辑功能；商品必须挂在二级类别下；库存为 0 的商品不会出现在公开列表。

## 仓库结构

| 路径 | 说明 |
|---|---|
| `backend-java/` | Java 后端（Spring Boot + SQLite） |
| `frontend/` | 前端（Vue 3 + Vite） |
| `agent-ts/` | 阶段 4 商家智能体服务（TypeScript + DeepSeek，内部 sidecar） |
| `deploy/` | 阶段 4 部署环境变量、Nginx 反向代理、平台登记示例 |
| `docs/` | 技术栈、数据库、接口、页面原型、构建手册与阶段成果文档 |
| `Requirement Analysis/` | 原始需求与挑战A升级版需求规格 |

## 后端快速开始

环境要求：JDK 8、Maven 3.9+。

```bash
cd backend-java
mvn spring-boot:run
```

或打包后运行：

```bash
cd backend-java
mvn -q package
java -jar target/shop-backend-1.0.0.jar
```

- 服务地址：`http://127.0.0.1:8000`
- 在线接口文档：`http://127.0.0.1:8000/docs`
- 默认卖家账号：`seller` / `seller123`（首次启动自动建库并写入）
- 数据库：`backend-java/data/shop-v2.db`（首次启动自动创建）
- 上传文件：`backend-java/uploads/`

修改数据库或上传目录可通过环境变量 `SHOP_DB_PATH`、`SHOP_UPLOAD_DIR` 覆盖。

### 运行测试

```bash
cd backend-java
mvn test
```

集成测试覆盖多商品、二级类别、客户账号、独立队列、库存上下架、交易成功/失败、售罄作废、客户历史与商家台账等主流程。

### 校验规则说明

- 联系电话：后端接受手机号、座机、`+86` 前缀及空格/短横线/括号写法，保存前统一归一化为纯数字；前端注册页限制 11 位手机号。
- 卖家密码：修改密码时新密码须为 8~128 位；旧密码错误返回 401。
- 客户密码：注册与改密须为 6~128 位。

## 前端快速开始

环境要求：Node.js 18+。

```bash
cd frontend
npm install
npm run dev
```

- 开发地址：`http://127.0.0.1:5173`
- 开发期由 Vite 将 `/api`、`/uploads` 代理到 `http://127.0.0.1:8000`
- 生产构建：`npm run build`，产物在 `frontend/dist/`

## 接口与文档

- 接口设计文档：[docs/03-接口设计文档.md](docs/03-接口设计文档.md)
- 数据库设计文档：[docs/02-数据库设计文档.md](docs/02-数据库设计文档.md)
- 挑战A升级成果说明：[docs/07-挑战A升级成果说明.md](docs/07-挑战A升级成果说明.md)
- 需求规格（升级版）：[Requirement Analysis/需求规格说明书-挑战A升级版.md](Requirement%20Analysis/需求规格说明书-挑战A升级版.md)

后端接口分为五组：

- `/api`：公开的商品列表、详情与类别树
- `/api/customer`：客户注册、登录、购物车、订单、地址、支付、物流与售后
- `/api/seller`：卖家登录、类别、商品、库存、交易、台账、日志
- `/api/files`：商品图片与富媒体素材上传
- `/api/agent/feed`、`/carts`、`/checkout_sessions`：智能体 ACP 阶段 1-3（商品 feed、购物车、结算会话），详见
  [docs/08-智能体阶段1-2接口说明.md](docs/08-智能体阶段1-2接口说明.md)
- `/api/agent/chat`：智能体 ACP 阶段 4（商家智能体），详见
  [docs/09-智能体阶段4商家智能体说明.md](docs/09-智能体阶段4商家智能体说明.md)

## 阶段 4 商家智能体快速开始

商家智能体由两部分组成：

- **Java 后端**：对外提供 `POST /api/agent/chat`，负责鉴权、`API-Version`、幂等、参数校验、
  问答落库与统一错误结构，并把请求转发给内部 TS 服务；
- **TS 智能体服务（`agent-ts/`）**：读取 Java 内部只读接口（商品资料、商家知识库），
  调用 DeepSeek Flash 生成回答，维护会话上下文并做摘要压缩。

商家可在卖家后台 **知识库管理**（`/seller/knowledge`）或通过 `/api/seller/knowledge` 接口
增删改查知识条目；智能体检索采用本地 TF-IDF 向量余弦 + 关键词命中加权，修改后立即生效。

### 启动 TS 服务

```bash
cd agent-ts
cp .env.example .env     # 填入 SHOP_LLM_API_KEY（DeepSeek）
npm install
npm run dev              # 开发监听 http://127.0.0.1:7001
```

`.env` 已加入 `.gitignore`，不要提交。关键环境变量：

| 变量 | 默认/示例 | 说明 |
| --- | --- | --- |
| `PORT` / `HOST` | `7001` / `127.0.0.1` | TS 只监听本机，不对外暴露 |
| `SHOP_API_BASE` | `http://127.0.0.1:8000` | Java 内部接口地址 |
| `SHOP_INTERNAL_TOKEN` | `dev-internal-token-change-me` | 必须与后端一致；生产用随机值 |
| `SHOP_LLM_API_KEY` | `sk-...` | DeepSeek Key，只放在 `.env` |
| `SHOP_LLM_MODEL` | `deepseek-v4-flash` | 阶段 4 使用 flash 模型 |

### 启动 Java 后端

Java 通过 `SHOP_AGENT_SERVICE_URL`（默认 `http://127.0.0.1:7001`）访问 TS，内部鉴权头为
`X-Internal-Token`。部署到公网时额外配置：

```bash
export SHOP_PUBLIC_BASE_URL=https://shop.example.com   # 发现文档/图片/回跳链接使用的公网地址
export SHOP_INTERNAL_TOKEN=<与 agent-ts/.env 相同的随机值>
export SHOP_AGENT_TOKEN=<平台登记用的 Bearer Token，默认 acp-demo-token-2026>
export SHOP_AGENT_SERVICE_URL=http://127.0.0.1:7001
cd backend-java && mvn spring-boot:run
```

- 阶段 4 说明：[docs/09-智能体阶段4商家智能体说明.md](docs/09-智能体阶段4商家智能体说明.md)
- 公网部署与平台登记：[docs/10-阶段4部署与平台登记指南.md](docs/10-阶段4部署与平台登记指南.md)
- 部署模板：[deploy/backend.env.example](deploy/backend.env.example)、
  [deploy/nginx-single-merchant-shop.conf.example](deploy/nginx-single-merchant-shop.conf.example)、
  [deploy/platform-registration.example.json](deploy/platform-registration.example.json)

## 并发说明

后端以单进程方式运行：SQLite 开启 WAL，写操作使用 `BEGIN IMMEDIATE`，并在 JVM 内加公平写锁，保证排队与交易操作的顺序性。部署时请保持单实例单 worker，不要以多实例共享同一数据库文件。
