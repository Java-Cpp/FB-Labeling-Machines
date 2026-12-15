package com.febin.header;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class DeviceDetailActivity extends Activity {

    /** V15.16：四个页签拍在同一行 —— 设备信息 / 进度 / 售后 / 记录 */
    private static final int TAB_INFO = 0;
    private static final int TAB_PROGRESS = 1;
    private static final int TAB_RECORD = 2;
    private static final int TAB_AFTERSALES = 3;
    private static final String K_TAB = "detail_tab";

    private String deviceId;
    private Ui.Screen screen;
    private int tab = TAB_INFO;
    // V9.1：主管验收在档案内一屏完成（视频 + 照片 + 通过按钮），不再走 3 步向导
    private boolean inAcceptWizard = false;
    private AttachmentHelper.Info acceptVideo, acceptPhoto;
    private String acceptSlot = "";
    // V14.2：三步串行 + 左右滑动 —— 一屏只放一步，滑到哪儿看哪儿
    private android.widget.HorizontalScrollView stepScroll;
    private LinearLayout stepStrip;
    private int stepPage = 0;
    private boolean pageInited = false;
    private boolean lastAccepted = false;
    private Runnable snapTask;
    private ViewGroup stepHost;
    private final TextView[] stepChips = new TextView[3];
    private final boolean[] stepDone = new boolean[3];

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!Session.guard(this, Schema.OP_DEVICE_VIEW)) {
            Ui.toast(this, "当前账号无权查看设备档案，已记入审计流水");
            finish();
            return;
        }
        deviceId = getIntent().getStringExtra("device_id");
        if (b != null) tab = b.getInt(K_TAB, TAB_INFO);
        // 从待办中心点进来时直接落在「进度」——那里才是要动手的地方
        tab = getIntent().getIntExtra("tab", tab);
        screen = Ui.screen(this, "设备档案",
                "设备信息 / 进度 / 售后 / 记录，一个页签一件事", true)
                .crumb("首页 › 设备台账 › 设备档案");
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt(K_TAB, tab);
    }

    @Override protected void onResume() {
        super.onResume();
        if (screen == null) return;   // 入口权限拒绝后已 finish，不再渲染
        render();
        // 下拉刷新（V15.4）：顶部下拉 → 从服务器拉一次 → 就地重绘
        Ui.bindPullDown(this, screen, this::render);
        // 别人刚传的附件、刚改的状态，进这一页就拉一次（20 秒内不重复拉，避免来回切页打服务器）
        if (!CloudSync.running() && CloudSync.due(this)) {
            CloudSync.pullAsync(this, this::render);
        }
    }

    /**
     * 两个页签（V14 重构）。
     *
     * 原来三个页签「设备信息 / 设备进度 / 记录」，同一件事散在三处：附件拍在信息页、
     * 部件版本两页各有一份、记录单独一页。现在按「看」和「办」分成两页：
     * · 设备信息：设备信息（含状态可改）+ 部件 + 附件 + 设备记录 —— 任何时候都能看；
     * · 进度：① 装备与资料 → ② 主管验收 → ③ 出货交接，一步一步往下走。
     */
    private void render() {
        // V11：草稿条固定在底部，两个页签共用一份草稿（改完一处换页签也还在）
        Draft.setRefresh(this::render);   // 提交成功后就地刷新本页
        if (inAcceptWizard) { renderAcceptForm(); return; }
        screen.body.removeAllViews();
        Db db = Db.get(this);
        Map<String, String> d = db.device(deviceId);
        if (d == null) {
            screen.body.addView(Ui.text(this, "档案不存在或已删除", 14, R.color.text_sub));
            return;
        }

        boolean legacy = "1".equals(d.getOrDefault("is_legacy", "0"));
        boolean accepted = db.isAccepted(deviceId);
        Map<String, String> ship = db.shipment(deviceId);
        List<String> pending = db.pendingItems(deviceId);

        screen.headerSub.setText(d.get("iot_id") + " · " + Schema.statusLabel(d.get("status"))
                + (legacy ? " · 存量补录" : ""));
        screen.body.addView(tabBar());

        if (tab == TAB_INFO) {
            // 任何时候都能看：一行「还差几项」+ 主档 + 附件
            // 核心部件版本只在「进度」页维护（V15.16 从信息页移走，两个页签不再重复）
            if (!legacy) addProgressPeek(pending);
            addBaseCard(d, legacy);
            if (legacy) addLegacyCard(d, db);
            addDocsCard(d);
            return;
        }

        // ---------- 售后页（V15.16）：一台设备可以挂多张工单 ----------
        if (tab == TAB_AFTERSALES) {
            db.ensureTicketNos();          // 老工单没编号的补上，再画列表
            addAfterSalesCard(db);
            return;
        }

        // ---------- 记录页：扫码 / 旧码 / 事件时间轴 ----------
        if (tab == TAB_RECORD) {
            addRecordCard(d, db);
            return;
        }

        // ---------- 进度页 ----------
        if (legacy) {
            LinearLayout tip = Ui.card(this);
            tip.addView(Ui.text(this, "存量补录设备不走「装备 → 验收 → 交接」流程，"
                    + "这一页只留订单绑定；售后、记录是上面的页签。", 12, R.color.text_sub));
            screen.body.addView(tip);
            addOrderCard(d, db);
            return;
        }

        boolean step1 = step1Done(d, db);
        // 当前该办第几步：资料没齐停 ①，齐了等 ②，验收过了等 ③
        int want = !accepted ? (step1 ? 1 : 0) : 2;
        if (!pageInited) {
            stepPage = want;
            pageInited = true;
        } else if (accepted && !lastAccepted) {
            stepPage = 2;                      // 刚验收通过 → 自动翻到交接页
        } else if (stepPage > want) {
            stepPage = want;                   // 退回整改后回落到该办的那一步
        }
        lastAccepted = accepted;

        addStepBar(step1, accepted, ship != null);
        buildStepPager(d, db, step1, accepted, ship);
    }

    /** 第一步是否齐了：类型 + 配件 + 订单 + 五个部件版本 + 视频附件，五项全绿才算走完。 */
    private boolean step1Done(Map<String, String> d, Db db) {
        return !d.getOrDefault("type_id", "").isEmpty()
                && !"无".equals(Db.accessoryText(d.get("accessory_snapshot")))
                && db.activeBinding(deviceId) != null
                && db.componentCountCurrent(deviceId) >= Schema.COMPONENT_CATEGORIES.length
                && db.docs(deviceId).size() > 0;
    }

    /** 信息页顶部一行：还差几项，点一下切到进度页 —— 紧凑，又不会漏掉该办的事。 */
    private void addProgressPeek(List<String> pending) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setBackground(Ui.round(this, Ui.color(this,
                pending.isEmpty() ? R.color.brand_pale : R.color.warn_pale), 10, 0, 0));
        row.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Ui.dp(this, 10);
        row.setLayoutParams(lp);

        StringBuilder sb = new StringBuilder();
        if (pending.isEmpty()) {
            sb.append("流程都走完了 · 状态与记录见下方");
        } else {
            sb.append("还差 ").append(pending.size()).append(" 项：");
            int n = 0;
            for (String p : pending) {
                if (n++ >= 2) { sb.append(" 等"); break; }
                if (n > 1) sb.append("、");
                sb.append(chipText(p));
            }
        }
        TextView t = Ui.text(this, sb.toString(), 11,
                pending.isEmpty() ? R.color.brand : R.color.warn);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        row.addView(t, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView go = Ui.text(this, "进度 ›", 11, R.color.brand);
        go.setSingleLine(true);
        go.setPadding(Ui.dp(this, 8), 0, 0, 0);
        row.addView(go);
        row.setOnClickListener(v -> {
            tab = TAB_PROGRESS;
            render();
        });
        screen.body.addView(row);
    }

    /**
     * 三步横向分页：一页一步，左右滑动（或点顶部步骤条）切换。
     *
     * 顺序是硬的：① 的五项没全绿，② 页只给一句「未开启」；② 没过，③ 页同样不给办。
     * 每页宽度严格等于视口宽（不加页间距），滚动量就是 i × 视口宽，
     * 这样吸附后卡片左右边缘与「设备信息」页一致，也不会出现隔壁页露一条边。
     */
    private void buildStepPager(Map<String, String> d, Db db, boolean s1, boolean accepted,
                                Map<String, String> ship) {
        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        hs.setFillViewport(true);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.bottomMargin = Ui.dp(this, 2);
        hs.setLayoutParams(hlp);

        LinearLayout strip = new LinearLayout(this);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        hs.addView(strip, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        int vw0 = Math.max(Ui.dp(this, 200), viewport());
        LinearLayout[] pages = new LinearLayout[3];
        for (int i = 0; i < 3; i++) {
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setLayoutParams(new LinearLayout.LayoutParams(
                    vw0, ViewGroup.LayoutParams.WRAP_CONTENT));
            strip.addView(col);
            pages[i] = col;
        }

        stepHost = pages[0];
        addStep1Card(d, db, s1);
        stepHost = pages[1];
        addStep2Card(db, accepted, s1);
        stepHost = pages[2];
        addStep3Card(db, ship, accepted);
        stepHost = null;

        // 拖动中实时同步步骤条；抬手 260ms（等惯性滑完）再吸附到最近一页
        hs.setOnScrollChangeListener((v, x, y, ox, oy) -> {
            int vw = hs.getWidth();
            if (vw <= 0 || x == ox) return;
            int idx = Math.max(0, Math.min(2, Math.round(x / (float) vw)));
            if (idx != stepPage) {
                stepPage = idx;
                refreshStepChips();
            }
        });
        hs.setOnTouchListener((v, e) -> {
            int a = e.getActionMasked();
            if (a == android.view.MotionEvent.ACTION_UP
                    || a == android.view.MotionEvent.ACTION_CANCEL) {
                if (snapTask != null) hs.removeCallbacks(snapTask);
                snapTask = () -> snapStep(hs);
                hs.postDelayed(snapTask, 260);
            }
            return false;
        });

        screen.body.addView(hs);
        stepScroll = hs;
        stepStrip = strip;

        // 首帧后按真实视口宽把每页校正成「一屏一页」，再定位到当前步。
        // 必须每次都校（不能只校一次）：从别的页面返回时页是按估算宽建的，
        // 少校一次就会页宽大于视口 —— 卡片右侧被裁、左边露出隔壁页一条边。
        hs.post(() -> {
            int vw = hs.getWidth();
            if (vw <= 0) return;
            for (int i = 0; i < strip.getChildCount(); i++) {
                View c = strip.getChildAt(i);
                ViewGroup.LayoutParams lp = c.getLayoutParams();
                if (lp.width != vw) { lp.width = vw; c.setLayoutParams(lp); }
            }
            // 页宽变了要等下一帧重排，滚动上限才对
            hs.post(() -> hs.scrollTo(Math.min(stepPage, 2) * vw, 0));
        });
    }

    /** 吸附：按 scrollX / 视口宽 四舍五入到最近一页，再平移到整页位置。 */
    private void snapStep(android.widget.HorizontalScrollView hs) {
        int vw = hs.getWidth();
        if (vw <= 0) return;
        int idx = Math.max(0, Math.min(2, Math.round(hs.getScrollX() / (float) vw)));
        hs.smoothScrollTo(idx * vw, 0);
        if (idx != stepPage) {
            stepPage = idx;
            refreshStepChips();
        }
    }

    /** 顶部步骤条点击：直接翻到那一页。 */
    private void goStep(int i) {
        stepPage = Math.max(0, Math.min(2, i));
        int vw = stepScroll == null ? 0 : stepScroll.getWidth();
        if (vw > 0) stepScroll.smoothScrollTo(stepPage * vw, 0);
        refreshStepChips();
    }

    private void refreshStepChips() {
        String[] labels = {"① 装备", "② 验收", "③ 交接"};
        for (int i = 0; i < 3; i++) {
            if (stepChips[i] != null) applyChip(stepChips[i], labels[i], stepDone[i], stepPage == i);
        }
    }

    /** 三个步骤卡都挂到当前页里（不直接挂 body），页面才是一屏一步。 */
    private void hostCard(View v) {
        if (stepHost != null) stepHost.addView(v);
        else screen.body.addView(v);
    }

    /** 进度页的按钮：比全局 miniButton 大一号，戴手套也好点，字号跟正文对齐。 */
    private TextView stepMini(String label, int fill, int fg, View.OnClickListener l) {
        TextView b = Ui.miniButton(this, label, fill, fg, l);
        b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14);
        b.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        return b;
    }

    /**
     * 视口宽：body 的内容宽（要扣掉左右 12dp 内边距）。
     *
     * 注意不能用 body.getWidth()：那是含 padding 的总宽，比可放内容的宽多 24dp，
     * 拿它当页宽会让卡片右边溢出到屏幕外。
     */
    private int viewport() {
        int w = screen.body.getWidth()
                - screen.body.getPaddingLeft() - screen.body.getPaddingRight();
        if (w <= 0) w = getResources().getDisplayMetrics().widthPixels - Ui.dp(this, 24);
        return w;
    }

    /** 三步条：① 装备 → ② 验收 → ③ 交接；点一下翻到那页，当前页高亮。 */
    private void addStepBar(boolean s1, boolean s2, boolean s3) {
        LinearLayout card = Ui.card(this);
        card.setPadding(Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8));
        LinearLayout.LayoutParams clp = (LinearLayout.LayoutParams) card.getLayoutParams();
        clp.bottomMargin = Ui.dp(this, 10);
        card.setLayoutParams(clp);

        stepDone[0] = s1;
        stepDone[1] = s2;
        stepDone[2] = s3;

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        stepChips[0] = stepChip("① 装备", s1, stepPage == 0);
        stepChips[1] = stepChip("② 验收", s2, stepPage == 1);
        stepChips[2] = stepChip("③ 交接", s3, stepPage == 2);
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            stepChips[i].setOnClickListener(v -> goStep(idx));
        }
        row.addView(stepChips[0]);
        row.addView(stepArrow(stepPage == 1));
        row.addView(stepChips[1]);
        row.addView(stepArrow(stepPage == 2));
        row.addView(stepChips[2]);
        card.addView(row);
        screen.body.addView(card);
    }

    private TextView stepChip(String label, boolean done, boolean current) {
        TextView t = Ui.text(this, label, 13, R.color.text_sub);
        t.setGravity(android.view.Gravity.CENTER);
        t.setPadding(0, Ui.dp(this, 9), 0, Ui.dp(this, 9));
        t.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        applyChip(t, label, done, current);
        return t;
    }

    private void applyChip(TextView t, String label, boolean done, boolean current) {
        t.setText((done ? "✓ " : "") + label);
        t.setTextColor(Ui.color(this, current ? R.color.surface
                : (done ? R.color.brand : R.color.text_sub)));
        t.setTypeface(null, current || done ? android.graphics.Typeface.BOLD
                : android.graphics.Typeface.NORMAL);
        int bg = current ? R.color.brand : (done ? R.color.brand_pale : R.color.window_bg);
        t.setBackground(Ui.round(this, Ui.color(this, bg), 9, bg, 0));
    }

    private TextView stepArrow(boolean on) {
        TextView t = Ui.text(this, "›", 18, on ? R.color.brand : R.color.text_sub);
        t.setPadding(Ui.dp(this, 4), 0, Ui.dp(this, 4), 0);
        return t;
    }

    /** 步骤卡：标题 + 右侧状态徽标。 */
    private LinearLayout stepCard(String title, String state, int stateColor, int stateBg) {
        LinearLayout card = Ui.card(this);
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(android.view.Gravity.CENTER_VERTICAL);
        head.setPadding(0, Ui.dp(this, 2), 0, Ui.dp(this, 4));

        TextView t = Ui.text(this, title, 15, R.color.text_main);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        head.addView(t, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView st = Ui.text(this, state, 12, stateColor);
        st.setBackground(Ui.round(this, Ui.color(this, stateBg), 20, 0, 0));
        st.setPadding(Ui.dp(this, 10), Ui.dp(this, 4), Ui.dp(this, 10), Ui.dp(this, 4));
        head.addView(st);
        card.addView(head);
        return card;
    }

    /** 清单行：✓ / ✗ + 一句「项目 · 现状」，右侧可带一个动作小按钮。 */
    private LinearLayout checkRow(boolean ok, String label, String value,
                                  String action, Runnable act) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));

        TextView mark = Ui.text(this, ok ? "✓" : "✗", 14,
                ok ? R.color.brand : R.color.warn);
        mark.setTypeface(null, android.graphics.Typeface.BOLD);
        // 文字多于一行时，✓ / ✗ 贴首行，不然会飘到中间看着错位
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                Ui.dp(this, 20), ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.gravity = android.view.Gravity.TOP;
        mlp.topMargin = Ui.dp(this, 1);
        mark.setLayoutParams(mlp);
        row.addView(mark);

        TextView txt = Ui.text(this, label + " · " + value, 14,
                ok ? R.color.text_main : R.color.warn);
        txt.setLineSpacing(Ui.dp(this, 2), 1f);
        txt.setMaxLines(3);
        txt.setEllipsize(android.text.TextUtils.TruncateAt.END);
        row.addView(txt, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (action != null && act != null) {
            row.addView(stepMini(action, ok ? 0 : R.color.brand_pale,
                    ok ? R.color.text_sub : R.color.brand, v -> act.run()));
        }
        return row;
    }

    /**
     * 带自定义内容的检查行（V15.18）：✓ + 小标题 + 右侧动作，下面接任意 View。
     *
     * <p>「标头类型」「部件版本」这类一行文字说不清、又想让人看见预览的，用这个而不是 checkRow。
     */
    private LinearLayout checkBlock(boolean ok, String label, String action, Runnable act,
                                    View content) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.TOP);
        row.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));

        TextView mark = Ui.text(this, ok ? "✓" : "✗", 14,
                ok ? R.color.brand : R.color.warn);
        mark.setTypeface(null, android.graphics.Typeface.BOLD);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                Ui.dp(this, 20), ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.gravity = android.view.Gravity.TOP;
        mlp.topMargin = Ui.dp(this, 1);
        mark.setLayoutParams(mlp);
        row.addView(mark);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        col.addView(Ui.text(this, label, 12, R.color.text_sub));
        if (content != null) col.addView(content);
        row.addView(col);

        if (action != null && act != null) {
            row.addView(stepMini(action, ok ? 0 : R.color.brand_pale,
                    ok ? R.color.text_sub : R.color.brand, v -> act.run()));
        }
        return row;
    }

    /**
     * 部件版本预览（V15.18）：一行「已登记 3 / 5」+ 每个部件一枚胶囊（类别 + 版本号），
     * 缺的类别单独一行灰字提示。比原来的「0 / 5 已登记」能直接看出装了哪些。
     */
    private View componentPreview(Db db, int comp, int total) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bl.topMargin = Ui.dp(this, 2);
        box.setLayoutParams(bl);

        TextView head = Ui.text(this, "已登记 " + comp + " / " + total
                + (comp >= total ? " · 五类齐全" : ""), 14,
                comp >= total ? R.color.brand : R.color.text_main);
        box.addView(head);

        List<Map<String, String>> list = db.components(deviceId);
        java.util.Set<String> have = new java.util.HashSet<>();
        if (!list.isEmpty()) {
            int maxW = getResources().getDisplayMetrics().widthPixels - Ui.dp(this, 92);
            LinearLayout chipRow = null;
            int used = 0;
            for (Map<String, String> c : list) {
                String cat = c.get("category");
                have.add(cat);
                String v = shortVer(c);
                String s = Schema.componentLabel(cat) + (v.isEmpty() ? "" : " " + v);
                int w = chipWidth(s);
                if (chipRow == null || used + w > maxW) {
                    chipRow = new LinearLayout(this);
                    chipRow.setOrientation(LinearLayout.HORIZONTAL);
                    box.addView(chipRow);
                    used = 0;
                }
                chipRow.addView(chip(s));
                used += w;
            }
        }
        StringBuilder miss = new StringBuilder();
        for (String cat : Schema.COMPONENT_CATEGORIES) {
            if (have.contains(cat)) continue;
            if (miss.length() > 0) miss.append("、");
            miss.append(Schema.componentLabel(cat));
        }
        if (miss.length() > 0) {
            TextView m = Ui.text(this, "待补：" + miss, 11, R.color.warn);
            m.setPadding(0, Ui.dp(this, 2), 0, 0);
            box.addView(m);
        }
        return box;
    }

    /** 部件胶囊里那截短版本号：优先软件版本，其次程序 / 固件，最后落到型号。 */
    private static String shortVer(Map<String, String> c) {
        String[] keys = {"version_no", "program_version", "fw_version", "model"};
        for (String k : keys) {
            String v = c.getOrDefault(k, "");
            if (v != null && !v.trim().isEmpty()) return v.trim();
        }
        return "";
    }

    /** ① 装备与资料：配件、订单、部件版本、视频与附件。 */
    private void addStep1Card(Map<String, String> d, Db db, boolean done) {
        LinearLayout card = stepCard("① 装备与资料",
                done ? "✓ 已完成" : "待完成",
                done ? R.color.brand : R.color.warn,
                done ? R.color.brand_pale : R.color.warn_pale);

        boolean canType = Session.can(Schema.OP_CATALOG_EDIT);
        String tn = d.getOrDefault("type_name_snapshot", "");
        boolean typeOk = !d.getOrDefault("type_id", "").isEmpty();
        // V15.18：标头类型不再挤成「名称 · 右出标 · 标签 · 料盘 · 型号」一整行，
        // 改成主名称 + 参数胶囊，和「设备信息」页排版一致
        card.addView(checkBlock(typeOk, "标头类型",
                canType ? (typeOk ? "改" : "选") : null,
                canType ? this::pickHeaderType : null,
                tn.trim().isEmpty()
                        ? Ui.text(this, "还没选型号 · 点右边「选」挑一个", 13, R.color.warn)
                        : typeBlock(tn, false)));

        String acc = Db.accessoryText(d.get("accessory_snapshot"));
        boolean accOk = !"无".equals(acc);
        card.addView(checkRow(accOk, "配件", acc,
                canType ? (accOk ? "改" : "勾") : null,
                canType ? this::pickAccessories : null));

        Map<String, String> ab = db.activeBinding(deviceId);
        boolean bindOk = ab != null;
        String bindVal = bindOk
                ? ab.get("order_no_snapshot") + " · " + ab.getOrDefault("customer_snapshot", "")
                : "未绑定（有订单再绑，客户与部门自动带入）";
        card.addView(checkRow(bindOk, "订单", bindVal,
                Session.can(Schema.OP_BIND) ? (bindOk ? "改绑" : "绑定") : null,
                Session.can(Schema.OP_BIND) ? this::bindOrder : null));

        int comp = db.componentCountCurrent(deviceId);
        int totalComp = Schema.COMPONENT_CATEGORIES.length;
        boolean compOk = comp >= totalComp;
        // V15.18：改名「部件版本」，并把已登记的部件版本直接预览出来（五类各一枚胶囊）
        card.addView(checkBlock(compOk, "部件版本",
                compOk ? "查看" : "补录",
                () -> startActivity(Ui.top(this, ComponentActivity.class)
                        .putExtra("device_id", deviceId)),
                componentPreview(db, comp, totalComp)));

        int docs = db.docs(deviceId).size() + Draft.docDrafts(this, deviceId).size();
        boolean canDoc = Session.can(Schema.OP_DOC_ADD);
        card.addView(checkRow(docs > 0, "视频 / 附件",
                docs == 0 ? "还没有（可拍照、录像、选文件）" : docs + " 个（照片 / 录像 / 文件）",
                canDoc ? "＋" : null,
                canDoc ? this::addAttachmentSheet : null));

        if (bindOk) {
            Ui.kvGrid(card, this,
                    "订单客户", ab.get("customer_snapshot"),
                    "使用部门", ab.get("using_dept_snapshot"),
                    "销售", ab.get("sales_person_snapshot"),
                    "调试", ab.get("debug_person_snapshot"));
        }
        card.addView(Ui.text(this, done
                ? "五项都齐了，第 ② 步主管验收已开启，往左滑过去。"
                : "五项都绿了才会开启第 ② 步；改完直接生效，不用提交。", 12, R.color.text_sub));
        hostCard(card);
    }

    /** 附件动作面板：拍照 / 录像 / 选文件，三个入口收在一个「＋」里。 */
    private void addAttachmentSheet() {
        Ui.sheet(this, "添加视频 / 附件", "拍 / 录 / 选完点确定，立即上传到服务器",
                new String[]{"拍照", "录像", "选文件"},
                new String[]{"现场照片，可多张", "短视频，录完直接归档", "出库单 / 图纸 / PDF 等"},
                new String[]{"photo", "video", "file"},
                (v, label) -> {
                    if ("photo".equals(v)) addAttachment(AttachmentHelper.REQ_PHOTO);
                    else if ("video".equals(v)) addAttachment(AttachmentHelper.REQ_VIDEO);
                    else addAttachment(AttachmentHelper.REQ_FILE);
                });
    }

    /** ② 主管验收：看最近一次结果与视频 / 照片，能验收的给两个动作。 */
    private void addStep2Card(Db db, boolean accepted, boolean unlocked) {
        LinearLayout card = stepCard("② 主管验收",
                accepted ? "✓ 已通过" : (unlocked ? "待验收" : "未开启"),
                accepted ? R.color.brand : (unlocked ? R.color.warn : R.color.text_sub),
                accepted ? R.color.brand_pale
                        : (unlocked ? R.color.warn_pale : R.color.window_bg));

        // 顺序门控：① 五项没全绿，这一页不给验收动作，只说清楚差在哪、怎么回去补
        if (!unlocked && !accepted) {
            card.addView(Ui.text(this, "① 装备与资料的五项还没全绿：标头类型、配件、订单、"
                    + "部件版本 5 类、视频/附件。补齐后这一页自动开启。", 13, R.color.text_sub));
            LinearLayout back = new LinearLayout(this);
            back.setOrientation(LinearLayout.HORIZONTAL);
            back.setPadding(0, Ui.dp(this, 6), 0, 0);
            back.addView(stepMini("‹ 回第 ① 步补齐", R.color.brand_pale,
                    R.color.brand, v -> goStep(0)));
            card.addView(back);
            hostCard(card);
            return;
        }

        List<Map<String, String>> accs = db.acceptances(deviceId);
        Map<String, String> last = accs.isEmpty() ? null : accs.get(0);
        if (last == null) {
            card.addView(Ui.text(this, accepted
                    ? "验收记录未归档（设备状态已标记为验收通过）"
                    : "现场核对型号 / 配件 / 部件版本 / 外观，拍一段验收视频 + 一张验收照片。",
                    13, R.color.text_sub));
        } else {
            String vd = last.getOrDefault("video_doc", "");
            String pd = last.getOrDefault("photo_doc", "");
            String line = Db.fmt(last.get("accepted_at")) + " · "
                    + ("PASS".equals(last.get("result")) ? "通过" : "退回整改")
                    + " · " + last.getOrDefault("accepted_by", "");
            String sum = last.getOrDefault("summary", "");
            if (!sum.isEmpty()) line += " · " + sum;
            TextView t = Ui.text(this, line, 13,
                    "PASS".equals(last.get("result")) ? R.color.text_sub : R.color.warn);
            t.setMaxLines(3);
            card.addView(t);

            LinearLayout vr = new LinearLayout(this);
            vr.setOrientation(LinearLayout.HORIZONTAL);
            vr.setPadding(0, Ui.dp(this, 4), 0, 0);
            vr.addView(stepMini(vd.isEmpty() ? "视频缺" : "看验收视频",
                    vd.isEmpty() ? R.color.warn_pale : 0,
                    vd.isEmpty() ? R.color.warn : 0, v -> viewAccDoc(vd, true)));
            vr.addView(stepMini(pd.isEmpty() ? "照片缺" : "看验收照片",
                    pd.isEmpty() ? R.color.warn_pale : 0,
                    pd.isEmpty() ? R.color.warn : 0, v -> viewAccDoc(pd, false)));
            if (accs.size() > 1) {
                vr.addView(stepMini("历史 " + accs.size() + " 条", 0, 0,
                        v -> showAcceptHistory(accs)));
            }
            card.addView(vr);
        }

        if (!accepted && Session.can(Schema.OP_ACCEPT)) {
            card.addView(Ui.actRow(this, "验收通过",
                    "拍一段验收视频 + 一张验收照片，签个核对项", R.color.brand,
                    R.color.surface, v -> acceptHere("PASS")));
            LinearLayout more = new LinearLayout(this);
            more.setOrientation(LinearLayout.HORIZONTAL);
            more.addView(stepMini("有问题 · 退回整改", R.color.warn_pale,
                    R.color.warn, v -> acceptHere("REJECT")));
            card.addView(more);
        } else if (!accepted) {
            card.addView(Ui.text(this, "验收由主管办；技术员与总监可以在这里看记录。",
                    12, R.color.text_sub));
        }
        hostCard(card);
    }

    /** 验收历史：全部记录一次性列出（含视频 / 照片文件名）。 */
    private void showAcceptHistory(List<Map<String, String>> accs) {
        StringBuilder sb = new StringBuilder();
        for (Map<String, String> r : accs) {
            sb.append(Db.fmt(r.get("accepted_at"))).append("  ")
                    .append("PASS".equals(r.get("result")) ? "验收通过" : "退回整改")
                    .append("  ").append(r.getOrDefault("accepted_by", "")).append('\n');
            sb.append("　核对项：").append(r.getOrDefault("check_items", "")).append('\n');
            String sum = r.getOrDefault("summary", "");
            if (!sum.isEmpty()) sb.append("　说明：").append(sum).append('\n');
            sb.append("　视频：").append(orEmpty(r.get("video_doc")).isEmpty()
                    ? "未归档" : "已归档").append("　照片：")
                    .append(orEmpty(r.get("photo_doc")).isEmpty() ? "未归档" : "已归档")
                    .append("\n\n");
        }
        Ui.info(this, "验收记录（" + accs.size() + " 条）", sb.toString());
    }

    /**
     * ③ 出货交接：和交接页的 ①②③ 一一对应（材料 / 接货人 / 签名）。
     *
     * 交接数据是在提交那一刻才落库的，所以未交接时这里只能列出「要交什么」，
     * 交接完再把三样材料按实际归档情况展示出来。
     */
    private void addStep3Card(Db db, Map<String, String> ship, boolean accepted) {
        LinearLayout card = stepCard("③ 出货交接",
                ship != null ? "✓ 已交接" : (accepted ? "待交接" : "未开启"),
                ship != null ? R.color.brand : (accepted ? R.color.warn : R.color.text_sub),
                ship != null ? R.color.brand_pale
                        : (accepted ? R.color.warn_pale : R.color.window_bg));

        if (ship != null) {
            Ui.kvGrid(card, this,
                    "接货人", ship.get("receiver"),
                    "联系电话", ship.get("receiver_phone"),
                    "经办人", ship.get("created_by"),
                    "交接时间", Db.fmt(ship.get("received_at")));

            LinearLayout vr = new LinearLayout(this);
            vr.setOrientation(LinearLayout.HORIZONTAL);
            vr.setPadding(0, Ui.dp(this, 4), 0, 0);
            String[] keys = {"goods_photo_doc", "outbound_doc", "signature_doc"};
            String[] names = {"货物照片", "出库单", "签名"};
            for (int i = 0; i < keys.length; i++) {
                final Map<String, String> f = db.docById(ship.getOrDefault(keys[i], ""));
                final String docName = names[i];
                vr.addView(stepMini(docName + (f == null ? " 缺" : ""),
                        f == null ? R.color.warn_pale : 0,
                        f == null ? R.color.warn : 0,
                        v -> {
                            if (f == null) Ui.toast(this, docName + " 未归档");
                            else viewDoc(f);
                        }));
            }
            card.addView(vr);
            hostCard(card);
            return;
        }

        // 未交接：先卡顺序，② 没过就不铺三样要求，免得以为马上能拉货
        if (!accepted) {
            card.addView(Ui.text(this, "② 主管验收还没通过，这一页未开启。", 13, R.color.text_sub));
            LinearLayout back = new LinearLayout(this);
            back.setOrientation(LinearLayout.HORIZONTAL);
            back.setPadding(0, Ui.dp(this, 6), 0, 0);
            back.addView(stepMini("‹ 回第 ② 步看验收", R.color.brand_pale,
                    R.color.brand, v -> goStep(1)));
            card.addView(back);
            hostCard(card);
            return;
        }

        // 验收过了：三样要求，和交接页三个小节对齐
        card.addView(checkRow(false, "① 材料", "货物照片 + 出库单两张照片", null, null));
        card.addView(checkRow(false, "② 接货人", "姓名（可从上次交接带入）+ 联系电话", null, null));
        card.addView(checkRow(false, "③ 签名", "接货人现场手写签名", null, null));

        if (Session.can(Schema.OP_HANDOVER)) {
            card.addView(Ui.actRow(this, "办出货交接",
                    "拍货物照片 / 出库单，请接货人签个名",
                    R.color.brand, R.color.surface,
                    v -> {
                        if (!Db.get(this).isAccepted(deviceId)) {
                            Ui.toast(this, "主管验收通过后才能出货交接");
                            return;
                        }
                        startActivity(Ui.top(this, HandoverActivity.class)
                                .putExtra("device_id", deviceId));
                    }));
        } else {
            card.addView(Ui.text(this, "出货交接由主管 / 总监办，这里只列出要交的三样。",
                    12, R.color.text_sub));
        }
        hostCard(card);
    }

    /** 订单卡（存量补录设备用：它们不走三步流程，但订单要能看能改）。 */
    private void addOrderCard(Map<String, String> d, Db db) {
        LinearLayout bind = Ui.card(this);
        bind.addView(Ui.section(this, "订单绑定 · 人员与部门由订单带入"));
        Map<String, String> ab = db.activeBinding(deviceId);
        if (ab == null) {
            bind.addView(Ui.text(this, "尚未绑定订单", 13, R.color.warn));
        } else {
            Ui.kvGrid(bind, this,
                    "订单号", ab.get("order_no_snapshot"),
                    "客户", ab.get("customer_snapshot"),
                    "使用部门", ab.get("using_dept_snapshot"),
                    "销售", ab.get("sales_person_snapshot"),
                    "调试", ab.get("debug_person_snapshot"),
                    "绑定时间", Db.fmt(ab.get("bound_at")));
            bind.addView(Ui.text(this, "操作人 " + orEmpty(ab.get("bound_by")),
                    11, R.color.text_sub));
        }
        LinearLayout row = Ui.buttonRow(this);
        if (Session.can(Schema.OP_BIND)) {
            row.addView(Ui.button(this, "绑定 / 改绑", R.color.brand, R.color.surface,
                    v -> bindOrder()));
            row.addView(Ui.button(this, "解绑", R.color.warn_pale, R.color.warn,
                    v -> unbindOrder()));
        }
        row.addView(Ui.button(this, "绑定历史", R.color.brand_pale, R.color.brand,
                v -> showBindingHistory()));
        bind.addView(row);
        screen.body.addView(bind);
    }

    /** 售后与负责人（进度页底部）。 */
    private void addAfterSalesCard(Db db) {
        LinearLayout after = Ui.card(this);
        after.addView(Ui.section(this, "售后 · 负责人与工单"));
        after.addView(Ui.text(this,
                "一台设备可以挂多张工单，各自一个工单号；点工单可以追加跟踪或关单。",
                11, R.color.text_sub));

        List<Map<String, String>> as = db.assignments(deviceId);
        if (as.isEmpty()) {
            after.addView(Ui.text(this, "尚未指派售后 / 交货负责人", 11, R.color.text_sub));
        }
        for (Map<String, String> r : as) {
            Ui.kv(after, this, Schema.assignKindLabel(r.get("kind")),
                    r.get("assignee") + "（" + Db.fmt(r.get("assigned_at")) + " 由 "
                            + r.getOrDefault("assigned_by", "") + " 指派）");
        }
        if (Session.can(Schema.OP_ASSIGN)) {
            after.addView(Ui.miniButton(this, "指派谁负责", 0, 0,
                    v -> assignHere(Db.get(this).device(deviceId).get("iot_id"))));
        }

        after.addView(Ui.line(this));
        List<Map<String, String>> tickets = db.tickets(deviceId);
        after.addView(Ui.text(this, tickets.isEmpty()
                ? "暂无售后工单" : "共 " + tickets.size() + " 张工单（新→旧）", 12, R.color.text_main));
        for (Map<String, String> t : tickets) {
            LinearLayout item = block();
            // 工单号放第一行：现场口头报的就是这串，没有它两张工单分不清
            String no = t.getOrDefault("ticket_no", "");
            TextView head = Ui.text(this, (no.isEmpty() ? "未编号" : no) + " · "
                    + t.get("issue_type") + " · "
                    + ("CLOSED".equals(t.get("status")) ? "已关闭" : "处理中"),
                    13, R.color.text_main);
            head.setTypeface(null, android.graphics.Typeface.BOLD);
            item.addView(head);
            Ui.kv(item, this, "问题描述", t.get("issue"));
            Ui.kv(item, this, "负责人", t.get("owner"));
            Ui.kv(item, this, "开单 / 关闭",
                    Db.fmt(t.get("opened_at")) + " / " + Db.fmt(t.get("closed_at")));
            if (!t.getOrDefault("follow_up", "").isEmpty()) {
                item.addView(Ui.line(this));
                item.addView(Ui.text(this, t.get("follow_up"), 11, R.color.text_main));
            }
            final String tid = t.get("ticket_id");
            if (Session.can(Schema.OP_TICKET_EDIT)) {
                item.setOnClickListener(v -> Ui.select(this, "工单操作",
                        new String[]{"追加跟踪记录", "关闭工单"},
                        new String[]{"FOLLOW", "CLOSE"},
                        (op, label) -> {
                            if ("CLOSE".equals(op)) {
                                if (!Session.guard(this, Schema.OP_TICKET_EDIT)) {
                                    Ui.toast(this, "当前角色不能关闭工单，已记入审计");
                                    return;
                                }
                                org.json.JSONObject p = Draft.put(
                                        Draft.put(Draft.json(), "ticketId", tid), "deviceId", deviceId);
                                Draft.action(this, Draft.PAGE_DEVICE, "ticket.close", tid,
                                        "关闭售后工单", "处理中", "已关闭", p);
                                render();
                            } else {
                                if (!Session.guard(this, Schema.OP_TICKET_EDIT)) {
                                    Ui.toast(this, "当前角色不能登记售后，已记入审计");
                                    return;
                                }
                                Ui.form(this, "追加售后跟踪",
                                        new Ui.Field[]{Ui.Field.area("text", "本次处理 / 回访记录",
                                                "如：更换传感器，现场复测正常", "")},
                                        r -> {
                                            String txt = r.getOrDefault("text", "");
                                            org.json.JSONObject p = Draft.put(
                                                    Draft.put(Draft.json(), "ticketId", tid),
                                                    "text", txt);
                                            Draft.action(this, Draft.PAGE_DEVICE, "ticket.follow",
                                                    tid, "追加售后跟踪", "", txt, p);
                                            render();
                                        });
                            }
                        }));
            } else {
                item.addView(Ui.text(this, "只读 · 跟踪与关单由主管 / 总监处理",
                        11, R.color.text_sub));
            }
            after.addView(item);
        }
        if (Session.can(Schema.OP_TICKET_EDIT)) {
            after.addView(Ui.button(this, "＋ 再开一张工单", R.color.brand, R.color.surface,
                    v -> addTicket()));
        }
        screen.body.addView(after);
    }

    /** 存量补录的原始资料（信息页）。 */
    private void addLegacyCard(Map<String, String> d, Db db) {
        LinearLayout lg = Ui.card(this);
        lg.addView(Ui.section(this, "存量补录 · 上系统前已出货"));
        lg.addView(Ui.text(this, "以下为补录时登记的原始信息，流程不补造。",
                11, R.color.text_sub));
        Ui.kvGrid(lg, this,
                "资料来源", d.getOrDefault("legacy_source", ""),
                "历史安装", d.getOrDefault("legacy_install_date", ""),
                "历史出货", d.getOrDefault("legacy_ship_date", ""),
                "历史订单", d.getOrDefault("legacy_order_no", ""),
                "客户", d.getOrDefault("legacy_customer", ""),
                "接货人", d.getOrDefault("legacy_receiver", ""),
                "补录人", d.getOrDefault("legacy_registered_by", ""),
                "补录时间", Db.fmt(d.getOrDefault("legacy_registered_at", "")));
        Ui.kv(lg, this, "缺失说明", d.getOrDefault("legacy_note", ""));
        String evId = d.getOrDefault("legacy_evidence_doc", "");
        Map<String, String> evDoc = evId.isEmpty() ? null : db.docById(evId);
        Ui.kv(lg, this, "纸质凭证", evDoc == null ? "未归档"
                : evDoc.getOrDefault("file_name", ""));
        screen.body.addView(lg);
    }

    /** 设备记录（原「记录」页签，V14 并进信息页底部）。 */
    private void addRecordCard(Map<String, String> d, Db db) {
        LinearLayout rec = Ui.card(this);
        rec.addView(Ui.section(this, "设备记录 · 扫码 / 旧码 / 时间轴"));

        List<Map<String, String>> sl = db.scanLogsForDevice(deviceId);
        rec.addView(Ui.text(this, sl.isEmpty() ? "暂无扫码记录"
                : "最近扫码 " + Math.min(sl.size(), 6) + " 次", 11, R.color.text_sub));
        int sn = 0;
        for (Map<String, String> s : sl) {
            if (sn++ >= 6) break;
            rec.addView(Ui.text(this, Db.fmt(s.get("at")) + " · "
                    + s.getOrDefault("operator_name", "") + " · "
                    + Schema.purposeLabel(s.get("purpose")) + " · "
                    + Schema.matchLabel(s.get("match_type")), 11, R.color.text_sub));
        }

        List<Map<String, String>> aliases = db.aliases(deviceId);
        rec.addView(Ui.line(this));
        rec.addView(Ui.text(this, "物联ID 历史（刷新后旧码仍可扫到本档案）",
                11, R.color.text_sub));
        if (aliases.isEmpty()) rec.addView(Ui.text(this, "暂无历史ID", 11, R.color.text_sub));
        for (Map<String, String> a : aliases) {
            rec.addView(Ui.text(this, a.get("iot_id")
                    + ("1".equals(a.get("is_current")) ? "  · 当前" : "  · 历史")
                    + "  " + a.getOrDefault("note", ""), 11, R.color.text_sub));
        }

        rec.addView(Ui.line(this));
        // 复机只有技术员；报修入口收到「售后」页签（V15.16 从记录页去掉，避免和再开一张工单重复）
        LinearLayout frow = new LinearLayout(this);
        frow.setOrientation(LinearLayout.HORIZONTAL);
        if (Session.can(Schema.OP_REFRESH)) {
            frow.addView(Ui.miniButton(this, "系统刷新 / 复机", R.color.warn_pale,
                    R.color.warn, v -> startActivity(Ui.top(this, RefreshActivity.class)
                            .putExtra("device_id", deviceId))));
        }
        if (Session.can(Schema.OP_SCAN_LOG_VIEW)) {
            // V15.24：带上本机编号，扫描记录页自动填「设备」并直接查出这台机器的扫码历史
            // 用普通 Intent 叠一层（不用 Ui.top 的 CLEAR_TOP），返回时能回到设备档案
            frow.addView(Ui.miniButton(this, "扫描记录", 0, 0,
                    v -> startActivity(new android.content.Intent(this, ScanLogActivity.class)
                            .putExtra("device", d.getOrDefault("iot_id", "")))));
        }
        frow.addView(Ui.miniButton(this, "时间轴", 0, 0, v -> showTimeline(db)));
        rec.addView(frow);
        screen.body.addView(rec);
    }

    /** 本机附件卡（信息页）：拍 / 录 / 选 + 待上传与已归档列表。 */
    private void addDocsCard(Map<String, String> d) {
        Db db = Db.get(this);
        LinearLayout docs = Ui.card(this);
        docs.addView(Ui.section(this, "本机附件 · 照片 / 录像 / 文件"));
        boolean canDoc = Session.can(Schema.OP_DOC_ADD);
        docs.addView(Ui.text(this, canDoc
                        ? "拍 / 录 / 选完点确定就上传；上传前文件只在本机，可预览可删。"
                        : "点缩略图直接预览；补传附件由技术员 / 主管办。",
                11, R.color.text_sub));
        if (canDoc) {
            LinearLayout drow = Ui.buttonRow(this);
            drow.addView(Ui.button(this, "拍照", R.color.brand, R.color.surface,
                    v -> addAttachment(AttachmentHelper.REQ_PHOTO)));
            drow.addView(Ui.button(this, "录像", R.color.brand, R.color.surface,
                    v -> addAttachment(AttachmentHelper.REQ_VIDEO)));
            drow.addView(Ui.button(this, "选文件", R.color.brand_pale, R.color.brand,
                    v -> addAttachment(AttachmentHelper.REQ_FILE)));
            docs.addView(drow);
        }
        List<Map<String, String>> pendingDocs = Draft.docDrafts(this, deviceId);
        List<Map<String, String>> docList = db.docs(deviceId);
        if (pendingDocs.isEmpty() && docList.isEmpty()) {
            docs.addView(Ui.text(this, "暂无附件", 11, R.color.text_sub));
        }
        for (final Map<String, String> p : pendingDocs) {
            final String path = p.get("path");
            final String mime = p.get("mime");
            final String name = p.get("name");
            addDocRow(docs, name,
                    AttachmentHelper.sizeText(sizeOf(p.get("size")))
                            + " · " + Db.fmt(p.get("at")) + " · " + Session.name(),
                    path, mime, "已提交 · 正在上传", R.color.warn,
                    () -> viewLocal(path, mime, name),
                    () -> deleteDocDraft(p.get("draft_id"), path, name));
        }
        for (final Map<String, String> f : docList) {
            boolean onServer = !orEmpty(f.get("file_id")).isEmpty();
            // 能补传附件的人才能删（技术员 / 主管 / 总监）；客户只看不留删除口子
            boolean canWipe = Session.can(Schema.OP_DOC_ADD);
            addDocRow(docs, f.get("file_name"),
                    AttachmentHelper.sizeText(sizeOf(f.get("size_bytes")))
                            + " · " + Db.fmt(f.get("uploaded_at")) + " · " + f.get("uploaded_by"),
                    f.get("file_path"), f.get("mime"),
                    onServer ? "已上传" : "已归档 · 未上传服务器",
                    onServer ? R.color.ok : R.color.warn,
                    () -> viewDoc(f), canWipe ? () -> confirmWipeDoc(f) : null, f.get("file_id"));
        }
        screen.body.addView(docs);
    }

    /** 缺口句子压成小标签：去掉「（…）」解释，超过 13 字截断，保证一行能放两三个。 */
    private static String chipText(String s) {
        if (s == null) return "";
        int i = s.indexOf('（');
        if (i > 0) s = s.substring(0, i);
        s = s.trim();
        if (s.length() > 13) s = s.substring(0, 12) + "…";
        return s;
    }

    /**
     * 设备主档（V13.5 收紧版）。
     *
     * 改之前：主档卡 + 下面「标头类型 / 配件」卡把同一件事说了两遍；型号没图时还要
     * 占一个 160dp 的空框；刷新次数、ERP ID 这类常年不看的字段各占一行 —— 一条档案滑两屏。
     * 现在：
     * · 型号图片只在真有图时画（110dp），没图只留一行说明；
     * · 短字段走两列网格（位置 / 人 / 时间），长字段整行（型号 / 类型 / 配件）；
     * · 刷新次数、ERP ID 收进「更多字段」折叠区，默认收起；
     * · 标头类型与配件的「选 / 勾」按钮并进这张卡，不再单独一张。
     */
    private void addBaseCard(Map<String, String> d, boolean legacy) {
        Db db = Db.get(this);
        boolean canEditDev = Session.can(Schema.OP_DEVICE_EDIT);
        boolean canType = Session.can(Schema.OP_CATALOG_EDIT);

        LinearLayout base = Ui.card(this);

        // 头：机身码 + 状态徽标同一行，一眼看到是哪台、到哪一步了
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView iot = Ui.text(this, d.get("iot_id"), 19, R.color.text_main);
        iot.setTypeface(null, android.graphics.Typeface.BOLD);
        head.addView(iot, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        boolean warnState = Schema.S_INSTALLED.equals(d.get("status"));
        TextView badge = Ui.text(this, Schema.statusLabel(d.get("status")), 11, R.color.surface);
        badge.setBackground(Ui.round(this, Ui.color(this,
                warnState ? R.color.warn : R.color.brand), 20, R.color.brand, 0));
        badge.setPadding(Ui.dp(this, 9), Ui.dp(this, 3), Ui.dp(this, 9), Ui.dp(this, 3));
        head.addView(badge);
        base.addView(head);
        if (legacy) {
            base.addView(Ui.text(this, "存量机 · 上系统前已出货（不补造流程）",
                    11, R.color.warn));
        }

        String tn = d.getOrDefault("type_name_snapshot", "");
        String tm = d.getOrDefault("type_model_snapshot", "");
        // 型号与类型分开排（V15.17）：类型原来是「名称 · 右出标 · 标签 · 料盘 · 型号」一整行，
        // 挤成三行还看不出层次；现在主名称加粗一行，参数做成小胶囊自动换行。
        Ui.kv(base, this, "标头型号", d.get("model"));
        base.addView(typeBlock(tn, true));

        // 型号实拍图：有图才画；没图不再留一个空框占掉小半屏
        Map<String, String> photo = db.primaryModelPhoto(d.getOrDefault("model", ""));
        if (photo != null) {
            base.addView(Ui.modelPhotoBlock(this, d.get("model"),
                    d.getOrDefault("type_name_snapshot", ""), 110, true));
        } else if (!d.getOrDefault("model", "").isEmpty()) {
            TextView noPic = Ui.text(this, "型号图片 · 这个型号还没有上传实拍图",
                    11, R.color.text_sub);
            noPic.setPadding(0, Ui.dp(this, 4), 0, 0);
            base.addView(noPic);
        }

        // 短字段两列排，比原来四行 kv 省一半高度
        Ui.kvGrid(base, this,
                "存放位置", d.get("location"),
                "安装人员", d.get("installed_by"),
                "安装完成", Db.fmt(d.get("installed_at")),
                "出货时间", Db.fmt(d.get("shipped_at")));
        Ui.kv(base, this, "配件快照", Db.accessoryText(d.get("accessory_snapshot")));

        if (Schema.S_INSTALLED.equals(d.get("status"))) {
            String waited = Db.daysSince(d.get("installed_at"));
            if (!waited.isEmpty()) {
                TextView w = Ui.text(this, "⚠ " + waited + " 仍未出货", 12, R.color.warn);
                w.setBackgroundColor(Ui.color(this, R.color.warn_pale));
                w.setPadding(Ui.dp(this, 8), Ui.dp(this, 5), Ui.dp(this, 8), Ui.dp(this, 5));
                LinearLayout.LayoutParams wl = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                wl.topMargin = Ui.dp(this, 6);
                w.setLayoutParams(wl);
                base.addView(w);
            }
        }

        // 一天看不了一次的字段收起来，别和常用信息抢位置
        String tid = d.getOrDefault("type_id", "");
        Ui.fold(this, base, "更多字段 · 刷新次数 / ERP ID / 目录条目", false, body -> {
            Ui.kvGrid(body, this,
                    "刷新次数", d.getOrDefault("refresh_count", "0"),
                    "ERP 外部ID", d.getOrDefault("external_id", ""));
            if (tid.isEmpty()) {
                Ui.kv(body, this, "目录条目",
                        "未挂目录（只有登记时的参数快照），选一次「选现有类型」就挂上");
            } else if (db.catalogItem(Db.KIND_TYPE, tid) == null) {
                Ui.kv(body, this, "目录条目", "目录里已找不到这条类型（可能被停用），下面显示的是档案快照");
            }
        });

        base.addView(Ui.line(this));

        // V15.13：四个平铺按钮（选现有类型 / 勾选配件 / 改主档 / 改状态）本质都是「编辑」，
        // 收成一个入口，点开再选要改哪一块，首屏不再被四个按钮占满。
        boolean canStatus = Session.can(Schema.OP_DEVICE_EDIT)
                || Session.can(Schema.OP_ACCEPT) || Session.can(Schema.OP_DEVICE_SHIP);
        java.util.List<String> editLabels = new java.util.ArrayList<>();
        java.util.List<String> editKeys = new java.util.ArrayList<>();
        if (canEditDev) {
            editLabels.add("改主档 · 型号 / 位置 / 安装与出货时间 / ERP ID");
            editKeys.add("main");
        }
        if (canStatus) {
            editLabels.add("改状态 · 安装 / 验收 / 出货");
            editKeys.add("status");
        }
        if (canType) {
            editLabels.add("选现有类型（标头型号）");
            editKeys.add("type");
            editLabels.add("勾选配件");
            editKeys.add("accessory");
        }

        if (editLabels.isEmpty()) {
            base.addView(Ui.text(this, "标头类型、配件与主档是受控信息，只有技术员 / 主管 / 总监能改；"
                    + "这里是档案快照。", 11, R.color.text_sub));
        } else if (editLabels.size() == 1) {
            base.addView(Ui.button(this, "编辑", R.color.brand, R.color.surface,
                    v -> runEdit(editKeys.get(0), d)));
        } else {
            base.addView(Ui.button(this, "编辑", R.color.brand, R.color.surface,
                    v -> Ui.select(this, "要改哪一块",
                            editLabels.toArray(new String[0]),
                            editKeys.toArray(new String[0]),
                            (key, label) -> runEdit(key, d))));
        }
        base.addView(Ui.text(this, editLabels.isEmpty()
                ? "只读 · 改主档请找技术员"
                : "改完立即生效，下面部件与附件会同步刷新。", 11, R.color.text_sub));
        screen.body.addView(base);
    }

    /** 「编辑」里选完之后的实际入口：按权限早就筛过了，这里只做分发。 */
    private void runEdit(String key, Map<String, String> d) {
        switch (key == null ? "" : key) {
            case "main":
                editDevice(d);
                break;
            case "status":
                changeStatus();
                break;
            case "type":
                pickHeaderType();
                break;
            case "accessory":
                pickAccessories();
                break;
            default:
                break;
        }
    }

    /** 名称 + 型号拼一行；任一侧为空时不留孤零零的「·」。 */
    private static String typeShow(String tn, String tm) {
        if (tn.isEmpty() && tm.isEmpty()) return "未选";
        if (tn.isEmpty()) return tm;
        if (tm.isEmpty() || tn.equals(tm)) return tn;
        return tn + " · " + tm;
    }

    /**
     * 标头类型排版（V15.17）：小节标题 + 主名称加粗 + 参数小胶囊（按宽度自动换行）。
     *
     * <p>数据里 name 本来就是一串「FB400 标准款 · 右出标 30M/min · 标签 80MM · 料盘 300MM」，
     * 整行显示会折成三行、每个 · 都一样重；拆成胶囊后一眼能数出几个参数。
     */
    private View typeBlock(String tn, boolean withTitle) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bl.topMargin = Ui.dp(this, 5);
        box.setLayoutParams(bl);

        if (withTitle) box.addView(Ui.text(this, "标头类型", 11, R.color.text_sub));
        if (tn == null || tn.trim().isEmpty()) {
            box.addView(Ui.text(this, "未选型号 · 点「编辑」选一次类型", 12, R.color.warn));
            return box;
        }
        String[] seg = tn.trim().split("\\s*[·・]\\s*");
        TextView name = Ui.text(this, seg[0], 15, R.color.text_main);
        name.setTypeface(null, android.graphics.Typeface.BOLD);
        name.setPadding(0, Ui.dp(this, 2), 0, Ui.dp(this, 3));
        box.addView(name);

        if (seg.length > 1) {
            int maxW = getResources().getDisplayMetrics().widthPixels - Ui.dp(this, 80);
            LinearLayout row = null;
            int used = 0;
            for (int i = 1; i < seg.length; i++) {
                String s = seg[i].trim();
                if (s.isEmpty()) continue;
                int w = chipWidth(s);
                if (row == null || used + w > maxW) {
                    row = new LinearLayout(this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    box.addView(row);
                    used = 0;
                }
                row.addView(chip(s));
                used += w;
            }
        }
        return box;
    }

    private TextView chip(String s) {
        TextView t = Ui.text(this, s, 11, R.color.brand);
        t.setBackground(Ui.round(this, Ui.color(this, R.color.brand_pale), 8, 0, 0));
        t.setPadding(Ui.dp(this, 7), Ui.dp(this, 3), Ui.dp(this, 7), Ui.dp(this, 3));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = Ui.dp(this, 6);
        lp.bottomMargin = Ui.dp(this, 5);
        t.setLayoutParams(lp);
        return t;
    }

    private int chipWidth(String s) {
        android.graphics.Paint p = new android.graphics.Paint();
        p.setTextSize(Ui.dp(this, 11));
        return (int) p.measureText(s) + Ui.dp(this, 20);
    }

    /**
     * 核心部件版本 · 查 / 补 / 改 / 删（设备信息页，V10.4；V13.5 改成单行）。
     *
     * 五类部件原来每类都是一个小方框（两行文字 + 两个按钮），五个框叠起来近 260dp。
     * 现在一类一行：左边部件名、中间版本、右边「补录 / 改」「删」两个小按钮，
     * 一屏就能看全五个，缺口在哪一目了然。
     */
    private void addComponentsCrudCard(Db db) {
        boolean can = Session.can(Schema.OP_COMPONENT_EDIT);
        List<Map<String, String>> comps = db.components(deviceId);
        java.util.Map<String, Map<String, String>> byCat = new java.util.HashMap<>();
        for (Map<String, String> c : comps) byCat.put(c.get("category"), c);
        int total = Schema.COMPONENT_CATEGORIES.length;

        LinearLayout comp = Ui.card(this);
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(android.view.Gravity.CENTER_VERTICAL);
        head.setPadding(0, Ui.dp(this, 2), 0, Ui.dp(this, 4));
        TextView t = Ui.text(this, "核心部件版本", 13, R.color.text_main);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        head.addView(t, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView cnt = Ui.text(this, comps.size() + " / " + total, 11,
                comps.size() < total ? R.color.warn : R.color.brand);
        cnt.setBackground(Ui.round(this, Ui.color(this,
                comps.size() < total ? R.color.warn_pale : R.color.brand_pale), 20, 0, 0));
        cnt.setPadding(Ui.dp(this, 9), Ui.dp(this, 3), Ui.dp(this, 9), Ui.dp(this, 3));
        head.addView(cnt);
        comp.addView(head);

        for (String cat : Schema.COMPONENT_CATEGORIES) {
            final Map<String, String> c = byCat.get(cat);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setPadding(0, Ui.dp(this, 5), 0, Ui.dp(this, 5));

            TextView name = Ui.text(this, Schema.componentLabel(cat), 12, R.color.text_main);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            name.setLayoutParams(new LinearLayout.LayoutParams(
                    Ui.dp(this, 66), ViewGroup.LayoutParams.WRAP_CONTENT));

            StringBuilder sb = new StringBuilder();
            if (c == null) {
                sb.append("版本待补全");
            } else {
                sb.append(Db.componentText(c)).append("  [")
                        .append(Schema.componentSourceLabel(c.getOrDefault("source", "")))
                        .append(']');
            }
            TextView val = Ui.text(this, sb.toString(), 12,
                    c == null ? R.color.warn : R.color.text_sub);
            val.setMaxLines(1);
            val.setEllipsize(android.text.TextUtils.TruncateAt.END);
            row.addView(name);
            row.addView(val, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            if (can) {
                row.addView(Ui.miniButton(this, c == null ? "补录" : "改版本", 0, 0,
                        v -> CompDialogs.edit(this, Draft.PAGE_DEVICE, deviceId, cat, c,
                                this::render)));
                if (c != null) {
                    row.addView(Ui.miniButton(this, "删", R.color.warn_pale, R.color.warn,
                            v -> CompDialogs.delete(this, Draft.PAGE_DEVICE, deviceId, cat, c,
                                    this::render)));
                }
            }
            comp.addView(row);
        }

        LinearLayout foot = new LinearLayout(this);
        foot.setOrientation(LinearLayout.HORIZONTAL);
        foot.setGravity(android.view.Gravity.CENTER_VERTICAL);
        foot.setPadding(0, Ui.dp(this, 4), 0, 0);
        TextView tip = Ui.text(this,
                can ? (comps.size() < total ? "出货前必须补齐" : "资料齐全")
                        : "只读 · 补录与换件请找技术员",
                11, comps.size() < total && can ? R.color.warn : R.color.text_sub);
        foot.addView(tip, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        foot.addView(Ui.miniButton(this, "更换历史", 0, 0, v -> showComponentHistory(db)));
        foot.addView(Ui.miniButton(this, "兼容性", 0, 0, v -> checkCompatAll(db)));
        comp.addView(foot);
        screen.body.addView(comp);
    }

    /** 部件版本变更历史：当前 / 已换下 / 已删除三种状态一眼分清。 */
    private void showComponentHistory(Db db) {
        List<Map<String, String>> h = db.componentHistory(deviceId);
        StringBuilder sb = new StringBuilder();
        if (h.isEmpty()) sb.append("暂无部件版本记录");
        for (Map<String, String> c : h) {
            String st = c.getOrDefault("status", "CURRENT");
            sb.append(Db.fmt(c.get("recorded_at"))).append("  ")
                    .append(Schema.componentLabel(c.get("category"))).append("  ")
                    .append("CURRENT".equals(st) ? "[当前]"
                            : ("DELETED".equals(st) ? "[已删除]" : "[已换下]"))
                    .append('\n').append("　").append(Db.componentText(c)).append('\n');
            String why = c.getOrDefault("replace_reason", "");
            if (!why.isEmpty()) sb.append("　原因：").append(why).append('\n');
            sb.append('\n');
        }
        Ui.info(this, "部件版本变更历史（" + h.size() + " 条）", sb.toString());
    }

    /** 兼容性检查：规则由总监维护，没维护时结果为空（不是"没问题"）。 */
    private void checkCompatAll(Db db) {
        StringBuilder sb = new StringBuilder();
        for (Map<String, String> c : db.components(deviceId)) {
            String ver = c.getOrDefault("fw_version", "");
            if (ver.isEmpty()) ver = c.getOrDefault("program_version", "");
            String warn = db.checkCompatibility(deviceId, c.get("category"),
                    c.getOrDefault("model", ""), ver);
            if (!warn.isEmpty()) sb.append(warn).append('\n');
        }
        if (sb.length() == 0) {
            Ui.info(this, "兼容性检查通过",
                    "当前五大部件版本组合未触发任何兼容规则冲突。\n\n"
                            + "若总监尚未维护规则，检查结果会始终为空 —— "
                            + "建议先在「型号与配件 → 版本兼容规则」补齐。");
        } else {
            Ui.info(this, "发现版本冲突", sb.toString());
        }
    }

    /**
     * 三个页签：设备信息 / 设备进度 / 记录。
     * 以前九组内容全铺在一页里，现场要滑很久才能找到验收按钮；现在按「看档案 / 办流程 / 查记录」分开。
     */
    private LinearLayout tabBar() {
        // V13.5：页签条原来是标准卡（上下各 14dp + 外边距 12dp），占掉近 80dp；
        // 这里改成薄卡（8dp 内边距 + 10dp 外边距），同样的三个页签只占 ~60dp
        LinearLayout card = Ui.card(this);
        card.setPadding(Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8));
        LinearLayout.LayoutParams cp = (LinearLayout.LayoutParams) card.getLayoutParams();
        cp.bottomMargin = Ui.dp(this, 10);
        card.setLayoutParams(cp);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        // V15.16：四个页签同一行 —— 设备信息 / 进度 / 售后 / 记录，字号与内边距跟着收紧
        row.addView(tabButton("设备信息", TAB_INFO));
        row.addView(tabButton("进度", TAB_PROGRESS));
        row.addView(tabButton("售后", TAB_AFTERSALES));
        row.addView(tabButton("记录", TAB_RECORD));
        card.addView(row);
        return card;
    }

    private TextView tabButton(String label, int idx) {
        boolean on = tab == idx;
        TextView t = Ui.text(this, label, 13, on ? R.color.surface : R.color.brand);
        t.setGravity(android.view.Gravity.CENTER);
        if (on) t.setTypeface(null, android.graphics.Typeface.BOLD);
        t.setSingleLine(true);
        t.setPadding(0, Ui.dp(this, 9), 0, Ui.dp(this, 9));
        t.setBackground(Ui.round(this, Ui.color(this, on ? R.color.brand : R.color.brand_pale),
                10, on ? R.color.brand : R.color.brand_pale, 0));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        lp.setMargins(Ui.dp(this, 2), 0, Ui.dp(this, 2), 0);
        t.setLayoutParams(lp);
        t.setOnClickListener(v -> {
            if (tab == idx) return;
            tab = idx;
            render();
        });
        return t;
    }

    /**
     * 核心部件版本卡。
     *
     * 同一个数据在两张页签里出现，但用途不同：
     * · 设备信息：只读，回答「这台机器装的是什么版本」；
     * · 设备进度：可维护，因为补版本 / 换件是出货前的硬条件，是要办的事。
     */
    private void addComponentsCard(Db db, boolean withActions) {
        LinearLayout comp = Ui.card(this);
        comp.addView(Ui.section(this, withActions
                ? "核心部件版本 · 出货前必须补齐"
                : "核心部件版本 · 当前生效"));
        List<Map<String, String>> comps = db.components(deviceId);
        java.util.Set<String> present = new java.util.HashSet<>();
        for (Map<String, String> c : comps) {
            present.add(c.get("category"));
            LinearLayout cb = block();
            cb.addView(Ui.text(this, Schema.componentLabel(c.get("category")),
                    13, R.color.text_main));
            cb.addView(Ui.text(this, Db.componentText(c) + "  ["
                    + Schema.componentSourceLabel(c.getOrDefault("source", "")) + "]",
                    12, R.color.text_sub));
            comp.addView(cb);
        }
        StringBuilder missCat = new StringBuilder();
        for (String cat : Schema.COMPONENT_CATEGORIES) {
            if (!present.contains(cat)) {
                if (missCat.length() > 0) missCat.append("、");
                missCat.append(Schema.componentLabel(cat));
            }
        }
        if (missCat.length() > 0) {
            comp.addView(Ui.text(this, "版本待补全：" + missCat, 12, R.color.warn));
        } else {
            comp.addView(Ui.text(this, "五大部件版本齐全", 12, R.color.brand));
        }
        if (withActions) {
            if (Session.can(Schema.OP_COMPONENT_EDIT)) {
                comp.addView(Ui.button(this, "部件版本维护 / 更换记录",
                        R.color.brand_pale, R.color.brand,
                        v -> startActivity(Ui.top(this, ComponentActivity.class)
                                .putExtra("device_id", deviceId))));
            } else {
                comp.addView(Ui.text(this, "当前角色只读，补录与换件请找技术员",
                        11, R.color.text_sub));
            }
        } else {
            comp.addView(Ui.text(this, "只读 · 补录与换件在「设备进度」页办理",
                    11, R.color.text_sub));
        }
        screen.body.addView(comp);
    }

    /**
     * 「设备维护」卡：原来放在设备信息页的写操作，V10.2 起统一挪到进度页。
     *
     * 这样设备信息页是纯只读（查资料不会被误点），进度页才是"要动手"的地方。
     * 没有写权限的角色整张卡不渲染，不给人点了必然被拒的按钮。
     */
    private void addMaintainCard(Map<String, String> d, boolean legacy) {
        boolean canEditDev = Session.can(Schema.OP_DEVICE_EDIT);
        boolean canFlow = canEditDev || Session.can(Schema.OP_ACCEPT)
                || Session.can(Schema.OP_DEVICE_SHIP);
        boolean canDoc = Session.can(Schema.OP_DOC_ADD);
        if (!canEditDev && !canFlow && !canDoc) return;

        LinearLayout c = Ui.card(this);
        c.addView(Ui.section(this, "设备维护 · 主档 / 状态 / 附件"));
        c.addView(Ui.text(this, "主档 / 附件在「设备信息」页也能办；这里多了状态流转与流程操作，改完立刻刷新。",
                11, R.color.text_sub));

        if (!legacy && (canEditDev || canFlow)) {
            LinearLayout r1 = Ui.buttonRow(this);
            if (canEditDev) {
                r1.addView(Ui.button(this, "编辑设备", R.color.brand_pale, R.color.brand,
                        v -> editDevice(d)));
            }
            if (canFlow) {
                r1.addView(Ui.button(this, "状态流转", R.color.brand, R.color.surface,
                        v -> changeStatus()));
            }
            c.addView(r1);
        }
        if (canDoc) {
            LinearLayout r2 = Ui.buttonRow(this);
            r2.addView(Ui.button(this, "拍照", R.color.brand, R.color.surface,
                    v -> addAttachment(AttachmentHelper.REQ_PHOTO)));
            r2.addView(Ui.button(this, "录像", R.color.brand, R.color.surface,
                    v -> addAttachment(AttachmentHelper.REQ_VIDEO)));
            r2.addView(Ui.button(this, "选文件", R.color.brand_pale, R.color.brand,
                    v -> addAttachment(AttachmentHelper.REQ_FILE)));
            c.addView(r2);
        }
        screen.body.addView(c);
    }

    /** 总监选标头类型：挑目录里启用的条目 → 确认后写快照。 */
    private void pickHeaderType() {
        if (!Session.guard(this, Schema.OP_CATALOG_EDIT)) {
            Ui.toast(this, "标头类型由总监定，已记入审计流水");
            return;
        }
        List<Map<String, String>> types = Db.get(this).catalogTypes();
        if (types.isEmpty()) {
            Ui.confirm(this, "目录里还没有标头类型",
                    "先在「型号与配件 › 标头类型」里建一个（也可以按参数生成），再回来选。",
                    () -> startActivity(Ui.top(this, CatalogListActivity.class)
                            .putExtra(CatalogListActivity.K_KIND, Db.KIND_TYPE)));
            return;
        }
        String[] labels = new String[types.size()];
        String[] ids = new String[types.size()];
        for (int i = 0; i < types.size(); i++) {
            Map<String, String> t = types.get(i);
            labels[i] = t.getOrDefault("name", "") + " " + t.getOrDefault("model", "");
            ids[i] = t.getOrDefault("type_id", "");
        }
        Map<String, String> dev = Db.get(this).device(deviceId);
        final String before = dev == null ? "未选"
                : typeShow(dev.getOrDefault("type_name_snapshot", ""),
                dev.getOrDefault("type_model_snapshot", ""));
        Ui.select(this, "选择标头类型", labels, ids, (val, label) -> {
            org.json.JSONObject p = Draft.put(Draft.put(Draft.json(), "deviceId", deviceId),
                    "typeId", val);
            Draft.action(this, Draft.PAGE_DEVICE, "device.type", deviceId,
                    "标头类型", before, label, p);
            render();
        });
    }

    /** 总监勾选配件：勾完确认，确定后写库。 */
    private void pickAccessories() {
        if (!Session.guard(this, Schema.OP_CATALOG_EDIT)) {
            Ui.toast(this, "配件由总监勾选，已记入审计流水");
            return;
        }
        final List<Map<String, String>> accs = Db.get(this).accessories();
        if (accs.isEmpty()) {
            Ui.confirm(this, "目录里还没有配件",
                    "先在「型号与配件 › 配件」里加几个，再回来勾选。",
                    () -> startActivity(Ui.top(this, CatalogListActivity.class)
                            .putExtra(CatalogListActivity.K_KIND, Db.KIND_ACC)));
            return;
        }
        Map<String, String> d = Db.get(this).device(deviceId);
        final String before = d == null ? "无"
                : Db.accessoryText(d.get("accessory_snapshot"));
        List<String> now = Db.accessoryIds(d == null ? "" : d.get("accessory_snapshot"));
        String[] labels = new String[accs.size()];
        String[] ids = new String[accs.size()];
        boolean[] checked = new boolean[accs.size()];
        for (int i = 0; i < accs.size(); i++) {
            Map<String, String> a = accs.get(i);
            labels[i] = a.getOrDefault("name", "") + " " + a.getOrDefault("model", "");
            ids[i] = a.getOrDefault("acc_id", "");
            checked[i] = now.contains(ids[i]);
        }
        Ui.multiSelect(this, "勾选这台机器配的配件", labels, checked, state -> {
            List<String> picked = new java.util.ArrayList<>();
            StringBuilder names = new StringBuilder();
            for (int i = 0; i < state.length; i++) {
                if (!state[i]) continue;
                picked.add(ids[i]);
                if (names.length() > 0) names.append("、");
                names.append(labels[i]);
            }
            String snap = Db.get(this).buildAccessorySnapshot(picked);
            org.json.JSONObject p = Draft.put(Draft.put(Draft.json(), "deviceId", deviceId),
                    "accSnapshot", snap);
            Draft.action(this, Draft.PAGE_DEVICE, "device.acc", deviceId, "配件", before,
                    names.length() == 0 ? "无" : names.toString(), p);
            render();
        });
    }

    /** 卡片里的浅色小块：放一组同类信息（一个部件、一条验收、一个附件、一张工单） */
    private LinearLayout block() {
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setBackground(Ui.round(this, getResources().getColor(R.color.window_bg),
                8, R.color.line, 1));
        b.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(this, 6);
        b.setLayoutParams(lp);
        return b;
    }

    // ---------- 动作 ----------

    private void editDevice(Map<String, String> d) {
        if (!Session.guard(this, Schema.OP_DEVICE_EDIT)) {
            Ui.toast(this, "当前角色不能编辑设备，已记入审计");
            return;
        }
        // 有草稿就回填草稿值：改了一半退出去，再进来不会又看到旧值
        String mv = Draft.value(this, Draft.PAGE_DEVICE, "device.field", deviceId, "model");
        String lv = Draft.value(this, Draft.PAGE_DEVICE, "device.field", deviceId, "location");
        String ev = Draft.value(this, Draft.PAGE_DEVICE, "device.field", deviceId, "external_id");
        Ui.form(this, "编辑设备主档", new Ui.Field[]{
                Ui.Field.of("model", "标头型号", "型号", mv == null ? d.get("model") : mv),
                Ui.Field.of("location", "存放位置", "位置", lv == null ? d.get("location") : lv),
                // V15.13：补上安装完成 / 出货两个时间点，直接点日历改；留空就是空（不写 1970）
                Ui.Field.date("installed_at", "安装完成时间", d.get("installed_at")),
                Ui.Field.date("shipped_at", "出货时间", d.get("shipped_at")),
                Ui.Field.of("external_id", "ERP 外部ID（预留）", "选填",
                        ev == null ? d.get("external_id") : ev)
        }, r -> {
            String[] keys = {"model", "location", "installed_at", "shipped_at", "external_id"};
            String[] names = {"标头型号", "存放位置", "安装完成时间", "出货时间", "ERP 外部ID"};
            int changed = 0;
            for (int i = 0; i < keys.length; i++) {
                String key = keys[i];
                boolean dateKey = "installed_at".equals(key) || "shipped_at".equals(key);
                // 时间列存的是 epoch："0" 与空都表示「没这个时间点」，比较时先归一
                String before = dateKey ? epochOrEmpty(d.get(key))
                        : d.getOrDefault(key, "");
                String after = dateKey ? epochOrEmpty(r.get(key)) : r.getOrDefault(key, "");
                if (after.equals(before)) continue;
                String payloadValue = dateKey && after.isEmpty() ? "0" : after;
                org.json.JSONObject p = Draft.put(
                        Draft.put(Draft.put(Draft.json(), "deviceId", deviceId),
                                "field", key), "value", payloadValue);
                Draft.field(this, Draft.PAGE_DEVICE, "device.field", deviceId, key,
                        "主档 · " + names[i],
                        dateKey ? (before.isEmpty() ? "未填" : Db.fmt(before)) : before,
                        dateKey ? (after.isEmpty() ? "未填（清空）" : Db.fmt(after)) : after, p);
                changed++;
            }
            if (changed == 0) {
                Ui.toast(this, "没有改动");
                return;
            }
            render();
        });
    }

    /** epoch 字符串归一：空 / 0 / 解析不了 → 空串（表示未填）。 */
    private static String epochOrEmpty(String v) {
        if (v == null) return "";
        try {
            return Long.parseLong(v.trim()) <= 0 ? "" : v.trim();
        } catch (Exception e) {
            return "";
        }
    }

    /** V10：时间轴只在主动查询时弹出，不占档案页面。 */
    /**
     * 设备事件时间轴（V15.17 重做）。
     *
     * <p>原来是「一行行拼字符串」，时间、标题、人全糊在一起看不出先后。现在按日期分组，
     * 左边一条竖线加圆点（时间轴语义），右边一张浅底卡片放标题 / 详情 / 时间·操作人。
     */
    private void showTimeline(Db db) {
        List<Map<String, String>> evs = db.events(deviceId);

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(Ui.dp(this, 14), Ui.dp(this, 6), Ui.dp(this, 14), Ui.dp(this, 6));

        if (evs.isEmpty()) {
            TextView empty = Ui.text(this, "还没有事件记录", 13, R.color.text_sub);
            empty.setGravity(android.view.Gravity.CENTER);
            empty.setPadding(0, Ui.dp(this, 24), 0, Ui.dp(this, 24));
            body.addView(empty);
        }

        String lastDay = "";
        for (int i = 0; i < evs.size(); i++) {
            Map<String, String> e = evs.get(i);
            String full = Db.fmt(e.get("at"));
            String day = full.length() >= 10 ? full.substring(0, 10) : full;
            String clock = full.length() > 10 ? full.substring(11) : "";

            // ---- 日期分组标题：换个日期就插一条 ----
            if (!day.equals(lastDay)) {
                TextView dh = Ui.text(this, day, 11, R.color.brand);
                dh.setTypeface(null, android.graphics.Typeface.BOLD);
                dh.setBackground(Ui.round(this, Ui.color(this, R.color.brand_pale), 8, 0, 0));
                dh.setPadding(Ui.dp(this, 8), Ui.dp(this, 3), Ui.dp(this, 8), Ui.dp(this, 3));
                LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                dl.topMargin = Ui.dp(this, i == 0 ? 4 : 12);
                dl.bottomMargin = Ui.dp(this, 6);
                dh.setLayoutParams(dl);
                body.addView(dh);
                lastDay = day;
            }

            boolean last = (i == evs.size() - 1);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);

            // ---- 左轨道：一条竖线 + 一个圆点（最后一条只画半截线，收尾） ----
            android.widget.FrameLayout rail = new android.widget.FrameLayout(this);
            LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(
                    Ui.dp(this, 22), ViewGroup.LayoutParams.MATCH_PARENT);
            rail.setLayoutParams(rl);

            View line = new View(this);
            line.setBackgroundColor(Ui.color(this, R.color.line));
            android.widget.FrameLayout.LayoutParams ll =
                    new android.widget.FrameLayout.LayoutParams(
                            Ui.dp(this, 2),
                            last ? Ui.dp(this, 16) : ViewGroup.LayoutParams.MATCH_PARENT);
            ll.leftMargin = Ui.dp(this, 10);
            ll.topMargin = Ui.dp(this, 14);
            rail.addView(line, ll);

            View dot = new View(this);
            dot.setBackground(Ui.round(this, Ui.color(this, R.color.brand), 5, 0, 0));
            android.widget.FrameLayout.LayoutParams dp2 =
                    new android.widget.FrameLayout.LayoutParams(Ui.dp(this, 10), Ui.dp(this, 10));
            dp2.leftMargin = Ui.dp(this, 6);
            dp2.topMargin = Ui.dp(this, 9);
            rail.addView(dot, dp2);
            row.addView(rail);

            // ---- 右卡片：标题 / 详情 / 时间 · 操作人 ----
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(Ui.round(this, Ui.color(this, R.color.brand_pale), 10, 0, 0));
            card.setPadding(Ui.dp(this, 12), Ui.dp(this, 9), Ui.dp(this, 12), Ui.dp(this, 9));
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            cl.bottomMargin = Ui.dp(this, last ? 0 : 8);
            card.setLayoutParams(cl);

            TextView title = Ui.text(this,
                    e.get("title") == null || e.get("title").isEmpty()
                            ? "事件" : e.get("title"), 13, R.color.text_main);
            title.setTypeface(null, android.graphics.Typeface.BOLD);
            card.addView(title);

            String dt = e.getOrDefault("detail", "");
            if (!dt.isEmpty()) {
                TextView d = Ui.text(this, dt, 12, R.color.text_sub);
                d.setPadding(0, Ui.dp(this, 3), 0, 0);
                card.addView(d);
            }
            String by = e.getOrDefault("by_name", "");
            TextView meta = Ui.text(this, clock + (by.isEmpty() ? "" : " · " + by),
                    10, R.color.text_sub);
            meta.setPadding(0, Ui.dp(this, 4), 0, 0);
            card.addView(meta);

            row.addView(card);
            body.addView(row);
        }

        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(body);
        new AlertDialog.Builder(this)
                .setTitle("事件时间轴 · 共 " + evs.size() + " 条")
                .setView(sv)
                .setPositiveButton("关闭", null)
                .show();
    }

    private void changeStatus() {
        // 只列当前角色能落的选择：主管不会看到「安装完成」，技术员不会看到「出货」，
        // 免得选完才被告知没权限。
        String[][] all = {
                {"安装完成 · 待出货", Schema.S_INSTALLED, Schema.OP_DEVICE_EDIT},
                {"主管验收通过 · 待交接", Schema.S_ACCEPTED, Schema.OP_ACCEPT},
                {"已出货（记录出货时间）", Schema.S_SHIPPED, Schema.OP_DEVICE_SHIP},
                {"已交付", Schema.S_DELIVERED, Schema.OP_DEVICE_SHIP},
                {"已停用", Schema.S_SCRAPPED, Schema.OP_DEVICE_SHIP}
        };
        java.util.List<String> labels = new java.util.ArrayList<>();
        java.util.List<String> values = new java.util.ArrayList<>();
        for (String[] a : all) {
            if (Session.can(a[2])) {
                labels.add(a[0]);
                values.add(a[1]);
            }
        }
        if (labels.isEmpty()) {
            Ui.toast(this, "当前角色不能变更设备状态");
            return;
        }
        Map<String, String> dev = Db.get(this).device(deviceId);
        final String before = dev == null ? "—" : Schema.statusLabel(dev.get("status"));
        Ui.select(this, "变更设备状态（确定后立即生效）",
                labels.toArray(new String[0]), values.toArray(new String[0]),
                (st, label) -> {
                    String op = Schema.S_ACCEPTED.equals(st)
                            ? Schema.OP_ACCEPT
                            : (Schema.S_INSTALLED.equals(st) ? Schema.OP_DEVICE_EDIT
                            : Schema.OP_DEVICE_SHIP);
                    if (!Session.guard(this, op)) {
                        Ui.toast(this, "当前角色不能执行该状态变更，已记入审计");
                        return;
                    }
                    org.json.JSONObject p = Draft.put(
                            Draft.put(Draft.put(Draft.json(), "deviceId", deviceId),
                                    "status", st), "label", label);
                    Draft.action(this, Draft.PAGE_DEVICE, "device.status", deviceId,
                            "设备状态", before, label, p);
                    render();
                });
    }

    private void bindOrder() {
        if (!Session.guard(this, Schema.OP_BIND)) {
            Ui.toast(this, "当前角色不能绑定订单，已记入审计");
            return;
        }
        List<Map<String, String>> os = Db.get(this).orders("");
        if (os.isEmpty()) {
            Ui.confirm(this, "还没有订单台账", "绑定前需要先建立订单（含使用部门、销售、调试人员）。",
                    () -> startActivity(Ui.top(this, OrderListActivity.class)));
            return;
        }
        String[] labels = new String[os.size()];
        String[] values = new String[os.size()];
        for (int i = 0; i < os.size(); i++) {
            Map<String, String> o = os.get(i);
            labels[i] = o.get("order_no") + " · " + o.getOrDefault("customer", "")
                    + " / " + o.getOrDefault("using_dept", "");
            values[i] = o.get("order_id");
        }
        Ui.select(this, "选择要绑定的订单", labels, values, (orderId, label) ->
                Ui.form(this, "绑定原因", new Ui.Field[]{
                        Ui.Field.of("reason", "原因", "首次绑定 / 库存机改配 / 换单", "首次绑定")
                }, r -> {
                    org.json.JSONObject p = Draft.put(Draft.put(Draft.put(Draft.json(),
                            "deviceId", deviceId), "orderId", orderId),
                            "reason", r.getOrDefault("reason", ""));
                    Draft.action(this, Draft.PAGE_DEVICE, "device.bind", deviceId,
                            "订单绑定", "未绑定", label + "（" + r.getOrDefault("reason", "") + "）", p);
                    render();
                }));
    }

    private void unbindOrder() {
        if (!Session.guard(this, Schema.OP_BIND)) {
            Ui.toast(this, "当前角色不能解绑，已记入审计");
            return;
        }
        Map<String, String> ab = Db.get(this).activeBinding(deviceId);
        final String before = ab == null ? "未绑定"
                : ab.getOrDefault("order_no_snapshot", "");
        Ui.form(this, "解除订单绑定", new Ui.Field[]{
                Ui.Field.of("reason", "解绑原因", "如：客户换单 / 退货入库", "")
        }, r -> {
            org.json.JSONObject p = Draft.put(Draft.put(Draft.json(), "deviceId", deviceId),
                    "reason", r.getOrDefault("reason", ""));
            Draft.action(this, Draft.PAGE_DEVICE, "device.unbind", deviceId,
                    "解除订单绑定", before, "解绑（" + r.getOrDefault("reason", "") + "）", p);
            render();
        });
    }

    private void showBindingHistory() {
        StringBuilder sb = new StringBuilder();
        for (Map<String, String> h : Db.get(this).bindingHistory(deviceId)) {
            sb.append(Db.fmt(h.get("bound_at"))).append("  ")
                    .append(h.get("order_no_snapshot")).append("  ")
                    .append(h.getOrDefault("unbound_at", "").isEmpty()
                            ? "[生效中]" : "解绑 " + Db.fmt(h.get("unbound_at")))
                    .append("\n").append("   使用部门 ").append(h.get("using_dept_snapshot"))
                    .append(" · 销售 ").append(h.get("sales_person_snapshot"))
                    .append(" · 调试 ").append(h.get("debug_person_snapshot"))
                    .append("\n\n");
        }
        if (sb.length() == 0) sb.append("暂无绑定历史");
        Ui.info(this, "绑定历史（含改绑）", sb.toString());
    }

    /** V9.1：验收一屏办完——录视频、拍照片、点「验收通过」，不再三步向导来回翻。 */
    private void acceptHere(String result) {
        if (!Session.guard(this, Schema.OP_ACCEPT)) {
            Ui.toast(this, "只有主管能验收，已记入审计");
            return;
        }
        if ("REJECT".equals(result)) {
            Ui.form(this, "退回整改 · 写一句原因",
                    new Ui.Field[]{Ui.Field.area("reason", "哪里不合格", "如 配件少一件 / 部件版本待补", "")},
                    r -> {
                        String reason = r.getOrDefault("reason", "");
                        org.json.JSONObject p = Draft.put(Draft.put(Draft.put(
                                Draft.put(Draft.json(), "deviceId", deviceId),
                                "result", "REJECT"), "summary", reason),
                                "checks", "");
                        Draft.action(this, Draft.PAGE_DEVICE, "accept", deviceId,
                                "主管验收", "待验收", "退回整改（" + reason + "）", p);
                        render();
                    });
            return;
        }
        inAcceptWizard = true;
        acceptVideo = null;
        acceptPhoto = null;
        acceptSlot = "";
        render();
    }

    /** 验收单屏：视频一行、照片一行、一个「验收通过」大按钮。 */
    private void renderAcceptForm() {
        screen.body.removeAllViews();
        LinearLayout c = Ui.card(this);
        c.addView(Ui.section(this, "主管验收 · 一屏办完"));
        c.addView(Ui.text(this, "两样传好，点「验收通过」就完成，不用来回翻页。",
                12, R.color.text_sub));

        LinearLayout rv = Ui.buttonRow(this);
        rv.addView(Ui.button(this, "录视频", R.color.brand, R.color.surface,
                v -> { acceptSlot = "video"; AttachmentHelper.takeVideo(this); }));
        rv.addView(Ui.button(this, "选视频", R.color.brand_pale, R.color.brand,
                v -> { acceptSlot = "video";
                    AttachmentHelper.pickFile(this, "video/*", AttachmentHelper.REQ_VIDEO); }));
        c.addView(rv);
        c.addView(Ui.text(this, acceptVideo == null
                        ? "视频：还没传（拍机器运行 / 贴标效果）"
                        : "视频：已归档 " + acceptVideo.name,
                13, acceptVideo == null ? R.color.warn : R.color.brand));

        LinearLayout rp = Ui.buttonRow(this);
        rp.addView(Ui.button(this, "拍照片", R.color.brand, R.color.surface,
                v -> { acceptSlot = "photo"; AttachmentHelper.takePhoto(this); }));
        rp.addView(Ui.button(this, "选照片", R.color.brand_pale, R.color.brand,
                v -> { acceptSlot = "photo";
                    AttachmentHelper.pickFile(this, "image/*", AttachmentHelper.REQ_PHOTO); }));
        c.addView(rp);
        c.addView(Ui.text(this, acceptPhoto == null
                        ? "照片：还没传（整机外观 / 铭牌 / 配件）"
                        : "照片：已归档 " + acceptPhoto.name,
                13, acceptPhoto == null ? R.color.warn : R.color.brand));

        c.addView(Ui.heroButton(this, "验收通过",
                acceptVideo == null || acceptPhoto == null
                        ? "视频和照片传好后点这里"
                        : "材料齐了 · 点一下就完成验收",
                R.color.brand, R.color.surface, v -> {
                    if (acceptVideo == null || acceptPhoto == null) {
                        Ui.toast(this, "视频和照片都要传，才能验收通过");
                        return;
                    }
                    finishAccept();
                }));
        c.addView(Ui.button(this, "有问题 · 退回整改",
                R.color.warn_pale, R.color.warn, v -> {
                    inAcceptWizard = false;
                    acceptHere("REJECT");
                }));
        c.addView(Ui.button(this, "取消 · 回设备档案",
                R.color.brand_pale, R.color.brand, v -> {
                    inAcceptWizard = false;
                    acceptSlot = "";
                    render();
                }));
        screen.body.addView(c);
    }

    private void finishAccept() {
        // V11：验收也先入草稿，底部「提交」才写验收记录（视频 / 照片已在选的时候落盘）
        org.json.JSONObject p = Draft.put(Draft.put(Draft.put(
                Draft.put(Draft.json(), "deviceId", deviceId), "result", "PASS"),
                "summary", ""), "checks", "型号、配件、部件版本、外观");
        Draft.put(p, "video", Draft.pack(acceptVideo));
        Draft.put(p, "photo", Draft.pack(acceptPhoto));
        Draft.action(this, Draft.PAGE_DEVICE, "accept", deviceId, "主管验收",
                "待验收", "验收通过", p);
        inAcceptWizard = false;
        acceptSlot = "";
        render();
    }

    /** 点开验收视频 / 照片：视频用系统播放器组件，照片直接大图显示。 */
    private void viewAccDoc(String docId, boolean video) {
        if (docId == null || docId.isEmpty()) {
            Ui.toast(this, "这条记录没有附件（历史数据）");
            return;
        }
        Map<String, String> doc = Db.get(this).docById(docId);
        if (doc == null || doc.getOrDefault("file_path", "").isEmpty()) {
            Ui.toast(this, "附件文件缺失");
            return;
        }
        String path = doc.get("file_path");
        String title = video ? "验收视频" : "验收照片";
        if (video) {
            android.widget.VideoView vv = new android.widget.VideoView(this);
            vv.setVideoPath(path);
            android.widget.MediaController mc = new android.widget.MediaController(this);
            vv.setMediaController(mc);
            new android.app.AlertDialog.Builder(this)
                    .setTitle(title + " · " + doc.getOrDefault("file_name", ""))
                    .setView(vv)
                    .setPositiveButton("关闭", null)
                    .setOnDismissListener(d -> vv.stopPlayback())
                    .show();
            vv.setOnPreparedListener(mp -> vv.start());
        } else {
            // 统一走全屏预览：可双指缩放、放大后拖动，看铭牌 / 丝印比原来那个不能缩的 ImageView 有用
            Ui.zoomImage(this, path, title + " · " + doc.getOrDefault("file_name", ""));
        }
    }

    /** V5：主管在档案内指派「谁售后 / 谁交货」。 */
    private void assignHere(String iot) {
        if (!Session.guard(this, Schema.OP_ASSIGN)) {
            Ui.toast(this, "只有主管能指派负责人，已记入审计");
            return;
        }
        // 从账号表（服务器同步下来的 app_user）里选人，口径与首页「任务分配」完全一致
        List<Map<String, String>> users = Db.get(this).activeUsers();
        if (users.isEmpty()) {
            Ui.info(this, "没有可指派的账号",
                    "账号表里没有在职的非客户账号。\n"
                            + "请先在服务器（或用户管理）里加人，再回首页同步一次。");
            return;
        }
        String[] labels = new String[users.size()];
        String[] values = new String[users.size()];
        for (int i = 0; i < users.size(); i++) {
            values[i] = users.get(i).getOrDefault("name", "");
            labels[i] = values[i] + "（" + Schema.roleLabel(users.get(i).get("role")) + "）"
                    + " · " + users.get(i).getOrDefault("username", "");
        }
        Ui.select(this, "指派类型 · " + iot,
                new String[]{"交货负责人", "售后负责人"},
                new String[]{Schema.K_DELIVERY, Schema.K_AFTERSALES},
                (kind, kl) -> Ui.select(this, "指派给谁 · " + kl, labels, values,
                        (who, wl) -> {
                            org.json.JSONObject p = Draft.put(Draft.put(
                                    Draft.put(Draft.put(Draft.json(), "deviceId", deviceId),
                                            "taskKind", kind), "assignee", who),
                                    "note", "");
                            Draft.action(this, Draft.PAGE_DEVICE, "assign", deviceId,
                                    "负责人指派", "未指派", kl + "：" + who, p);
                            render();
                        }));
    }

    // ---------- 交接资料 ----------

    private void addAttachment(int req) {
        if (!Session.guard(this, Schema.OP_DOC_ADD)) {
            Ui.toast(this, "当前角色不能归档交接资料，已记入审计");
            return;
        }
        if (req == AttachmentHelper.REQ_PHOTO) AttachmentHelper.takePhoto(this);
        else if (req == AttachmentHelper.REQ_VIDEO) AttachmentHelper.takeVideo(this);
        else AttachmentHelper.pickFile(this, "*/*", AttachmentHelper.REQ_FILE);
    }

    @Override protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        if (req != AttachmentHelper.REQ_PHOTO && req != AttachmentHelper.REQ_VIDEO
                && req != AttachmentHelper.REQ_FILE) return;
        // V6：验收单屏的两样附件先落到暂存位，重新渲染单屏表单回显
        if (inAcceptWizard && !acceptSlot.isEmpty()) {
            String slot = acceptSlot;
            acceptSlot = "";
            AttachmentHelper.Info ai = AttachmentHelper.archive(this, req, result, data);
            if (ai == null) {
                if (result == RESULT_OK) Ui.toast(this, "文件读取失败，未归档");
                return;
            }
            if ("video".equals(slot)) acceptVideo = ai; else acceptPhoto = ai;
            Ui.toast(this, "已归档：" + ai.name);
            render();
            return;
        }
        AttachmentHelper.Info info = AttachmentHelper.archive(this, req, result, data);
        if (info == null) {
            if (result == RESULT_OK) Ui.toast(this, "文件读取失败，未归档");
            return;
        }
        String type = req == AttachmentHelper.REQ_PHOTO ? "照片"
                : req == AttachmentHelper.REQ_VIDEO ? "视频" : "文档";
        // V11：文件已经落盘（不可逆）；V14.6 起确认后直接上传并登记进台账
        org.json.JSONObject p = Draft.put(Draft.put(Draft.put(
                Draft.put(Draft.put(Draft.put(Draft.json(), "deviceId", deviceId),
                        "type", type), "name", info.name), "path", info.path),
                "mime", info.mime), "size", String.valueOf(info.size));
        Draft.put(p, "sha256", info.sha256);
        Draft.action(this, Draft.PAGE_DEVICE, "doc.add", deviceId,
                "附件归档", "无", type + " · " + info.name, p);
        render();
    }

    private long sizeOf(String s) {
        try { return Long.parseLong(s); } catch (Exception e) { return 0; }
    }

    private static String orEmpty(String s) {
        return s == null ? "" : s;
    }

    /** 一行附件：缩略图 + 文件名 + 大小 / 时间 / 人 + 状态，下面是预览 / 删除。 */
    private void addDocRow(LinearLayout parent, String name, String meta, String path, String mime,
                           String badge, int badgeColor, Runnable onView, Runnable onDelete) {
        addDocRow(parent, name, meta, path, mime, badge, badgeColor, onView, onDelete, null);
    }

    /**
     * 附件一行：缩略图 + 文件名 + 大小/时间/人 + 状态 + 预览（+ 删除）。
     *
     * fileId 是服务端文件号：本机没有这份文件（别的设备传的）时，缩略图按它去服务器取，
     * 这样任何账号、任何设备看到的都是同一张图，而不是一个灰框。
     */
    private void addDocRow(LinearLayout parent, String name, String meta, String path, String mime,
                           String badge, int badgeColor, Runnable onView, Runnable onDelete,
                           String fileId) {
        LinearLayout item = block();
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(android.view.Gravity.CENTER_VERTICAL);
        head.addView(Ui.thumb(this, path, mime, 56, fileId));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        col.addView(Ui.text(this, name == null ? "（未命名）" : name, 13, R.color.text_main));
        col.addView(Ui.text(this, meta, 11, R.color.text_sub));
        col.addView(Ui.text(this, badge, 11, badgeColor));
        head.addView(col);
        item.addView(head);

        LinearLayout actions = Ui.buttonRow(this);
        actions.addView(Ui.miniButton(this, "预览", R.color.brand_pale, R.color.brand,
                v -> onView.run()));
        if (onDelete != null) {
            actions.addView(Ui.miniButton(this, "删除", R.color.warn_pale, R.color.warn,
                    v -> onDelete.run()));
        }
        item.addView(actions);
        item.setOnClickListener(v -> onView.run());
        parent.addView(item);
    }

    /** 预览本机文件：照片应用内放大（带删除），视频交系统播放器。 */
    private void viewLocal(String path, String mime, String name) {
        viewLocal(path, mime, name, null);
    }

    private void viewLocal(String path, String mime, String name, Runnable del) {
        if (path == null || path.isEmpty() || !new File(path).exists()) {
            Ui.toast(this, "本地文件已不存在");
            return;
        }
        if (mime != null && mime.startsWith("image/")) {
            Ui.zoomImage(this, path, name, del);
        } else {
            RemoteFiles.openLocal(this, new File(path), name, mime);
        }
    }

    /** 已归档的：本机副本在就本地看，不在才回服务器取（不用把路径暴露给用户）。 */
    private void viewDoc(Map<String, String> f) {
        Runnable del = Session.can(Schema.OP_DOC_ADD) ? () -> confirmWipeDoc(f) : null;
        String path = f.get("file_path");
        if (path != null && !path.isEmpty() && new File(path).exists()) {
            viewLocal(path, f.get("mime"), f.get("file_name"), del);
        } else {
            RemoteFiles.open(this, orEmpty(f.get("file_id")), f.get("file_name"),
                    f.get("mime"), del);
        }
    }

    /**
     * 删除一条已归档附件：先确认，再软删除（本机文件不删、服务端只打删除标记）。
     *
     * <p>验收 / 交接的影像属于过程证据，所以这里不提供「彻底删除」，只让它从列表与其它设备消失。
     */
    private void confirmWipeDoc(final Map<String, String> f) {
        String name = f.get("file_name") == null ? "这条附件" : f.get("file_name");
        Ui.confirm(this, "删除这条附件？",
                "「" + name + "」会从档案和其它设备上消失；本机原件仍保留，服务端只做删除标记，可追溯。",
                () -> CloudSync.requireOnline(this, "删除附件", () -> {
                    Db.get(this).retireDoc(f.get("doc_id"));
                    Ui.toast(this, "已删除（原件保留）");
                    render();
                }));
    }

    /** 删除还没提交的附件：只动本机暂存与草稿，台账不受影响。 */
    private void deleteDocDraft(String draftId, String path, String name) {
        Ui.confirm(this, "删除这条暂存附件？",
                "「" + name + "」会从待上传里移除，本机暂存的文件也一起删掉。"
                        + "台账还没写，所以不受影响。点「确定」删除，点「取消」不动。",
                () -> {
                    Draft.remove(this, draftId);
                    if (path != null && !path.isEmpty()) new File(path).delete();
                    Ui.toast(this, "已删除");
                    render();
                });
    }

    private void addTicket() {
        if (!Session.guard(this, Schema.OP_TICKET_EDIT)) {
            Ui.toast(this, "当前角色不能登记售后，已记入审计");
            return;
        }
        Ui.form(this, "新建售后工单", new Ui.Field[]{
                Ui.Field.of("type", "问题类型", "如 标头不贴标 / 触摸屏异常", ""),
                Ui.Field.area("issue", "问题描述", "现象、客户反馈", ""),
                Ui.Field.of("owner", "负责人", "姓名", Session.name())
        }, r -> {
            org.json.JSONObject p = Draft.put(Draft.put(
                    Draft.put(Draft.put(Draft.json(), "deviceId", deviceId),
                            "issueType", r.get("type")), "issue", r.get("issue")),
                    "owner", r.get("owner"));
            Draft.action(this, Draft.PAGE_DEVICE, "ticket.create", deviceId,
                    "新建售后工单", "无", r.get("type") + " · " + r.get("issue"), p);
            render();
        });
    }

    /** 相机 / 存储运行时授权结果：统一交给 AttachmentHelper 处理。 */
    @Override public void onRequestPermissionsResult(int req, String[] perms, int[] grants) {
        super.onRequestPermissionsResult(req, perms, grants);
        AttachmentHelper.onPermissionResult(this, req, perms, grants);
    }
}
