-- ============================================================================
-- FB 标头管理 · 演示数据（可重复执行）
--
-- 用法：
--   mysql -h127.0.0.1 -P3306 -uroot -p --default-character-set=utf8mb4 < db/demo_data.sql
--
-- 说明：
-- 1. 只写服务端库 fb_header，不碰 App 本地 SQLite；
-- 2. 所有演示行的主键都以 d?_000000-0000-4000-8000- 开头，重跑时先按这个前缀删干净，
--    不会影响 App 真实上报的数据；
-- 3. 末尾统一补写 sync_change，App 点「立即同步」就能把整套演示数据拉下去。
-- ============================================================================

SET NAMES utf8mb4;

SET @now  = CAST(UNIX_TIMESTAMP() * 1000 AS SIGNED);
SET @day  = 86400000;
SET @hour = 3600000;

-- ---------------------------------------------------------------------------
-- 0. 清理上一轮演示数据
-- ---------------------------------------------------------------------------
DELETE FROM aftersales_track WHERE track_id    LIKE 'd_000000-0000-4000-8000-%';
DELETE FROM aftersales       WHERE ticket_id   LIKE 'd_000000-0000-4000-8000-%';
DELETE FROM acceptance       WHERE acceptance_id LIKE 'd_000000-0000-4000-8000-%';
DELETE FROM shipment         WHERE shipment_id LIKE 'd_000000-0000-4000-8000-%';
DELETE FROM device_component WHERE comp_id     LIKE 'd_000000-0000-4000-8000-%';
DELETE FROM device_event     WHERE event_id    LIKE 'd_000000-0000-4000-8000-%';
DELETE FROM device_order_binding WHERE binding_id LIKE 'd_000000-0000-4000-8000-%';
DELETE FROM assignment       WHERE assignment_id LIKE 'd_000000-0000-4000-8000-%';
DELETE FROM device           WHERE device_id   LIKE 'd_000000-0000-4000-8000-%';
DELETE FROM orders           WHERE order_id    LIKE 'd_000000-0000-4000-8000-%';
DELETE FROM catalog_type     WHERE type_id     LIKE 'd_000000-0000-4000-8000-%';
DELETE FROM component_catalog WHERE catalog_id LIKE 'd_000000-0000-4000-8000-%';
DELETE FROM software_version WHERE version_id  LIKE 'd_000000-0000-4000-8000-%';
DELETE FROM sync_change      WHERE entity_id   LIKE 'd_000000-0000-4000-8000-%';

-- ---------------------------------------------------------------------------
-- 1. 型号目录（标头类型）
--    用 ON DUPLICATE KEY UPDATE：schema_mysql.sql 已经预置过同名型号，
--    这里只补齐名称/规格，不换 type_id（否则设备的 type_id 会指向不存在的行）。
-- ---------------------------------------------------------------------------
INSERT INTO catalog_type (type_id, name, model, spec, active, created_by, created_at, updated_at, rev)
VALUES
 ('da000000-0000-4000-8000-000000000001', 'FB400-30 标准标头', 'FB400-30-R-08-300',
  '料盘外径 400 · 带宽 30 · 右向 · 8 工位 · 300MM', 1, '周总监', @now - 60 * @day, @now, 1),
 ('da000000-0000-4000-8000-000000000002', 'FB500-80 宽幅标头', 'FB500-80-L-25-400',
  '料盘外径 500 · 带宽 80 · 左向 · 25 工位 · 400MM', 1, '周总监', @now - 60 * @day, @now, 1),
 ('da000000-0000-4000-8000-000000000003', 'FB500-120 高速标头', 'FB500-120-R-25-400',
  '料盘外径 500 · 带宽 120 · 右向 · 25 工位 · 400MM', 1, '周总监', @now - 45 * @day, @now, 1),
 ('da000000-0000-4000-8000-000000000004', 'FB300-20 小盘标头', 'FB300-20-R-05-200',
  '料盘外径 300 · 带宽 20 · 右向 · 5 工位 · 200MM', 1, '周总监', @now - 90 * @day, @now, 1)
ON DUPLICATE KEY UPDATE name = VALUES(name), spec = VALUES(spec), active = 1, updated_at = @now;

