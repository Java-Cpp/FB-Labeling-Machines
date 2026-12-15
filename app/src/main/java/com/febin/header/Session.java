package com.febin.header;

import android.content.Context;
import android.content.SharedPreferences;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** 当前登录账号与四角色权限。公开账户只能扫码报修并查看自己的工单。 */
public final class Session {

    private static final String PREF = "header_session_v2";
    private static final String K_ID = "user_id";
    private static final String K_USER = "username";
    private static final String K_NAME = "name";
    private static final String K_ROLE = "role";

    /** 登录页「保存密码」用的本地文件（应用私有目录，别的 App 读不到）。 */
    private static final String PREF_LOGIN = "header_login_v1";
    private static final String K_SAVED_USER = "saved_username";
    private static final String K_SAVED_PWD = "saved_password";
    private static final String K_REMEMBER = "remember_credential";

    private static final Map<String, Set<String>> GRANTS = new HashMap<>();

    /**
     * 全部能力清单（总监口径 = 全集）。
     *
     * V12.3：总监从「只做管理 + 查阅」改为「所有功能都能用」——
     * 现场作业（扫码登记、存量补录、绑订单、部件登记、复机、验收、交接、指派、报修、关单）
     * 与主数据维护（目录、版本库、兼容规则、账号、审计）都放开，
     * 这样一台机器从进厂到出货的每一步，总监都能一个人走完，不用切账号。
     * 新增 OP_ 常量时记得加到这里（can() 另有总监直通，双保险）。
     */
    private static final String[] ALL_OPS = {
            Schema.OP_DEVICE_VIEW, Schema.OP_DEVICE_CREATE, Schema.OP_DEVICE_EDIT,
            Schema.OP_DEVICE_SHIP, Schema.OP_BIND, Schema.OP_LEGACY_CREATE,
            Schema.OP_COMMISSION,
            Schema.OP_ORDER_VIEW, Schema.OP_ORDER_EDIT,
            Schema.OP_ACCEPT, Schema.OP_HANDOVER, Schema.OP_ASSIGN,
            Schema.OP_TICKET_VIEW, Schema.OP_TICKET_EDIT, Schema.OP_TICKET_CREATE,
            Schema.OP_DOC_ADD, Schema.OP_REFRESH, Schema.OP_REFRESH_APPLY,
            Schema.OP_REFRESH_APPROVE,
            Schema.OP_COMPONENT_EDIT, Schema.OP_COMPONENT_RULE,
            Schema.OP_VERSION_VIEW, Schema.OP_VERSION_SELECT, Schema.OP_VERSION_MANAGE,
            Schema.OP_CATALOG_VIEW, Schema.OP_CATALOG_EDIT,
            Schema.OP_SCAN_LOOKUP, Schema.OP_SCAN_LOG_VIEW,
            Schema.OP_MODEL_PHOTO_EDIT, Schema.OP_MODEL_PHOTO_MANAGE,
            Schema.OP_EXPORT, Schema.OP_AUDIT_VIEW, Schema.OP_USER_MANAGE
    };

