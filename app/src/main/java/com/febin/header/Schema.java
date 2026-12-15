package com.febin.header;

/** 表结构与业务字典。所有主键为 UUID，时间统一存 epoch millis。
 *  V3：扫码流水 + 上系统前已出货的存量设备补录。
 *  V4：软件版本受控 —— 版本库由主管上传登记，技术员只能从中选填，不能自造版本号。
 *  V5：技术员登记时设备已调试好 → 主管验收通过才能出货交接；主管负责售后与交货并可指派负责人；
 *      版本只按五大核心部件管理，取消「整机软件版本」。 */
public final class Schema {

    public static final String DB_NAME = "header_registry.db";
    // V6：主管验收必须留「验收视频 + 验收照片」两个附件（沿用 handover_doc 的 SHA-256 归档）
    // V7：技术员复机登记改为「先向主管 / 总监申请，批准后才能复机」
    // V8：型号图片库 —— 后期按型号上传设备图片，选型成功后显示该型号对应的图片
    // V9：接入服务端同步
    // V10：型号与配件拆成四个子页面（标头类型 / 配件 / 核心部件型号 / 版本兼容规则），
    //      四张表字段对齐：都带 image_path、sort_no、updated_by、updated_at
    public static final int DB_VERSION = 12;

    // ---- 角色：只有四类 ----
    public static final String R_SUPER = "SUPER";   // 超级管理员（总监）
    public static final String R_ADMIN = "ADMIN";   // 管理员（主管）
    public static final String R_TECH = "TECH";     // 技术员
    public static final String R_PUBLIC = "PUBLIC"; // 公开账户

    public static final String[] ROLES = {R_SUPER, R_ADMIN, R_TECH, R_PUBLIC};

    public static String roleLabel(String role) {
        switch (role == null ? "" : role) {
            case R_SUPER: return "超级管理员（总监）";
            case R_ADMIN: return "管理员（主管）";
            case R_TECH: return "技术员";
            case R_PUBLIC: return "公开账户";
            default: return role == null ? "" : role;
        }
    }

    // ---- 账号状态 ----
    public static final String U_PENDING = "PENDING";
    public static final String U_ACTIVE = "ACTIVE";
    public static final String U_DISABLED = "DISABLED";

    // ---- 设备状态：安装完成与出货是两个独立时间点 ----
    public static final String S_INSTALLED = "INSTALLED";        // 安装完成 · 待出货
    public static final String S_BOUND = "BOUND";                // 已绑订单 · 待出货
    public static final String S_COMMISSIONING = "COMMISSIONING";
    public static final String S_COMMISSIONED = "COMMISSIONED";  // 旧版调试状态，仅兼容历史数据
    // V5：技术员登记时设备已调试好，主管直接验收；验收通过前禁止出货交接
    public static final String S_ACCEPTED = "ACCEPTED";          // 主管验收通过 · 待交接
    public static final String S_SHIPPED = "SHIPPED";
    public static final String S_DELIVERED = "DELIVERED";
    public static final String S_SCRAPPED = "SCRAPPED";
    /** V15.9 库存口径：已入库（旧设备补录 / 回收再入库用），此时还没出货，但不算「待办」。 */
    public static final String S_IN_STOCK = "IN_STOCK";

    public static String statusLabel(String s) {
        switch (s == null ? "" : s) {
            case S_INSTALLED: return "安装完成 · 待出货";
            case S_BOUND: return "已绑订单 · 待出货";
            case S_COMMISSIONING: return "调试中（旧版）";
            case S_COMMISSIONED: return "调试完成 · 待出货（旧版）";
            case S_ACCEPTED: return "主管验收通过 · 待交接";
            case S_SHIPPED: return "已出货";
            case S_DELIVERED: return "已交付";
            case S_IN_STOCK: return "已入库";
            case S_SCRAPPED: return "已停用";
            default: return s == null ? "" : s;
        }
    }

    public static boolean isWaiting(String s) {
        return S_INSTALLED.equals(s) || S_BOUND.equals(s)
                || S_COMMISSIONED.equals(s) || S_ACCEPTED.equals(s);
    }

    // ---- 交接资料类型 ----
    public static final String D_ORDER_PHOTO = "ORDER_PHOTO";        // 订单拍照
    public static final String D_COMMISSION_VIDEO = "COMMISSION_VIDEO"; // 调试视频
    public static final String D_GOODS_PHOTO = "GOODS_PHOTO";        // 货物照片
    public static final String D_OUTBOUND = "OUTBOUND_DOC";          // 出库单
    public static final String D_SIGNATURE = "RECEIVER_SIGNATURE";   // 接货人签字
    public static final String D_HANDOVER = "HANDOVER";              // 其他交接资料
    public static final String D_CATALOG_IMAGE = "CATALOG_IMAGE";    // 目录图片
    public static final String D_LEGACY_EVIDENCE = "LEGACY_EVIDENCE";// 存量设备纸质凭证
    public static final String D_ACCEPT_VIDEO = "ACCEPTANCE_VIDEO";  // V6 主管验收视频
    public static final String D_ACCEPT_PHOTO = "ACCEPTANCE_PHOTO";  // V6 主管验收照片

    public static String docLabel(String t) {
        switch (t == null ? "" : t) {
            case D_ORDER_PHOTO: return "订单照片";
            case D_COMMISSION_VIDEO: return "调试视频";
            case D_GOODS_PHOTO: return "货物照片";
            case D_OUTBOUND: return "出库单";
            case D_SIGNATURE: return "接货人签字";
            case D_HANDOVER: return "交接资料";
            case D_CATALOG_IMAGE: return "目录图片";
            case D_LEGACY_EVIDENCE: return "存量补录凭证";
            case D_ACCEPT_VIDEO: return "主管验收视频";
            case D_ACCEPT_PHOTO: return "主管验收照片";
            default: return t == null ? "" : t;
        }
    }

