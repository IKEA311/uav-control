# 无人机管控系统（雏形）

《基于 Spring Boot 和 AES 的无人机管控系统设计与实现》的可运行骨架。
对应开题报告第 5 章「系统实现」的最小闭环：**设备台账 → 密钥派生 → 加密上报 → 解密校验 → 实时推送 → 地图呈现**。

## 一、环境

工具链全部放在**上一级目录的 `.toolchain/`** 里，不写系统环境变量：

```
spaces/2026_11_17_15-34-52/
├─ .toolchain/
│  ├─ jdk-17.x.x+x/          JDK 17
│  ├─ apache-maven-3.9.9/    Maven
│  └─ settings.xml           Maven 阿里云镜像
└─ uav-control/              本项目
```

`env.bat` 会自动定位它们。换机器时把 `.toolchain/` 一起带走即可。

### 用标准工具链构建（不依赖 `.toolchain/`）

`.toolchain/` 只是本机为了不污染系统环境变量做的隔离，**不是必需**。任何装了 JDK 17 + Maven 3.9 的机器直接：

```bash
mvn -DskipTests package
java -jar target/uav-control-0.1.0.jar
```

数据库用 H2 文件库，首次启动自动建表并灌入种子数据（104 台设备、10 名飞手、2 条示例计划、告警规则、
三类账号），**不需要额外装 MySQL**。`data/` 目录不入库，换机器重新生成即可。

> **演示密钥说明**：`application.yml` 里的 `root-key`、`hmac-key`、`jwt.secret` 都是演示默认值，
> 写死在仓库里只为 clone 下来能直接跑。生产部署必须用环境变量覆盖这三项。
> 这一点在「十六、已知取舍」里也有记录。

## 二、跑起来

```bat
cd uav-control
build.bat            :: 编译打包
run.bat              :: 启动服务，默认 8080
```

另开一个窗口，灌 100 台模拟设备：

```bat
sim.bat 100
```

浏览器打开 http://localhost:8080 ，用 `admin / admin123` 登录，地图上会出现 100 个红点，每秒刷新。

跑攻击用例（服务要保持运行）：

```bat
attack.bat
```

会依次验证正常报文、重放、密文篡改、AAD 篡改、密钥版本错配、设备身份不符六种情况，打印 PASS/FAIL。

H2 控制台：http://localhost:8080/h2 （JDBC URL 见 `application.yml`）。

## 三、已经实现的部分

| 模块 | 状态 | 说明 |
|---|---|---|
| 认证与 RBAC | ✅ | JWT + BCrypt，三类角色（超级管理员 / 管理员 / 普通用户），接口级鉴权 |
| 设备台账 | ✅ | 界面新增与查询、分页、按手机号查（走盲索引）、行内看密钥与轨迹 |
| 字段级透明加解密 | ✅ | `@EncryptedField` + MyBatis 插件，业务代码不感知 |
| HMAC 盲索引 | ✅ | 密文等值检索，不比对明文 |
| 一机一密 + HKDF | ✅ | 根密钥 → 设备主密钥 → 会话密钥，两级派生 |
| AES-256-GCM 链路加密 | ✅ | 96 位随机 Nonce，AAD 绑定设备 ID 与序号 |
| 防重放 | ✅ | 时间窗 ±30s + 序列号滑动窗口，内存 / Redis 双后端可切换 |
| 密钥轮换 | ✅ | 版本号 +1，旧版本置 RETIRING 保留解密能力 |
| 密钥吊销 | ✅ | 吊销后拒绝接入与回放；在用版本禁止直接吊销 |
| 历史数据重加密 | ✅ | 后台分批迁移旧版本密文，进度可查 |
| 审计日志中心 | ✅ | 五类留痕（登录/操作/指令/解密/导出），只读、可查、可导出 |
| 性能埋点 | ✅ | 解密/加密耗时、端到端时延分位，Actuator + 自定义汇总接口 |
| 前端控制台 | ✅ | 八个视图（大屏/计划/指令/告警/设备/飞手/审计/统计），按角色收口，依赖本地化 |
| 空域与电子围栏 | ✅ | GeoJSON 多边形，射线法点面判定，支持禁飞/限飞/适飞三层嵌套 |
| 飞行计划审批 | ✅ | 提交→部门→管制三级状态机，提交时自动跑空域校验与冲突检测 |
| 实时推送 | ✅ | WebSocket 广播 + Leaflet 地图，空域多边形叠加显示 |
| 告警规则引擎 | ✅ | 七类规则可配阈值与开关，60 秒冷却去重，失联靠定时巡检 |
| 应急处置 | ✅ | 告警工单 OPEN→ACKED→CLOSED，记录处置人与意见 |
| 告警自动返航 | ✅ | `autoAction=RTL` 真正下发 RETURN 指令，幂等、可跳过、失败不吞 |
| 指令下发与遥控 | ✅ | 八类指令，AES-256-GCM 加密下发，幂等 + 超时重传 + 回执闭环 + 全链路审计 |
| 指令状态机 | ✅ | 非法转换在服务端拦截，设备状态在回执成功后迁移 |
| 飞行日志哈希链 | ✅ | 全局单链，改/删/插都能检出并定位断点 |
| 历史轨迹回放 | ✅ | 按设备与时间范围取密文逐条解密，前端时间轴变速播放 |
| 飞手资质与四项匹配 | ✅ | 人/机/证/空域四项校验，执照过期、机型不符、未登记都拦 |
| 统计分析与大屏 | ✅ | ECharts 四图：告警分布、空域热度、7 天趋势、设备利用率 |
| 机载模拟器 | ✅ | 单进程 N 设备，独立密钥，1 Hz 上报 |
| 攻击测试用例 | ✅ | 6 条，`attack.bat` 一键跑，自动判定 PASS/FAIL |