-- ---------------------------------------------------------------------------
-- 2. 部件型号库（五大核心部件）
-- ---------------------------------------------------------------------------
INSERT INTO component_catalog (catalog_id, category, model, default_version, spec, active, created_by, created_at, updated_at, rev)
VALUES
 ('db000000-0000-4000-8000-000000000001', 'MAINBOARD', 'MB-FB400-V2', 'V2.4.1', '主控板 · 双核', 1, '周总监', @now - 60 * @day, @now, 1),
 ('db000000-0000-4000-8000-000000000002', 'MAINBOARD', 'MB-FB500-V3', 'V3.1.0', '主控板 · 四核', 1, '周总监', @now - 60 * @day, @now, 1),
 ('db000000-0000-4000-8000-000000000003', 'REWIND',   'RW-100',        'V1.8.0', '收料伺服模组', 1, '周总监', @now - 60 * @day, @now, 1),
 ('db000000-0000-4000-8000-000000000004', 'REWIND',   'RW-200',        'V2.0.3', '收料伺服模组 · 高速', 1, '周总监', @now - 60 * @day, @now, 1),
 ('db000000-0000-4000-8000-000000000005', 'UNWIND',   'UW-100',        'V1.6.2', '放料模组', 1, '周总监', @now - 60 * @day, @now, 1),
 ('db000000-0000-4000-8000-000000000006', 'UNWIND',   'UW-200',        'V1.9.0', '放料模组 · 大卷径', 1, '周总监', @now - 60 * @day, @now, 1),
 ('db000000-0000-4000-8000-000000000007', 'PLC',      'PLC-S7-1200',   'V4.5',   '西门子 S7-1200', 1, '周总监', @now - 60 * @day, @now, 1),
 ('db000000-0000-4000-8000-000000000008', 'PLC',      'PLC-S7-1500',   'V2.8',   '西门子 S7-1500', 1, '周总监', @now - 60 * @day, @now, 1),
 ('db000000-0000-4000-8000-000000000009', 'HMI',      'HMI-7-TP700',   'V3.2.1', '7 寸触摸屏', 1, '周总监', @now - 60 * @day, @now, 1),
 ('db000000-0000-4000-8000-00000000000a', 'HMI',      'HMI-10-TP1000', 'V3.4.0', '10 寸触摸屏', 1, '周总监', @now - 60 * @day, @now, 1)
ON DUPLICATE KEY UPDATE default_version = VALUES(default_version), spec = VALUES(spec),
       active = 1, updated_at = @now;

-- ---------------------------------------------------------------------------
-- 3. 软件版本库
-- ---------------------------------------------------------------------------
INSERT INTO software_version (version_id, category, model, version_no, version_type, release_date,
       release_note, status, created_by, created_by_role, created_at, updated_at, rev)
VALUES
 ('dc000000-0000-4000-8000-000000000001', 'MAINBOARD', 'MB-FB400-V2', 'V2.4.1', 'FIRMWARE', '2026-10-12',
  '修复低速走料丢步', 'ACTIVE', '李主管', 'ADMIN', @now - 60 * @day, @now, 1),
 ('dc000000-0000-4000-8000-000000000002', 'MAINBOARD', 'MB-FB500-V3', 'V3.1.0', 'FIRMWARE', '2026-11-03',
  '支持 120mm 带宽', 'ACTIVE', '李主管', 'ADMIN', @now - 38 * @day, @now, 1),
 ('dc000000-0000-4000-8000-000000000003', 'PLC', 'PLC-S7-1200', 'V4.5', 'PROGRAM', '2026-09-20',
  '增加断料自动停机', 'ACTIVE', '李主管', 'ADMIN', @now - 80 * @day, @now, 1),
 ('dc000000-0000-4000-8000-000000000004', 'HMI', 'HMI-7-TP700', 'V3.2.1', 'PROGRAM', '2026-10-28',
  '界面改版，字号放大', 'ACTIVE', '李主管', 'ADMIN', @now - 44 * @day, @now, 1)
ON DUPLICATE KEY UPDATE release_note = VALUES(release_note), status = 'ACTIVE', updated_at = @now;

-- ---------------------------------------------------------------------------
-- 4. 订单
-- ---------------------------------------------------------------------------
INSERT INTO orders (order_id, order_no, customer, using_dept, sales_person, debug_person, note,
       source, created_at, updated_at, rev)