    // ---- 操作码（权限矩阵用；旧码保留以兼容台账页面）----
    public static final String OP_DEVICE_CREATE = "device.create";
    public static final String OP_DEVICE_EDIT = "device.edit";
    public static final String OP_DEVICE_SHIP = "device.ship";
    public static final String OP_DEVICE_VIEW = "device.view";
    public static final String OP_ORDER_EDIT = "order.edit";
    public static final String OP_ORDER_VIEW = "order.view";
    public static final String OP_BIND = "binding.edit";
    /**
     * 已废弃：V5 起登记时设备已调试好，不再有独立「调试登记」环节。
     * 常量保留只为兼容旧引用，任何角色都不授予此权限。
     */
    public static final String OP_COMMISSION = "commissioning.edit";
    public static final String OP_DOC_ADD = "doc.add";
    public static final String OP_TICKET_EDIT = "ticket.edit";
    public static final String OP_TICKET_CREATE = "ticket.create";
    public static final String OP_TICKET_VIEW = "ticket.view";
    public static final String OP_EXPORT = "data.export";
    public static final String OP_AUDIT_VIEW = "audit.view";
    public static final String OP_CATALOG_EDIT = "catalog.edit";
    public static final String OP_CATALOG_VIEW = "catalog.view";
    public static final String OP_USER_MANAGE = "user.manage";
    public static final String OP_HANDOVER = "handover.edit";
    public static final String OP_REFRESH = "device.refresh";
    public static final String OP_SCAN_LOOKUP = "scan.lookup";       // 扫码调档
    public static final String OP_SCAN_LOG_VIEW = "scan.log.view";   // 扫描记录台账
    public static final String OP_LEGACY_CREATE = "legacy.create";   // 存量设备补录
    public static final String OP_COMPONENT_EDIT = "component.edit"; // 核心部件版本维护
    public static final String OP_COMPONENT_RULE = "component.rule"; // 兼容规则维护
    public static final String OP_VERSION_MANAGE = "version.manage";  // 主管上传登记软件版本库
    public static final String OP_VERSION_VIEW = "version.view";      // 查看版本库
    public static final String OP_VERSION_SELECT = "version.select";  // 技术员在设备/部件上选填软件版本
    // V5：主管验收 + 主管分配售后 / 交货负责人
    public static final String OP_ACCEPT = "acceptance.edit";
    public static final String OP_ASSIGN = "assignment.edit";
    // V7：复机登记改为申请-审批制。申请（技术员/主管/总监），审批（主管/总监）
    public static final String OP_REFRESH_APPLY = "refresh.apply";
    public static final String OP_REFRESH_APPROVE = "refresh.approve";
    // V8：型号图片库。上传（现场实拍 / 相册选图）技术员也能做；删除只留给主管与总监
    public static final String OP_MODEL_PHOTO_EDIT = "model.photo.edit";
    public static final String OP_MODEL_PHOTO_MANAGE = "model.photo.manage";

    // ---- V7 复机申请状态 ----
    public static final String RR_PENDING = "PENDING";      // 待审批
    public static final String RR_APPROVED = "APPROVED";    // 已批准 · 待技术员复机
    public static final String RR_REJECTED = "REJECTED";    // 已驳回
    public static final String RR_USED = "USED";            // 已用于复机登记

    public static String refreshRequestLabel(String s) {
        switch (s == null ? "" : s) {
            case RR_PENDING: return "待审批";
            case RR_APPROVED: return "已批准 · 可复机";
            case RR_REJECTED: return "已驳回";
            case RR_USED: return "已完成复机";
            default: return s == null ? "" : s;
        }
    }

    // ---- 事件类型 ----
    public static final String E_REGISTER = "REGISTER";
    public static final String E_BIND = "BIND";
    public static final String E_COMMISSION = "COMMISSION";
    public static final String E_SHIP = "SHIP";
    public static final String E_TICKET = "TICKET";
    public static final String E_REFRESH = "REFRESH";       // 系统刷新 / 复机
    public static final String E_ALIAS = "ALIAS";           // 物联ID 变更
    public static final String E_LEGACY = "LEGACY_IMPORT";  // 上系统前已出货，历史补录
    public static final String E_SCAN = "SCAN";             // 扫码调档
    public static final String E_COMPONENT = "COMPONENT";   // 核心部件更换 / 版本变更
    public static final String E_VERSION = "SW_VERSION";    // 软件版本选填 / 版本库登记
    public static final String E_ACCEPT = "ACCEPTANCE";     // 主管验收
    public static final String E_ASSIGN = "ASSIGNMENT";     // 主管指派负责人
    public static final String E_CATALOG = "CATALOG";       // 总监补选标头类型 / 配件

    // ---- V5：主管分配的任务类别 ----
    public static final String K_AFTERSALES = "AFTERSALES"; // 谁负责售后
    public static final String K_DELIVERY = "DELIVERY";     // 谁负责交货
    public static final String[] ASSIGN_KINDS = {K_AFTERSALES, K_DELIVERY};

    public static String assignKindLabel(String k) {
        if (K_AFTERSALES.equals(k)) return "售后负责人";
        if (K_DELIVERY.equals(k)) return "交货负责人";
        return k == null ? "" : k;
    }

    // ---- 核心部件类别：版本维护的五件套 ----
    public static final String C_MAINBOARD = "MAINBOARD";  // 主板
    public static final String C_REWIND = "REWIND";        // 收卷
    public static final String C_UNWIND = "UNWIND";        // 放卷
    public static final String C_PLC = "PLC";              // PLC
    public static final String C_HMI = "HMI";              // HMI 触摸屏

    public static final String[] COMPONENT_CATEGORIES = {
            C_MAINBOARD, C_REWIND, C_UNWIND, C_PLC, C_HMI
    };

    /** 旧版「整机系统」类别：V5 起不再使用，仅用于识别历史数据。 */
    public static final String C_WHOLE = "WHOLE";

    /** V5：软件版本只按五大核心部件登记，业务上不存在「整机软件版本」。 */
    public static final String[] SOFTWARE_CATEGORIES = {
            C_MAINBOARD, C_REWIND, C_UNWIND, C_PLC, C_HMI
    };

