package com.febin.header;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * V5.2 高速标头「型号生成规则」—— 型号不预置成清单，由技术员逐项选参数即时生成。
 *
 * 参数维度（标准组合数 2 × 7 × 2 × 3 × 1 = 84，规则不变）：
 *   系列 FB400 / FB500 × 速度 30/50/80/100/120/150/180 M/min
 *   × 出标方向 R 右 / L 左 × 标签宽度 80/160/250MM × 料盘外径 300MM 标准。
 *
 * V5.2：料盘外径共三种，全部可选、全部能生成型号：
 *   300MM 标准料盘（编号 300，共 84 种标准组合）；
 *   400MM / 500MM 为「非标定制」（编号 400 / 500，型号尾段跟着变），
 *   界面、型号名称、技术参数说明、导出字典里都明确标注「非标定制」，
 *   并提示把外径与特殊配置写进订单 / 设备备注。
 *   料盘外径只有这三种，不提供规则外的手填型号入口。
 *
 * 这样目录、登记页、Excel 都只展示短短几行参数字典，不再铺 84 行型号清单；
 * 登记时把生成结果写成设备档案快照，日后参数字典调整不会改写历史记录。
 *
 * 价格相关的一切内容 —— 内部单价、终端最低价、加价规则、价格备注 —— 一律不进入系统。
 */
public final class HeaderModels {

    public static final String SOURCE =
            "V5.0 高速标头价格目录 · 报价日期 2026-03-01（仅技术参数，不含价格）";

    public static final String RULE =
            "型号示例 FB400-30R-08300：FB400＝标准款（无送标器），FB500＝配送标器款；"
                    + "30R＝速度 30M/min + R 右出标（L＝左出标）；"
                    + "08＝标签最宽 80MM（16＝160MM、25＝250MM）；末三位＝料盘外径。"
                    + "共 2 系列 × 7 速度 × 2 方向 × 3 标签宽 × 1 种标准料盘 = 84 种标准组合；"
                    + "400MM / 500MM 为非标定制，可选但不计入标准组合。按需生成，不预置清单。";

    public static final String NOTE =
            "FB400：双伺服电机 1.0KW、无送标器；FB500：三伺服电机 1.5KW、配送标器。"
                    + "料盘外径三种都可选：300MM 标准、400MM 与 500MM 非标定制。"
                    + "400 / 500 会生成型号（尾段 400 / 500）并明确标注「非标定制」，"
                    + "下单时请把外径与特殊配置写进订单 / 设备备注。"
                    + "原表 8 个样例型号均符合本规则；其中第 8 行出标速度列写 100M/min 而型号段为 120R，"
                    + "系统按型号段 120M/min 生成，请业务复核。";

    /** 其它非标外径：仅作历史草稿兼容判据，界面上已不提供该选项。 */
    public static final String REEL_CUSTOM = "CUSTOM";
    public static final String REEL_STANDARD = "300";

    /** 原表列出的 8 个举例型号，仅用于标记「资料表已列出」。 */
    public static final String[] SAMPLE_MODELS = {
            "FB400-30R-08300", "FB400-50R-16300", "FB400-80R-16300", "FB400-80R-25300",
            "FB500-100R-08300", "FB500-150R-16300", "FB500-180R-16300", "FB500-120R-25300"
    };

    private static final Set<String> SAMPLE_SET = new HashSet<>(Arrays.asList(SAMPLE_MODELS));

    /** {系列代号, 系列名称, 电机与送标器配置} */
    public static final String[][] SERIES = {
            {"FB400", "标准款（无送标器）", "双伺服电机 1.0KW"},
            {"FB500", "配送标器款", "三伺服电机 1.5KW"}
    };

    /** 速度档 M/min；原表备注「任何速度都可以增加送标器」，因此两个系列共用全部速度档。 */
    public static final int[] SPEEDS = {30, 50, 80, 100, 120, 150, 180};

    /** {方向码, 方向名称} */
    public static final String[][] DIRECTIONS = {{"R", "右出标"}, {"L", "左出标"}};

    /** {宽度码, 宽度} */
    public static final String[][] WIDTHS = {
            {"08", "80MM"}, {"16", "160MM"}, {"25", "250MM"}
    };

    /**
     * V5.2 第 5 个参数：{型号尾段码, 界面名称, 外径 MM, 标准/非标}。
     * 300 为标准；400 / 500 为非标定制（也可选、也生成型号，但必须注明）。
     */
    public static final String[][] REELS = {
            {"300", "300MM 标准料盘", "300", "STANDARD"},
            {"400", "400MM 非标定制", "400", "NONSTANDARD"},
            {"500", "500MM 非标定制", "500", "NONSTANDARD"}
    };