VALUES
 ('d8000000-0000-4000-8000-000000000001', 'SO-2026-1187', '华东精密包装有限公司', '贴标车间',
  '陈销售', '张技术', '首批 3 台，含上门调试', 'MANUAL', @now - 20 * @day, @now, 1),
 ('d8000000-0000-4000-8000-000000000002', 'SO-2026-1204', '南方食品机械厂', '二车间',
  '陈销售', '李工', '宽幅标头，需配套 400mm 料盘', 'MANUAL', @now - 12 * @day, @now, 1);

-- ---------------------------------------------------------------------------
-- 5. 设备主档（6 台，覆盖全部状态）
-- ---------------------------------------------------------------------------
INSERT INTO device (device_id, iot_id, plate_no, type_id, type_name_snapshot, type_model_snapshot,
       model, screen_sn, fw_version, status, installed_at, installed_by, shipped_at, location,
       refresh_count, source, is_legacy, legacy_source, legacy_note, legacy_order_no,
       legacy_customer, legacy_receiver, legacy_ship_date, legacy_install_date,
       legacy_registered_at, legacy_registered_by, created_at, updated_at, rev)
VALUES
 -- ① 刚登记，等主管验收
 ('d1000000-0000-4000-8000-000000000001', 'FB400260101', 'FB400260101',
  (SELECT type_id FROM catalog_type WHERE model = 'FB400-30-R-08-300' LIMIT 1), 'FB400-30 标准标头', 'FB400-30-R-08-300',
  'FB400-30-R-08-300', 'SCR-26A0117', 'V2.4.1', 'INSTALLED',
  @now - 3 * @day, '张技术', NULL, '一号车间 A 区', 0, 'MANUAL', 0,
  NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, @now - 3 * @day, @now, 1),

 -- ② 已验收，等出货交接
 ('d1000000-0000-4000-8000-000000000002', 'FB400260102', 'FB400260102',
  (SELECT type_id FROM catalog_type WHERE model = 'FB400-30-R-08-300' LIMIT 1), 'FB400-30 标准标头', 'FB400-30-R-08-300',
  'FB400-30-R-08-300', 'SCR-26A0118', 'V2.4.1', 'ACCEPTED',
  @now - 6 * @day, '张技术', NULL, '成品库 B 架', 0, 'MANUAL', 0,
  NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, @now - 6 * @day, @now, 1),

 -- ③ 已验收 + 已交接（出库）
 ('d1000000-0000-4000-8000-000000000003', 'FB400260103', 'FB400260103',
  (SELECT type_id FROM catalog_type WHERE model = 'FB500-80-L-25-400' LIMIT 1), 'FB500-80 宽幅标头', 'FB500-80-L-25-400',
  'FB500-80-L-25-400', 'SCR-26A0119', 'V3.1.0', 'SHIPPED',
  @now - 12 * @day, '李工', @now - 5 * @day, '已发货', 0, 'MANUAL', 0,
  NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, @now - 12 * @day, @now, 1),

 -- ④ 客户已签收
 ('d1000000-0000-4000-8000-000000000004', 'FB500260201', 'FB500260201',
  (SELECT type_id FROM catalog_type WHERE model = 'FB500-120-R-25-400' LIMIT 1), 'FB500-120 高速标头', 'FB500-120-R-25-400',
  'FB500-120-R-25-400', 'SCR-26A0120', 'V3.1.0', 'DELIVERED',
  @now - 30 * @day, '李工', @now - 20 * @day, '客户现场 · 华东精密', 0, 'MANUAL', 0,
  NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, @now - 30 * @day, @now, 1),

 -- ⑤ 存量补录（不计入本期统计）
 ('d1000000-0000-4000-8000-000000000005', 'FB300250901', 'FB300250901',
  (SELECT type_id FROM catalog_type WHERE model = 'FB300-20-R-05-200' LIMIT 1), 'FB300-20 小盘标头', 'FB300-20-R-05-200',
  'FB300-20-R-05-200', 'SCR-25C0091', 'V1.8.0', 'INSTALLED',
  @now - 400 * @day, '张技术', NULL, '三号车间', 1, 'LEGACY', 1,
  'ERP 老系统', '2025 年前出厂，纸档已归档', 'SO-2024-0912', '老客户 · 恒信包装',
  '刘师傅', '2024-09-12', '2024-09-18', @now - 10 * @day, '周总监', @now - 10 * @day, @now, 1),

 -- ⑥ 有未关闭的售后工单
 ('d1000000-0000-4000-8000-000000000006', 'FB400260104', 'FB400260104',
  (SELECT type_id FROM catalog_type WHERE model = 'FB400-30-R-08-300' LIMIT 1), 'FB400-30 标准标头', 'FB400-30-R-08-300',
  'FB400-30-R-08-300', 'SCR-26A0121', 'V2.4.1', 'INSTALLED',
  @now - 8 * @day, '张技术', NULL, '一号车间 A 区', 0, 'MANUAL', 0,
  NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, @now - 8 * @day, @now, 1);