    public static String componentLabel(String c) {
        switch (c == null ? "" : c) {
            case C_MAINBOARD: return "主板";
            case C_REWIND: return "收卷";
            case C_UNWIND: return "放卷";
            case C_PLC: return "PLC";
            case C_HMI: return "HMI 触摸屏";
            case C_WHOLE: return "整机系统";
            default: return c == null ? "" : c;
        }
    }

    // ---- V4：软件版本库（主管上传登记）----
    /** 版本类型：决定选填后落到「固件版本」还是「程序版本」。 */
    public static final String VT_FIRMWARE = "FIRMWARE";
    public static final String VT_PLC_PROGRAM = "PLC_PROGRAM";
    public static final String VT_HMI_PROGRAM = "HMI_PROGRAM";
    public static final String VT_SYSTEM = "SYSTEM";

    /** V5：整机系统软件类型停用（历史条目只读保留）。 */
    public static final String[] VERSION_TYPES = {
            VT_FIRMWARE, VT_PLC_PROGRAM, VT_HMI_PROGRAM
    };

    public static String versionTypeLabel(String t) {
        switch (t == null ? "" : t) {
            case VT_FIRMWARE: return "固件";
            case VT_PLC_PROGRAM: return "PLC 程序";
            case VT_HMI_PROGRAM: return "HMI 程序";
            case VT_SYSTEM: return "整机系统软件";
            default: return t == null ? "" : t;
        }
    }

    /** 版本库条目状态：只停用不删除，历史档案里的版本快照不受影响。 */
    public static final String V_ACTIVE = "ACTIVE";
    public static final String V_DISABLED = "DISABLED";

    public static String versionStatusLabel(String s) {
        return V_DISABLED.equals(s) ? "已停用" : "启用中";
    }

    /** 版本来源：LIBRARY=技术员从主管登记的版本库选填；MANUAL_LEGACY=历史手填（只读保留）。 */
    public static final String VS_LIBRARY = "LIBRARY";
    public static final String VS_MANUAL_LEGACY = "MANUAL_LEGACY";
    public static final String VS_NONE = "";

    public static String versionSourceLabel(String s) {
        if (VS_LIBRARY.equals(s)) return "主管登记版本库（技术员选填）";
        if (VS_MANUAL_LEGACY.equals(s)) return "历史手填 / 存量补录（只读）";
        return "未选填";
    }

    /** 部件记录来源：出厂配置 / 现场更换 / 存量补录 / 刷新复机。 */
    public static final String CP_AS_BUILT = "AS_BUILT";
    public static final String CP_REPLACED = "FIELD_REPLACE";
    public static final String CP_LEGACY = "LEGACY_IMPORT";
    public static final String CP_REFRESH = "REFRESH";

    public static String componentSourceLabel(String s) {
        switch (s == null ? "" : s) {
            case CP_AS_BUILT: return "出厂配置";
            case CP_REPLACED: return "现场更换";
            case CP_LEGACY: return "存量补录";
            case CP_REFRESH: return "刷新复机";
            default: return s == null ? "" : s;
        }
    }

    // ---- 数据来源（ERP 对接预留）----
    public static final String SRC_MANUAL = "MANUAL";
    public static final String SRC_ERP = "ERP";
    public static final String SRC_LEGACY = "LEGACY_IMPORT";

    // ---- 扫码命中方式 / 用途 ----
    public static final String M_CURRENT = "CURRENT";       // 命中当前物联ID

    /** 售后工单的故障类型（报修向导与档案「售后」页共用一份，别两处各写一套）。 */
    public static final String[] TICKET_ISSUES = {
            "设备无法开机", "触摸屏显示异常", "物联通讯中断",
            "贴标位置偏差", "异响 / 机械故障", "其他问题"
    };
    public static final String M_ALIAS = "ALIAS";           // 命中刷新前的历史物联ID
    public static final String M_PLATE = "PLATE";           // 命中物联ID号
    public static final String M_LEGACY_ORDER = "LEGACY_ORDER"; // 命中存量设备旧订单号
    public static final String M_NONE = "NONE";             // 未命中

    public static String matchLabel(String m) {
        switch (m == null ? "" : m) {
            case M_CURRENT: return "当前物联ID";
            case M_ALIAS: return "历史物联ID（别名）";
            case M_PLATE: return "物联ID号";
            case M_LEGACY_ORDER: return "存量设备旧订单号";
            default: return "没查到（台账里还没有）";
        }
    }

    public static String purposeLabel(String p) {
        switch (p == null ? "" : p) {
            case "REGISTER": return "登记新设备";
            case "LOOKUP": return "扫码调档";
            case "REPAIR": return "扫码报修";
            case "REFRESH": return "刷新复机";
            case "LEGACY": return "存量补录";
            default: return p == null ? "" : p;
        }
    }

    /** 存量补录可选的数据来源（纸质台账 / 旧表格 / 现场盘点等）。 */
    public static final String[] LEGACY_SOURCES = {
            "纸质台账", "旧 Excel 台账", "客户回访记录", "仓库盘点", "售后工单反查", "其他"
    };

