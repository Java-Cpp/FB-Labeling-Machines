-- ============================================================================
-- FB Labeling Machines · 服务端 MySQL 库（V1）
-- 目标：与 Android 端 SQLite（header_registry.db，DB_VERSION 8）字段一一对应，
--       在其基础上增加「多端同步」所需字段，作为服务端可信存档与汇总库。
-- 环境：MySQL 8.0+ / InnoDB / utf8mb4
--
-- 【四条全局约定，务必先读】
-- 1) 主键沿用 App 端的 UUID 文本主键（如 device_id CHAR(36)），不另造自增主键。
--    好处：App 离线生成的 ID 直接可用，同步幂等，后端无需 ID 映射表。
--    设备量在万级以内，随机主键的页分裂代价可忽略。
-- 2) 时间一律 BIGINT 毫秒时间戳（与 App 完全一致），字段名 created_at / updated_at / at。
--    需要人类可读时用 FROM_UNIXTIME(ms/1000)。不要混用 DATETIME，否则时区必出问题。
-- 3) 每张业务表带同步四件套：
--    rev            版本号，客户端上报时做乐观锁（服务端 rev = 客户端 rev - 1 才接受）
--    deleted        软删除标记，0 正常 / 1 已删（永不物理删除，否则同步无法传播删除）
--    origin_client  该行最初由哪台设备产生（app_client.client_id）
--    updated_at     最后变更毫秒，增量拉取用
-- 4) 所有业务规则（验收要视频+照片、交接要五部件 5/5）仍在 App 端执行，
--    服务端只做「可信存档 + 汇总 + 报表」，不在库里加触发器做业务校验。
-- ============================================================================

CREATE DATABASE IF NOT EXISTS fb_header
  DEFAULT CHARACTER SET utf8mb4
  COLLATE utf8mb4_0900_ai_ci;

USE fb_header;

SET NAMES utf8mb4;
SET FOREIGN_KEY_CHECKS = 0;

-- ============================================================================
-- 第 0 组 · 元信息与同步基础设施（服务端独有）
-- ============================================================================

-- 库版本与全局开关。后端启动时读 schema_version，低于代码期望值则拒绝启动。
CREATE TABLE IF NOT EXISTS app_meta (
  k VARCHAR(64) NOT NULL COMMENT '键',
  v VARCHAR(512) NOT NULL COMMENT '值',
  updated_at BIGINT NOT NULL COMMENT '毫秒时间戳',
  PRIMARY KEY (k)
) ENGINE=InnoDB COMMENT='库元信息：schema_version / 业务开关';

-- 已注册的 PDA 客户端。一台设备一行，用于同步游标与冲突溯源。
CREATE TABLE IF NOT EXISTS app_client (
  client_id CHAR(36) NOT NULL COMMENT '客户端ID（App 首次启动生成，存 SharedPreferences）',
  device_model VARCHAR(64) DEFAULT NULL COMMENT '机型，如 iData 95W',
  android_version VARCHAR(32) DEFAULT NULL COMMENT '系统版本，如 7.1.2',
  app_version VARCHAR(32) DEFAULT NULL COMMENT 'App versionName',
  app_version_code INT DEFAULT NULL COMMENT 'App versionCode',
  screen_spec VARCHAR(32) DEFAULT NULL COMMENT '屏幕，如 480x800/240dpi',
  last_user_id CHAR(36) DEFAULT NULL COMMENT '最后登录账号',
  last_sync_at BIGINT DEFAULT NULL COMMENT '最后一次成功同步时间',
  last_pull_seq BIGINT NOT NULL DEFAULT 0 COMMENT '已拉取到的 sync_change.seq 水位',
  status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE / BLOCKED',
  created_at BIGINT NOT NULL,
  updated_at BIGINT NOT NULL,
  PRIMARY KEY (client_id),
  KEY idx_client_status (status)
) ENGINE=InnoDB COMMENT='PDA 客户端注册表';

-- 服务端变更日志（自增序号即同步游标）。任何写入都要追加一行。
-- 客户端拉取：SELECT ... WHERE seq > last_pull_seq ORDER BY seq LIMIT 500
CREATE TABLE IF NOT EXISTS sync_change (
  seq BIGINT NOT NULL AUTO_INCREMENT COMMENT '全局递增游标',
  entity VARCHAR(32) NOT NULL COMMENT '表名，如 device',
  entity_id CHAR(36) NOT NULL COMMENT '业务主键',
  op VARCHAR(8) NOT NULL COMMENT 'CREATE / UPDATE / DELETE',
  rev INT NOT NULL DEFAULT 1 COMMENT '变更后的 rev',
  origin_client CHAR(36) DEFAULT NULL COMMENT '由哪台设备引起，NULL=服务端自己改的',
  at BIGINT NOT NULL COMMENT '毫秒时间戳',
  PRIMARY KEY (seq),
  KEY idx_change_entity (entity, entity_id),
  KEY idx_change_at (at)
) ENGINE=InnoDB COMMENT='服务端变更日志：增量同步的水位来源';

-- 客户端上行操作队列。op_id 由客户端生成，重复上报按主键去重（幂等）。
CREATE TABLE IF NOT EXISTS sync_op (
  op_id CHAR(36) NOT NULL COMMENT '客户端生成的幂等键',
  client_id CHAR(36) NOT NULL,
  client_seq BIGINT NOT NULL COMMENT '客户端本地自增序号，用于断点续传',
  entity VARCHAR(32) NOT NULL,
  entity_id CHAR(36) NOT NULL,
  op VARCHAR(8) NOT NULL COMMENT 'CREATE / UPDATE / DELETE',
  base_rev INT NOT NULL DEFAULT 0 COMMENT '客户端改之前的 rev，用于乐观锁',
  payload JSON DEFAULT NULL COMMENT '整行快照（列名 -> 值）',
  status VARCHAR(16) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING / APPLIED / CONFLICT / FAILED',
  error_msg VARCHAR(512) DEFAULT NULL,
  received_at BIGINT NOT NULL,
  applied_at BIGINT DEFAULT NULL,
  PRIMARY KEY (op_id),
  UNIQUE KEY uk_op_client_seq (client_id, client_seq),
  KEY idx_op_status (status, received_at),
  KEY idx_op_entity (entity, entity_id)
) ENGINE=InnoDB COMMENT='上行同步队列（服务端侧）';