-- ---------------------------------------------------------------------------
-- 6. 部件版本台账（已验收的 ②③④ 各 5 个 CURRENT 部件）
-- ---------------------------------------------------------------------------
INSERT INTO device_component (comp_id, device_id, category, model, hw_version, fw_version,
       program_version, serial_no, vendor, status, source, installed_at, recorded_by, recorded_at,
       version_no, version_source, rev)
VALUES
 ('d2000000-0000-4000-8000-000000000001', 'd1000000-0000-4000-8000-000000000002', 'MAINBOARD', 'MB-FB400-V2', 'HW1.2', 'V2.4.1', NULL, 'MB26A0211', '自主研发', 'CURRENT', 'AS_BUILT', @now - 6 * @day, '张技术', @now - 6 * @day, 'V2.4.1', 'FIRMWARE', 1),
 ('d2000000-0000-4000-8000-000000000002', 'd1000000-0000-4000-8000-000000000002', 'REWIND',    'RW-100',      'HW1.0', 'V1.8.0', NULL, 'RW26A0342', '汇川',     'CURRENT', 'AS_BUILT', @now - 6 * @day, '张技术', @now - 6 * @day, 'V1.8.0', 'FIRMWARE', 1),
 ('d2000000-0000-4000-8000-000000000003', 'd1000000-0000-4000-8000-000000000002', 'UNWIND',    'UW-100',      'HW1.0', 'V1.6.2', NULL, 'UW26A0288', '汇川',     'CURRENT', 'AS_BUILT', @now - 6 * @day, '张技术', @now - 6 * @day, 'V1.6.2', 'FIRMWARE', 1),
 ('d2000000-0000-4000-8000-000000000004', 'd1000000-0000-4000-8000-000000000002', 'PLC',       'PLC-S7-1200', 'HW2.0', NULL, 'V4.5', 'PLC26A0105', '西门子', 'CURRENT', 'AS_BUILT', @now - 6 * @day, '张技术', @now - 6 * @day, 'V4.5', 'PROGRAM', 1),
 ('d2000000-0000-4000-8000-000000000005', 'd1000000-0000-4000-8000-000000000002', 'HMI',       'HMI-7-TP700', 'HW1.1', NULL, 'V3.2.1', 'HMI26A0077', '威纶通', 'CURRENT', 'AS_BUILT', @now - 6 * @day, '张技术', @now - 6 * @day, 'V3.2.1', 'PROGRAM', 1),

 ('d2000000-0000-4000-8000-000000000011', 'd1000000-0000-4000-8000-000000000003', 'MAINBOARD', 'MB-FB500-V3', 'HW1.0', 'V3.1.0', NULL, 'MB26B0311', '自主研发', 'CURRENT', 'AS_BUILT', @now - 12 * @day, '李工', @now - 12 * @day, 'V3.1.0', 'FIRMWARE', 1),
 ('d2000000-0000-4000-8000-000000000012', 'd1000000-0000-4000-8000-000000000003', 'REWIND',    'RW-200',      'HW1.0', 'V2.0.3', NULL, 'RW26B0402', '汇川',     'CURRENT', 'AS_BUILT', @now - 12 * @day, '李工', @now - 12 * @day, 'V2.0.3', 'FIRMWARE', 1),
 ('d2000000-0000-4000-8000-000000000013', 'd1000000-0000-4000-8000-000000000003', 'UNWIND',    'UW-200',      'HW1.0', 'V1.9.0', NULL, 'UW26B0355', '汇川',     'CURRENT', 'AS_BUILT', @now - 12 * @day, '李工', @now - 12 * @day, 'V1.9.0', 'FIRMWARE', 1),
 ('d2000000-0000-4000-8000-000000000014', 'd1000000-0000-4000-8000-000000000003', 'PLC',       'PLC-S7-1500', 'HW2.0', NULL, 'V2.8', 'PLC26B0210', '西门子', 'CURRENT', 'AS_BUILT', @now - 12 * @day, '李工', @now - 12 * @day, 'V2.8', 'PROGRAM', 1),
 ('d2000000-0000-4000-8000-000000000015', 'd1000000-0000-4000-8000-000000000003', 'HMI',       'HMI-10-TP1000', 'HW1.0', NULL, 'V3.4.0', 'HMI26B0118', '威纶通', 'CURRENT', 'AS_BUILT', @now - 12 * @day, '李工', @now - 12 * @day, 'V3.4.0', 'PROGRAM', 1),

 ('d2000000-0000-4000-8000-000000000021', 'd1000000-0000-4000-8000-000000000004', 'MAINBOARD', 'MB-FB500-V3', 'HW1.0', 'V3.1.0', NULL, 'MB26B0399', '自主研发', 'CURRENT', 'AS_BUILT', @now - 30 * @day, '李工', @now - 30 * @day, 'V3.1.0', 'FIRMWARE', 1),
 ('d2000000-0000-4000-8000-000000000022', 'd1000000-0000-4000-8000-000000000004', 'REWIND',    'RW-200',      'HW1.0', 'V2.0.3', NULL, 'RW26B0488', '汇川',     'CURRENT', 'AS_BUILT', @now - 30 * @day, '李工', @now - 30 * @day, 'V2.0.3', 'FIRMWARE', 1),
 ('d2000000-0000-4000-8000-000000000023', 'd1000000-0000-4000-8000-000000000004', 'UNWIND',    'UW-200',      'HW1.0', 'V1.9.0', NULL, 'UW26B0401', '汇川',     'CURRENT', 'AS_BUILT', @now - 30 * @day, '李工', @now - 30 * @day, 'V1.9.0', 'FIRMWARE', 1),
 ('d2000000-0000-4000-8000-000000000024', 'd1000000-0000-4000-8000-000000000004', 'PLC',       'PLC-S7-1500', 'HW2.0', NULL, 'V2.8', 'PLC26B0233', '西门子', 'CURRENT', 'AS_BUILT', @now - 30 * @day, '李工', @now - 30 * @day, 'V2.8', 'PROGRAM', 1),
 ('d2000000-0000-4000-8000-000000000025', 'd1000000-0000-4000-8000-000000000004', 'HMI',       'HMI-10-TP1000', 'HW1.0', NULL, 'V3.4.0', 'HMI26B0142', '威纶通', 'CURRENT', 'AS_BUILT', @now - 30 * @day, '李工', @now - 30 * @day, 'V3.4.0', 'PROGRAM', 1);