    static {
        // 总监：全部能力（V12.3 起与主管 / 技术员 / 公开账户的权限合并成全集）。
        // 原先「不参与现场作业」的限制取消：登记、补录、绑单、部件版本、复机、验收、交接、
        // 指派、售后、报修、关单都放开；管理侧的账号、目录、版本库、兼容规则、审计、导出照旧。
        GRANTS.put(Schema.R_SUPER, new HashSet<>(Arrays.asList(ALL_OPS)));

        // V5 主管：主打售后与交货 —— 验收、交接、指派负责人、售后工单、版本库登记。
        // 明确不看审计流水、不看类型与配件目录（用户对 V4 的纠正）；不做调试登记、不做订单绑定。
        // V7：主管是复机申请的审批人。
        GRANTS.put(Schema.R_ADMIN, new HashSet<>(Arrays.asList(
                Schema.OP_DEVICE_VIEW, Schema.OP_DEVICE_SHIP,
                Schema.OP_ORDER_VIEW, Schema.OP_ORDER_EDIT,
                Schema.OP_HANDOVER, Schema.OP_DOC_ADD,
                Schema.OP_TICKET_EDIT, Schema.OP_TICKET_VIEW, Schema.OP_EXPORT,
                Schema.OP_SCAN_LOOKUP, Schema.OP_ACCEPT, Schema.OP_ASSIGN,
                Schema.OP_VERSION_MANAGE, Schema.OP_VERSION_VIEW,
                Schema.OP_REFRESH_APPROVE,
                Schema.OP_MODEL_PHOTO_EDIT, Schema.OP_MODEL_PHOTO_MANAGE)));

        // 技术员：扫码直达录入、登记时「有单直接绑」、存量补录扫码选型、复机登记；
        // V4 关键 —— 软件版本只能查看并从版本库「选填」，不能新增/停用版本；
        // V5 —— 登记时设备已调试好，不需要调试登记环节，也不参与主管验收
        // V7 —— 复机前必须先向主管 / 总监申请，批准后才能进复机登记页
        GRANTS.put(Schema.R_TECH, new HashSet<>(Arrays.asList(
                Schema.OP_DEVICE_VIEW, Schema.OP_DEVICE_CREATE, Schema.OP_DEVICE_EDIT,
                Schema.OP_DOC_ADD, Schema.OP_CATALOG_VIEW, Schema.OP_BIND,
                Schema.OP_ORDER_VIEW, Schema.OP_REFRESH, Schema.OP_REFRESH_APPLY,
                Schema.OP_TICKET_VIEW,
                Schema.OP_SCAN_LOOKUP, Schema.OP_SCAN_LOG_VIEW, Schema.OP_LEGACY_CREATE,
                Schema.OP_COMPONENT_EDIT, Schema.OP_VERSION_VIEW, Schema.OP_VERSION_SELECT,
                // V8：现场装机器时按型号拍一张实拍图，技术员可上传（删除仍归主管 / 总监）
                Schema.OP_MODEL_PHOTO_EDIT)));

        // 公开账户：扫码直达报修，只看自己的工单
        GRANTS.put(Schema.R_PUBLIC, new HashSet<>(Arrays.asList(
                Schema.OP_TICKET_CREATE, Schema.OP_TICKET_VIEW)));
    }

    private static String userId = "";
    private static String username = "";
    private static String staffName = "";
    private static String role = "";
    private static boolean publicAutoScanned = false;

    /** 公开账户每次登录 / 切换账号后只自动跳一次扫码，返回后停在极简首页。 */
    public static boolean consumePublicAutoScan() {
        if (publicAutoScanned) return false;
        publicAutoScanned = true;
        return true;
    }

    private static void resetPublicAutoScan() { publicAutoScanned = false; }

    public static void init(Context c) {
        SharedPreferences p = c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        userId = p.getString(K_ID, "");
        username = p.getString(K_USER, "");
        staffName = p.getString(K_NAME, "");
        role = p.getString(K_ROLE, "");
        // 角色以数据库为准：历史版本可能给账号存了错角色（例如把演示客户写成技术员），
        // 不同步的话会一直拿着旧权限跑。
        if (!userId.isEmpty()) {
            Map<String, String> u = Db.get(c).userById(userId);
            if (u != null) {
                String dbRole = u.getOrDefault("role", "");
                if (!dbRole.isEmpty() && !dbRole.equals(role)) {
                    role = dbRole;
                    staffName = u.getOrDefault("name", staffName);
                    save(c);
                }
            }
        }
    }

    public static boolean loggedIn() { return !userId.isEmpty(); }

    public static void login(Context c, Map<String, String> u) {
        userId = u.getOrDefault("user_id", "");
        username = u.getOrDefault("username", "");
        staffName = u.getOrDefault("name", "");
        role = u.getOrDefault("role", Schema.R_PUBLIC);
        resetPublicAutoScan();
        save(c);
        Db.get(c).log("session", userId, "LOGIN", "", "",
                "登录：" + staffName + " / " + Schema.roleLabel(role));
    }

    /** 演示账号快速切换，供体验流程使用（同样写登录流水）。 */
    public static void switchTo(Context c, String id, String name, String newRole) {
        userId = id;
        username = id;
        staffName = name;
        role = newRole;
        resetPublicAutoScan();
        save(c);
        Db.get(c).log("session", id, "SWITCH", "", "",
                "切换账号：" + name + " / " + Schema.roleLabel(newRole));
    }