-- 冲突记录。策略：字段级「后写覆盖」为主，涉及验收/交接等关键单据时转人工。
CREATE TABLE IF NOT EXISTS conflict_log (
  conflict_id CHAR(36) NOT NULL,
  entity VARCHAR(32) NOT NULL,
  entity_id CHAR(36) NOT NULL,
  client_id CHAR(36) NOT NULL,
  client_rev INT NOT NULL,
  server_rev INT NOT NULL,
  resolution VARCHAR(16) NOT NULL COMMENT 'SERVER_WIN / CLIENT_WIN / MANUAL / MERGED',
  detail JSON DEFAULT NULL COMMENT '冲突字段的双方取值',
  at BIGINT NOT NULL,
  handled_by VARCHAR(64) DEFAULT NULL,
  PRIMARY KEY (conflict_id),
  KEY idx_conflict_entity (entity, entity_id),
  KEY idx_conflict_at (at)
) ENGINE=InnoDB COMMENT='同步冲突审计';

-- 服务端文件对象（按 SHA-256 去重）。App 端只存本地路径，同步时上传文件、回填 file_id。
CREATE TABLE IF NOT EXISTS file_object (
  file_id CHAR(36) NOT NULL,
  sha256 CHAR(64) NOT NULL COMMENT '内容摘要，去重键',
  mime VARCHAR(128) DEFAULT NULL,
  size_bytes BIGINT NOT NULL DEFAULT 0,
  storage_key VARCHAR(512) NOT NULL COMMENT '服务端相对路径，如 2026/12/ab12...jpg',
  original_name VARCHAR(255) DEFAULT NULL,
  uploaded_by VARCHAR(64) DEFAULT NULL,
  uploaded_at BIGINT NOT NULL,
  PRIMARY KEY (file_id),
  UNIQUE KEY uk_file_sha (sha256)
) ENGINE=InnoDB COMMENT='附件实体（服务端存储，按内容去重）';

-- ============================================================================
-- 第 1 组 · 账号与目录
-- ============================================================================

-- 账号。password_hash 沿用 App 的算法：SHA-256("header.v2|" + 明文) 小写十六进制。
-- 联调期保持兼容；上线前建议后端改为 BCrypt，用 pwd_algo 区分。
CREATE TABLE IF NOT EXISTS app_user (
  user_id CHAR(36) NOT NULL,
  username VARCHAR(64) NOT NULL COMMENT '登录名，支持中文角色别名',
  name VARCHAR(64) NOT NULL COMMENT '姓名',
  password_hash CHAR(64) NOT NULL,
  pwd_algo VARCHAR(16) NOT NULL DEFAULT 'SHA256V2' COMMENT 'SHA256V2 / BCRYPT',
  role VARCHAR(16) NOT NULL COMMENT 'SUPER / ADMIN / TECH / PUBLIC',
  status VARCHAR(16) NOT NULL DEFAULT 'PENDING' COMMENT 'ACTIVE / PENDING / DISABLED',
  phone VARCHAR(32) DEFAULT NULL COMMENT '客户报修联系方式',
  approved_by VARCHAR(64) DEFAULT NULL,
  external_id VARCHAR(64) DEFAULT NULL COMMENT '外部系统（ERP）账号ID',
  last_login_at BIGINT DEFAULT NULL,
  created_at BIGINT NOT NULL,
  updated_at BIGINT NOT NULL,
  rev INT NOT NULL DEFAULT 1,
  deleted TINYINT NOT NULL DEFAULT 0,
  origin_client CHAR(36) DEFAULT NULL,
  PRIMARY KEY (user_id),
  UNIQUE KEY uk_user_username (username),
  KEY idx_user_role (role, status)
) ENGINE=InnoDB COMMENT='账号（四角色）';

-- 历史人员表，App 已不再写入，仅保留兼容旧数据。
CREATE TABLE IF NOT EXISTS staff (
  staff_id CHAR(36) NOT NULL,
  name VARCHAR(64) NOT NULL,
  role VARCHAR(16) NOT NULL,
  active TINYINT NOT NULL DEFAULT 1,
  external_id VARCHAR(64) DEFAULT NULL,
  created_at BIGINT NOT NULL,
  updated_at BIGINT DEFAULT NULL,
  rev INT NOT NULL DEFAULT 1,
  deleted TINYINT NOT NULL DEFAULT 0,
  origin_client CHAR(36) DEFAULT NULL,
  PRIMARY KEY (staff_id)
) ENGINE=InnoDB COMMENT='历史人员字典（只读兼容）';

-- 标头类型目录（型号）。84 种标准组合按需 ensureHeaderModel() 生成入库。
CREATE TABLE IF NOT EXISTS catalog_type (
  type_id CHAR(36) NOT NULL,
  name VARCHAR(128) NOT NULL,
  model VARCHAR(64) DEFAULT NULL COMMENT '型号编码，如 FB400-30-R-08-300',
  spec VARCHAR(255) DEFAULT NULL,
  image_path VARCHAR(512) DEFAULT NULL,
  active TINYINT NOT NULL DEFAULT 1,
  created_by VARCHAR(64) DEFAULT NULL,
  created_at BIGINT NOT NULL,
  updated_at BIGINT DEFAULT NULL,
  rev INT NOT NULL DEFAULT 1,
  deleted TINYINT NOT NULL DEFAULT 0,
  origin_client CHAR(36) DEFAULT NULL,
  PRIMARY KEY (type_id),
  UNIQUE KEY uk_type_model (model),
  KEY idx_type_active (active)
) ENGINE=InnoDB COMMENT='标头类型/型号目录';

CREATE TABLE IF NOT EXISTS accessory (
  acc_id CHAR(36) NOT NULL,
  name VARCHAR(128) NOT NULL,
  model VARCHAR(64) DEFAULT NULL,
  spec VARCHAR(255) DEFAULT NULL,
  image_path VARCHAR(512) DEFAULT NULL,
  active TINYINT NOT NULL DEFAULT 1,
  created_by VARCHAR(64) DEFAULT NULL,
  created_at BIGINT NOT NULL,
  updated_at BIGINT DEFAULT NULL,
  rev INT NOT NULL DEFAULT 1,
  deleted TINYINT NOT NULL DEFAULT 0,
  origin_client CHAR(36) DEFAULT NULL,
  PRIMARY KEY (acc_id),
  KEY idx_acc_active (active)
) ENGINE=InnoDB COMMENT='配件目录';

