<p align="center">
  <img src="docs/logo.png" width="88" alt="玺记 Xiji" />
</p>

<h1 align="center">玺记 Xiji · 服务端</h1>

<p align="center">
  <b>本地优先记账应用的开源同步后端</b><br/>
  鉴权 · 家庭协作 · 端到端加密中转，服务端零明文
</p>

<p align="center">
  <img alt="OpenJDK" src="https://img.shields.io/badge/OpenJDK-21-green" />
  <img alt="Spring Boot" src="https://img.shields.io/badge/Spring_Boot-3.4.4-6DB33F?logo=springboot&amp;logoColor=white" />
  <img alt="MySQL" src="https://img.shields.io/badge/MySQL-8.0+-4479A1?logo=mysql&amp;logoColor=white" />
  <img alt="Redis" src="https://img.shields.io/badge/Redis-7.0+-DC382D?logo=redis&amp;logoColor=white" />
  <img alt="License" src="https://img.shields.io/badge/License-MIT-green" />
</p>

<p align="center">
  <a href="#三分钟本地启动">快速开始</a> ·
  <a href="#api-一览">API</a> ·
  <a href="#数据模型">数据模型</a> ·
  <a href="#安全模型">安全模型</a> ·
  <a href="#部署与配置">部署</a> ·
  <a href="#常见问题">常见问题</a> ·
  <a href="CHANGELOG.md">更新日志</a> ·
  <a href="https://github.com/liberty-ask/xiji_flutter">客户端仓库</a>
</p>

**玺记（Xiji）** 是一款开源家庭记账应用。后端为自部署的「零知识」同步服务：客户端账单存本地 SQLite，加密后才上传，服务端只做身份校验与密文中转，**不接触也不存储任何明文账单**。

> [!NOTE]
> 本仓库默认分支 `master` 配对客户端 `master`（本地加密同步版）。`online-final` tag 为旧云端版基线（账单、统计、导入全部由后端完成），两个版本数据模型不同，请勿混用。

## 它做什么 / 不做什么

| 负责 | 不负责 |
| --- | --- |
| 手机号注册登录、双 Token 会话 | 记账业务逻辑 |
| 家庭与成员关系、入伙审批 | 统计、预算、图表计算 |
| 密文同步中转（push / pull） | 账单解析、语音识别与 AI 处理 |
| 头像等文件上传（阿里云 OSS） | 持有或解密账单明文 |
| 操作日志审计、三语错误文案 | — |

## 三分钟本地启动

**前置**：JDK 21、Maven 3.8+、MySQL 8.0+、Redis 7.0+

```bash
git clone https://github.com/liberty-ask/xiji.git
cd xiji

# 1. 建库并导入表结构
mysql -u root -p -e "CREATE DATABASE family_financial DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;"
mysql -u root -p family_financial < database_schema.sql

# 2. 配置环境变量（Spring Boot 不会自动读取 .env，请按需导出或填到 IDE 运行配置）
cp .env.example .env

# 3. 启动（本地务必使用 test profile）
mvn spring-boot:run -Dspring-boot.run.profiles=test
```

服务监听 **8089**，接口文档：<http://localhost:8089/swagger-ui.html>

> [!TIP]
> 客户端 Debug 默认请求 `http://127.0.0.1:8089/api`。真机调试请改用电脑局域网 IP。测试 profile 固定关闭短信，验证码直接随接口返回，便于联调。

## API 一览

统一前缀 `/api/v1`，响应体固定为 `{ code, message, data }`；除登录、注册、刷新等免鉴权接口外，均需 `Authorization: Bearer <accessToken>`。

### 认证

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| `POST` | `/auth/send-code` | 发送登录验证码（手机号需已注册） |
| `POST` | `/auth/login` | 登录，支持密码 / 验证码两种模式，返回 access + refresh |
| `POST` | `/auth/refresh` | 用 refresh 换新 access，并轮换 refresh token |
| `POST` | `/auth/logout` | 撤销该账号全部 refresh token |
| `POST` | `/auth/register/send-code` | 发送注册验证码 |
| `POST` | `/auth/register` | 注册并自动创建首个家庭 |
| `POST` | `/auth/forgot-password/send-code` | 发送重置密码验证码 |
| `POST` | `/auth/forgot-password/reset` | 重置密码 |