    public static final String[] DDL = new String[] {

        // 注册账号：公开账户免审批，其他角色由总监审批
        "CREATE TABLE IF NOT EXISTS app_user (" +
            "user_id TEXT PRIMARY KEY," +
            "username TEXT NOT NULL UNIQUE," +
            "name TEXT NOT NULL," +
            "password_hash TEXT NOT NULL," +
            "role TEXT NOT NULL," +
            "status TEXT NOT NULL DEFAULT 'PENDING'," +
            "approved_by TEXT," +
            "external_id TEXT," +
            "created_at INTEGER NOT NULL)",

        // 兼容旧台账页面的人员字典（V2 不再写入）
        "CREATE TABLE IF NOT EXISTS staff (" +
            "staff_id TEXT PRIMARY KEY," +
            "name TEXT NOT NULL," +
            "role TEXT NOT NULL," +
            "active INTEGER NOT NULL DEFAULT 1," +
            "external_id TEXT," +
            "created_at INTEGER NOT NULL)",

        // 标头类型 / 配件目录：只有总监能维护，含型号与图片
        // V10：四张目录表统一带 sort_no（手工排序，0 表示按名称）+ 最后修改人 / 时间
        "CREATE TABLE IF NOT EXISTS catalog_type (" +
            "type_id TEXT PRIMARY KEY," +
            "name TEXT NOT NULL," +
            "model TEXT," +
            "spec TEXT," +
            "image_path TEXT," +
            "sort_no INTEGER NOT NULL DEFAULT 0," +
            "active INTEGER NOT NULL DEFAULT 1," +
            "created_by TEXT," +
            "created_at INTEGER NOT NULL," +
            "updated_by TEXT," +
            "updated_at INTEGER)",

        "CREATE TABLE IF NOT EXISTS accessory (" +
            "acc_id TEXT PRIMARY KEY," +
            "name TEXT NOT NULL," +
            "model TEXT," +
            "spec TEXT," +
            "image_path TEXT," +
            "sort_no INTEGER NOT NULL DEFAULT 0," +
            "active INTEGER NOT NULL DEFAULT 1," +
            "created_by TEXT," +
            "created_at INTEGER NOT NULL," +
            "updated_by TEXT," +
            "updated_at INTEGER)",

        // 订单主档：使用部门 / 销售 / 调试人员在这里，不从设备记录里手填
        "CREATE TABLE IF NOT EXISTS orders (" +
            "order_id TEXT PRIMARY KEY," +
            "order_no TEXT NOT NULL UNIQUE," +
            "customer TEXT," +
            "using_dept TEXT," +
            "sales_person TEXT," +
            "debug_person TEXT," +
            "note TEXT," +
            "source TEXT NOT NULL DEFAULT 'MANUAL'," +
            "external_id TEXT," +
            "created_at INTEGER NOT NULL," +
            "updated_at INTEGER NOT NULL)",

        // 设备主档：iot_id 是业务身份，plate_no 是刷不掉的物理铭牌号。
        // is_legacy=1 表示「上系统之前就已出货」的存量设备，不补造调试/交接记录。
        "CREATE TABLE IF NOT EXISTS device (" +
            "device_id TEXT PRIMARY KEY," +
            "iot_id TEXT NOT NULL UNIQUE," +
            "plate_no TEXT," +
            "type_id TEXT," +
            "type_name_snapshot TEXT," +
            "type_model_snapshot TEXT," +
            "accessory_snapshot TEXT," +
            "model TEXT," +
            "screen_sn TEXT," +
            "fw_version TEXT," +
            "status TEXT NOT NULL DEFAULT 'INSTALLED'," +
            "installed_at INTEGER," +
            "installed_by TEXT," +
            "shipped_at INTEGER," +
            "location TEXT," +
            "refresh_count INTEGER NOT NULL DEFAULT 0," +
            "last_refresh_at INTEGER," +
            "source TEXT NOT NULL DEFAULT 'MANUAL'," +
            "external_id TEXT," +
            "is_legacy INTEGER NOT NULL DEFAULT 0," +
            "legacy_source TEXT," +
            "legacy_note TEXT," +
            "legacy_order_no TEXT," +
            "legacy_customer TEXT," +
            "legacy_receiver TEXT," +
            "legacy_ship_date TEXT," +
            "legacy_install_date TEXT," +
            "legacy_evidence_doc TEXT," +
            "legacy_registered_at INTEGER," +
            "legacy_registered_by TEXT," +
            // V4：整机软件版本为技术员「选填」，只能引用主管登记的版本库条目；留空＝未选填
            "sw_version_id TEXT," +
            "sw_version_no TEXT," +
            "sw_version_source TEXT," +
            "sw_version_selected_by TEXT," +
            "sw_version_selected_at INTEGER," +
            "created_at INTEGER NOT NULL," +
            "updated_at INTEGER NOT NULL)",

        // 物联ID 历史别名：刷新后旧码照样能扫到同一台设备
        "CREATE TABLE IF NOT EXISTS iot_id_alias (" +
            "alias_id TEXT PRIMARY KEY," +
            "device_id TEXT NOT NULL," +
            "iot_id TEXT NOT NULL UNIQUE," +
            "is_current INTEGER NOT NULL DEFAULT 0," +
            "note TEXT," +
            "created_at INTEGER NOT NULL," +
            "created_by TEXT)",

        // 设备事件时间轴：登记 / 绑定 / 调试 / 出货 / 售后 / 刷新 / 存量补录
        "CREATE TABLE IF NOT EXISTS device_event (" +
            "event_id TEXT PRIMARY KEY," +
            "device_id TEXT NOT NULL," +
            "event_type TEXT NOT NULL," +
            "title TEXT," +
            "detail TEXT," +
            "old_iot_id TEXT," +
            "new_iot_id TEXT," +
            "fw_before TEXT," +
            "fw_after TEXT," +
            "reason TEXT," +
            "checklist TEXT," +
            "at INTEGER NOT NULL," +
            "by_name TEXT," +
            "role TEXT)",

        // 扫码流水：每一次扫码（含未命中）都留痕，谁在什么时候扫了什么、结果如何
        "CREATE TABLE IF NOT EXISTS scan_log (" +
            "scan_id TEXT PRIMARY KEY," +
            "iot_id TEXT NOT NULL," +
            "match_type TEXT NOT NULL DEFAULT 'NONE'," +
            "matched_device_id TEXT," +
            "matched_iot_id TEXT," +
            "purpose TEXT NOT NULL DEFAULT 'LOOKUP'," +
            "result TEXT NOT NULL DEFAULT 'MISS'," +
            "operator_id TEXT," +
            "operator_name TEXT," +
            "role TEXT," +
            "input_method TEXT NOT NULL DEFAULT 'CAMERA'," +
            "note TEXT," +
            "at INTEGER NOT NULL," +
            "source TEXT NOT NULL DEFAULT 'MANUAL')",

        // V4 软件版本库：唯一允许「新增软件版本号」的地方，只有主管 / 总监能写。
        // 技术员在登记、换件、复机时只能从中选填（可留空），版本号写入设备档案快照。
        "CREATE TABLE IF NOT EXISTS software_version (" +
            "version_id TEXT PRIMARY KEY," +
            "category TEXT NOT NULL," +
            "model TEXT," +
            "version_no TEXT NOT NULL," +
            "version_type TEXT NOT NULL DEFAULT 'FIRMWARE'," +
            "release_date TEXT," +
            "release_note TEXT," +
            "compat_note TEXT," +
            "package_name TEXT," +
            "package_path TEXT," +
            "package_mime TEXT," +
            "package_size INTEGER," +
            "package_sha256 TEXT," +
            "status TEXT NOT NULL DEFAULT 'ACTIVE'," +
            "created_by TEXT," +
            "created_by_role TEXT," +
            "created_at INTEGER NOT NULL," +
            "updated_by TEXT," +
            "updated_at INTEGER," +
            "external_id TEXT)",

        // 核心部件型号库（总监维护）：主板 / 收卷 / 放卷 / PLC / HMI 的可选型号与默认版本
        "CREATE TABLE IF NOT EXISTS component_catalog (" +
            "catalog_id TEXT PRIMARY KEY," +
            "category TEXT NOT NULL," +
            "model TEXT NOT NULL," +
            "default_version TEXT," +
            "spec TEXT," +
            "image_path TEXT," +
            "sort_no INTEGER NOT NULL DEFAULT 0," +
            "active INTEGER NOT NULL DEFAULT 1," +
            "created_by TEXT," +
            "created_at INTEGER NOT NULL," +
            "updated_by TEXT," +
            "updated_at INTEGER)",

        // 部件版本台账：一台设备每个类别一条 CURRENT，更换时旧条置 REPLACED 并追加新条，绝不覆盖
        "CREATE TABLE IF NOT EXISTS device_component (" +
            "comp_id TEXT PRIMARY KEY," +
            "device_id TEXT NOT NULL," +
            "category TEXT NOT NULL," +
            "model TEXT," +
            "hw_version TEXT," +
            "fw_version TEXT," +
            "program_version TEXT," +
            "serial_no TEXT," +
            "vendor TEXT," +
            "status TEXT NOT NULL DEFAULT 'CURRENT'," +
            "source TEXT NOT NULL DEFAULT 'AS_BUILT'," +
            "installed_at INTEGER," +
            "replaced_at INTEGER," +
            "replace_reason TEXT," +
            "note TEXT," +
            "recorded_by TEXT," +
            "recorded_at INTEGER NOT NULL," +
            // V4：软件版本只能引用版本库，fw_version / program_version 是选中时的快照，不再手输
            "version_id TEXT," +
            "version_no TEXT," +
            "version_source TEXT," +
            "version_selected_by TEXT," +
            "version_selected_at INTEGER," +
            "external_id TEXT)",

        // 版本兼容规则：如「主板 MB-V2 只允许 HMI 固件 3.x」，登记/更换时给警告
        "CREATE TABLE IF NOT EXISTS component_compat (" +
            "rule_id TEXT PRIMARY KEY," +
            "category TEXT NOT NULL," +
            "model TEXT NOT NULL," +
            "partner_category TEXT NOT NULL," +
            "allowed_versions TEXT," +
            "note TEXT," +
            "image_path TEXT," +
            "sort_no INTEGER NOT NULL DEFAULT 0," +
            "active INTEGER NOT NULL DEFAULT 1," +
            "created_by TEXT," +
            "created_at INTEGER NOT NULL," +
            "updated_by TEXT," +
            "updated_at INTEGER)",

        // 绑定历史：可解绑 / 改绑，每次都存订单与人员快照
        "CREATE TABLE IF NOT EXISTS device_order_binding (" +
            "binding_id TEXT PRIMARY KEY," +
            "device_id TEXT NOT NULL," +
            "order_id TEXT NOT NULL," +
            "order_no_snapshot TEXT," +
            "customer_snapshot TEXT," +
            "using_dept_snapshot TEXT," +
            "sales_person_snapshot TEXT," +
            "debug_person_snapshot TEXT," +
            "order_photo_doc TEXT," +
            "bound_at INTEGER NOT NULL," +
            "unbound_at INTEGER," +
            "reason TEXT," +
            "bound_by TEXT," +
            "source TEXT NOT NULL DEFAULT 'MANUAL'," +
            "external_id TEXT)",

        // 交接资料：照片 / 视频 / 签名 / 文档，本地归档 + 校验和
        "CREATE TABLE IF NOT EXISTS handover_doc (" +
            "doc_id TEXT PRIMARY KEY," +
            "device_id TEXT NOT NULL," +
            "binding_id TEXT," +
            "doc_type TEXT NOT NULL," +
            "file_name TEXT," +
            "file_path TEXT," +
            "mime TEXT," +
            "size_bytes INTEGER," +
            "sha256 TEXT," +
            "note TEXT," +
            "uploaded_by TEXT," +
            "uploaded_at INTEGER NOT NULL," +
            "source TEXT NOT NULL DEFAULT 'MANUAL'," +
            "external_id TEXT," +
            "file_id TEXT," +
            "resource_path TEXT)",

        // 调试记录：主管登记，必带调试视频
        "CREATE TABLE IF NOT EXISTS commissioning (" +
            "record_id TEXT PRIMARY KEY," +
            "device_id TEXT NOT NULL," +
            "binding_id TEXT," +
            "debug_person TEXT," +
            "order_no_snapshot TEXT," +
            "result TEXT," +
            "summary TEXT," +
            "video_doc_id TEXT," +
            "video_path TEXT," +
            "video_name TEXT," +
            "finished_at INTEGER," +
            "created_by TEXT," +
            "created_at INTEGER NOT NULL)",

        // 出货交接：三件附件 + 接货人手写签名（存量补录不写这张表）
        "CREATE TABLE IF NOT EXISTS shipment (" +
            "shipment_id TEXT PRIMARY KEY," +
            "device_id TEXT NOT NULL," +
            "goods_photo_doc TEXT," +
            "outbound_doc TEXT," +
            "signature_doc TEXT," +
            "receiver TEXT," +
            "receiver_phone TEXT," +
            "note TEXT," +
            "received_at INTEGER NOT NULL," +
            "created_by TEXT," +
            "created_at INTEGER NOT NULL)",

        // 售后工单：公开账户扫码报修自动创建
        "CREATE TABLE IF NOT EXISTS aftersales (" +
            "ticket_id TEXT PRIMARY KEY," +
            "ticket_no TEXT," +
            "device_id TEXT NOT NULL," +
            "order_no_snapshot TEXT," +
            "issue_type TEXT," +
            "issue TEXT," +
            "contact TEXT," +
            "contact_phone TEXT," +
            "owner TEXT," +
            "status TEXT NOT NULL DEFAULT 'OPEN'," +
            "follow_up TEXT," +
            "opened_at INTEGER NOT NULL," +
            "closed_at INTEGER," +
            "created_by TEXT," +
            "created_by_id TEXT," +
            "source TEXT NOT NULL DEFAULT 'MANUAL'," +
            "external_id TEXT)",

        // V5 主管验收：技术员登记时设备已调试好；验收通过是出货交接的前置条件。
        // V6：验收通过必须归档「验收视频 + 验收照片」，doc_id 指向 handover_doc。
        "CREATE TABLE IF NOT EXISTS acceptance (" +
            "acceptance_id TEXT PRIMARY KEY," +
            "device_id TEXT NOT NULL," +
            "result TEXT NOT NULL DEFAULT 'PASS'," +
            "summary TEXT," +
            "check_items TEXT," +
            "accepted_by TEXT," +
            "accepted_by_role TEXT," +
            "accepted_at INTEGER NOT NULL," +
            "created_at INTEGER NOT NULL," +
            "video_doc TEXT," +
            "photo_doc TEXT," +
            "video_file TEXT," +
            "photo_file TEXT," +
            "external_id TEXT)",

        // V5 主管分配：谁负责售后 / 谁负责交货，每次指派都留痕
        "CREATE TABLE IF NOT EXISTS assignment (" +
            "assignment_id TEXT PRIMARY KEY," +
            "device_id TEXT NOT NULL," +
            "ticket_id TEXT," +
            "kind TEXT NOT NULL," +
            "assignee TEXT NOT NULL," +
            "assignee_id TEXT," +
            "assigned_by TEXT," +
            "assigned_by_role TEXT," +
            "assigned_at INTEGER NOT NULL," +
            "note TEXT," +
            "status TEXT NOT NULL DEFAULT 'ACTIVE'," +
            "external_id TEXT)",

        // V7 复机申请：技术员先申请，主管 / 总监批准后才能进复机登记
        "CREATE TABLE IF NOT EXISTS refresh_request (" +
            "req_id TEXT PRIMARY KEY," +
            "device_id TEXT NOT NULL," +
            "device_iot TEXT," +
            "reason TEXT," +
            "status TEXT NOT NULL DEFAULT 'PENDING'," +
            "requested_by TEXT," +
            "requested_by_id TEXT," +
            "requested_at INTEGER NOT NULL," +
            "reviewed_by TEXT," +
            "reviewed_at INTEGER," +
            "review_note TEXT," +
            "external_id TEXT)",

        // V8 型号图片库：一个型号可有多张设备图片，seq=0 为主图；只停用不物理删除
        "CREATE TABLE IF NOT EXISTS model_photo (" +
            "photo_id TEXT PRIMARY KEY," +
            "model_code TEXT NOT NULL," +
            "model_name TEXT," +
            "file_path TEXT NOT NULL," +
            "file_name TEXT," +
            "file_sha256 TEXT," +
            "file_size INTEGER," +
            "note TEXT," +
            "seq INTEGER NOT NULL DEFAULT 0," +
            "active INTEGER NOT NULL DEFAULT 1," +
            "uploaded_by TEXT," +
            "uploaded_by_id TEXT," +
            "uploaded_at INTEGER NOT NULL," +
            "external_id TEXT)",

        // 操作留痕：包含被拒绝的越权操作
        "CREATE TABLE IF NOT EXISTS audit_log (" +
            "log_id TEXT PRIMARY KEY," +
            "at INTEGER NOT NULL," +
            "staff_id TEXT," +
            "staff_name TEXT," +
            "role TEXT," +
            "entity TEXT," +
            "entity_id TEXT," +
            "action TEXT," +
            "before_json TEXT," +
            "after_json TEXT," +
            "remark TEXT)",

        // 同步队列：ERP / 云端对接时消费
        "CREATE TABLE IF NOT EXISTS sync_queue (" +
            "seq INTEGER PRIMARY KEY AUTOINCREMENT," +
            "entity TEXT NOT NULL," +
            "entity_id TEXT NOT NULL," +
            "op TEXT NOT NULL," +
            "payload TEXT," +
            "created_at INTEGER NOT NULL," +
            "synced_at INTEGER," +
            "tries INTEGER NOT NULL DEFAULT 0," +
            "last_error TEXT)",

        // V9 同步版本表：记录每一行在服务端的 rev，本地业务表不需要 rev 列
        "CREATE TABLE IF NOT EXISTS sync_rev (" +
            "entity TEXT NOT NULL," +
            "entity_id TEXT NOT NULL," +
            "rev INTEGER NOT NULL DEFAULT 0," +
            "synced_at INTEGER," +
            "PRIMARY KEY(entity, entity_id))",

        "CREATE INDEX IF NOT EXISTS idx_device_iot ON device(iot_id)",
        "CREATE INDEX IF NOT EXISTS idx_device_legacy ON device(is_legacy)",
        "CREATE INDEX IF NOT EXISTS idx_alias_iot ON iot_id_alias(iot_id)",
        "CREATE INDEX IF NOT EXISTS idx_event_device ON device_event(device_id, at)",
        "CREATE INDEX IF NOT EXISTS idx_binding_active ON device_order_binding(device_id, unbound_at)",
        "CREATE INDEX IF NOT EXISTS idx_doc_device ON handover_doc(device_id)",
        "CREATE INDEX IF NOT EXISTS idx_ticket_device ON aftersales(device_id)",
        "CREATE INDEX IF NOT EXISTS idx_audit_at ON audit_log(at)",
        "CREATE INDEX IF NOT EXISTS idx_scan_at ON scan_log(at)",
        "CREATE INDEX IF NOT EXISTS idx_scan_iot ON scan_log(iot_id)",
        "CREATE INDEX IF NOT EXISTS idx_comp_device ON device_component(device_id, status)",
        "CREATE INDEX IF NOT EXISTS idx_comp_category ON device_component(category)",
        "CREATE INDEX IF NOT EXISTS idx_comp_catalog ON component_catalog(category, active)",
        "CREATE INDEX IF NOT EXISTS idx_sv_category ON software_version(category, status)",
        "CREATE INDEX IF NOT EXISTS idx_sv_no ON software_version(category, model, version_no)",
        "CREATE INDEX IF NOT EXISTS idx_comp_version ON device_component(version_id)",
        "CREATE INDEX IF NOT EXISTS idx_device_sw_version ON device(sw_version_id)",
        "CREATE INDEX IF NOT EXISTS idx_accept_device ON acceptance(device_id, accepted_at)",
        "CREATE INDEX IF NOT EXISTS idx_assign_device ON assignment(device_id, kind, status)",
        "CREATE INDEX IF NOT EXISTS idx_rr_device ON refresh_request(device_id, status)",
        "CREATE INDEX IF NOT EXISTS idx_rr_status ON refresh_request(status, requested_at)",
        "CREATE INDEX IF NOT EXISTS idx_mp_model ON model_photo(model_code, active, seq)",
        "CREATE INDEX IF NOT EXISTS idx_mp_at ON model_photo(uploaded_at)",

        // V11：草稿表（新装库也直接建好，升级库由 V11_MIGRATIONS 补）
        "CREATE TABLE IF NOT EXISTS edit_draft (" +
            "draft_id TEXT PRIMARY KEY," +
            "staff_id TEXT NOT NULL," +
            "page TEXT NOT NULL," +
            "kind TEXT NOT NULL," +
            "entity_id TEXT," +
            "field TEXT," +
            "label TEXT," +
            "before_value TEXT," +
            "after_value TEXT," +
            "payload TEXT," +
            "created_at INTEGER NOT NULL," +
            "updated_at INTEGER NOT NULL)",
        "CREATE INDEX IF NOT EXISTS idx_draft_page ON edit_draft(staff_id, page)"
    };