    /** 兼容旧调用：标准料盘外径与型号尾段。 */
    public static final int REEL_MM = 300;
    public static final String REEL_CODE = REEL_STANDARD;

    /** 旧草稿 / 其它非标外径：CUSTOM 不生成型号，改走人工备注。 */
    public static boolean isCustomReel(String code) {
        return REEL_CUSTOM.equalsIgnoreCase(code == null ? "" : code);
    }

    /** 400 / 500：非标定制，但属于可选的标准参数项，仍会生成型号。 */
    public static boolean isNonstandardReel(String code) {
        String[] r = findReel(code);
        return r != null && "NONSTANDARD".equals(r[3]);
    }

    private static String[] findReel(String code) {
        String c = (code == null || code.isEmpty()) ? REEL_STANDARD : code;
        for (String[] r : REELS) if (r[0].equals(c)) return r;
        return null;
    }

    private static int standardReelCount() {
        int n = 0;
        for (String[] r : REELS) if ("STANDARD".equals(r[3])) n++;
        return n;
    }

    /** 标准组合数：只数 300MM 标准料盘，固定 84；仅用于说明与校验。 */
    public static int combinationCount() {
        return SERIES.length * SPEEDS.length * DIRECTIONS.length * WIDTHS.length
                * standardReelCount();
    }

    /** 含非标定制外径的可生成型号总数，仅供自检（84 × 3 = 252）。 */
    public static int allReelCount() {
        return SERIES.length * SPEEDS.length * DIRECTIONS.length * WIDTHS.length
                * REELS.length;
    }

    /** 参数字典（导出用短表）：{参数项, 可选值, 编码, 说明}。 */
    public static String[][] paramRows() {
        return new String[][]{
                {"系列", join(SERIES, 0), join(SERIES, 0),
                        "FB400 双伺服 1.0KW 无送标器；FB500 三伺服 1.5KW 配送标器"},
                {"出标速度", joinSpeeds(), joinSpeeds() + " M/min",
                        "共 " + SPEEDS.length + " 档，速度数字直接写入型号"},
                {"出标方向", join(DIRECTIONS, 1), join(DIRECTIONS, 0),
                        "R＝右出标，L＝左出标"},
                {"标签宽度", join(WIDTHS, 1), join(WIDTHS, 0),
                        "08＝80MM，16＝160MM，25＝250MM"},
                {"料盘外径", joinReelLabels(), joinReelCodes(),
                        "300MM 标准（84 种标准组合）；400 / 500MM 非标定制，可选且生成型号，"
                                + "型号尾段 400 / 500，需把外径与特殊配置写进订单 / 设备备注"},
                {"标准组合数", "2 × 7 × 2 × 3 × " + standardReelCount() + " = "
                        + combinationCount(), "—",
                        "型号由 5 项参数即时生成，不预置清单；非标定制不计入标准组合数"}
        };
    }

    private static String joinReelLabels() {
        StringBuilder sb = new StringBuilder();
        for (String[] r : REELS) {
            if (sb.length() > 0) sb.append(" / ");
            sb.append(r[1]);
        }
        return sb.toString();
    }

    private static String joinReelCodes() {
        StringBuilder sb = new StringBuilder();
        for (String[] r : REELS) {
            if (sb.length() > 0) sb.append(" / ");
            sb.append(r[0]);
        }
        return sb.toString();
    }

    private static String join(String[][] src, int col) {
        StringBuilder sb = new StringBuilder();
        for (String[] r : src) {
            if (sb.length() > 0) sb.append(" / ");
            sb.append(r[col]);
        }
        return sb.toString();
    }

    private static String joinSpeeds() {
        StringBuilder sb = new StringBuilder();
        for (int s : SPEEDS) {
            if (sb.length() > 0) sb.append(" / ");
            sb.append(s);
        }
        return sb.toString();
    }

    private static String[] find(String[][] src, String code) {
        for (String[] r : src) if (r[0].equals(code)) return r;
        return null;
    }

    private static boolean hasSpeed(int speed) {
        for (int s : SPEEDS) if (s == speed) return true;
        return false;
    }