-- 订单主档：使用部门 / 销售 / 调试人员在这里，不在设备记录里手填。
CREATE TABLE IF NOT EXISTS orders (
  order_id CHAR(36) NOT NULL,
  order_no VARCHAR(64) NOT NULL,
  customer VARCHAR(128) DEFAULT NULL,
  using_dept VARCHAR(128) DEFAULT NULL,
  sales_person VARCHAR(64) DEFAULT NULL,
  debug_person VARCHAR(64) DEFAULT NULL,
  note VARCHAR(512) DEFAULT NULL,
  source VARCHAR(16) NOT NULL DEFAULT 'MANUAL' COMMENT 'MANUAL / ERP',
  external_id VARCHAR(64) DEFAULT NULL,
  created_at BIGINT NOT NULL,
  updated_at BIGINT NOT NULL,
  rev INT NOT NULL DEFAULT 1,
  deleted TINYINT NOT NULL DEFAULT 0,
  origin_client CHAR(36) DEFAULT NULL,
  PRIMARY KEY (order_id),
  UNIQUE KEY uk_order_no (order_no),
  KEY idx_order_customer (customer)
) ENGINE=InnoDB COMMENT='订单主档';

-- ============================================================================
-- 第 2 组 · 设备主档与身份
-- ============================================================================

-- 设备主档。device_id 永久不变；iot_id 是机身二维码扫出来的号，复机可变。
-- plate_no 自 V10.1 起不再采集，新数据写与 iot_id 相同的值，仅兼容旧数据查找。
CREATE TABLE IF NOT EXISTS device (
  device_id CHAR(36) NOT NULL COMMENT '内部主键，业务上永不变',
  iot_id VARCHAR(64) NOT NULL COMMENT '物联ID = 机身码，唯一',
  plate_no VARCHAR(64) DEFAULT NULL COMMENT '历史铭牌号（V10.1 起停采）',
  type_id CHAR(36) DEFAULT NULL,
  type_name_snapshot VARCHAR(128) DEFAULT NULL COMMENT '型号快照，防目录改名影响历史',
  type_model_snapshot VARCHAR(64) DEFAULT NULL,
  accessory_snapshot TEXT DEFAULT NULL COMMENT '配件快照 JSON 文本',
  model VARCHAR(64) DEFAULT NULL,
  screen_sn VARCHAR(64) DEFAULT NULL,
  fw_version VARCHAR(64) DEFAULT NULL,
  status VARCHAR(24) NOT NULL DEFAULT 'INSTALLED'
    COMMENT 'INSTALLED/BOUND/ACCEPTED/SHIPPED/DELIVERED/SCRAPPED（COMMISSIONING/COMMISSIONED 仅历史）',
  installed_at BIGINT DEFAULT NULL,
  installed_by VARCHAR(64) DEFAULT NULL,
  shipped_at BIGINT DEFAULT NULL,
  location VARCHAR(255) DEFAULT NULL COMMENT '存放位置',
  refresh_count INT NOT NULL DEFAULT 0 COMMENT '复机次数',
  last_refresh_at BIGINT DEFAULT NULL,
  source VARCHAR(16) NOT NULL DEFAULT 'MANUAL',
  external_id VARCHAR(64) DEFAULT NULL,
  is_legacy TINYINT NOT NULL DEFAULT 0 COMMENT '1=存量补录，不计入本期统计',
  legacy_source VARCHAR(64) DEFAULT NULL,
  legacy_note VARCHAR(512) DEFAULT NULL,
  legacy_order_no VARCHAR(64) DEFAULT NULL,
  legacy_customer VARCHAR(128) DEFAULT NULL,
  legacy_receiver VARCHAR(64) DEFAULT NULL,
  legacy_ship_date VARCHAR(32) DEFAULT NULL,
  legacy_install_date VARCHAR(32) DEFAULT NULL,
  legacy_evidence_doc VARCHAR(512) DEFAULT NULL,
  legacy_registered_at BIGINT DEFAULT NULL,
  legacy_registered_by VARCHAR(64) DEFAULT NULL,
  sw_version_id CHAR(36) DEFAULT NULL COMMENT '整机软件版本（V5 起业务停用，仅兼容）',
  sw_version_no VARCHAR(64) DEFAULT NULL,
  sw_version_source VARCHAR(32) DEFAULT NULL,
  sw_version_selected_by VARCHAR(64) DEFAULT NULL,
  sw_version_selected_at BIGINT DEFAULT NULL,
  created_at BIGINT NOT NULL,
  updated_at BIGINT NOT NULL,
  rev INT NOT NULL DEFAULT 1,
  deleted TINYINT NOT NULL DEFAULT 0,
  origin_client CHAR(36) DEFAULT NULL,
  PRIMARY KEY (device_id),
  UNIQUE KEY uk_device_iot (iot_id),
  KEY idx_device_status (status, is_legacy),
  KEY idx_device_type (type_model_snapshot),
  KEY idx_device_updated (updated_at)
) ENGINE=InnoDB COMMENT='设备主档（标头）';

-- 物联ID 历史别名：复机换码后旧码照样能扫到同一台设备。
CREATE TABLE IF NOT EXISTS iot_id_alias (
  alias_id CHAR(36) NOT NULL,
  device_id CHAR(36) NOT NULL,
  iot_id VARCHAR(64) NOT NULL,
  is_current TINYINT NOT NULL DEFAULT 0,
  note VARCHAR(255) DEFAULT NULL,
  created_at BIGINT NOT NULL,
  created_by VARCHAR(64) DEFAULT NULL,
  updated_at BIGINT DEFAULT NULL,
  rev INT NOT NULL DEFAULT 1,
  deleted TINYINT NOT NULL DEFAULT 0,
  origin_client CHAR(36) DEFAULT NULL,
  PRIMARY KEY (alias_id),
  UNIQUE KEY uk_alias_iot (iot_id),
  KEY idx_alias_device (device_id)
) ENGINE=InnoDB COMMENT='物联ID 历史别名';