    /** V1 演示库没有真实业务数据，升级时直接重建，避免旧表缺列导致运行期崩溃。 */
    public static final String[] LEGACY_TABLES = {
            "staff", "orders", "device", "device_order_binding", "handover_doc",
            "commissioning", "aftersales", "audit_log", "sync_queue"
    };

    /** V2 → V3 增量迁移：保留已有业务数据，只补列。重复执行由 Db 逐条容错。 */
    public static final String[] V3_MIGRATIONS = {
            "ALTER TABLE device ADD COLUMN is_legacy INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE device ADD COLUMN legacy_source TEXT",
            "ALTER TABLE device ADD COLUMN legacy_note TEXT",
            "ALTER TABLE device ADD COLUMN legacy_order_no TEXT",
            "ALTER TABLE device ADD COLUMN legacy_customer TEXT",
            "ALTER TABLE device ADD COLUMN legacy_receiver TEXT",
            "ALTER TABLE device ADD COLUMN legacy_ship_date TEXT",
            "ALTER TABLE device ADD COLUMN legacy_install_date TEXT",
            "ALTER TABLE device ADD COLUMN legacy_evidence_doc TEXT",
            "ALTER TABLE device ADD COLUMN legacy_registered_at INTEGER",
            "ALTER TABLE device ADD COLUMN legacy_registered_by TEXT"
    };