-- ---------------------------------------------------------------------------
-- 7. 主管验收（②③④）
-- ---------------------------------------------------------------------------
INSERT INTO acceptance (acceptance_id, device_id, result, summary, accepted_by, accepted_by_role,
       accepted_at, created_at, video_file, photo_file, rev)
VALUES
 ('d3000000-0000-4000-8000-000000000001', 'd1000000-0000-4000-8000-000000000002', 'PASS',
  '走料顺畅，张紧正常，打码位置偏差 0.3mm 以内', '李主管', 'ADMIN',
  @now - 5 * @day, @now - 5 * @day, 'accept_video_102.mp4', 'accept_photo_102.jpg', 1),
 ('d3000000-0000-4000-8000-000000000002', 'd1000000-0000-4000-8000-000000000003', 'PASS',
  '宽幅走料无跑偏，25 工位逐个验证通过', '李主管', 'ADMIN',
  @now - 8 * @day, @now - 8 * @day, 'accept_video_103.mp4', 'accept_photo_103.jpg', 1),
 ('d3000000-0000-4000-8000-000000000003', 'd1000000-0000-4000-8000-000000000004', 'PASS',
  '高速档 120m/min 稳定运行 30 分钟', '李主管', 'ADMIN',
  @now - 25 * @day, @now - 25 * @day, 'accept_video_201.mp4', 'accept_photo_201.jpg', 1);

-- ---------------------------------------------------------------------------
-- 8. 出货交接（③④）
-- ---------------------------------------------------------------------------
INSERT INTO shipment (shipment_id, device_id, receiver, receiver_phone, note, received_at,
       created_by, created_at, rev)
VALUES
 ('d4000000-0000-4000-8000-000000000001', 'd1000000-0000-4000-8000-000000000003',
  '王工', '13800138001', '随车带走 2 套备用料盘', @now - 5 * @day, '李主管', @now - 5 * @day, 1),
 ('d4000000-0000-4000-8000-000000000002', 'd1000000-0000-4000-8000-000000000004',
  '刘经理', '13900139002', '客户现场签收，含上门调试', @now - 20 * @day, '李主管', @now - 20 * @day, 1);