    public static void logout(Context c) {
        Db.get(c).log("session", userId, "LOGOUT", "", "", "退出登录：" + staffName);
        userId = ""; username = ""; staffName = ""; role = "";
        resetPublicAutoScan();
        save(c);
    }

    private static void save(Context c) {
        c.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                .putString(K_ID, userId)
                .putString(K_USER, username)
                .putString(K_NAME, staffName)
                .putString(K_ROLE, role)
                .apply();
    }

    public static String id() { return userId; }
    public static String username() { return username; }
    public static String name() { return staffName; }
    public static String role() { return role; }
    public static boolean isPublic() { return Schema.R_PUBLIC.equals(role); }
    public static boolean isSuper() { return Schema.R_SUPER.equals(role); }
    public static String label() { return staffName + " · " + Schema.roleLabel(role); }

    public static boolean can(String op) {
        // 总监 = 全部权限：即使将来新增了 OP_ 忘了补进 ALL_OPS，这里也直接放行，避免"功能做了却点不动"。
        if (isSuper()) return true;
        Set<String> s = GRANTS.get(role);
        return s != null && s.contains(op);
    }

    /** 统一的权限闸门：越权时记一条 DENIED 流水，并返回 false。 */
    public static boolean guard(Context c, String op) {
        if (can(op)) return true;
        Db.get(c).log("permission", op, "DENIED", "", "",
                Schema.roleLabel(role) + " 无权执行 " + op);
        return false;
    }

    /**
     * 待办类型 → 责任人角色（该谁去做的还是谁去做）。
     *
     * V12.3：总监虽然拿到了全部权限，但「能不能办」和「该谁办」是两件事。
     * 待办中心的口径保持原样：验收 / 交接 / 指派 / 售后归主管，
     * 登记补录 / 绑单 / 部件版本归技术员，标头类型与配件归总监。
     * 否则总监首页会堆满技术员的活，真正该办的两个人反倒看不见自己的事。
     */
    public static String todoOwner(String kind) {
        if ("ACCEPT".equals(kind) || "SHIP".equals(kind)
                || "TICKET".equals(kind) || "ASSIGN".equals(kind)) return Schema.R_ADMIN;
        if ("COMP".equals(kind) || "BIND".equals(kind)) return Schema.R_TECH;
        if ("TYPE".equals(kind) || "PART".equals(kind)) return Schema.R_SUPER;
        return "";
    }

    public static boolean canTodo(String kind) {
        String owner = todoOwner(kind);
        return !owner.isEmpty() && owner.equals(role);
    }

    /** 本机演示用口令摘要，接入云端后替换为服务端校验。 */
    public static String hash(String raw) {        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(("header.v2|" + (raw == null ? "" : raw))
                    .getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format(Locale.US, "%02x", b & 0xff));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString((raw == null ? "" : raw).hashCode());
        }
    }

    // ---------- 登录页「保存密码」 ----------
    // 纯本机版没有服务器地址要记，所以这里只存账号与口令（明文），
    // 下次打开登录页自动填好；勾掉勾选框立刻删干净。
    // 明文是必须的：要能回填到输入框，就不能只存摘要。文件在应用私有目录，非 root 设备读不到。

    public static boolean rememberCredential(Context c) {
        return prefs(c).getBoolean(K_REMEMBER, false);
    }

    public static String savedAccount(Context c) {
        return rememberCredential(c) ? prefs(c).getString(K_SAVED_USER, "") : "";
    }

    public static String savedPassword(Context c) {
        return rememberCredential(c) ? prefs(c).getString(K_SAVED_PWD, "") : "";
    }

    public static void saveCredential(Context c, String account, String password) {
        prefs(c).edit()
                .putString(K_SAVED_USER, account == null ? "" : account.trim())
                .putString(K_SAVED_PWD, password == null ? "" : password)
                .putBoolean(K_REMEMBER, true)
                .apply();
    }

    public static void forgetCredential(Context c) {
        prefs(c).edit().remove(K_SAVED_USER).remove(K_SAVED_PWD)
                .putBoolean(K_REMEMBER, false).apply();
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREF_LOGIN, Context.MODE_PRIVATE);
    }

    private Session() {}
}