-- 设备事件时间轴。
CREATE TABLE IF NOT EXISTS device_event (
  event_id CHAR(36) NOT NULL,
  device_id CHAR(36) NOT NULL,
  event_type VARCHAR(32) NOT NULL COMMENT 'REGISTER/BIND/ACCEPT/SHIP/REPAIR/REFRESH/LEGACY...',
  title VARCHAR(128) DEFAULT NULL,
  detail TEXT DEFAULT NULL,
  old_iot_id VARCHAR(64) DEFAULT NULL,
  new_iot_id VARCHAR(64) DEFAULT NULL,
  fw_before VARCHAR(64) DEFAULT NULL,
  fw_after VARCHAR(64) DEFAULT NULL,
  reason VARCHAR(512) DEFAULT NULL,
  checklist TEXT DEFAULT NULL,
  at BIGINT NOT NULL,
  by_name VARCHAR(64) DEFAULT NULL,
  role VARCHAR(16) DEFAULT NULL,
  updated_at BIGINT DEFAULT NULL,
  rev INT NOT NULL DEFAULT 1,
  deleted TINYINT NOT NULL DEFAULT 0,
  origin_client CHAR(36) DEFAULT NULL,
  PRIMARY KEY (event_id),
  KEY idx_event_device (device_id, at),
  KEY idx_event_type (event_type, at)
) ENGINE=InnoDB COMMENT='设备事件时间轴（只追加，不改写）';

-- 扫码流水。业务规则：只有查到设备（result=HIT）才写，未查到不留痕。
CREATE TABLE IF NOT EXISTS scan_log (
  scan_id CHAR(36) NOT NULL,
  iot_id VARCHAR(64) NOT NULL,
  match_type VARCHAR(16) NOT NULL DEFAULT 'NONE' COMMENT 'EXACT / ALIAS / NONE',
  matched_device_id CHAR(36) DEFAULT NULL,
  matched_iot_id VARCHAR(64) DEFAULT NULL,
  purpose VARCHAR(16) NOT NULL DEFAULT 'LOOKUP' COMMENT 'REGISTER/LOOKUP/REPAIR/REFRESH/LEGACY',
  result VARCHAR(16) NOT NULL DEFAULT 'MISS' COMMENT 'HIT / MISS',
  operator_id CHAR(36) DEFAULT NULL,
  operator_name VARCHAR(64) DEFAULT NULL,
  role VARCHAR(16) DEFAULT NULL,
  input_method VARCHAR(16) NOT NULL DEFAULT 'CAMERA' COMMENT 'CAMERA / MANUAL / SCANNER',
  note VARCHAR(255) DEFAULT NULL,
  at BIGINT NOT NULL,
  source VARCHAR(16) NOT NULL DEFAULT 'MANUAL',
  updated_at BIGINT DEFAULT NULL,
  rev INT NOT NULL DEFAULT 1,
  deleted TINYINT NOT NULL DEFAULT 0,
  origin_client CHAR(36) DEFAULT NULL,
  PRIMARY KEY (scan_id),
  KEY idx_scan_iot (iot_id, at),
  KEY idx_scan_result (result, at),
  KEY idx_scan_device (matched_device_id, at)
) ENGINE=InnoDB COMMENT='扫码记录（只记查到的）';

-- ============================================================================
-- 第 3 组 · 部件与版本
-- ============================================================================

-- 软件版本库：唯一允许新增版本号的地方，主管/总监写，技术员只能选填。
CREATE TABLE IF NOT EXISTS software_version (
  version_id CHAR(36) NOT NULL,
  category VARCHAR(32) NOT NULL COMMENT 'MAINBOARD/REWIND/UNWIND/PLC/HMI',
  model VARCHAR(64) DEFAULT NULL,
  version_no VARCHAR(64) NOT NULL,
  version_type VARCHAR(16) NOT NULL DEFAULT 'FIRMWARE' COMMENT 'FIRMWARE / PROGRAM',
  release_date VARCHAR(32) DEFAULT NULL,
  release_note VARCHAR(512) DEFAULT NULL,
  compat_note VARCHAR(512) DEFAULT NULL,
  package_name VARCHAR(255) DEFAULT NULL,
  package_path VARCHAR(512) DEFAULT NULL,
  package_mime VARCHAR(128) DEFAULT NULL,
  package_size BIGINT DEFAULT NULL,
  package_sha256 CHAR(64) DEFAULT NULL,
  status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE / DISABLED（只停用不删）',
  created_by VARCHAR(64) DEFAULT NULL,
  created_by_role VARCHAR(16) DEFAULT NULL,
  created_at BIGINT NOT NULL,
  updated_by VARCHAR(64) DEFAULT NULL,
  updated_at BIGINT NOT NULL,
  external_id VARCHAR(64) DEFAULT NULL,
  rev INT NOT NULL DEFAULT 1,
  deleted TINYINT NOT NULL DEFAULT 0,
  origin_client CHAR(36) DEFAULT NULL,
  PRIMARY KEY (version_id),
  UNIQUE KEY uk_version (category, model, version_no, version_type),
  KEY idx_version_status (category, status)
) ENGINE=InnoDB COMMENT='软件版本库';

-- 核心部件型号库（总监维护）。
CREATE TABLE IF NOT EXISTS component_catalog (
  catalog_id CHAR(36) NOT NULL,
  category VARCHAR(32) NOT NULL COMMENT 'MAINBOARD/REWIND/UNWIND/PLC/HMI',
  model VARCHAR(64) NOT NULL,
  default_version VARCHAR(64) DEFAULT NULL,
  spec VARCHAR(255) DEFAULT NULL,
  image_path VARCHAR(512) DEFAULT NULL,
  active TINYINT NOT NULL DEFAULT 1,
  created_by VARCHAR(64) DEFAULT NULL,
  created_at BIGINT NOT NULL,
  updated_at BIGINT DEFAULT NULL,
  rev INT NOT NULL DEFAULT 1,
  deleted TINYINT NOT NULL DEFAULT 0,
  origin_client CHAR(36) DEFAULT NULL,
  PRIMARY KEY (catalog_id),
  UNIQUE KEY uk_comp_model (category, model)
) ENGINE=InnoDB COMMENT='部件型号库';