## 四、还没做（留给后续迭代）

- MQTT 接入（遥测上报和指令下行都是 HTTP，网关职责等价；换 MQTT 只需替换 `TelemetryController` 与 `SimulatorRunner` 的收发两处）
- 设备侧双向认证（当前用 `X-Device-Id` 头声明身份，服务端核对指令归属，没有设备证书）
- 按部门/机队的数据隔离（当前只做了飞手按设备所有者过滤）
- 影像与附件加密存储、数据保留期归档

## 五、主要接口

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/api/auth/login` | 登录，返回 JWT |
| GET/POST | `/api/devices` | 设备台账 |
| GET | `/api/devices/by-phone?phone=` | 按手机号查（走 HMAC 盲索引） |
| GET | `/api/devices/{deviceId}/keys` | 设备密钥档案（版本 / 状态 / 备注） |
| POST | `/api/devices/{id}/rotate` | 密钥轮换 |
| GET | `/api/keys/{deviceId}` | 密钥现状（版本、状态、各版本密文条数、任务） |
| POST | `/api/keys/{deviceId}/rotate` | 轮换（与设备接口等价） |
| POST | `/api/keys/{deviceId}/revoke?version=&reason=` | 吊销指定版本 |
| POST | `/api/keys/{deviceId}/reencrypt?fromVersion=` | 历史数据重加密（后台任务） |
| GET | `/api/keys/{deviceId}/tasks` | 重加密任务列表 |
| GET/POST | `/api/airspaces` | 空域与电子围栏 |
| GET | `/api/airspaces/hit?lng=&lat=` | 点面判定，返回命中的空域（禁飞优先） |
| POST | `/api/telemetry/ingest` | 遥测上报（二进制密文） |
| GET/POST | `/api/plans` | 飞行计划列表 / 创建 |
| POST | `/api/plans/validate` | 预检，不落库，返回违规项与警告 |
| POST | `/api/plans/{id}/submit` | 提交（自动校验，不通过直接拒） |
| POST | `/api/plans/{id}/dept-approve` | 部门审核 |
| POST | `/api/plans/{id}/control-approve` | 管制放行 |
| POST | `/api/plans/{id}/reject` | 驳回 |
| GET | `/api/telemetry/history?deviceId=&minutes=` | 历史轨迹（密文解密后返回经纬度序列） |
| GET/POST | `/api/pilots` | 飞手与执照（新增需执照号，库内 NOT NULL） |
| GET | `/api/pilots/expiring?days=90` | 证照到期预警 |
| GET | `/api/pilots/expiring?days=` | 证照到期预警 |
| GET | `/api/stats/overview` | 统计总览（设备/架次/时长/告警/里程/空域热度） |
| GET | `/api/alerts` | 告警列表（可按状态/等级过滤） |
| GET | `/api/alerts/stats` | 告警按类型/等级聚合 |
| GET | `/api/alerts/rules` | 规则列表与阈值 |
| POST | `/api/alerts/{id}/ack` | 确认告警 |
| POST | `/api/alerts/{id}/close` | 处置归档 |
| POST | `/api/alerts/rules/{code}/toggle` | 启停规则（仅管理员） |
| POST | `/api/commands` | 下发遥控指令（仅调度/管理员） |
| GET | `/api/commands?deviceId=&status=` | 指令列表（飞手只看到自己名下设备） |
| GET | `/api/commands/{commandNo}` | 指令详情 + 审计轨迹 |
| GET | `/api/logs?deviceId=&eventType=` | 飞行日志查询 |
| GET | `/api/logs/verify` | 整链校验，返回第一处断点 |
| GET | `/api/audit` | 审计日志分页查询（类别/操作人/结果过滤） |
| GET | `/api/audit/summary` | 审计概览（总数、分类别、失败数） |
| GET | `/api/audit/export` | 导出 CSV（导出动作本身再记一条 EXPORT） |
| GET | `/api/metrics/summary` | 性能指标汇总（解密/加密/端到端分位） |
| GET | `/actuator/health` | 健康检查 |
| GET | `/actuator/metrics` | 全部 Micrometer 指标 |
| GET | `/api/commands/pending` | 设备拉取待执行指令（`X-Device-Id` 头） |
| POST | `/api/commands/{commandNo}/ack` | 设备回执（`X-Device-Id` 头） |

## 五之二、前端控制台

浏览器打开 `http://localhost:8080/`（Vue 3 单页应用，路由用 hash，如 `#/devices`）。

