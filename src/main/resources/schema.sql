create table if not exists sys_user (
  id          bigint auto_increment primary key,
  username    varchar(50)  not null,
  password    varchar(100) not null,
  role        varchar(20)  not null,
  real_name   varchar(50),
  created_at  timestamp default current_timestamp
);
create unique index if not exists uk_user_name on sys_user(username);

create table if not exists uav_device (
  id               bigint auto_increment primary key,
  device_id        varchar(32)  not null,
  model            varchar(50),
  category         varchar(16),
  owner_name       varchar(50),
  owner_id_card    varchar(512),
  owner_id_card_idx varchar(64),
  owner_phone      varchar(256),
  owner_phone_idx  varchar(64),
  status           varchar(16) default 'IN_STORE',
  created_at       timestamp default current_timestamp
);
create unique index if not exists uk_device_id on uav_device(device_id);
create index if not exists idx_id_card on uav_device(owner_id_card_idx);
create index if not exists idx_phone   on uav_device(owner_phone_idx);

create table if not exists key_registry (
  id           bigint auto_increment primary key,
  device_id    varchar(32) not null,
  key_version  int         not null,
  status       varchar(16) not null,
  remark       varchar(128),
  created_at   timestamp default current_timestamp
);
create unique index if not exists uk_dev_ver on key_registry(device_id, key_version);

-- 遥测表用 (device_id, ts) 做自然主键：高频并发写入下不依赖自增序列，
-- 同时天然提供一层去重（同一设备同一毫秒只允许一条）。
create table if not exists telemetry_log (
  device_id   varchar(32)   not null,
  seq         bigint        not null,
  ts          bigint        not null,
  key_version int           not null,
  raw_cipher  varchar(2048) not null,
  created_at  timestamp default current_timestamp,
  primary key (device_id, ts)
);

-- ===== 空域与电子围栏 =====
create table if not exists airspace_zone (
  id          bigint auto_increment primary key,
  zone_code   varchar(32)  not null,
  name        varchar(64)  not null,
  zone_type   varchar(16)  not null,   -- FORBIDDEN 禁飞 / RESTRICTED 限飞 / ALLOWED 适飞
  geojson     varchar(8000) not null,  -- GeoJSON Polygon
  max_alt     double,                  -- 该区域允许的最大真高（米），null 表示不限制
  speed_limit double,
  time_start  int,                     -- 每日允许时段，HHmm，null 表示全天
  time_end    int,
  version     int default 1,
  status      varchar(16) default 'ACTIVE',
  created_at  timestamp default current_timestamp
);
create unique index if not exists uk_zone_code on airspace_zone(zone_code);

-- ===== 飞行计划 =====
create table if not exists flight_plan (
  id            bigint auto_increment primary key,
  plan_no       varchar(32)  not null,
  device_id     varchar(32)  not null,
  pilot_name    varchar(50)  not null,
  pilot_license varchar(50),
  takeoff_lat   double,
  takeoff_lng   double,
  route_geojson varchar(8000),        -- GeoJSON LineString 航线
  start_time    bigint       not null,
  end_time      bigint       not null,
  max_alt       double       not null,
  task_type     varchar(32),
  payload       varchar(128),
  status        varchar(16)  not null, -- DRAFT/SUBMITTED/DEPT_APPROVED/RELEASED/REJECTED/CANCELLED
  check_report  varchar(8000),
  created_by    varchar(50),
  created_at    timestamp default current_timestamp,
  updated_at    timestamp default current_timestamp
);
create unique index if not exists uk_plan_no on flight_plan(plan_no);
create index if not exists idx_plan_device on flight_plan(device_id, start_time);

-- ===== 审批记录 =====
create table if not exists flight_plan_approval (
  id         bigint auto_increment primary key,
  plan_id    bigint      not null,
  step       varchar(16) not null,  -- SUBMIT / DEPT / CONTROL
  action     varchar(16) not null,  -- APPROVE / REJECT
  operator   varchar(50),
  comment    varchar(500),
  created_at timestamp default current_timestamp
);
create index if not exists idx_appr_plan on flight_plan_approval(plan_id);

-- ===== 告警规则 =====
create table if not exists alert_rule (
  id          bigint auto_increment primary key,
  rule_code   varchar(32) not null,
  name        varchar(64) not null,
  alert_type  varchar(32) not null,
  level       varchar(16) not null,
  threshold   double,
  enabled     int default 1,
  auto_action varchar(32),
  created_at  timestamp default current_timestamp
);
create unique index if not exists uk_rule_code on alert_rule(rule_code);

-- ===== 告警规则版本 =====
-- 法规条款拆成「适用对象、判定条件、处置动作」三段存表，每次调整只新增版本。
-- 旧版本保留生效区间，便于追溯某条告警当时按哪一版规则判的。
create table if not exists alert_rule_version (
  id             bigint auto_increment primary key,
  rule_code      varchar(32)  not null,
  rule_version   int          not null,
  apply_to       varchar(64)  not null default 'ALL',  -- ALL 或逗号分隔的 key=value
  condition_expr varchar(500) not null,                -- 条件 => 级别:动作; 条件2 => 级别2:动作2
  enabled        int default 1,
  effective_from timestamp    not null,
  effective_to   timestamp,
  remark         varchar(300),
  created_at     timestamp default current_timestamp
);
create unique index if not exists uk_rule_ver on alert_rule_version(rule_code, rule_version);