    /**
     * 按 5 项参数生成型号。参数必须全部来自字典，否则返回 null（杜绝拼出规则外的型号）。
     * 300 / 400 / 500 都生成型号；400 / 500 的说明里明确标注「非标定制」。
     * 其它非标（CUSTOM）返回 null —— 外径走人工备注，不生成型号。
     * 返回 {型号, 目录名称, 技术参数说明}。
     */
    public static String[] describe(String seriesCode, int speed, String dirCode,
                                    String widthCode, String reelCode) {
        String[] se = find(SERIES, seriesCode);
        String[] dir = find(DIRECTIONS, dirCode);
        String[] width = find(WIDTHS, widthCode);
        String[] reel = findReel(reelCode);
        if (se == null || dir == null || width == null || reel == null
                || !hasSpeed(speed) || REEL_CUSTOM.equals(reel[0])) return null;
        String model = se[0] + "-" + speed + dir[0] + "-" + width[0] + reel[0];
        String name = se[0] + " " + se[1] + " · " + dir[1] + " "
                + speed + "M/min · 标签 " + width[1] + " · 料盘 " + reel[1];
        boolean custom = "NONSTANDARD".equals(reel[3]);
        String spec = "料盘外径 " + reel[1] + "｜" + se[2]
                + "｜标签宽 " + width[1] + "｜出标速度 " + speed + "M/min｜"
                + dir[1] + "｜" + se[1]
                + (SAMPLE_SET.contains(model) ? "｜原表 8 个样例型号之一" : "｜按参数生成")
                + (custom ? "｜非标定制：请把外径与特殊配置写进订单 / 设备备注" : "");
        return new String[]{model, name, spec};
    }

    /** 旧 4 参重载：默认标准 300MM 料盘，兼容历史调用与旧数据。 */
    public static String[] describe(String seriesCode, int speed,
                                    String dirCode, String widthCode) {
        return describe(seriesCode, speed, dirCode, widthCode, REEL_STANDARD);
    }

    /** 表单参数版：{series, speed, dir, width, reel} 五项都来自受控选择，不能手输。 */
    public static String[] describe(Map<String, String> params) {
        if (params == null) return null;
        int speed;
        try { speed = Integer.parseInt(params.get("speed")); }
        catch (Exception e) { return null; }
        return describe(params.get("series"), speed, params.get("dir"),
                params.get("width"), params.get("reel"));
    }

    public static String modelOf(String seriesCode, int speed,
                                 String dirCode, String widthCode) {
        String[] d = describe(seriesCode, speed, dirCode, widthCode, REEL_STANDARD);
        return d == null ? null : d[0];
    }

    /** 从型号反解参数，返回 {系列, 速度, 方向, 宽度码, 料盘码}；非法型号返回 null。 */
    public static String[] parse(String model) {
        if (model == null) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("^(FB400|FB500)-(\\d+)([RL])-(\\d{2})(\\d{3})$")
                .matcher(model.trim());
        if (!m.matches()) return null;
        if (findReel(m.group(5)) == null || REEL_CUSTOM.equals(m.group(5))) return null;
        return new String[]{m.group(1), m.group(2), m.group(3), m.group(4), m.group(5)};
    }

    /** 校验型号是否落在合法组合内（含 400 / 500 非标定制）。 */
    public static boolean isValid(String model) {
        String[] p = parse(model);
        if (p == null) return false;
        int speed;
        try { speed = Integer.parseInt(p[1]); } catch (Exception e) { return false; }
        return describe(p[0], speed, p[2], p[3], p[4]) != null;
    }

    /**
     * 生成全部 84 个标准型号，仅供自检 / 批量核对使用；
     * UI、数据库种子、Excel 均不铺开这份清单。
     */
    public static String[][] allModels() {
        return models(false);
    }

    /** 含 400 / 500 非标定制的全部可生成型号，仅供自检。 */
    public static String[][] allReelModels() {
        return models(true);
    }

    private static String[][] models(boolean includeNonstandard) {
        List<String[]> out = new ArrayList<>();
        for (String[] se : SERIES) {
            for (int speed : SPEEDS) {
                for (String[] dir : DIRECTIONS) {
                    for (String[] width : WIDTHS) {
                        for (String[] reel : REELS) {
                            if (!includeNonstandard && !"STANDARD".equals(reel[3])) continue;
                            String[] d = describe(se[0], speed, dir[0], width[0], reel[0]);
                            if (d != null) out.add(d);
                        }
                    }
                }
            }
        }
        return out.toArray(new String[0][]);
    }

    public static boolean isSample(String model) {
        return SAMPLE_SET.contains(model);
    }

    private HeaderModels() {}
}