-- 部件版本台账：一台设备每个类别一条 CURRENT，换件时旧条置 REPLACED 并追加新条，绝不覆盖。
CREATE TABLE IF NOT EXISTS device_component (
  comp_id CHAR(36) NOT NULL,
  device_id CHAR(36) NOT NULL,
  category VARCHAR(32) NOT NULL,
  model VARCHAR(64) DEFAULT NULL,
  hw_version VARCHAR(64) DEFAULT NULL,
  fw_version VARCHAR(64) DEFAULT NULL,
  program_version VARCHAR(64) DEFAULT NULL,
  serial_no VARCHAR(64) DEFAULT NULL,
  vendor VARCHAR(64) DEFAULT NULL,
  status VARCHAR(16) NOT NULL DEFAULT 'CURRENT' COMMENT 'CURRENT / REPLACED',
  source VARCHAR(16) NOT NULL DEFAULT 'AS_BUILT' COMMENT 'AS_BUILT / REPLACED / LEGACY',
  installed_at BIGINT DEFAULT NULL,
  replaced_at BIGINT DEFAULT NULL,
  replace_reason VARCHAR(512) DEFAULT NULL,
  note VARCHAR(512) DEFAULT NULL,
  recorded_by VARCHAR(64) DEFAULT NULL,
  recorded_at BIGINT NOT NULL,
  version_id CHAR(36) DEFAULT NULL,
  version_no VARCHAR(64) DEFAULT NULL,
  version_source VARCHAR(32) DEFAULT NULL,
  version_selected_by VARCHAR(64) DEFAULT NULL,
  version_selected_at BIGINT DEFAULT NULL,
  external_id VARCHAR(64) DEFAULT NULL,
  updated_at BIGINT DEFAULT NULL,
  rev INT NOT NULL DEFAULT 1,
  deleted TINYINT NOT NULL DEFAULT 0,
  origin_client CHAR(36) DEFAULT NULL,
  PRIMARY KEY (comp_id),
  KEY idx_comp_device (device_id, category, status),
  KEY idx_comp_current (device_id, status)
) ENGINE=InnoDB COMMENT='设备实际装配部件（含历史）';

-- 版本兼容规则：冲突只警告不阻断。
CREATE TABLE IF NOT EXISTS component_compat (
  rule_id CHAR(36) NOT NULL,
  category VARCHAR(32) NOT NULL,
  model VARCHAR(64) NOT NULL,
  partner_category VARCHAR(32) NOT NULL,
  allowed_versions VARCHAR(512) DEFAULT NULL COMMENT '逗号分隔或正则',
  note VARCHAR(512) DEFAULT NULL,
  active TINYINT NOT NULL DEFAULT 1,
  created_by VARCHAR(64) DEFAULT NULL,
  created_at BIGINT NOT NULL,
  updated_at BIGINT DEFAULT NULL,
  rev INT NOT NULL DEFAULT 1,
  deleted TINYINT NOT NULL DEFAULT 0,
  origin_client CHAR(36) DEFAULT NULL,
  PRIMARY KEY (rule_id),
  KEY idx_rule_cat (category, model)
) ENGINE=InnoDB COMMENT='部件版本兼容规则';

-- ============================================================================
-- 第 4 组 · 业务单据
-- ============================================================================

-- 设备-订单绑定历史（可解绑/改绑，存订单快照）。
CREATE TABLE IF NOT EXISTS device_order_binding (
  binding_id CHAR(36) NOT NULL,
  device_id CHAR(36) NOT NULL,
  order_id CHAR(36) NOT NULL,
  order_no_snapshot VARCHAR(64) DEFAULT NULL,
  customer_snapshot VARCHAR(128) DEFAULT NULL,
  using_dept_snapshot VARCHAR(128) DEFAULT NULL,
  sales_person_snapshot VARCHAR(64) DEFAULT NULL,
  debug_person_snapshot VARCHAR(64) DEFAULT NULL,
  order_photo_doc CHAR(36) DEFAULT NULL COMMENT '订单照片 doc_id',
  bound_at BIGINT NOT NULL,
  unbound_at BIGINT DEFAULT NULL,
  reason VARCHAR(255) DEFAULT NULL,
  bound_by VARCHAR(64) DEFAULT NULL,
  source VARCHAR(16) NOT NULL DEFAULT 'MANUAL',
  external_id VARCHAR(64) DEFAULT NULL,
  updated_at BIGINT DEFAULT NULL,
  rev INT NOT NULL DEFAULT 1,
  deleted TINYINT NOT NULL DEFAULT 0,
  origin_client CHAR(36) DEFAULT NULL,
  PRIMARY KEY (binding_id),
  KEY idx_binding_device (device_id, unbound_at),
  KEY idx_binding_order (order_id)
) ENGINE=InnoDB COMMENT='设备-订单绑定历史';

-- 交接/验收资料（照片/视频/签名/文档）。file_id 指向服务端 file_object，其余为快照。
CREATE TABLE IF NOT EXISTS handover_doc (
  doc_id CHAR(36) NOT NULL,
  device_id CHAR(36) NOT NULL,
  binding_id CHAR(36) DEFAULT NULL,
  doc_type VARCHAR(32) NOT NULL
    COMMENT 'GOODS_PHOTO/OUTBOUND_DOC/SIGNATURE/ACCEPT_VIDEO/ACCEPT_PHOTO/ORDER_PHOTO/REFRESH_EVIDENCE/VERSION_PACKAGE',
  file_name VARCHAR(255) DEFAULT NULL,
  file_path VARCHAR(512) DEFAULT NULL COMMENT 'App 端本地路径（仅供参考，服务端不用）',
  mime VARCHAR(128) DEFAULT NULL,
  size_bytes BIGINT DEFAULT NULL,
  sha256 CHAR(64) DEFAULT NULL,
  file_id CHAR(36) DEFAULT NULL COMMENT '服务端 file_object，未上传时为 NULL',
  note VARCHAR(512) DEFAULT NULL,
  uploaded_by VARCHAR(64) DEFAULT NULL,
  uploaded_at BIGINT NOT NULL,
  source VARCHAR(16) NOT NULL DEFAULT 'MANUAL',
  external_id VARCHAR(64) DEFAULT NULL,
  updated_at BIGINT DEFAULT NULL,
  rev INT NOT NULL DEFAULT 1,
  deleted TINYINT NOT NULL DEFAULT 0,
  origin_client CHAR(36) DEFAULT NULL,
  PRIMARY KEY (doc_id),
  KEY idx_doc_device (device_id, doc_type),
  KEY idx_doc_file (file_id),
  KEY idx_doc_sha (sha256)
) ENGINE=InnoDB COMMENT='交接与验收附件';