-- ---------------------------------------------------------------------------
-- 9. 订单绑定（③④）
-- ---------------------------------------------------------------------------
INSERT INTO device_order_binding (binding_id, device_id, order_id, order_no_snapshot,
       customer_snapshot, using_dept_snapshot, sales_person_snapshot, debug_person_snapshot,
       bound_at, bound_by, rev)
VALUES
 ('d9000000-0000-4000-8000-000000000001', 'd1000000-0000-4000-8000-000000000003',
  'd8000000-0000-4000-8000-000000000001', 'SO-2026-1187', '华东精密包装有限公司', '贴标车间',
  '陈销售', '张技术', @now - 12 * @day, '张技术', 1),
 ('d9000000-0000-4000-8000-000000000002', 'd1000000-0000-4000-8000-000000000004',
  'd8000000-0000-4000-8000-000000000002', 'SO-2026-1204', '南方食品机械厂', '二车间',
  '陈销售', '李工', @now - 30 * @day, '李工', 1);

-- ---------------------------------------------------------------------------
-- 10. 售后工单（⑥ 未关闭；④ 已关闭）
-- ---------------------------------------------------------------------------
INSERT INTO aftersales (ticket_id, ticket_no, device_id, order_no_snapshot, issue_type, issue,
       contact, contact_phone, owner, status, follow_up, opened_at, closed_at,
       created_by, source, updated_at, rev)
VALUES
 ('d5000000-0000-4000-8000-000000000001', 'AS-20261205-001',
  'd1000000-0000-4000-8000-000000000006', 'SO-2026-1187', '走料异常',
  '贴标时偶尔偏移 2mm，低速档更明显', '赵班长', '13700137003', '张技术', 'OPEN',
  '已电话沟通，怀疑压轮压力不足', @now - 2 * @day, NULL, '赵班长', 'MANUAL', @now, 1),
 ('d5000000-0000-4000-8000-000000000002', 'AS-20261120-002',
  'd1000000-0000-4000-8000-000000000004', 'SO-2026-1204', 'HMI 报警',
  '触摸屏偶发通讯超时报警', '刘经理', '13900139002', '李工', 'CLOSED',
  '更换通讯线缆后连续运行 48 小时无报警', @now - 18 * @day, @now - 15 * @day,
  '刘经理', 'MANUAL', @now, 1);

INSERT INTO aftersales_track (track_id, ticket_id, content, actor_name, at, created_at, rev)
VALUES
 ('d6000000-0000-4000-8000-000000000001', 'd5000000-0000-4000-8000-000000000001',
  '客户报修：走料偏移，已记录并派单给张技术', '李主管', @now - 2 * @day, @now - 2 * @day, 1),
 ('d6000000-0000-4000-8000-000000000002', 'd5000000-0000-4000-8000-000000000001',
  '电话初步判断压轮压力不足，约明天上门', '张技术', @now - 1 * @day, @now - 1 * @day, 1),
 ('d6000000-0000-4000-8000-000000000003', 'd5000000-0000-4000-8000-000000000002',
  '现场确认通讯线缆接触不良，已更换', '李工', @now - 16 * @day, @now - 16 * @day, 1),
 ('d6000000-0000-4000-8000-000000000004', 'd5000000-0000-4000-8000-000000000002',
  '连续运行 48 小时无报警，工单关闭', '李工', @now - 15 * @day, @now - 15 * @day, 1);

-- ---------------------------------------------------------------------------
-- 11. 任务分配（交货负责人 / 售后负责人）
-- ---------------------------------------------------------------------------
INSERT INTO assignment (assignment_id, device_id, ticket_id, kind, assignee, assigned_by,
       assigned_by_role, assigned_at, note, status, rev)
VALUES
 ('dd000000-0000-4000-8000-000000000001', 'd1000000-0000-4000-8000-000000000002', NULL,
  'DELIVERY', '李工', '李主管', 'ADMIN', @now - 4 * @day, '验收已过，安排出货', 'ACTIVE', 1),
 ('dd000000-0000-4000-8000-000000000002', 'd1000000-0000-4000-8000-000000000006',
  'd5000000-0000-4000-8000-000000000001', 'AFTERSALES', '张技术', '李主管', 'ADMIN',
  @now - 2 * @day, '上门排查走料偏移', 'ACTIVE', 1);

