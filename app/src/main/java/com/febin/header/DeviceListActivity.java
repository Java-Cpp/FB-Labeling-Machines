package com.febin.header;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;
import java.util.Map;

public class DeviceListActivity extends Activity {

    private static final int REQ_SCAN = 1001;
    /** 一页 10 台（V15.26 由 20 改成 10）：PDA 小屏一屏约 2 张卡，10 台翻页更跟手。 */
    private static final int PAGE_SIZE = 10;
    private Ui.Screen screen;
    private LinearLayout listBox;
    private LinearLayout pageBar;
    private TextView countLabel;
    private int page = 0;
    private int total = 0;
    private String status = "";
    private String keyword = "";
    private boolean legacyOnly = false;
    private TextView filterButton;
    // V15.25：搜索条件改成「点搜索才查」，并加了安装人与登记时间区间
    private EditText fKeyword, fInstaller;
    private TextView fromBtn, toBtn;
    private long fromEpoch = 0, toEpoch = 0;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!Session.guard(this, Schema.OP_DEVICE_VIEW)) {
            Ui.toast(this, "当前账号无权查看设备台账，已记入审计流水");
            finish();
            return;
        }
        screen = Ui.screen(this, "设备台账", "全部设备 · 点一台看档案和还差什么", true).crumb("首页 › 设备台账");

        LinearLayout f = Ui.card(this);
        f.addView(Ui.section(this, "筛选"));

        f.addView(Ui.text(this, "关键词", 11, R.color.text_sub));
        fKeyword = Ui.input(this, "物联ID / 型号 / 订单号 / 旧订单号 / 客户", "", false);
        f.addView(fKeyword, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        f.addView(Ui.text(this, "安装人", 11, R.color.text_sub));
        fInstaller = Ui.input(this, "姓名，如 周总监（留空=全部）", "", false);
        f.addView(fInstaller, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // 时间按「登记时间」过滤；点开是中文日历，长按清空
        f.addView(Ui.text(this, "时间（登记时间）", 11, R.color.text_sub));
        LinearLayout dateRow = Ui.buttonRow(this);
        fromBtn = dateChip("起始日期", true);
        toBtn = dateChip("结束日期", false);
        dateRow.addView(fromBtn);
        dateRow.addView(toBtn);
        f.addView(dateRow);

        LinearLayout srow = Ui.buttonRow(this);
        srow.addView(Ui.button(this, "搜索", R.color.brand, R.color.surface, v -> {
            page = 0;
            reload();
        }));
        srow.addView(Ui.button(this, "重置", R.color.brand_pale, R.color.brand,
                v -> resetFilters()));
        f.addView(srow);

        filterButton = Ui.button(this, "全部状态", R.color.brand_pale, R.color.brand, v -> {
            Ui.select(this, "筛选状态",
                    new String[]{"全部状态", "安装完成 · 待出货", "已绑订单 · 待出货",
                            "调试完成 · 待出货", "已入库", "已出货", "调试中", "已交付",
                            "已停用", "仅存量补录设备"},
                    new String[]{"", Schema.S_INSTALLED, Schema.S_BOUND,
                            Schema.S_COMMISSIONED, Schema.S_IN_STOCK, Schema.S_SHIPPED,
                            Schema.S_COMMISSIONING, Schema.S_DELIVERED, Schema.S_SCRAPPED,
                            "LEGACY_ONLY"},
                    (v2, label) -> {
                        legacyOnly = "LEGACY_ONLY".equals(v2);
                        status = legacyOnly ? "" : v2;
                        filterButton.setText(label);
                        page = 0;
                        reload();
                    });
        });
        f.addView(filterButton, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        screen.body.addView(f);

        // 软键盘上的搜索键也能直接查
        TextView.OnEditorActionListener go = (v, actionId, ev) -> {
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
                    || actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) {
                page = 0;
                reload();
                return true;
            }
            return false;
        };
        fKeyword.setOnEditorActionListener(go);
        fInstaller.setOnEditorActionListener(go);

        if (Session.can(Schema.OP_DEVICE_CREATE)) {
            screen.body.addView(Ui.button(this, "扫码登记新设备", R.color.brand, R.color.surface,
                    v -> launchScan()));
        }

        // V15.9：存量补录是「登记」的另一种入口，跟着「扫码登记新设备」放，不再沉到列表最底部
        if (Session.can(Schema.OP_LEGACY_CREATE)) {
            screen.body.addView(Ui.button(this, "旧设备（上系统前已出货）存量补录",
                    R.color.warn_pale, R.color.warn,
                    v -> startActivity(Ui.top(this, LegacyActivity.class))));
        }

        // V15.25：触摸屏刷新换了新码，从这里直接把新码挂到原档案上（进复机登记）
        if (Session.can(Schema.OP_REFRESH)) {
            screen.body.addView(Ui.button(this, "复机登记", R.color.brand_pale,
                    R.color.brand,
                    v -> startActivity(Ui.top(this, RefreshActivity.class))));
        }

        // 统计 + 分页信息（V15.9）：几百台时先看总数，再翻页
        countLabel = Ui.text(this, "", 12, R.color.text_sub);
        countLabel.setPadding(Ui.dp(this, 2), Ui.dp(this, 8), Ui.dp(this, 2), Ui.dp(this, 6));
        screen.body.addView(countLabel);

        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        screen.body.addView(listBox);

        pageBar = Ui.buttonRow(this);
        pageBar.setVisibility(android.view.View.GONE);
        screen.body.addView(pageBar);

        if (getIntent().getBooleanExtra("auto_scan", false)) {
            getIntent().removeExtra("auto_scan");
            screen.body.post(this::launchScan);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        // 下拉刷新（V15.4）
        if (screen != null) Ui.bindPullDown(this, screen, this::reload);
        reload();
        // 台账以服务器为准：进页面先拉一次增量（20 秒内不重复），拉完再重画列表
        syncThenReload();
    }

    private void syncThenReload() {
        final android.content.Context app = getApplicationContext();
        new Thread(() -> {
            // 登录 / 首页正在拉的时候等一下，别在空库上画"没有设备"
            for (int i = 0; i < 40 && CloudSync.running(); i++) {
                try {
                    Thread.sleep(250);
                } catch (Exception ignored) {}
            }
            if (!CloudSync.running() && CloudSync.due(app)) CloudSync.pull(app);
            runOnUiThread(() -> {
                if (!isFinishing()) reload();
            });
        }).start();
    }

    /** 空列表时的手动同步：先换令牌再拉，避免"有令牌但早过期"卡死。 */
    private void syncByHand() {
        if (CloudSync.running()) {
            Ui.toast(this, "正在同步，稍等");
            return;
        }
        Ui.toast(this, "正在连服务器…");
        final android.content.Context app = getApplicationContext();
        final String account = Session.username();
        final String pwd = Session.savedPassword(app);
        new Thread(() -> {
            String msg = CloudSync.login(app, account, pwd == null ? "" : pwd);
            final String m = msg;
            runOnUiThread(() -> {
                if (isFinishing()) return;
                reload();
                Ui.info(this, "服务器同步", m);
            });
        }).start();
    }

    private void launchScan() {
        if (!Session.guard(this, Schema.OP_DEVICE_CREATE)) {
            Ui.toast(this, "当前角色不能登记设备，已记入审计流水");
            return;
        }
        // 新的登记流程自带扫码、类型配件勾选与订单拍照，并负责重复码的复机分流。
        startActivity(Ui.top(this, DeviceRegisterActivity.class));
    }

    private void openDetail(String deviceId) {
        startActivity(Ui.top(this, DeviceDetailActivity.class)
                .putExtra("device_id", deviceId));
    }

    /** 起始 / 结束日期的可点胶囊（V15.25）：点开中文日历，长按清空。 */
    private TextView dateChip(String label, boolean isFrom) {
        TextView t = Ui.text(this, label, 13, R.color.text_sub);
        t.setGravity(android.view.Gravity.CENTER);
        t.setBackground(Ui.round(this, Ui.color(this, R.color.brand_pale), 8, 0, 0));
        t.setPadding(0, Ui.dp(this, 9), 0, Ui.dp(this, 9));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(Ui.dp(this, 2), 0, Ui.dp(this, 2), 0);
        t.setLayoutParams(lp);
        t.setOnClickListener(v -> Ui.pickDate(this, t.getText().toString(), s -> {
            long e = Db.parseLooseDate(s);
            if (isFrom) fromEpoch = e; else toEpoch = e;
            t.setText(s);
            t.setTextColor(Ui.color(this, R.color.brand));
        }));
        t.setOnLongClickListener(v -> {
            if (isFrom) fromEpoch = 0; else toEpoch = 0;
            t.setText(label);
            t.setTextColor(Ui.color(this, R.color.text_sub));
            Ui.toast(this, "已清空" + label);
            return true;
        });
        return t;
    }

    private void resetFilters() {
        keyword = "";
        status = "";
        legacyOnly = false;
        fromEpoch = 0;
        toEpoch = 0;
        if (fKeyword != null) fKeyword.setText("");
        if (fInstaller != null) fInstaller.setText("");
        if (fromBtn != null) {
            fromBtn.setText("起始日期");
            fromBtn.setTextColor(Ui.color(this, R.color.text_sub));
        }
        if (toBtn != null) {
            toBtn.setText("结束日期");
            toBtn.setTextColor(Ui.color(this, R.color.text_sub));
        }
        if (filterButton != null) filterButton.setText("全部状态");
        page = 0;
        reload();
    }

    private void reload() {
        if (listBox == null) return;
        listBox.removeAllViews();
        final Db db = Db.get(this);
        keyword = fKeyword == null ? "" : fKeyword.getText().toString();
        String installer = fInstaller == null ? "" : fInstaller.getText().toString();
        long toExclusive = toEpoch > 0 ? toEpoch + 86400000L : 0L;
        total = db.deviceCount(keyword, status, legacyOnly, installer, fromEpoch, toExclusive);
        int pages = Math.max(1, (total + PAGE_SIZE - 1) / PAGE_SIZE);
        if (page > pages - 1) page = pages - 1;
        if (page < 0) page = 0;
        renderCount(pages);

        List<Map<String, String>> list = db.devices(keyword, status, legacyOnly,
                PAGE_SIZE, page * PAGE_SIZE, installer, fromEpoch, toExclusive);
        // 统计出错也不能把列表一起藏掉：只要本页查到了东西就照常显示
        if (total == 0 && !list.isEmpty()) total = list.size();
        if (list.isEmpty()) {
            LinearLayout empty = Ui.card(this);
            empty.addView(Ui.text(this,
                    "没有匹配的设备。\n服务器上已有设备的话，点下面「从服务器同步台账」拉一次；"
                            + "新机器走「扫码登记新设备」。",
                    13, R.color.text_sub));
            empty.addView(Ui.button(this, "从服务器同步台账",
                    R.color.brand_pale, R.color.brand, v -> syncByHand()));
            listBox.addView(empty);
            return;
        }

        for (Map<String, String> d : list) {
            LinearLayout c = Ui.card(this);
            TextView t = Ui.text(this, d.get("iot_id"), 16, R.color.text_main);
            t.setTypeface(null, android.graphics.Typeface.BOLD);
            c.addView(t);
            c.addView(Ui.text(this,
                    (d.getOrDefault("model", "").isEmpty() ? "未填型号" : d.get("model"))
                            + " · 物联ID " + (d.getOrDefault("plate_no", "").isEmpty()
                            ? "未填" : d.get("screen_sn")),
                    12, R.color.text_sub));

            LinearLayout meta = new LinearLayout(this);
            meta.setOrientation(LinearLayout.HORIZONTAL);
            TextView st = Ui.text(this, Schema.statusLabel(d.get("status")), 12, R.color.brand);
            st.setBackgroundColor(Ui.color(this, R.color.brand_pale));
            st.setPadding(Ui.dp(this, 6), Ui.dp(this, 2), Ui.dp(this, 6), Ui.dp(this, 2));
            meta.addView(st);
            TextView ord = Ui.text(this, "  订单 " +
                    (d.getOrDefault("bound_order", "").isEmpty() ? "未绑定"
                            : d.get("bound_order")), 12, R.color.text_sub);
            meta.addView(ord);
            c.addView(meta);

            String waited = Schema.S_INSTALLED.equals(d.get("status"))
                    ? "  " + Db.daysSince(d.get("installed_at")) : "";
            if ("1".equals(d.getOrDefault("is_legacy", "0"))) {
                // 补录时选的「现在状态」是已入库的话，别再写「上系统前已出货」，会自相矛盾
                String legacyTag = Schema.S_IN_STOCK.equals(d.get("status"))
                        ? "存量补录 · 已入库（尚未出货）"
                        : "存量补录 · 上系统前已出货";
                TextView lg = Ui.text(this, legacyTag + " · 来源 "
                        + d.getOrDefault("legacy_source", ""), 12, R.color.warn);
                lg.setBackgroundColor(Ui.color(this, R.color.warn_pale));
                lg.setPadding(Ui.dp(this, 6), Ui.dp(this, 3), Ui.dp(this, 6), Ui.dp(this, 3));
                c.addView(lg);
                c.addView(Ui.text(this, "历史出货 "
                        + (d.getOrDefault("legacy_ship_date", "").isEmpty() ? "不详"
                        : d.get("legacy_ship_date"))
                        + " · 历史订单 " + (d.getOrDefault("legacy_order_no", "").isEmpty()
                        ? "无" : d.get("legacy_order_no")), 12, R.color.text_sub));
            }
            c.addView(Ui.text(this, "安装 " + Db.fmt(d.get("installed_at"))
                    + "  出货 " + Db.fmt(d.get("shipped_at")) + waited,
                    12, R.color.text_sub));
            c.addView(Ui.text(this, "核心部件版本 " + d.getOrDefault("component_count", "0")
                    + "/5" + ("5".equals(d.getOrDefault("component_count", "0"))
                    ? "（齐全）" : "（待补全）"), 11, R.color.text_sub));

            final String id = d.get("device_id");
            c.setOnClickListener(v -> openDetail(id));
            listBox.addView(c);
        }
    }

    /** 顶部统计：共多少台 + 当前筛选 + 页码（V15.9）。 */
    private void renderCount(int pages) {
        String scope = legacyOnly ? "存量补录设备"
                : (status == null || status.isEmpty() ? "全部设备" : Schema.statusLabel(status));
        String s = "共 " + total + " 台 · " + scope;
        if (pages > 1) s += " · 第 " + (page + 1) + "/" + pages + " 页";
        countLabel.setText(s);
        renderPageBar(pages);
    }

    /** 底部分页条：上一页 / 第 x 页 共 y 页 / 下一页；只有一页时整条隐藏。 */
    private void renderPageBar(final int pages) {
        if (pageBar == null) return;
        pageBar.removeAllViews();
        if (pages <= 1) {
            pageBar.setVisibility(android.view.View.GONE);
            return;
        }
        pageBar.setVisibility(android.view.View.VISIBLE);

        TextView prev = Ui.miniButton(this, "上一页", R.color.brand_pale, R.color.brand,
                v -> {
                    if (page > 0) {
                        page--;
                        reload();
                    }
                });
        prev.setEnabled(page > 0);
        prev.setAlpha(page > 0 ? 1f : 0.35f);
        pageBar.addView(prev);

        TextView info = Ui.text(this, "第 " + (page + 1) + " / " + pages + " 页", 12,
                R.color.text_sub);
        info.setGravity(android.view.Gravity.CENTER);
        info.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        pageBar.addView(info);

        TextView next = Ui.miniButton(this, "下一页", R.color.brand_pale, R.color.brand,
                v -> {
                    if (page < pages - 1) {
                        page++;
                        reload();
                    }
                });
        next.setEnabled(page < pages - 1);
        next.setAlpha(page < pages - 1 ? 1f : 0.35f);
        pageBar.addView(next);
    }
}