-- 旧调试记录（V5 起不再新增，仅历史兼容）。
CREATE TABLE IF NOT EXISTS commissioning (
  record_id CHAR(36) NOT NULL,
  device_id CHAR(36) NOT NULL,
  binding_id CHAR(36) DEFAULT NULL,
  debug_person VARCHAR(64) DEFAULT NULL,
  order_no_snapshot VARCHAR(64) DEFAULT NULL,
  result VARCHAR(32) DEFAULT NULL,
  summary VARCHAR(512) DEFAULT NULL,
  video_doc_id CHAR(36) DEFAULT NULL,
  video_path VARCHAR(512) DEFAULT NULL,
  video_name VARCHAR(255) DEFAULT NULL,
  finished_at BIGINT DEFAULT NULL,
  created_by VARCHAR(64) DEFAULT NULL,
  created_at BIGINT NOT NULL,
  updated_at BIGINT DEFAULT NULL,
  rev INT NOT NULL DEFAULT 1,
  deleted TINYINT NOT NULL DEFAULT 0,
  origin_client CHAR(36) DEFAULT NULL,
  PRIMARY KEY (record_id),
  KEY idx_comm_device (device_id)
) ENGINE=InnoDB COMMENT='历史调试记录（只读兼容）';

-- 出货交接：三件附件 + 接货人签名。存量补录不写这张表。
CREATE TABLE IF NOT EXISTS shipment (
  shipment_id CHAR(36) NOT NULL,
  device_id CHAR(36) NOT NULL,
  goods_photo_doc CHAR(36) DEFAULT NULL COMMENT '货物照片 doc_id',
  outbound_doc CHAR(36) DEFAULT NULL COMMENT '出库单 doc_id',
  signature_doc CHAR(36) DEFAULT NULL COMMENT '签名 PNG doc_id',
  receiver VARCHAR(64) DEFAULT NULL,
  receiver_phone VARCHAR(32) DEFAULT NULL,
  note VARCHAR(512) DEFAULT NULL,
  received_at BIGINT NOT NULL,
  created_by VARCHAR(64) DEFAULT NULL,
  created_at BIGINT NOT NULL,
  updated_at BIGINT DEFAULT NULL,
  rev INT NOT NULL DEFAULT 1,
  deleted TINYINT NOT NULL DEFAULT 0,
  origin_client CHAR(36) DEFAULT NULL,
  PRIMARY KEY (shipment_id),
  KEY idx_ship_device (device_id),
  KEY idx_ship_time (received_at)
) ENGINE=InnoDB COMMENT='出货交接记录';

-- 售后工单：公开账户扫码报修自动创建。
CREATE TABLE IF NOT EXISTS aftersales (
  ticket_id CHAR(36) NOT NULL,
  ticket_no VARCHAR(64) DEFAULT NULL,
  device_id CHAR(36) NOT NULL,
  order_no_snapshot VARCHAR(64) DEFAULT NULL,
  issue_type VARCHAR(32) DEFAULT NULL,
  issue TEXT DEFAULT NULL,
  contact VARCHAR(64) DEFAULT NULL,
  contact_phone VARCHAR(32) DEFAULT NULL,
  owner VARCHAR(64) DEFAULT NULL COMMENT '负责人姓名',
  owner_id CHAR(36) DEFAULT NULL,
  status VARCHAR(16) NOT NULL DEFAULT 'OPEN' COMMENT 'OPEN / CLOSED',
  follow_up TEXT DEFAULT NULL COMMENT '跟踪记录（App 端为长文本，建议同时写 aftersales_track）',
  opened_at BIGINT NOT NULL,
  closed_at BIGINT DEFAULT NULL,
  created_by VARCHAR(64) DEFAULT NULL,
  created_by_id CHAR(36) DEFAULT NULL,
  source VARCHAR(16) NOT NULL DEFAULT 'MANUAL',
  external_id VARCHAR(64) DEFAULT NULL,
  updated_at BIGINT NOT NULL,
  rev INT NOT NULL DEFAULT 1,
  deleted TINYINT NOT NULL DEFAULT 0,
  origin_client CHAR(36) DEFAULT NULL,
  PRIMARY KEY (ticket_id),
  UNIQUE KEY uk_ticket_no (ticket_no),
  KEY idx_ticket_status (status, opened_at),
  KEY idx_ticket_device (device_id),
  KEY idx_ticket_owner (owner_id, status)
) ENGINE=InnoDB COMMENT='售后工单';

-- 工单跟踪流水（服务端新增，便于逐条留痕与统计；App 端 follow_up 文本可整体迁入）。
CREATE TABLE IF NOT EXISTS aftersales_track (
  track_id CHAR(36) NOT NULL,
  ticket_id CHAR(36) NOT NULL,
  content VARCHAR(1024) NOT NULL,
  actor_name VARCHAR(64) DEFAULT NULL,
  actor_id CHAR(36) DEFAULT NULL,
  at BIGINT NOT NULL,
  created_at BIGINT NOT NULL,
  rev INT NOT NULL DEFAULT 1,
  deleted TINYINT NOT NULL DEFAULT 0,
  origin_client CHAR(36) DEFAULT NULL,
  PRIMARY KEY (track_id),
  KEY idx_track_ticket (ticket_id, at)
) ENGINE=InnoDB COMMENT='工单跟踪流水';