-- ---------------------------------------------------------------------------
-- 12. 设备事件时间轴
-- ---------------------------------------------------------------------------
INSERT INTO device_event (event_id, device_id, event_type, title, detail, at, by_name, role, rev)
VALUES
 ('d7000000-0000-4000-8000-000000000001', 'd1000000-0000-4000-8000-000000000001', 'REGISTER', '技术员登记', '扫码登记，型号 FB400-30-R-08-300', @now - 3 * @day, '张技术', 'TECH', 1),
 ('d7000000-0000-4000-8000-000000000002', 'd1000000-0000-4000-8000-000000000002', 'REGISTER', '技术员登记', '扫码登记，型号 FB400-30-R-08-300', @now - 6 * @day, '张技术', 'TECH', 1),
 ('d7000000-0000-4000-8000-000000000003', 'd1000000-0000-4000-8000-000000000002', 'ACCEPT', '主管验收通过', '视频 + 照片已归档，走料偏差 0.3mm', @now - 5 * @day, '李主管', 'ADMIN', 1),
 ('d7000000-0000-4000-8000-000000000004', 'd1000000-0000-4000-8000-000000000003', 'REGISTER', '技术员登记', '扫码登记，型号 FB500-80-L-25-400', @now - 12 * @day, '李工', 'TECH', 1),
 ('d7000000-0000-4000-8000-000000000005', 'd1000000-0000-4000-8000-000000000003', 'ACCEPT', '主管验收通过', '25 工位逐个验证通过', @now - 8 * @day, '李主管', 'ADMIN', 1),
 ('d7000000-0000-4000-8000-000000000006', 'd1000000-0000-4000-8000-000000000003', 'SHIP', '出货交接', '接货人 王工，随车 2 套备用料盘', @now - 5 * @day, '李主管', 'ADMIN', 1),
 ('d7000000-0000-4000-8000-000000000007', 'd1000000-0000-4000-8000-000000000004', 'REGISTER', '技术员登记', '扫码登记，型号 FB500-120-R-25-400', @now - 30 * @day, '李工', 'TECH', 1),
 ('d7000000-0000-4000-8000-000000000008', 'd1000000-0000-4000-8000-000000000004', 'ACCEPT', '主管验收通过', '高速档 120m/min 稳定 30 分钟', @now - 25 * @day, '李主管', 'ADMIN', 1),
 ('d7000000-0000-4000-8000-000000000009', 'd1000000-0000-4000-8000-000000000004', 'SHIP', '出货交接', '客户现场签收，含上门调试', @now - 20 * @day, '李主管', 'ADMIN', 1),
 ('d7000000-0000-4000-8000-00000000000a', 'd1000000-0000-4000-8000-000000000005', 'LEGACY', '存量补录', '2025 年前出厂，纸档归档，按存量录入', @now - 10 * @day, '周总监', 'SUPER', 1),
 ('d7000000-0000-4000-8000-00000000000b', 'd1000000-0000-4000-8000-000000000006', 'REGISTER', '技术员登记', '扫码登记，型号 FB400-30-R-08-300', @now - 8 * @day, '张技术', 'TECH', 1),
 ('d7000000-0000-4000-8000-00000000000c', 'd1000000-0000-4000-8000-000000000006', 'REPAIR', '客户报修', '走料偶发偏移 2mm，已开工单 AS-20261205-001', @now - 2 * @day, '赵班长', 'PUBLIC', 1);

-- ---------------------------------------------------------------------------
-- 13. 补写变更日志：App 拉取时靠 seq 递增拿到这些行
-- ---------------------------------------------------------------------------
INSERT INTO sync_change (entity, entity_id, op, rev, origin_client, at)
SELECT 'catalog_type', type_id, 'CREATE', rev, NULL, @now
  FROM catalog_type WHERE type_id LIKE 'd_000000-0000-4000-8000-%';
INSERT INTO sync_change (entity, entity_id, op, rev, origin_client, at)
SELECT 'component_catalog', catalog_id, 'CREATE', rev, NULL, @now
  FROM component_catalog WHERE catalog_id LIKE 'd_000000-0000-4000-8000-%';