八个视图，左侧导航切换。员工看不到「审计中心」，入口直接隐藏，改 hash 也会被挡回大屏。

| 视图 | 内容 | 谁能操作 |
|---|---|---|
| 监控大屏 | 四张 KPI + 高德底图 + 空域多边形 + 实时点位 + 在飞设备 / 未处置告警 | 全部 |
| 飞行计划 | 新建（含预检）+ 列表 + 提交 / 审核 / 放行 / 驳回 | 新建全部；审批仅管理员 |
| 指令中心 | 下发表单 + 指令记录，点行看详情与审计轨迹，4 秒刷新 | 全部 |
| 告警中心 | 四类计数 + 告警卡片 + 规则启停开关 | 处置全部；规则仅管理员 |
| 设备管理 | 新增设备、搜索过滤、密钥档案弹窗、历史轨迹回放、密钥轮换 | 查看全部；新增与轮换仅管理员 |
| 飞手管理 | 飞手列表、执照到期分档、新增飞手 | 查看全部；新增仅管理员 |
| 审计中心 | 五类审计查询、CSV 导出、飞行日志链校验 | 仅管理员 |
| 统计分析 | 四张 ECharts 图 + 四个指标 | 全部 |

前后端接口已经对齐：界面上每个按钮都对应一个真实接口，没有「点了没反应」的占位。

实现要点：

- **Vue 3 + Vite 工程**。源码在 `web/`（`src/views` 八个视图、`src/components` 弹窗与外壳、`src/telemetry.js` 实时仓库），
  `npm run build` 的产物直接落到 `src/main/resources/static/`，由 Spring Boot 托管；Docker 镜像里有独立的 Node 构建阶段，
  不需要本机装 Node。开发时 `npm run dev` 会把 `/api`、`/ws`、`/actuator` 代理到 `127.0.0.1:8080`。
- **依赖本地化**。Leaflet 与 ECharts 走 npm 依赖打进产物，不走 CDN——外网 CDN 一挂，整页脚本阻塞，
  演示机上会直接白屏。这一点是实测踩出来的。
- **底图用高德**。OSM 与 CARTO 在部分网络下不可达（实测 000）。高德是 GCJ-02，
  后端存的是 WGS-84，所以 `web/src/utils/geo.js` 里有 `wgs2gcj()` 纠偏，否则点位会偏 300～600 米。
- **底图压暗**用 CSS 滤镜 `invert(1) hue-rotate(180deg)`，配合暗色 UI。滤镜后瓦片淡入动画可能不跑，
  所以加了 `.leaflet-tile{opacity:1!important}`。
- **界面主题与渲染节流**见「十八、界面主题与前端优化」。

## 六、性能指标怎么读

```bash
curl -H "Authorization: Bearer $TOKEN" http://localhost:8080/api/metrics/summary
```

三类核心指标（Micrometer 客户端分位，p50/p95/p99）：

| 指标 | 含义 | 埋点位置 |
|---|---|---|
| `uav.telemetry.decrypt` | 单条遥测解密耗时 | `TelemetryService.ingest` |
| `uav.command.encrypt` | 单条指令加密耗时 | `CommandService.issue` |
| `uav.telemetry.e2e` | 设备时间戳 → 服务端处理完成 | `TelemetryService.ingest` 末尾 |

解密失败也计时——只统计成功路径会让指标偏乐观。

接口响应时间走 Actuator 自带的 `http.server.requests`，`/actuator/metrics/http.server.requests` 能看次数、总耗时与最大值。

**分位数的窗口语义**：`count` / `meanMs` / `totalMs` 是累计值，`maxMs` 与 p50/p95/p99 走 Micrometer 的环形缓冲，
默认约两分钟没有新样本就过期归零。指令下发是低频动作，窗口过期后 `commandEncrypt` 的分位数会是 0——
这不是「加密不耗时」。汇总里带 `windowEmpty` 标记，窗口里没样本时为 `true`，前端据此显示「待采样」而不是 `0.00 ms`。
`/actuator/**` 除 health 外仅 ADMIN 可访问。

## 六之二、防重放后端怎么切