-- ===== 告警工单 =====
create table if not exists alert_record (
  id             bigint auto_increment primary key,
  alert_no       varchar(40) not null,
  device_id      varchar(32) not null,
  rule_code      varchar(32) not null,
  alert_type     varchar(32) not null,
  level          varchar(16) not null,
  message        varchar(500),
  lat            double,
  lng            double,
  alt            double,
  status         varchar(16) not null,   -- OPEN / ACKED / CLOSED
  auto_action    varchar(32),
  handler        varchar(50),
  handle_comment varchar(500),
  triggered_at   timestamp default current_timestamp,
  handled_at     timestamp
);
create index if not exists idx_alert_status on alert_record(status, triggered_at);
create index if not exists idx_alert_dev on alert_record(device_id, triggered_at);

-- ===== 飞手与资质 =====
create table if not exists pilot (
  id            bigint auto_increment primary key,
  name          varchar(50) not null,
  license_no    varchar(50) not null,
  license_level varchar(20),
  expire_date   date,
  allowed_models varchar(200),   -- 允许驾驶的机型，逗号分隔
  phone         varchar(64),
  status        varchar(16) default 'ACTIVE',
  created_at    timestamp default current_timestamp
);
create unique index if not exists uk_pilot_name on pilot(name);

-- ===== 指令下发与遥控 =====
-- 指令明文不落库：payload 用会话密钥做 AES-256-GCM 加密后，
-- 与遥测同一套报文格式（seq|ts|nonce|ct）整包存入 cipher，平台侧只转发密文。
create table if not exists flight_command (
  id           bigint auto_increment primary key,
  command_no   varchar(40)   not null,
  device_id    varchar(32)   not null,
  command_type varchar(20)   not null,
  seq          bigint        not null,
  ts           bigint        not null,
  key_version  int           not null,
  cipher       varchar(4000) not null,
  status       varchar(16)   not null,   -- SENT / ACKED / FAILED / TIMEOUT
  issued_by    varchar(50),
  issued_at    timestamp,
  sent_at      timestamp,
  ack_at       timestamp,
  ack_code     int,
  ack_msg      varchar(200),
  retry_count  int default 0,
  idem_key     varchar(64)               -- 幂等键，重复提交同一键不会再下发一次
);
create unique index if not exists uk_cmd_no on flight_command(command_no);
create unique index if not exists uk_cmd_idem on flight_command(idem_key);
create index if not exists idx_cmd_dev on flight_command(device_id, id);

create table if not exists command_audit (
  id         bigint auto_increment primary key,
  command_no varchar(40),
  device_id  varchar(32),
  action     varchar(16) not null,   -- ISSUE / ACK / RETRY / TIMEOUT / REJECT
  operator   varchar(50),
  detail     varchar(500),
  created_at timestamp default current_timestamp
);
create index if not exists idx_cmd_audit_no on command_audit(command_no);

-- ===== 飞行日志哈希链 =====
-- 全局单链：每条日志的 curr_hash = SHA256(seq|ts|deviceId|eventType|content|prevHash)。
-- 任何一条被改、被删、被插，都会让后续 prev_hash 对不上，校验接口能定位到断点。
create table if not exists flight_log (
  id         bigint auto_increment primary key,
  log_no     varchar(40)   not null,
  seq        bigint        not null,
  ts         bigint        not null,
  device_id  varchar(32),
  event_type varchar(24)   not null,
  content    varchar(2000) not null,
  prev_hash  varchar(64)   not null,
  curr_hash  varchar(64)   not null,
  created_at timestamp default current_timestamp
);
create unique index if not exists uk_fl_seq on flight_log(seq);
create unique index if not exists uk_fl_no on flight_log(log_no);
create index if not exists idx_fl_dev on flight_log(device_id, id);

-- ===== 密钥生命周期任务 =====
-- 吊销后的历史数据要用新密钥重加密，重加密是后台分批任务，进度记在这张表。
create table if not exists key_task (
  id           bigint auto_increment primary key,
  task_no      varchar(40) not null,
  device_id    varchar(32) not null,
  from_version int         not null,
  to_version   int         not null,
  total        bigint      default 0,
  done         bigint      default 0,
  status       varchar(16) not null,   -- RUNNING / DONE / FAILED
  message      varchar(300),
  started_at   timestamp,
  finished_at  timestamp
);
create unique index if not exists uk_kt_no on key_task(task_no);
create index if not exists idx_kt_dev on key_task(device_id, id);

-- ===== 统一审计日志 =====
-- 五类：LOGIN 登录 / OPERATION 业务操作 / COMMAND 指令 / DECRYPT 解密授权 / EXPORT 数据导出
create table if not exists audit_log (
  id         bigint auto_increment primary key,
  log_no     varchar(40)  not null,
  category   varchar(16)  not null,
  action     varchar(64)  not null,
  operator   varchar(50),
  target     varchar(120),
  detail     varchar(500),
  ip         varchar(64),
  result     varchar(16)  not null,
  cost_ms    bigint,
  created_at timestamp default current_timestamp
);
create index if not exists idx_audit_cat on audit_log(category, id);
create index if not exists idx_audit_op on audit_log(operator, id);
create index if not exists idx_audit_time on audit_log(created_at);