### 家庭与用户

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| `GET` | `/families/list` | 我的家庭列表与当前家庭 |
| `POST` | `/families/switch` | 切换当前家庭 |
| `POST` | `/families/apply` | 凭邀请码申请加入家庭 |
| `GET` | `/families/pending-applications` | 待审核申请（管理员） |
| `POST` | `/families/process-application` | 通过 / 拒绝入伙申请 |
| `GET` | `/families/members` | 成员列表，随成员关系下发公钥 |
| `POST` | `/families/public-key` | 上报 X25519 公钥（幂等，仅公开材料） |
| `POST` | `/families/sync-status` | 上报云备份开关状态，供其他成员感知 |
| `POST` | `/families/exit` | 退出家庭 |
| `GET` / `POST` | `/user/profile` | 获取 / 更新个人资料 |
| `POST` | `/user/change-password` | 修改登录密码 |

### 同步与文件

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| `POST` | `/sync/push` | 批量推送密文同步记录，校验家庭成员身份 |
| `GET` | `/sync/pull` | 按游标增量拉取；游标缺省时全量拉取（新设备恢复） |
| `POST` | `/upload/file` | 上传头像等文件至 OSS |

## 数据模型

| 表 | 用途 | 是否含明文业务数据 |
| --- | --- | --- |
| `user` | 账号、密码哈希、当前家庭 | 仅账号信息 |
| `family` | 家庭实体 | 否 |
| `family_member` | 成员关系、角色、公钥、同步开关投影 | 公钥为公开材料 |
| `family_application` | 入伙申请与审核状态 | 否 |
| `operation_logs` | 关键操作审计 | 否 |
| `sync_records` | 端到端加密同步记录（密文、版本、时间戳） | **否，仅密文** |

完整结构见 [`database_schema.sql`](database_schema.sql)。

## 安全模型

- **双 Token**：access 默认 2 小时，refresh 默认 30 天并在刷新时轮换；登出撤销全端 refresh
- **密码**：BCrypt 哈希存储；短信验证码存 Redis，5 分钟过期
- **端到端加密**：客户端以 AES-256-GCM 加密记录，家庭数据密钥经成员 X25519 公钥分发，口令经 Argon2id 派生；服务端只接收公开公钥与密文
- **最小权限**：同步与家庭接口均校验家庭成员身份；公钥接口仅接受 32 字节 X25519 公钥
- **可见的元数据**：同步记录的时间、大小与条数——这是密文中转的固有边界

## 架构

```mermaid
flowchart LR
  App[Flutter 客户端<br/>本地 SQLite · 数据真身] -- 仅密文 --> API[Spring Boot API]
  API --> MySQL[(MySQL<br/>账号 / 家庭 / 密文记录)]
  API --> Redis[(Redis<br/>验证码 / Refresh Token)]
  API --> OSS[阿里云 OSS]
```

分层：Controller → Service → Mapper（MyBatis-Plus）→ Entity / DTO；JWT 鉴权，AOP 记录操作日志，`Accept-Language` 驱动三语错误文案。

## 部署与配置

<details>
<summary><b>环境变量</b></summary>

复制 [`.env.example`](.env.example) 为 `.env` 后按注释填写。Spring Boot 不会自动加载 `.env`，启动前请导入环境变量，或在 IDE 运行配置中填写。

| 变量 | 说明 |
| --- | --- |
| `DB_HOST` `DB_PORT` `DB_NAME` `DB_USERNAME` `DB_PASSWORD` | MySQL |
| `REDIS_HOST` `REDIS_PORT` `REDIS_PASSWORD` `REDIS_DATABASE` | Redis |
| `JWT_SIGN_KEY` | JWT 签名密钥，建议不少于 32 字符 |
| `ALIYUN_OSS_ENDPOINT` `ALIYUN_OSS_ACCESS_KEY_ID` `ALIYUN_OSS_ACCESS_KEY_SECRET` `ALIYUN_OSS_BUCKET_NAME` `ALIYUN_OSS_CUSTOM_DOMAIN` `ALIYUN_OSS_FOLDER` | 对象存储（不配则头像上传失败，其余可用） |
| `CORS_ALLOWED_ORIGINS` | 允许的前端来源，多个用英文逗号分隔 |
| `SMS_ENABLE` `ALIYUN_SMS_ACCESS_KEY_ID` `ALIYUN_SMS_ACCESS_KEY_SECRET` `ALIYUN_SMS_SIGN_NAME` `ALIYUN_SMS_TEMPLATE_CODE` | 短信（仅 active profile） |