INSERT INTO sync_change (entity, entity_id, op, rev, origin_client, at)
SELECT 'software_version', version_id, 'CREATE', rev, NULL, @now
  FROM software_version WHERE version_id LIKE 'd_000000-0000-4000-8000-%';
INSERT INTO sync_change (entity, entity_id, op, rev, origin_client, at)
SELECT 'orders', order_id, 'CREATE', rev, NULL, @now
  FROM orders WHERE order_id LIKE 'd_000000-0000-4000-8000-%';
INSERT INTO sync_change (entity, entity_id, op, rev, origin_client, at)
SELECT 'device', device_id, 'CREATE', rev, NULL, @now
  FROM device WHERE device_id LIKE 'd_000000-0000-4000-8000-%';
INSERT INTO sync_change (entity, entity_id, op, rev, origin_client, at)
SELECT 'device_component', comp_id, 'CREATE', rev, NULL, @now
  FROM device_component WHERE comp_id LIKE 'd_000000-0000-4000-8000-%';
INSERT INTO sync_change (entity, entity_id, op, rev, origin_client, at)
SELECT 'acceptance', acceptance_id, 'CREATE', rev, NULL, @now
  FROM acceptance WHERE acceptance_id LIKE 'd_000000-0000-4000-8000-%';
INSERT INTO sync_change (entity, entity_id, op, rev, origin_client, at)
SELECT 'shipment', shipment_id, 'CREATE', rev, NULL, @now
  FROM shipment WHERE shipment_id LIKE 'd_000000-0000-4000-8000-%';
INSERT INTO sync_change (entity, entity_id, op, rev, origin_client, at)
SELECT 'device_order_binding', binding_id, 'CREATE', rev, NULL, @now
  FROM device_order_binding WHERE binding_id LIKE 'd_000000-0000-4000-8000-%';
INSERT INTO sync_change (entity, entity_id, op, rev, origin_client, at)
SELECT 'aftersales', ticket_id, 'CREATE', rev, NULL, @now
  FROM aftersales WHERE ticket_id LIKE 'd_000000-0000-4000-8000-%';
INSERT INTO sync_change (entity, entity_id, op, rev, origin_client, at)
SELECT 'aftersales_track', track_id, 'CREATE', rev, NULL, @now
  FROM aftersales_track WHERE track_id LIKE 'd_000000-0000-4000-8000-%';
INSERT INTO sync_change (entity, entity_id, op, rev, origin_client, at)
SELECT 'assignment', assignment_id, 'CREATE', rev, NULL, @now
  FROM assignment WHERE assignment_id LIKE 'd_000000-0000-4000-8000-%';
INSERT INTO sync_change (entity, entity_id, op, rev, origin_client, at)
SELECT 'device_event', event_id, 'CREATE', rev, NULL, @now
  FROM device_event WHERE event_id LIKE 'd_000000-0000-4000-8000-%';

-- ---------------------------------------------------------------------------
-- 14. 自检
-- ---------------------------------------------------------------------------
SELECT '设备' AS 项, COUNT(*) AS 数量 FROM device WHERE device_id LIKE 'd_000000-0000-4000-8000-%'
UNION ALL SELECT '部件版本', COUNT(*) FROM device_component WHERE comp_id LIKE 'd_000000-0000-4000-8000-%'
UNION ALL SELECT '验收', COUNT(*) FROM acceptance WHERE acceptance_id LIKE 'd_000000-0000-4000-8000-%'
UNION ALL SELECT '交接', COUNT(*) FROM shipment WHERE shipment_id LIKE 'd_000000-0000-4000-8000-%'
UNION ALL SELECT '售后工单', COUNT(*) FROM aftersales WHERE ticket_id LIKE 'd_000000-0000-4000-8000-%'
UNION ALL SELECT '工单跟踪', COUNT(*) FROM aftersales_track WHERE track_id LIKE 'd_000000-0000-4000-8000-%'
UNION ALL SELECT '事件', COUNT(*) FROM device_event WHERE event_id LIKE 'd_000000-0000-4000-8000-%'
UNION ALL SELECT '变更日志', COUNT(*) FROM sync_change WHERE entity_id LIKE 'd_000000-0000-4000-8000-%';

SELECT iot_id AS 机身码, type_model_snapshot AS 型号, status AS 状态,
       IF(is_legacy = 1, '存量', '本期') AS 类型, location AS 位置
  FROM device WHERE device_id LIKE 'd_000000-0000-4000-8000-%' ORDER BY iot_id;