```bash
# 默认：单机内存，无需外部依赖
java -jar target/uav-control-0.1.0.jar

# 多实例：Redis 共享窗口
REPLAY_BACKEND=redis REDIS_HOST=127.0.0.1 REDIS_PORT=6379   java -jar target/uav-control-0.1.0.jar
```

两套实现同一个接口（`ReplayStore`），业务代码不感知：

| 后端 | 适用 | 重启后 |
|---|---|---|
| `memory` | 单实例、演示 | 窗口清空 |
| `redis` | 多实例 | 窗口保留 |

Redis 里就两个键，都是 SET/GET 级别，不需要 Lua：

```
uav:replay:{deviceId}:{seq}   SET NX PX 30000   去重，TTL 与时间窗对齐
uav:replay:max:{deviceId}     该设备见过的最大序号，用于窗口下界判断
```

当前后端可在 `/api/metrics/summary` 的 `replayBackend` 字段看到。

**已知取舍**：窗口下界的「读-比较-写」不是原子的，同一设备两个并发报文可能同时通过下界检查。
但精确重放仍被 SETNX 挡住（同一 seq 只能成功一次），最坏只是多放过一条"旧但没重复"的报文，
不会导致重放被接受。要严格原子需要 Lua 或事务，这里按演示与单写者场景取舍。

## 七、五类角色与指令状态机

| 角色 | 账号 | 定位 | 能做什么 |
|---|---|---|---|
| ADMIN 系统管理员 | admin/admin123 | 系统所有人 | 全部权限，额外独占密钥生命周期与运行指标 |
| DISPATCHER 调度员 | dispatcher/dispatcher123 | 管制与运行调度 | 计划审核/放行/驳回、告警规则启停、指令下发、告警处置 |
| PILOT 飞手 | pilot/pilot123 | 一线执行 | 新建与提交计划、下发指令、告警处置、遥测回放 |
| DEVICE_ADMIN 设备管理员 | deviceadmin/deviceadmin123 | 台账维护 | 设备新增与密钥轮换、飞手建档、空域维护，不碰飞行活动 |
| AUDITOR 审计员 | auditor/auditor123 | 独立监督 | 只读；审计查询与导出、日志链校验，不可写 |

权限矩阵：

| 能力 | ADMIN | DISPATCHER | PILOT | DEVICE_ADMIN | AUDITOR |
|---|---|---|---|---|---|
| 密钥生命周期、运行指标 | ✅ | ❌ | ❌ | ❌ | ❌ |
| 设备台账、飞手建档、空域维护 | ✅ | ❌ | ❌ | ✅ | ❌ |
| 计划审核 / 放行 / 驳回 | ✅ | ✅ | ❌ | ❌ | ❌ |
| 告警规则启停 | ✅ | ✅ | ❌ | ❌ | ❌ |
| 计划新建与提交 | ✅ | ✅ | ✅ | ❌ | ❌ |
| 指令下发、告警处置 | ✅ | ✅ | ✅ | ❌ | ❌ |
| 审计查询与导出、日志链校验 | ✅ | ❌ | ❌ | ❌ | ✅ |

分档依据是职责分离：设备管理员管台账，调度员管放行与策略，飞手管执行，审计员只读且能看到全部留痕，
系统管理员握着密钥与运行指标——这两样出事是全局性的，不往下放。
审计员不可写：审计日志本身要能作为证据，写权限只会削弱它的可信度。

权限规则集中在 `SecurityConfig` 一处，方法上不再挂 `@PreAuthorize`，避免同一件事两处各写一遍。
老库里的历史角色（MANAGER / USER / OPERATOR）启动时按职责自动映射：MANAGER→DISPATCHER，USER/OPERATOR→PILOT，账号与口令都保留。

八类指令及其允许的前置设备状态（`CommandType`）：

| 指令 | 允许的前置状态 | 执行成功后的状态 |
|---|---|---|
| TAKEOFF 起飞 | IN_STORE / READY | FLYING |
| HOVER 悬停 | FLYING | 不变 |
| ROUTE_UPLOAD 航线上传 | IN_STORE / READY | 不变 |
| RETURN 返航 | FLYING | 不变 |
| LAND 降落 | FLYING | READY |
| LOCK 锁定 | IN_STORE / READY / FLYING | LOCKED |
| UNLOCK 解锁 | LOCKED | IN_STORE |
| PARAM_SET 参数下发 | IN_STORE / READY / FLYING | 不变 |

指令生命周期：`SENT → ACKED`（执行成功）或 `SENT → FAILED`（设备报错）；
15 秒无回执触发重传，重传 3 次仍无回执判 `TIMEOUT`。
同一个 `idemKey` 重复提交只下发一条。
指令明文不落库，`flight_command.cipher` 存的是与遥测同一格式的密文报文，
AAD 绑定 `deviceId + seq + ts`，改一个字节设备侧就解不开。

## 八、审计日志中心

五类留痕，统一落在 `audit_log`：