-- 主管验收：通过是出货交接的前置条件；必须归档验收视频 + 验收照片。
CREATE TABLE IF NOT EXISTS acceptance (
  acceptance_id CHAR(36) NOT NULL,
  device_id CHAR(36) NOT NULL,
  result VARCHAR(16) NOT NULL DEFAULT 'PASS' COMMENT 'PASS / FAIL',
  summary VARCHAR(512) DEFAULT NULL,
  check_items TEXT DEFAULT NULL,
  accepted_by VARCHAR(64) DEFAULT NULL,
  accepted_by_role VARCHAR(16) DEFAULT NULL,
  accepted_at BIGINT NOT NULL,
  created_at BIGINT NOT NULL,
  video_doc CHAR(36) DEFAULT NULL COMMENT '验收视频 doc_id（硬门禁）',
  photo_doc CHAR(36) DEFAULT NULL COMMENT '验收照片 doc_id（硬门禁）',
  video_file VARCHAR(512) DEFAULT NULL,
  photo_file VARCHAR(512) DEFAULT NULL,
  external_id VARCHAR(64) DEFAULT NULL,
  updated_at BIGINT DEFAULT NULL,
  rev INT NOT NULL DEFAULT 1,
  deleted TINYINT NOT NULL DEFAULT 0,
  origin_client CHAR(36) DEFAULT NULL,
  PRIMARY KEY (acceptance_id),
  KEY idx_acc_device (device_id, accepted_at),
  KEY idx_acc_result (result)
) ENGINE=InnoDB COMMENT='主管验收记录';

-- 任务分配：售后负责人 / 交货负责人，ACTIVE / SUPERSEDED。
CREATE TABLE IF NOT EXISTS assignment (
  assignment_id CHAR(36) NOT NULL,
  device_id CHAR(36) NOT NULL,
  ticket_id CHAR(36) DEFAULT NULL,
  kind VARCHAR(16) NOT NULL COMMENT 'AFTERSALES / DELIVERY',
  assignee VARCHAR(64) NOT NULL,
  assignee_id CHAR(36) DEFAULT NULL,
  assigned_by VARCHAR(64) DEFAULT NULL,
  assigned_by_role VARCHAR(16) DEFAULT NULL,
  assigned_at BIGINT NOT NULL,
  note VARCHAR(512) DEFAULT NULL,
  status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE / SUPERSEDED',
  external_id VARCHAR(64) DEFAULT NULL,
  updated_at BIGINT DEFAULT NULL,
  rev INT NOT NULL DEFAULT 1,
  deleted TINYINT NOT NULL DEFAULT 0,
  origin_client CHAR(36) DEFAULT NULL,
  PRIMARY KEY (assignment_id),
  KEY idx_assign_device (device_id, kind, status),
  KEY idx_assign_assignee (assignee_id, status)
) ENGINE=InnoDB COMMENT='任务分配';

-- 复机申请：PENDING → APPROVED → USED / REJECTED。
CREATE TABLE IF NOT EXISTS refresh_request (
  req_id CHAR(36) NOT NULL,
  device_id CHAR(36) NOT NULL,
  device_iot VARCHAR(64) DEFAULT NULL,
  reason VARCHAR(512) DEFAULT NULL,
  status VARCHAR(16) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING / APPROVED / REJECTED / USED',
  requested_by VARCHAR(64) DEFAULT NULL,
  requested_by_id CHAR(36) DEFAULT NULL,
  requested_at BIGINT NOT NULL,
  reviewed_by VARCHAR(64) DEFAULT NULL,
  reviewed_at BIGINT DEFAULT NULL,
  review_note VARCHAR(512) DEFAULT NULL,
  old_iot_id VARCHAR(64) DEFAULT NULL,
  new_iot_id VARCHAR(64) DEFAULT NULL,
  used_at BIGINT DEFAULT NULL,
  external_id VARCHAR(64) DEFAULT NULL,
  updated_at BIGINT DEFAULT NULL,
  rev INT NOT NULL DEFAULT 1,
  deleted TINYINT NOT NULL DEFAULT 0,
  origin_client CHAR(36) DEFAULT NULL,
  PRIMARY KEY (req_id),
  KEY idx_req_device (device_id, status),
  KEY idx_req_status (status, requested_at)
) ENGINE=InnoDB COMMENT='复机申请与审批';

-- 型号图片库：一个型号多张图，seq=0 为主图，只停用不物理删除。
CREATE TABLE IF NOT EXISTS model_photo (
  photo_id CHAR(36) NOT NULL,
  model_code VARCHAR(64) NOT NULL,
  model_name VARCHAR(128) DEFAULT NULL,
  file_path VARCHAR(512) NOT NULL,
  file_name VARCHAR(255) DEFAULT NULL,
  file_sha256 CHAR(64) DEFAULT NULL,
  file_size BIGINT DEFAULT NULL,
  file_id CHAR(36) DEFAULT NULL COMMENT '服务端 file_object',
  note VARCHAR(512) DEFAULT NULL,
  seq INT NOT NULL DEFAULT 0,
  active TINYINT NOT NULL DEFAULT 1,
  uploaded_by VARCHAR(64) DEFAULT NULL,
  uploaded_by_id CHAR(36) DEFAULT NULL,
  uploaded_at BIGINT NOT NULL,
  external_id VARCHAR(64) DEFAULT NULL,
  updated_at BIGINT DEFAULT NULL,
  rev INT NOT NULL DEFAULT 1,
  deleted TINYINT NOT NULL DEFAULT 0,
  origin_client CHAR(36) DEFAULT NULL,
  PRIMARY KEY (photo_id),
  KEY idx_photo_model (model_code, active, seq),
  KEY idx_photo_file (file_id)
) ENGINE=InnoDB COMMENT='型号图片库';

-- ============================================================================
-- 第 5 组 · 审计
-- ============================================================================

-- 操作留痕（含 DENIED 越权）。只追加不改写，故无 rev；deleted 恒为 0。
CREATE TABLE IF NOT EXISTS audit_log (
  log_id CHAR(36) NOT NULL,
  at BIGINT NOT NULL,
  staff_id CHAR(36) DEFAULT NULL,
  staff_name VARCHAR(64) DEFAULT NULL,
  role VARCHAR(16) DEFAULT NULL,
  entity VARCHAR(32) DEFAULT NULL,
  entity_id CHAR(36) DEFAULT NULL,
  action VARCHAR(64) DEFAULT NULL COMMENT '操作码或动作名',
  before_json TEXT DEFAULT NULL,
  after_json TEXT DEFAULT NULL,
  remark VARCHAR(512) DEFAULT NULL,
  client_id CHAR(36) DEFAULT NULL COMMENT '哪台设备产生',
  received_at BIGINT DEFAULT NULL COMMENT '服务端接收时间，用于识别补传',
  PRIMARY KEY (log_id),
  KEY idx_audit_at (at),
  KEY idx_audit_entity (entity, entity_id),
  KEY idx_audit_staff (staff_id, at)
) ENGINE=InnoDB COMMENT='审计流水（App 内无界面，只能导出查看）';

