package com.febin.header;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 型号与配件的一个子页面（V10）：标头类型 / 配件 / 核心部件型号 / 版本兼容规则。
 *
 * 四页共用一套「搜索 + 分页 + 条目卡 + 停用区」的骨架，靠 intent 里的 kind 决定：
 * 取哪张表、显示什么字段、编辑弹什么表单、要哪个权限。这样四页的交互永远一致，
 * 改一处搜索逻辑不会漏改另一页。
 */
public class CatalogListActivity extends Activity {

    public static final String K_KIND = "kind";

    /** 一页 6 条：PDA 竖屏一屏正好翻完 6 张卡，不用边滑边数。 */
    private static final int PAGE_SIZE = 6;

    private String kind = Db.KIND_TYPE;
    private Ui.Screen screen;
    private LinearLayout listBox, pageBar, disabledBox;
    private TextView summary, toggle;
    private EditText searchBox;

    private boolean editable;
    private boolean showDisabled;
    private int page;
    private String query = "";
    private String pendingId = "";

    @Override protected void onCreate(android.os.Bundle b) {
        super.onCreate(b);
        String k = getIntent().getStringExtra(K_KIND);
        if (k != null && !k.isEmpty()) kind = k;

        if (!Session.guard(this, Schema.OP_CATALOG_VIEW)) {
            Ui.toast(this, "当前账号无权查看型号与配件目录，已记入审计流水");
            finish();
            return;
        }
        editable = Session.can(writeOp());
        screen = Ui.screen(this, title(), editable ? subTitle() : "只读 · " + subTitle(), true)
                .crumb("首页 › 型号与配件 › " + title());

        LinearLayout intro = Ui.card(this);
        intro.addView(Ui.text(this, introText(), 13, R.color.text_sub));
        screen.body.addView(intro);

        // 搜索 + 计数 + 停用开关放同一张卡：顶部一块就看全「找、数、翻」
        LinearLayout searchCard = Ui.card(this);
        searchBox = Ui.input(this, "搜索 名称 / 型号 / 说明 / 类别", "", false);
        searchBox.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                query = s.toString().trim();
                page = 0;
                renderList();
            }
        });
        searchCard.addView(searchBox);

        LinearLayout sumRow = new LinearLayout(this);
        sumRow.setOrientation(LinearLayout.HORIZONTAL);
        sumRow.setGravity(Gravity.CENTER_VERTICAL);
        sumRow.setPadding(0, Ui.dp(this, 8), 0, 0);
        summary = Ui.text(this, "", 12, R.color.text_sub);
        summary.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        sumRow.addView(summary);
        toggle = Ui.miniButton(this, "显示停用", 0, 0, v -> {
            showDisabled = !showDisabled;
            renderList();
        });
        sumRow.addView(toggle);
        searchCard.addView(sumRow);
        screen.body.addView(searchCard);

        if (editable) {
            screen.body.addView(Ui.button(this, addLabel(), R.color.brand, R.color.surface,
                    v -> openEditor(null)));
        }

        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        screen.body.addView(listBox);

        pageBar = new LinearLayout(this);
        pageBar.setOrientation(LinearLayout.HORIZONTAL);
        pageBar.setGravity(Gravity.CENTER_VERTICAL);
        pageBar.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
        screen.body.addView(pageBar);

        disabledBox = new LinearLayout(this);
        disabledBox.setOrientation(LinearLayout.VERTICAL);
        screen.body.addView(disabledBox);
    }

    @Override protected void onResume() {
        super.onResume();
        if (screen == null) return;
        // 下拉刷新（V15.4）：五个子页面共用这一个列表页
        Ui.bindPullDown(this, screen, this::renderList);
        renderList();
    }

    /* ==================== 文案 ==================== */

    private String title() {
        if (Db.KIND_ACC.equals(kind)) return "配件";
        if (Db.KIND_COMP.equals(kind)) return "核心部件型号";
        if (Db.KIND_RULE.equals(kind)) return "版本兼容规则";
        return "标头类型";
    }

    private String subTitle() {
        if (Db.KIND_ACC.equals(kind)) return "登记设备时能勾选的配件";
        if (Db.KIND_COMP.equals(kind)) return "主板 / 收卷 / 放卷 / PLC / HMI 可选型号";
        if (Db.KIND_RULE.equals(kind)) return "部件之间允许的版本组合，不一致只警告";
        return "登记设备时能选的标头型号";
    }

    private String introText() {
        if (Db.KIND_ACC.equals(kind)) {
            return "配件只记名称、型号与说明；勾选后会把名称和型号快照写进设备档案，"
                    + "以后改目录不影响已登记的设备。";
        }
        if (Db.KIND_COMP.equals(kind)) {
            return "换件只追加历史，不覆盖旧值。默认版本会在技术员选型时自动带入，"
                    + "型号停用后登记页不再显示，但已写入档案的版本记录不受影响。";
        }
        if (Db.KIND_RULE.equals(kind)) {
            return "示例：主板 MB-V2 只允许 HMI 3.*。登记 / 换件时不一致只提示警告，不阻断流程。"
                    + "允许版本可写 3.* 或 3.2,3.3。";
        }
        return "五档参数（宽度 / 料盘 / 收卷 / 放卷 / 功能）组合出型号，这里存的是"
                + "「常用 / 自定义」的标头条目，登记时直接选，不用每次重填参数。"
                + "型号图片就在每条右边「上传图片 / 换图」，点开可选拍照或相册，"
                + "传完上传到服务器，登记选型时能直接看到。";
    }

    private String addLabel() {
        if (Db.KIND_ACC.equals(kind)) return "＋ 新增配件";
        if (Db.KIND_COMP.equals(kind)) return "＋ 新增核心部件型号";
        if (Db.KIND_RULE.equals(kind)) return "＋ 新增版本兼容规则";
        return "＋ 新增标头类型";
    }

    private String writeOp() {
        return Db.KIND_COMP.equals(kind) || Db.KIND_RULE.equals(kind)
                ? Schema.OP_COMPONENT_RULE : Schema.OP_CATALOG_EDIT;
    }

    private String noPermText() {
        return "只有总监能维护" + title() + "，已记入审计流水";
    }

    /* ==================== 列表 ==================== */

    private void renderList() {
        if (listBox == null) return;
        Draft.setRefresh(this::renderList);   // 提交成功后就地刷新本页
        listBox.removeAllViews();
        pageBar.removeAllViews();
        disabledBox.removeAllViews();

        List<Map<String, String>> active = filter(Db.get(this).catalogEntries(kind, true));
        List<Map<String, String>> disabled = filter(Db.get(this).catalogEntries(kind, false));
        // catalogEntries(false) 取的是「启用 + 停用」全部，这里只留停用的那几条
        for (int i = disabled.size() - 1; i >= 0; i--) {
            if ("0".equals(disabled.get(i).getOrDefault("active", "1"))) continue;
            disabled.remove(i);
        }

        int total = active.size() + disabled.size();
        summary.setText(query.isEmpty() ? "启用 " + active.size() + " 条"
                : "匹配 " + active.size() + " 条");
        toggle.setText(showDisabled ? "收起停用" : "停用" + (disabled.isEmpty() ? ""
                : " " + disabled.size()));

        if (total == 0 && query.isEmpty()) {
            LinearLayout c = Ui.card(this);
            c.addView(Ui.text(this, "还没有条目。"
                    + (editable ? "点上面的「" + addLabel().replace("＋ ", "")
                    + "」，或在登录页载入演示数据自动预置。" : "请联系总监维护。"),
                    13, R.color.text_sub));
            listBox.addView(c);
            return;
        }
        if (active.isEmpty()) {
            LinearLayout c = Ui.card(this);
            c.addView(Ui.text(this, query.isEmpty()
                    ? "没有启用的条目，可展开下方「已停用」恢复。"
                    : "没有匹配「" + query + "」的条目，换个关键词试试。",
                    13, R.color.text_sub));
            listBox.addView(c);
        }

        int pages = Math.max(1, (active.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        if (page > pages - 1) page = pages - 1;
        int from = page * PAGE_SIZE;
        int to = Math.min(active.size(), from + PAGE_SIZE);
        for (int i = from; i < to; i++) {
            listBox.addView(itemCard(active.get(i), false));
        }
        if (pages > 1) buildPager(pages, active.size(), from, to);

        if (showDisabled) {
            disabledBox.addView(Ui.section(this, "已停用 · " + disabled.size() + " 条"));
            if (disabled.isEmpty()) {
                LinearLayout c = Ui.card(this);
                c.addView(Ui.text(this, "没有停用的条目。", 13, R.color.text_sub));
                disabledBox.addView(c);
            } else {
                for (Map<String, String> m : disabled) disabledBox.addView(itemCard(m, true));
            }
        }
    }

    private void buildPager(final int pages, int count, int from, int to) {
        pageBar.addView(Ui.miniButton(this, "‹ 上一页", 0, 0, page > 0 ? v -> {
            page--;
            renderList();
        } : null));
        TextView mid = Ui.text(this, "第 " + (page + 1) + " / " + pages + " 页 · "
                + (from + 1) + "-" + to + " / " + count, 12, R.color.text_sub);
        mid.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        mid.setLayoutParams(lp);
        pageBar.addView(mid);
        pageBar.addView(Ui.miniButton(this, "下一页 ›", 0, 0, page < pages - 1 ? v -> {
            page++;
            renderList();
        } : null));
    }

    /** 关键词过滤：名称 / 型号 / 说明 / 类别 / 允许版本，任意命中即可。 */
    private List<Map<String, String>> filter(List<Map<String, String>> src) {
        List<Map<String, String>> out = new ArrayList<>();
        String q = query.toLowerCase();
        for (Map<String, String> m : src) {
            if (q.isEmpty()) { out.add(m); continue; }
            String hay = (str(m, "name") + " " + str(m, "model") + " " + str(m, "spec") + " "
                    + str(m, "default_version") + " " + str(m, "note") + " "
                    + str(m, "allowed_versions") + " "
                    + Schema.componentLabel(str(m, "category")) + " "
                    + Schema.componentLabel(str(m, "partner_category"))).toLowerCase();
            if (hay.contains(q)) out.add(m);
        }
        return out;
    }

    /* ==================== 条目卡 ==================== */

    private View itemCard(Map<String, String> m, boolean disabled) {
        LinearLayout card = Ui.card(this);
        if (disabled) card.setAlpha(0.72f);

        // 标题行：缩略图（有图才显示）+ 标题 + 状态徽标
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        String img = str(m, "image_path");
        if (!img.isEmpty()) {
            android.widget.ImageView thumb = Ui.thumb(this, img, 44);
            // 现场看不清 44dp 缩略图，点一下全屏看
            Ui.zoomable(this, thumb, img, itemTitle(m));
            head.addView(thumb);
        }

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        if (!img.isEmpty()) texts.setPadding(Ui.dp(this, 10), 0, 0, 0);

        TextView title = Ui.text(this, itemTitle(m), 15,
                disabled ? R.color.text_sub : R.color.text_main);
        title.setTypeface(null, Typeface.BOLD);
        texts.addView(title);

        String key = itemKeyLine(m);
        if (!key.isEmpty()) texts.addView(Ui.text(this, key, 12, R.color.brand));

        String note = itemNoteLine(m);
        if (!note.isEmpty()) texts.addView(Ui.text(this, note, 12, R.color.text_sub));

        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        texts.setLayoutParams(tlp);
        head.addView(texts);
        if (disabled) head.addView(Ui.chip(this, "已停用", R.color.muted_pale, R.color.text_sub));
        else if (Db.KIND_COMP.equals(kind) || Db.KIND_RULE.equals(kind)) {
            head.addView(Ui.chip(this, Schema.componentLabel(str(m, "category")),
                    R.color.brand_pale, R.color.brand));
        }
        card.addView(head);

        // 底行：谁什么时候改的 + 小按钮（不再用占满整行的「编辑 / 停用」大按钮）
        LinearLayout foot = new LinearLayout(this);
        foot.setOrientation(LinearLayout.HORIZONTAL);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        foot.setPadding(0, Ui.dp(this, 8), 0, 0);

        String who = str(m, "updated_by").isEmpty() ? str(m, "created_by") : str(m, "updated_by");
        String when = str(m, "updated_at").isEmpty() ? str(m, "created_at") : str(m, "updated_at");
        TextView meta = Ui.text(this, (who.isEmpty() ? "—" : who) + " · " + Db.fmt(when),
                11, R.color.text_sub);
        meta.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        foot.addView(meta);

        if (editable) {
            final String id = idOf(m);
            if (disabled) {
                foot.addView(Ui.miniButton(this, "恢复", R.color.ok_pale, R.color.ok, v -> {
                    org.json.JSONObject p = Draft.put(Draft.put(Draft.put(
                            Draft.json(), "kind", kind), "id", id), "active", true);
                    Draft.action(this, Draft.PAGE_CATALOG, "catalog.active", id,
                            "恢复 " + itemTitle(m), "已停用", "已启用", p);
                    renderList();
                }));
            } else {
                foot.addView(Ui.miniButton(this, "编辑", 0, 0, v -> openEditor(m)));
                foot.addView(Ui.miniButton(this, img.isEmpty() ? "上传图片" : "换图", 0, 0,
                        v -> pickImage(id)));
                foot.addView(Ui.miniButton(this, "停用", R.color.warn_pale, R.color.warn,
                        v -> Ui.confirm(this, "停用",
                                "停用后登记时不再显示「" + itemTitle(m)
                                        + "」，已写入设备档案的快照不受影响。可在「显示停用」里恢复。",
                                () -> {
                                    org.json.JSONObject p = Draft.put(Draft.put(Draft.put(
                                            Draft.json(), "kind", kind), "id", id), "active", false);
                                    Draft.action(this, Draft.PAGE_CATALOG, "catalog.active", id,
                                            "停用 " + itemTitle(m), "已启用", "已停用", p);
                                    renderList();
                                })));
            }
        } else if (!disabled) {
            card.setOnClickListener(v -> Ui.toast(this, "只读：型号与配件只有总监能改"));
        }
        card.addView(foot);
        return card;
    }

    private String itemTitle(Map<String, String> m) {
        if (Db.KIND_RULE.equals(kind)) {
            return str(m, "model") + " → " + Schema.componentLabel(str(m, "partner_category"));
        }
        if (Db.KIND_COMP.equals(kind)) return str(m, "model");
        return str(m, "name").isEmpty() ? str(m, "model") : str(m, "name");
    }

    private String itemKeyLine(Map<String, String> m) {
        if (Db.KIND_RULE.equals(kind)) {
            return "允许对方版本 " + (str(m, "allowed_versions").isEmpty()
                    ? "不限" : str(m, "allowed_versions"));
        }
        String ver = str(m, "default_version");
        if (Db.KIND_COMP.equals(kind)) {
            return ver.isEmpty() ? "默认版本未设置" : "默认版本 " + ver;
        }
        String model = str(m, "model");
        StringBuilder sb = new StringBuilder();
        if (!model.isEmpty()) sb.append("型号 ").append(model);
        if (!ver.isEmpty()) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append("默认版本 ").append(ver);
        }
        return sb.toString();
    }

    private String itemNoteLine(Map<String, String> m) {
        if (Db.KIND_RULE.equals(kind)) {
            String note = str(m, "note");
            return note.isEmpty() ? "不一致只警告，不阻断登记" : note;
        }
        return str(m, "spec");
    }

    private String idOf(Map<String, String> m) {
        return str(m, Db.catalogPk(kind));
    }

    /* ==================== 新增 / 编辑 ==================== */

    private void openEditor(Map<String, String> m) {
        if (!Session.guard(this, writeOp())) {
            Ui.toast(this, noPermText());
            return;
        }
        if (Db.KIND_COMP.equals(kind) || Db.KIND_RULE.equals(kind)) {
            openComponentEditor(m);
        } else {
            openSimpleEditor(m);
        }
    }

    /** 标头类型 / 配件：名称 + 型号 + 说明 + 排序。 */
    private void openSimpleEditor(Map<String, String> m) {
        boolean isType = Db.KIND_TYPE.equals(kind);
        Ui.form(this, (m == null ? "新增" : "编辑") + title(),
                new Ui.Field[]{
                        Ui.Field.of("name", "名称", isType ? "如 高速型标头" : "如 物联模块",
                                m == null ? "" : str(m, "name")),
                        Ui.Field.of("model", "型号", isType ? "如 FB-300H" : "如 IOT-M1",
                                m == null ? "" : str(m, "model")),
                        Ui.Field.area("spec", "说明", "规格 / 适用场景",
                                m == null ? "" : str(m, "spec")),
                        Ui.Field.of("sort", "排序号（可选）", "数字小的排前面，留空＝按名称",
                                sortText(m))
                },
                r -> {
                    if (str(r, "name").trim().isEmpty()) {
                        Ui.toast(this, "名称不能为空");
                        return;
                    }
                    org.json.JSONObject p = Draft.put(Draft.put(
                            Draft.put(Draft.put(Draft.put(Draft.json(), "kind", kind),
                                    "id", m == null ? "" : idOf(m)), "name", r.get("name")),
                            "model", r.get("model")), "spec", r.get("spec"));
                    Draft.put(p, "imagePath", m == null ? "" : str(m, "image_path"));
                    Draft.put(p, "sortNo", sortOf(r.get("sort")));
                    Draft.action(this, Draft.PAGE_CATALOG, "catalog.entry",
                            m == null ? Draft.token() : idOf(m),
                            (m == null ? "新增" : "修改") + title(),
                            m == null ? "无" : itemTitle(m),
                            str(r, "name") + " / " + str(r, "model"), p);
                    renderList();
                });
    }

    /** 核心部件型号 / 兼容规则：先选部件类别，再填字段。 */
    private void openComponentEditor(Map<String, String> m) {
        String[] labels = new String[Schema.COMPONENT_CATEGORIES.length];
        for (int i = 0; i < labels.length; i++) {
            labels[i] = Schema.componentLabel(Schema.COMPONENT_CATEGORIES[i]);
        }
        final String[] picked = {m == null || str(m, "category").isEmpty()
                ? Schema.C_MAINBOARD : str(m, "category")};
        Ui.select(this, Db.KIND_RULE.equals(kind) ? "规则主体部件" : "部件类别", labels,
                Schema.COMPONENT_CATEGORIES, (val, label) -> {
                    picked[0] = val;
                    if (Db.KIND_COMP.equals(kind)) {
                        Ui.form(this, (m == null ? "新增" : "编辑") + "部件型号 · " + label,
                                new Ui.Field[]{
                                        Ui.Field.of("model", "型号", "如 MB-V2 / S7-1200 / TP-07i",
                                                m == null ? "" : str(m, "model")),
                                        Ui.Field.of("ver", "默认版本",
                                                "如 HW 2.1 / FW 3.2 / V4.5",
                                                m == null ? "" : str(m, "default_version")),
                                        Ui.Field.of("spec", "说明", "规格 / 适用机型",
                                                m == null ? "" : str(m, "spec")),
                                        Ui.Field.of("sort", "排序号（可选）",
                                                "数字小的排前面，留空＝按型号",
                                                sortText(m))
                                },
                                r -> {
                                    if (str(r, "model").trim().isEmpty()) {
                                        Ui.toast(this, "型号不能为空");
                                        return;
                                    }
                                    org.json.JSONObject p = Draft.put(Draft.put(
                                            Draft.put(Draft.put(Draft.put(Draft.json(),
                                                    "id", m == null ? "" : idOf(m)),
                                                    "category", picked[0]), "model", r.get("model")),
                                            "version", r.get("ver")), "spec", r.get("spec"));
                                    Draft.put(p, "imagePath", m == null ? "" : str(m, "image_path"));
                                    Draft.put(p, "sortNo", sortOf(r.get("sort")));
                                    Draft.action(this, Draft.PAGE_CATALOG, "catalog.comp",
                                            m == null ? Draft.token() : idOf(m),
                                            (m == null ? "新增" : "修改") + "部件型号 · " + label,
                                            m == null ? "无" : itemTitle(m), str(r, "model"), p);
                                    renderList();
                                });
                    } else {
                        final String[] partner = {m == null || str(m, "partner_category").isEmpty()
                                ? Schema.C_HMI : str(m, "partner_category")};
                        Ui.select(this, "被约束的部件", labels, Schema.COMPONENT_CATEGORIES,
                                (pv, pl) -> {
                                    partner[0] = pv;
                                    Ui.form(this, "版本兼容规则 · " + label + " → " + pl,
                                            new Ui.Field[]{
                                                    Ui.Field.of("model", "主体部件型号",
                                                            "如 MB-V2", m == null ? ""
                                                            : str(m, "model")),
                                                    Ui.Field.of("allowed", "允许的对方版本",
                                                            "如 3.* 或 3.2,3.3", m == null ? ""
                                                            : str(m, "allowed_versions")),
                                                    Ui.Field.of("note", "说明",
                                                            "如 主板 V2 不兼容 HMI 4.x",
                                                            m == null ? "" : str(m, "note")),
                                                    Ui.Field.of("sort", "排序号（可选）",
                                                            "数字小的排前面，留空＝按类别型号",
                                                            sortText(m))
                                            },
                                            r -> {
                                                if (str(r, "model").trim().isEmpty()) {
                                                    Ui.toast(this, "型号不能为空");
                                                    return;
                                                }
                                                org.json.JSONObject p = Draft.put(Draft.put(
                                                        Draft.put(Draft.put(Draft.put(Draft.json(),
                                                                "id", m == null ? "" : idOf(m)),
                                                                "category", picked[0]),
                                                                "model", r.get("model")),
                                                        "partnerCategory", partner[0]), "allowed", r.get("allowed"));
                                                Draft.put(p, "note", r.get("note"));
                                                Draft.put(p, "imagePath", m == null ? "" : str(m, "image_path"));
                                                Draft.put(p, "sortNo", sortOf(r.get("sort")));
                                                Draft.action(this, Draft.PAGE_CATALOG, "catalog.rule",
                                                        m == null ? Draft.token() : idOf(m),
                                                        (m == null ? "新增" : "修改") + "版本兼容规则",
                                                        m == null ? "无" : itemTitle(m),
                                                        label + " → " + pl, p);
                                                renderList();
                                            });
                                });
                    }
                });
    }

    private String sortText(Map<String, String> m) {
        String s = m == null ? "" : str(m, "sort_no");
        return s.isEmpty() || "0".equals(s) ? "" : s;
    }

    private static int sortOf(String s) {
        try { return Integer.parseInt(String.valueOf(s).trim()); }
        catch (Exception e) { return 0; }
    }

    /* ==================== 图片 ==================== */

    private void pickImage(String id) {
        pendingId = id;
        Ui.select(this, "条目图片", new String[]{"拍照", "从相册选择", "删除图片"},
                new String[]{"photo", "pick", "clear"}, (val, label) -> {
                    if ("photo".equals(val)) AttachmentHelper.takePhoto(this);
                    else if ("pick".equals(val)) {
                        AttachmentHelper.pickFile(this, "image/*", AttachmentHelper.REQ_FILE);
                    } else {
                        Map<String, String> m = Db.get(this).catalogItem(kind, pendingId);
                        if (m != null) {
                            // V12.2：删图也是删除动作 —— 确认后立即生效，不进草稿
                            Ui.confirm(this, "删除这张图片？",
                                    "图片会从「" + itemTitle(m) + "」上移除，"
                                            + "点「确定」立即生效，点「取消」不动；条目本身和其它字段不变。",
                                    () -> CloudSync.requireOnline(this, "删除目录图片", () -> {
                                        boolean done = applyImageNow(m, "");
                                        Ui.toast(this, done ? "图片已删除" : "删除失败，请重试");
                                        renderList();
                                    }));
                        }
                        pendingId = "";
                    }
                });
    }

    /** V12.2：删除图片直接写库（换图仍走草稿）。 */
    private boolean applyImageNow(Map<String, String> m, String path) {
        String id = idOf(m);
        if (Db.KIND_COMP.equals(kind)) {
            return Db.get(this).saveComponentCatalog(id, str(m, "category"), str(m, "model"),
                    str(m, "default_version"), str(m, "spec"), path,
                    sortOf(str(m, "sort_no"))) != null;
        }
        if (Db.KIND_RULE.equals(kind)) {
            return Db.get(this).saveCompatRule(id, str(m, "category"), str(m, "model"),
                    str(m, "partner_category"), str(m, "allowed_versions"), str(m, "note"),
                    path, sortOf(str(m, "sort_no"))) != null;
        }
        return Db.get(this).saveCatalogEntry(kind, id, str(m, "name"), str(m, "model"),
                str(m, "spec"), path, sortOf(str(m, "sort_no"))) != null;
    }

    /** 换图：仍先入草稿，底部提交才更新目录条目。 */
    private void saveWithImage(Map<String, String> m, String path) {
        String id = idOf(m);
        org.json.JSONObject p = Draft.put(Draft.put(Draft.put(Draft.json(), "kind", kind),
                "id", id), "path", path);
        Draft.action(this, Draft.PAGE_CATALOG, "catalog.image", id,
                (path.isEmpty() ? "移除图片 · " : "更新图片 · ") + itemTitle(m),
                str(m, "image_path").isEmpty() ? "无图" : "已有图",
                path.isEmpty() ? "无图" : "新图", p);
    }

    @Override protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        if (pendingId.isEmpty()) return;
        AttachmentHelper.Info info = AttachmentHelper.archive(this, req, result, data);
        if (info == null) { Ui.toast(this, "未选择图片"); pendingId = ""; return; }
        Map<String, String> m = Db.get(this).catalogItem(kind, pendingId);
        if (m != null) {
            saveWithImage(m, info.path);
            renderList();
        }
        pendingId = "";
    }

    @Override public void onRequestPermissionsResult(int req, String[] perms, int[] grants) {
        super.onRequestPermissionsResult(req, perms, grants);
        AttachmentHelper.onPermissionResult(this, req, perms, grants);
    }

    /* ==================== 小控件 ==================== */

    private static String str(Map<String, String> m, String k) {
        if (m == null) return "";
        String v = m.get(k);
        return v == null ? "" : v;
    }
}