    /** V3 → V4 增量迁移：只补列，旧设备与历史手填版本一律保留，不改写。
     *  历史手填的 fw_version / program_version 由 Db 标记为 MANUAL_LEGACY（只读）。 */
    public static final String[] V4_MIGRATIONS = {
            "ALTER TABLE device ADD COLUMN sw_version_id TEXT",
            "ALTER TABLE device ADD COLUMN sw_version_no TEXT",
            "ALTER TABLE device ADD COLUMN sw_version_source TEXT",
            "ALTER TABLE device ADD COLUMN sw_version_selected_by TEXT",
            "ALTER TABLE device ADD COLUMN sw_version_selected_at INTEGER",
            "ALTER TABLE device_component ADD COLUMN version_id TEXT",
            "ALTER TABLE device_component ADD COLUMN version_no TEXT",
            "ALTER TABLE device_component ADD COLUMN version_source TEXT",
            "ALTER TABLE device_component ADD COLUMN version_selected_by TEXT",
            "ALTER TABLE device_component ADD COLUMN version_selected_at INTEGER"
    };

    /** V4 → V5：主管验收表 + 任务分配表。CREATE ... IF NOT EXISTS，重复执行安全，旧数据不改写。 */
    public static final String[] V5_MIGRATIONS = {
            "CREATE TABLE IF NOT EXISTS acceptance (" +
                    "acceptance_id TEXT PRIMARY KEY, device_id TEXT NOT NULL, " +
                    "result TEXT NOT NULL DEFAULT 'PASS', summary TEXT, check_items TEXT, " +
                    "accepted_by TEXT, accepted_by_role TEXT, accepted_at INTEGER NOT NULL, " +
                    "created_at INTEGER NOT NULL, external_id TEXT)",
            "CREATE TABLE IF NOT EXISTS assignment (" +
                    "assignment_id TEXT PRIMARY KEY, device_id TEXT NOT NULL, ticket_id TEXT, " +
                    "kind TEXT NOT NULL, assignee TEXT NOT NULL, assignee_id TEXT, " +
                    "assigned_by TEXT, assigned_by_role TEXT, assigned_at INTEGER NOT NULL, " +
                    "note TEXT, status TEXT NOT NULL DEFAULT 'ACTIVE', external_id TEXT)"
    };