-- ============================================================================
-- 视图：设备台账（导出 Excel「设备台账」Sheet 直接查这个）
-- ============================================================================
CREATE OR REPLACE VIEW v_device_ledger AS
SELECT
  d.device_id,
  d.iot_id,
  d.type_name_snapshot                     AS type_name,
  d.type_model_snapshot                    AS type_model,
  d.status,
  d.is_legacy,
  d.refresh_count,
  d.location,
  FROM_UNIXTIME(d.installed_at / 1000)     AS installed_time,
  FROM_UNIXTIME(d.created_at / 1000)       AS created_time,
  FROM_UNIXTIME(a.accepted_at / 1000)      AS accepted_time,
  a.accepted_by,
  FROM_UNIXTIME(s.received_at / 1000)      AS shipped_time,
  s.receiver,
  s.receiver_phone,
  (SELECT COUNT(*) FROM device_component c
     WHERE c.device_id = d.device_id AND c.status = 'CURRENT' AND c.deleted = 0) AS component_count,
  (SELECT COUNT(*) FROM aftersales t
     WHERE t.device_id = d.device_id AND t.status = 'OPEN' AND t.deleted = 0)     AS open_tickets
FROM device d
LEFT JOIN acceptance a ON a.device_id = d.device_id AND a.result = 'PASS' AND a.deleted = 0
LEFT JOIN shipment  s ON s.device_id = d.device_id AND s.deleted = 0
WHERE d.deleted = 0;

-- ============================================================================
-- 初始化数据
-- ============================================================================

INSERT INTO app_meta (k, v, updated_at) VALUES
  ('schema_version', '1', UNIX_TIMESTAMP() * 1000),
  ('app_min_version', '1.0.0', UNIX_TIMESTAMP() * 1000),
  ('sync_enabled', '1', UNIX_TIMESTAMP() * 1000)
ON DUPLICATE KEY UPDATE v = VALUES(v);

-- 演示账号：口令统一 123456，哈希与 App 端 Session.hash() 完全一致
-- SHA-256("header.v2|123456") = 47f8ab339f24e89dc33f2a934095681d76731b040099f13a999e517f28cfa071
INSERT INTO app_user
  (user_id, username, name, password_hash, pwd_algo, role, status, created_at, updated_at)
VALUES
  (UUID(), 'super',  '周总监',   '47f8ab339f24e89dc33f2a934095681d76731b040099f13a999e517f28cfa071', 'SHA256V2', 'SUPER',  'ACTIVE', UNIX_TIMESTAMP() * 1000, UNIX_TIMESTAMP() * 1000),
  (UUID(), 'admin',  '李主管',   '47f8ab339f24e89dc33f2a934095681d76731b040099f13a999e517f28cfa071', 'SHA256V2', 'ADMIN',  'ACTIVE', UNIX_TIMESTAMP() * 1000, UNIX_TIMESTAMP() * 1000),
  (UUID(), 'tech',   '张技术',   '47f8ab339f24e89dc33f2a934095681d76731b040099f13a999e517f28cfa071', 'SHA256V2', 'TECH',   'ACTIVE', UNIX_TIMESTAMP() * 1000, UNIX_TIMESTAMP() * 1000),
  (UUID(), 'public', '体验客户', '47f8ab339f24e89dc33f2a934095681d76731b040099f13a999e517f28cfa071', 'SHA256V2', 'PUBLIC', 'ACTIVE', UNIX_TIMESTAMP() * 1000, UNIX_TIMESTAMP() * 1000)
ON DUPLICATE KEY UPDATE name = VALUES(name);

-- 五大部件型号库（示例，可按实际型号替换）
INSERT INTO component_catalog
  (catalog_id, category, model, default_version, spec, active, created_by, created_at)
VALUES
  (UUID(), 'MAINBOARD', 'MB-V2',  '2.3.1', '主控板',  1, 'system', UNIX_TIMESTAMP() * 1000),
  (UUID(), 'REWIND',    'RW-100', '1.4.0', '收卷模块', 1, 'system', UNIX_TIMESTAMP() * 1000),
  (UUID(), 'UNWIND',    'UW-100', '1.4.0', '放卷模块', 1, 'system', UNIX_TIMESTAMP() * 1000),
  (UUID(), 'PLC',       'PLC-S7', '3.0.2', 'PLC 控制器', 1, 'system', UNIX_TIMESTAMP() * 1000),
  (UUID(), 'HMI',       'HMI-7',  '2.1.0', '触摸屏',   1, 'system', UNIX_TIMESTAMP() * 1000)
ON DUPLICATE KEY UPDATE model = VALUES(model);

-- 示例软件版本
INSERT INTO software_version
  (version_id, category, model, version_no, version_type, release_date, release_note,
   status, created_by, created_by_role, created_at, updated_at)
VALUES
  (UUID(), 'MAINBOARD', 'MB-V2', '2.3.1', 'FIRMWARE', '2026-11-01', '正式发布', 'ACTIVE', '李主管', 'ADMIN', UNIX_TIMESTAMP() * 1000, UNIX_TIMESTAMP() * 1000),
  (UUID(), 'HMI',       'HMI-7', '2.1.0', 'PROGRAM',  '2026-11-05', '界面改版', 'ACTIVE', '李主管', 'ADMIN', UNIX_TIMESTAMP() * 1000, UNIX_TIMESTAMP() * 1000)
ON DUPLICATE KEY UPDATE version_no = VALUES(version_no);

-- 示例型号（标准组合之一：FB400 / 30 速度 / 右出标 / 80MM / 300 料盘）
INSERT INTO catalog_type (type_id, name, model, spec, active, created_by, created_at)
VALUES (UUID(), 'FB400-30-R-08-300', 'FB400-30-R-08-300', '标准机', 1, 'system', UNIX_TIMESTAMP() * 1000)
ON DUPLICATE KEY UPDATE name = VALUES(name);

SET FOREIGN_KEY_CHECKS = 1;