| 类别 | 记录内容 | 写入方式 |
|---|---|---|
| `LOGIN` | 登录成功/失败、用户不存在、口令错误 | AuthController 显式记录 |
| `OPERATION` | 设备新增、计划提交/审核/放行/驳回、告警确认归档、密钥轮换/吊销/重加密 | `@Audited` 注解 + AOP 自动记录 |
| `COMMAND` | 指令下发成功与被拒原因 | CommandController 显式记录（要带指令号） |
| `DECRYPT` | 历史轨迹解密授权（回溯时长、解密条数） | TelemetryController 显式记录 |
| `EXPORT` | 审计数据导出（导出行数） | AuditController 导出时自记 |

**不记请求体**。业务对象里有身份证号、手机号，原样落进审计日志等于换个地方泄露。
只记「谁、对什么、做了什么、成没成、耗时、来源 IP」。

AOP 取目标的方式：先看第一个字符串参数，再看对象上的 `getDeviceId/getPlanNo/getCommandNo/getId`，
都没有才退回方法签名——所以「设备新增」记的是 `UAV-9202` 而不是 `DeviceController.create`。

导出 CSV 带 UTF-8 BOM，Excel 直接打开不乱码，上限 5000 行。

## 九、飞行日志哈希链

全局单链，`seq` 从 1 连续递增，链首 `prev_hash` 是 64 个 0。

```
curr_hash = SHA-256( seq | ts | deviceId | eventType | content | prevHash )
```

参与计算的字段与落库字段一一对应，校验时原样重算即可。三类事件自动入链：
告警触发（`ALERT`）、计划放行（`PLAN_RELEASE`）、指令回执（`COMMAND`）。

`GET /api/logs/verify` 从头重算，三种破坏各有对应提示：

| 破坏方式 | 检出结果 |
|---|---|
| 改一条内容 | 第 N 条「本条内容与哈希不匹配（记录被篡改）」 |
| 删中间一条 | 第 N+1 条「序号不连续：期望 N，实际 N+1」 |
| 替换整条 | 第 N+1 条「prev_hash 与上一条的 curr_hash 不一致」 |

写入用进程内锁串行化，保证 seq 严格连续。集群部署要换成数据库行锁或分布式锁，这一点写在已知取舍里。

## 十、飞行计划校验规则

提交时自动执行，有 violation 就拒绝提交，warning 只记录不拦。

| 规则 | 级别 |
|---|---|
| 结束时间必须晚于开始时间 | violation |
| 申报高度 > 120m（适飞空域真高限制） | violation |
| 航线采样点落入禁飞区 | violation |
| 穿越限飞区且高度超过该区限高 | violation |
| 飞行时段不在限飞区允许时段内（HHmm） | violation |
| 飞手未登记 / 状态异常 | violation |
| 执照已过期 | violation |
| 申报执照号与登记不一致 | violation |
| 执照等级不允许驾驶该机型 | violation |
| 设备未登记或已停用 | violation |
| 同一设备在重叠时段已有在途计划 | violation |
| 不同设备航线包围盒相交且时间重叠 | violation（提示冲突对象） |
| 采样点不在任何已登记空域内 | warning |

航线不是只查航点，而是每段插值 12 个采样点，防止两点之间横穿禁飞区被漏判。

## 十一、告警规则

| 编码 | 名称 | 等级 | 判定 | 自动动作 |
|---|---|---|---|---|
| R_GEOFENCE | 闯入禁飞区 | CRITICAL | 当前位置落入 FORBIDDEN 多边形 | 触发返航策略 |
| R_HIGH_ALT | 超高飞行 | MAJOR | 高度 > 120m | — |
| R_OVER_SPEED | 超速飞行 | MINOR | 速度 > 15m/s | — |
| R_LOW_BATTERY | 低电量 | MAJOR/CRITICAL | 电量 < 20% / < 10% | 低于 10% 触发返航 |
| R_LOST_LINK | 设备失联 | MAJOR | 30 秒未收到遥测 | — |
| R_ATTITUDE | 姿态异常 | MINOR | \|俯仰\| 或 \|横滚\| > 35° | — |
| R_CRYPTO | 链路与密钥异常 | CRITICAL | 解密失败 / 重放 / 报文格式错 | — |

阈值存在 `alert_rule` 表，改完即时生效；同一设备同一规则 60 秒内只报一次，避免刷屏。
失联不依赖报文，由 `@Scheduled` 每 10 秒巡检一次。

模拟器加 `--sim.chaos=true` 可批量制造异常数据（超高、超速、低电量、姿态异常、闯入禁飞区），用于演示告警链路。

### 自动返航

规则里 `autoAction=RTL` 的两条（闯入禁飞区、低电量 <10%）触发时会真的下发指令：