    /** V5 → V6：验收附件列。SQLite 无 ADD COLUMN IF NOT EXISTS，由 Db 逐条容错执行。 */
    public static final String[] V6_MIGRATIONS = {
            "ALTER TABLE acceptance ADD COLUMN video_doc TEXT",
            "ALTER TABLE acceptance ADD COLUMN photo_doc TEXT",
            "ALTER TABLE acceptance ADD COLUMN video_file TEXT",
            "ALTER TABLE acceptance ADD COLUMN photo_file TEXT"
    };

    /** V6 → V7：复机申请表（CREATE IF NOT EXISTS，重复执行安全）。 */
    public static final String[] V7_MIGRATIONS = {
            "CREATE TABLE IF NOT EXISTS refresh_request (" +
                    "req_id TEXT PRIMARY KEY, device_id TEXT NOT NULL, device_iot TEXT, " +
                    "reason TEXT, status TEXT NOT NULL DEFAULT 'PENDING', " +
                    "requested_by TEXT, requested_by_id TEXT, requested_at INTEGER NOT NULL, " +
                    "reviewed_by TEXT, reviewed_at INTEGER, review_note TEXT, external_id TEXT)"
    };

    /** V7 → V8：型号图片库（CREATE IF NOT EXISTS，重复执行安全）。 */
    public static final String[] V8_MIGRATIONS = {
            "CREATE TABLE IF NOT EXISTS model_photo (" +
                    "photo_id TEXT PRIMARY KEY, model_code TEXT NOT NULL, model_name TEXT, " +
                    "file_path TEXT NOT NULL, file_name TEXT, file_sha256 TEXT, file_size INTEGER, " +
                    "note TEXT, seq INTEGER NOT NULL DEFAULT 0, active INTEGER NOT NULL DEFAULT 1, " +
                    "uploaded_by TEXT, uploaded_by_id TEXT, uploaded_at INTEGER NOT NULL, " +
                    "external_id TEXT)"
    };