</details>

<details>
<summary><b>Profile、日志与构建</b></summary>

- 开发：[`application-test.yml`](src/main/resources/application-test.yml)，短信固定关闭（`custom.sms.enable: false`）
- 生产：[`application-active.yml`](src/main/resources/application-active.yml)，端口与日志见下
- 日志由 [`logback-spring.xml`](src/main/resources/logback-spring.xml) 管理：test 只打控制台；active 同时写入 `logs/xiji.log`（按天与大小滚动，目录可用 `LOG_PATH` 修改）
- 生产可按配置关闭 Swagger

```bash
mvn clean package -DskipTests
java -jar target/xiji-2.0.0.jar --spring.profiles.active=test
```

</details>

## 开发

```bash
mvn test          # 单元测试
mvn spring-boot:run -Dspring-boot.run.profiles=test
```

```
src/main/java/com/xiji/
├── controller/   认证、家庭、同步、上传
├── service/      业务服务
├── mapper/       MyBatis-Plus Mapper
├── entity/       实体与 DTO
├── common/       统一响应、i18n、注解
├── config/       安全、CORS、MyBatis 配置
├── aspect/       操作日志 AOP
└── filter/       JWT 鉴权过滤器
```

## 常见问题

<details>
<summary><b>启动失败？</b></summary>

检查 MySQL / Redis 是否已启动，以及环境变量是否齐全。
</details>

<details>
<summary><b>客户端连不上？</b></summary>

确认后端在 8089 监听；真机调试需把客户端的 `127.0.0.1` 改为电脑局域网 IP。
</details>

<details>
<summary><b>收不到验证码？</b></summary>

test profile 默认不发短信，验证码在接口返回或日志中；生产需配置 `SMS_ENABLE=true` 与阿里云短信参数。
</details>

<details>
<summary><b>同步拉不到数据？</b></summary>

确认账号已是该家庭成员（审核通过）、客户端已开启加密备份；服务端只中转密文，无法补发明文。
</details>

## 相关仓库

GitHub 为源仓库；Gitee 为同步镜像，内容以 GitHub 为准。

| 端 | GitHub（源仓库） | Gitee（同步镜像） |
| --- | --- | --- |
| 后端（本仓库） | [liberty-ask/xiji](https://github.com/liberty-ask/xiji) | [liberty-warehouse/xiji](https://gitee.com/liberty-warehouse/xiji) |
| 前端 Flutter | [liberty-ask/xiji_flutter](https://github.com/liberty-ask/xiji_flutter) | [liberty-warehouse/xiji_flutter](https://gitee.com/liberty-warehouse/xiji_flutter) |

## 技术栈

<details>
<summary><b>依赖一览</b></summary>

| 技术 | 版本 | 用途 |
| --- | --- | --- |
| Spring Boot | 3.4.4 | Web API |
| OpenJDK | 21 | 运行环境 |
| MyBatis-Plus | 3.5.7 | ORM |
| MySQL | 8.0+ | 账号 / 家庭 / 密文记录 |
| Redis | 7.0+ | 验证码、Refresh Token 与缓存 |
| JJWT | 0.12.5 | 双 Token |
| Spring Security Crypto | Spring Boot 默认 | BCrypt |
| HikariCP | Spring Boot 默认 | 连接池 |
| 阿里云 OSS | 3.17.4 | 文件存储 |
| 阿里云短信 | dysmsapi20170525 | 生产验证码 |
| SpringDoc OpenAPI | 2.3.0 | Swagger UI |

</details>

## 参与贡献

1. Fork GitHub 源仓库并新建分支（`feat/xxx` 或 `fix/xxx`）
2. 提交前运行 `mvn test`
3. 向 `master` 发起 Pull Request，说明动机与验证方式

涉及密钥或数据安全的问题，请勿公开提交 Issue。

## 许可证

[MIT License](LICENSE)。可商用、可修改、可再分发，需保留版权与许可声明。

---

<p align="center"><sub>玺记 — 温馨家庭，共同记账</sub></p>