```
[AUTO-RTL] UAV-0001 alert AL20261123162029638 -> command CMD20261123162029-5931
[AUTO-RTL] UAV-0002 未在飞行状态，跳过：当前状态 LOCKED 不允许执行「返航」
```

告警记录的 `auto_action` 会变成四种之一：

| 值 | 含义 |
|---|---|
| `RTL_SENT` | 已下发返航指令 |
| `RTL_SKIPPED` | 设备不在飞行状态，状态机拒绝，属正常情况 |
| `RTL_FAILED` | 下发异常，需人工处置 |
| `RTL_DISABLED` | 配置关闭了自动返航 |

幂等键是 `auto-rtl-{alertNo}`，同一条告警只会下发一次。
指令号可通过 `flight_command.idem_key` 反查。

关闭自动返航：`--uav.alert.auto-return=false`。

## 十二、报文格式

```
seq(8B) | ts(8B) | nonce(12B) | ciphertext+tag
AAD = deviceId || seq || ts
```

密文里的明文是遥测 JSON：

```json
{"lat":30.7501,"lng":103.9300,"alt":120.0,"spd":8.2,"hdg":275.1,"batt":78.5,"sats":14}
```

## 十三、密钥体系

```
根密钥(root-key)
  └─ HKDF(salt=deviceId, info="uav-master-v{version}")  → 设备主密钥
       └─ HKDF(salt=deviceId, info="uav-session-v1")    → 会话密钥（链路加密）
  └─ HKDF(salt="uav-field", info="aes-gcm-field")       → 字段加密数据密钥

盲索引密钥(hmac-key) 独立于上面所有密钥
```

轮换时 `version+1`，设备主密钥与会话密钥随之变化；历史报文头里带 `X-Key-Version`，按版本号取对应密钥解密，实现双密钥过渡。

### 密钥状态机

| 状态 | 能加密 | 能解密 | 说明 |
|---|---|---|---|
| `ACTIVE` | ✅ | ✅ | 当前在用 |
| `RETIRING` | ❌ | ✅ | 轮换后的过渡期，只读不写 |
| `REVOKED` | ❌ | ❌ | 已吊销，必须先重加密 |

吊销当前在用版本会被拒绝（4005）：必须先轮换，否则设备立刻断链，而历史数据还没迁完，等于自断后路。

吊销后 `GET /api/telemetry/history` 会返回 4015，提示先执行重加密：

```
存在已吊销版本 v1 的 203 条密文，请先执行重加密再回放
```

重加密是后台分批任务，每批 200 条，`seq` 与 `ts` 保持不变（AAD 不变），只换 Nonce 和密文，
所以设备侧和回放侧都无感。进度记在 `key_task`：

```
KT20261123160407-UAV-0001  DONE  203/203  迁移完成，共 203 条
```

未登记的密钥版本一律拒绝（4014）。这一条是收紧过的：早先「未登记就放行」会让设备随便报个版本号绕过吊销。

## 十四、演示字段加密

`UavDevice` 的 `ownerIdCard` / `ownerPhone` 标了 `@EncryptedField`：

- 写库时自动加密成 `enc:v1:base64(nonce||ct||tag)`，同时算出 HMAC 盲索引写进 `*_idx` 列
- 查库时自动解密回明文
- 直接看数据库，这两列是密文；按手机号查询走 `owner_phone_idx`，不碰明文

验证：

```sql
select device_id, owner_phone, owner_phone_idx from uav_device limit 3;
```

## 十五、实测数据（2026-11-19，本机）

细粒度耗时（2026-11-23 补埋点，100 台 × 1Hz × 30 秒，入库 2744 条，同机）：

| 指标 | mean | p95 | p99 | max | 阈值 |
|---|---|---|---|---|---|
| 单条报文解密 | 0.078 ms | 0.155 | 0.376 | 1.667 | ≤ 20 ms |
| 单条指令加密 | 0.150 ms | 0.406 | 1.110 | 1.071 | ≤ 20 ms |
| 端到端时延 | 6.99 ms | 12.44 | 19.94 | 303.0 | ≤ 1 s |

接口层 3747 次请求，总耗时 19.51 s，均值约 5.2 ms，最大 381 ms。
同机测量把模拟器的 CPU 争用算进了时延，可用于论证"远低于阈值"，不能当生产容量规划依据。


环境：单机（i5 级别笔记本），服务端与模拟器同机运行，H2 文件库，未调优。

并发压测（每档 30 秒，报文时间跨度实测）：

| 模拟设备数 | 理论速率 | 实际入库 | 实际速率 | 说明 |
|---|---|---|---|---|
| 100 | 100 msg/s | 3100 条 | **103.2 msg/s** | 完全跟上 |
| 200 | 200 msg/s | 6200 条 | **206.3 msg/s** | 完全跟上 |
| 500 | 500 msg/s | 8231 条 | **293.1 msg/s** | 模拟器侧饱和，服务端未打满 |