    /**
     * V8 → V9：接入服务端同步。
     *
     * 1) sync_queue 补「重试次数 / 最后一次错误」——现场弱网时能直接看出卡在哪一条；
     * 2) 新建 sync_rev 记录每一行在服务端的 rev（乐观锁用）。
     *    刻意不给 24 张业务表加 rev 列：ALTER 24 张表风险高，而且业务代码完全不需要知道 rev。
     */
    public static final String[] V9_MIGRATIONS = {
            "ALTER TABLE sync_queue ADD COLUMN tries INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE sync_queue ADD COLUMN last_error TEXT",
            "CREATE TABLE IF NOT EXISTS sync_rev (" +
                    "entity TEXT NOT NULL, entity_id TEXT NOT NULL, " +
                    "rev INTEGER NOT NULL DEFAULT 0, synced_at INTEGER, " +
                    "PRIMARY KEY(entity, entity_id))"
    };

    /**
     * V9 → V10：型号与配件拆成四个子页面，四张目录表字段对齐。
     *
     * 原来的差异：catalog_type / accessory 有 image_path，component_compat 没有；
     * 四张表都没有排序号，也没有「最后修改人 / 时间」，改完后现场看不出是谁什么时候动过。
     * 这里统一补 sort_no + updated_by + updated_at，并给兼容规则补 image_path（可挂参考截图）。
     * SQLite 无 ADD COLUMN IF NOT EXISTS，由 Db 逐条容错执行，历史数据一行不改。
     */
    public static final String[] V10_MIGRATIONS = {
            "ALTER TABLE catalog_type ADD COLUMN sort_no INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE catalog_type ADD COLUMN updated_by TEXT",
            "ALTER TABLE catalog_type ADD COLUMN updated_at INTEGER",
            "ALTER TABLE accessory ADD COLUMN sort_no INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE accessory ADD COLUMN updated_by TEXT",
            "ALTER TABLE accessory ADD COLUMN updated_at INTEGER",
            "ALTER TABLE component_catalog ADD COLUMN sort_no INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE component_catalog ADD COLUMN updated_by TEXT",
            "ALTER TABLE component_catalog ADD COLUMN updated_at INTEGER",
            "ALTER TABLE component_compat ADD COLUMN image_path TEXT",
            "ALTER TABLE component_compat ADD COLUMN sort_no INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE component_compat ADD COLUMN updated_by TEXT",
            "ALTER TABLE component_compat ADD COLUMN updated_at INTEGER"
    };

    /**
     * V11 草稿表：所有修改先落到这里，页面底部点「提交」才写业务表。
     *
     * 现场最怕的是"点错一下就改库、事后没法反悔"：停用目录、改状态、补部件版本，
     * 一旦落库只能靠审计流水还原。草稿层把这层缓冲补上 ——
     * 修改先按「页面 + 账号」暂存，能看清单、能单条撤销、能整页放弃，
     * 点提交才真正走 Db 的写方法（照样写事件 + 审计 + 同步队列）。
     */
    public static final String[] V11_MIGRATIONS = {
            "CREATE TABLE IF NOT EXISTS edit_draft (" +
                    "draft_id TEXT PRIMARY KEY," +
                    "staff_id TEXT NOT NULL," +
                    "page TEXT NOT NULL," +
                    "kind TEXT NOT NULL," +
                    "entity_id TEXT," +
                    "field TEXT," +
                    "label TEXT," +
                    "before_value TEXT," +
                    "after_value TEXT," +
                    "payload TEXT," +
                    "created_at INTEGER NOT NULL," +
                    "updated_at INTEGER NOT NULL)",
            "CREATE INDEX IF NOT EXISTS idx_draft_page ON edit_draft(staff_id, page)"
    };

    /**
     * V12：附件上传到后端后，本地要记住服务端文件号与资源路径。
     * handover_doc 加两列（file_id 用于下载，resource_path 就是数据库里的"资源路径"）。
     */
    public static final String[] V12_MIGRATIONS = {
            "ALTER TABLE handover_doc ADD COLUMN file_id TEXT",
            "ALTER TABLE handover_doc ADD COLUMN resource_path TEXT"
    };

    /** 草稿已提交 / 已放弃时清掉对应行所在的页面标识。 */
    public static final String DRAFT_TABLE = "edit_draft";

    private Schema() {}
}