500 台那档的瓶颈在模拟器：发送线程池按 `min(8, n/12)` 起，8 个线程做阻塞式 HTTP，单线程约 55 req/s，理论上限 440，实测 293。服务端 CPU 和数据库都不是瓶颈。

| 项目 | 结果 |
|---|---|
| 服务端异常 | 0 |
| 单元测试与接口测试 | 135 个全部通过（含 NIST GCM、RFC 5869 标准向量） |
| 关键模块覆盖率 | 指令 78.8% / 分支 63.9%（JaCoCo） |
| 攻击用例 | 6/6 全部拦截 |

各用例的实际返回：

| 用例 | 返回码 | 提示 |
|---|---|---|
| 正常报文 | 0 | 接收成功 |
| 重放同一报文 | 4013 | 重放报文：序列号 xxx 已处理过 |
| 密文篡改 1 字节 | 4010 | 认证标签校验失败 |
| AAD 与报文头不一致 | 4010 | 认证标签校验失败 |
| 密钥版本错配 | 4010 | 认证标签校验失败 |
| 设备身份与密钥不符 | 4010 | 认证标签校验失败 |

> 注意：服务端和模拟器同机，CPU 互相抢占，这个数字只反映"功能跑得通"，不能当性能基准写进论文。正式测性能要把模拟器放到另一台机器，并加上 JVM 预热与多轮取中位数。

## 十五之二、JMeter 200 QPS 基准（`perf/`）

报告验收线要求「核心接口在 200 QPS 下平均响应低于 500 毫秒」。测试计划随仓库交付，可复跑：

```bash
# 被测服务已启动；JMeter 5.6 在 PATH 里
bash perf/run.sh                                        # 默认压 127.0.0.1:8080，120 秒
HOST=127.0.0.1 PORT=18081 DURATION=300 bash perf/run.sh # 换端口、拉长时长
```

| 文件 | 作用 |
|---|---|
| `perf/uav-control.jmx` | 测试计划：登录取 token → 50 线程恒定吞吐 200 QPS 打 7 个核心读接口；另带「100 台 1 Hz 加密上报」线程组，用 Groovy 预处理脚本按设备侧真实格式现场加密 |
| `perf/run.sh` | 非 GUI 执行，产出 `perf/result.jtl` 与 `perf/report/index.html` |

环境变量：`HOST` `PORT` `DURATION` `KEYSTORE_PATH` `KEYSTORE_PASSWORD` `OUT` `REPORT`。
设备侧线程组要读 JCEKS 派生会话密钥，所以 KeyStore 路径与口令必须和被测服务一致。

2026-12-10 实测（100 台 1 Hz 模拟器同时在跑，120 秒，23968 次请求，错误 0）：
核心接口平均响应 **2.03 ms**、P95 6 ms、P99 10 ms、最大 153 ms，远低于 500 ms 验收线。
明细见 `docs/03-测试报告.md` §4.3。

> 设备侧线程组的时间戳在限速等待之前打点，测出来的端到端时延会虚高约 1 秒；
> 端到端时延一律以内置模拟器上报的指标为准（见「六、性能指标怎么读」）。

## 十五之三、浏览器兼容性与长稳观测（`scripts/`）

| 脚本 | 用途 | 用法 |
|---|---|---|
| `scripts/browser-compat.py` | Chromium / Firefox / WebKit 三引擎逐视图跑控制台，记录控制台报错、失败请求、渲染与路由守卫 | `BASE=http://127.0.0.1:8080 python3 scripts/browser-compat.py` |
| `scripts/soak.py` | 定时采样堆、GC、CPU、请求量与端到端时延，输出 CSV，用于长稳观测 | `BASE=http://127.0.0.1:8080 MINUTES=60 INTERVAL=60 python3 scripts/soak.py` |

两个脚本都依赖 `playwright`（`pip install playwright && playwright install`）与一个已启动的服务；
`soak.py` 只读 Actuator 与 `/api/metrics/summary`，不改状态。产物落在 `target/` 下，不入库。

## 十六、已知取舍

- 根密钥、HMAC 密钥、字段密钥与每台设备的主密钥都落在 Java KeyStore（`data/uav-keystore.jceks`）里；
  `application.yml` 中的根密钥只在首次建库时写入条目，之后改配置不影响已落库的密钥。生产环境应通过
  `UAV_KEYSTORE_PASSWORD` 注入口令，或整体换成 KMS。
- 防重放默认走内存后端；多实例部署把 `uav.replay.backend` 设为 `redis` 即可共享窗口。
- 遥测落库存的是完整密文（`raw_cipher`），明文不落库。
- `telemetry_log` 用 `(device_id, ts)` 做自然主键，不用自增 id：H2 在 AUTO_SERVER 多进程下自增序列会撞号（实测约 0.2% 写入失败），换自然键顺带多了一层去重。
- 模拟器起始序号取当前秒级时间戳，避免重启后计数器归零被防重放窗口误判。真实设备应持久化计数器。
- 防重放默认是内存后端，**服务重启即清空**；多实例部署必须切到 Redis 后端（`REPLAY_BACKEND=redis`）。
- 模拟器和服务器在同一台机器上跑，压测数据会互相干扰；正式测性能要分两台。

## 十七、过程文档

| 文档 | 路径 | 内容 |
|---|---|---|
| 需求规格说明书 | `docs/01-需求规格说明书.md` | 12 个模块的功能需求、非功能指标、合规需求、追踪矩阵 |
| 概要设计说明书 | `docs/02-概要设计说明书.md` | 架构、包结构、数据设计、密码方案、关键流程、设计取舍 |
| 测试报告 | `docs/03-测试报告.md` | 135 项单元与接口测试、覆盖率、100 项功能测试、4 档压测（含 JMeter 200 QPS）、8 条安全用例、缺陷记录 |
| 部署使用手册 | `docs/04-部署使用手册.md` | 三种部署方式、配置说明、演示流程、常见问题、安全注意事项 |

## 十八、界面主题与前端优化

这一轮不改协议、不改接口，只做两件事：把界面做成"像个无人机管控平台"，把高频遥测的前端渲染压到报告难点五要求的水位。

### 1. 主题：低空航行（aerospace）

- 配色令牌集中在 `app.css` 的 `:root`：`--acc #4d9dff`（航行蓝）、`--acc-2 #22d3ee`（遥测青）、
  告警三色 `#ff6b76 / #f5b64c / #34d399`，与地图围栏、KPI、ECharts 用同一套语义色，不再各模块各配一套。
- 背景三层叠加：径向渐变打底 + 网格地面 + 暗角；登录页再加三束极光带、一条扫描线和一架半透明四旋翼线稿（`.sky-decor`）。
- **所有图形都是内联 SVG / CSS，零图片、零 CDN**。导航图标走 `<symbol>` 精灵（`#i-drone`、`#i-radar`、`#i-audit` …），
  登录页工程图是一台手绘四旋翼：轴距 640 mm、桨叶 Ø240 mm、云台相机，四个桨盘用 `transform-box: fill-box` 做正反双向旋转。
- 与无人机模型的对应关系是一条线贯到底：登录工程图（M30T 构型）→ 地图点位（同构型 32×32 俯视字形，按 `hdg` 实时旋转）
  → 侧栏 logo → 跳转页占位图。页面标题也改成「低空智航 · 无人机管控平台」，并随视图切换。

### 2. 点位渲染：200 ms 时间片（对齐难点五）

WebSocket 回调只做缓冲，落图交给一个 200 ms 的定时器：

```js
tele.pending.set(it.deviceId, it);     // onmessage 只写 Map，不碰 DOM
setInterval(flush, 200);               // 时间片聚合刷新（web/src/telemetry.js）
```

- 已存在的点位只 `setLatLng` + 改 `style.transform`，不重建 marker、不换 `innerHTML`，避免 Leaflet 反复建 DOM。
- 点位是 `L.divIcon` 四旋翼图标：航向旋转 + 飞行 / 待机 / 低电量三态配色 + 脉冲光环，外加最多 12 点的虚线尾迹。
- tooltip 必须先 `bindTooltip("")` 再 `setTooltipContent()`：Leaflet 的 `setTooltipContent` 对未绑定的 tooltip 是空操作（实测踩到）。

### 3. 大屏 HUD

- `LIVE AIRSPACE` 显示地图中心经纬度（`map.on("move")`）。
- `ENCRYPTED LINK` 读 `/api/metrics/summary`，把报告验收线直接画成进度条：遥测解密 P95 / 指令加密 P95 预算 20 ms、端到端预算 1 s，
  超预算顶格，没有数据显示"待采样"。
- 顶栏「报文 N | x /s」由 5 秒滑动窗口算速率，对应 100 台 @ 1 Hz 的目标；KPI 卡副标题写明"200ms 聚合刷新"。

### 4. 顺带修掉的两个问题

- 导航权限原来是 `a.remove()`，切角色重新登录后「审计中心」会永久消失；现在按角色过滤导航项，
  路由守卫再兜一层，直接改 hash 也会被挡回大屏。
- 运行指标接口（`/api/metrics/summary`）只有系统管理员可读，侧栏与大屏 HUD 改成按角色决定要不要打这个接口，
  免得其余角色常年挂一个 403。

响应式断点 1280 / 1180 / 1040 / 900 / 560，并尊重 `prefers-reduced-motion`（关掉桨盘、扫描线、脉冲光环动画）。

文档内容取自实际代码与实测数据，未实现的功能在文档中明确标注为 ⬜，未做追认。
