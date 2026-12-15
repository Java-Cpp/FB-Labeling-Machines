package com.febin.header;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 型号与配件 · 总入口（V10 改版）。
 *
 * 原来四类数据（标头类型 / 配件 / 核心部件型号 / 版本兼容规则）全铺在一页，
 * 每种都有「新增」按钮和长列表，滑半天找不到自己要改的那一类。
 * 现在这页只负责「选一类」：四个入口卡各自带条数，点进去是独立的子页面
 * （搜索 + 分页 + 条目卡 + 停用区），子页面见 {@link CatalogListActivity}。
 */
public class CatalogActivity extends Activity {

    private Ui.Screen screen;
    private boolean editable;
    private boolean showDict;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!Session.guard(this, Schema.OP_CATALOG_VIEW)) {
            Ui.toast(this, "当前账号无权查看型号与配件目录，已记入审计流水");
            finish();
            return;
        }
        editable = Session.can(Schema.OP_CATALOG_EDIT)
                || Session.can(Schema.OP_COMPONENT_RULE);
        build();
    }

    @Override protected void onResume() {
        super.onResume();
        if (screen == null) return;
        // build() 会重建整页（新的 ScrollView），所以先重建、再绑下拉 —— 绑早了会绑到被换掉的旧容器上
        build();
        bindRefresh();
    }

    /** 下拉刷新：build() 会换掉整个 Screen，刷完必须重新绑到新容器上，否则只能刷一次。 */
    private void bindRefresh() {
        Ui.bindPullDown(this, screen, () -> {
            build();
            bindRefresh();
        });
    }

    private void build() {
        screen = Ui.screen(this, "型号与配件",
                editable ? "四类主数据分开维护，改动只影响以后的选择"
                        : "只读 · 型号与配件只有总监能改", true)
                .crumb("首页 › 型号与配件");

        addOverview();
        addEntries();
        addDictionary();
    }

    /** 顶部概览：一眼看出每类有多少条、有没有停用的。 */
    private void addOverview() {
        Db db = Db.get(this);
        LinearLayout card = Ui.card(this);
        card.addView(Ui.section(this, "四类主数据"));
        card.addView(Ui.text(this, "登记设备时的下拉选项都来自这里。"
                + "停用不删记录，已写入设备档案的快照永远按当时的名称与型号显示。",
                12, R.color.text_sub));

        String[][] rows = {
                {Db.KIND_TYPE, "标头类型"},
                {Db.KIND_ACC, "配件"},
                {Db.KIND_COMP, "核心部件型号"},
                {Db.KIND_RULE, "版本兼容规则"}
        };
        for (String[] r : rows) {
            int on = db.catalogCount(r[0], true);
            int off = db.catalogCount(r[0], false);
            Ui.kv(card, this, r[1], on + " 条" + (off > 0 ? " · 停用 " + off : ""));
        }
        screen.body.addView(card);
    }

    /** 四个入口卡：标题 + 条数 + 说明 + 进入 / 新增。 */
    private void addEntries() {
        Db db = Db.get(this);
        screen.body.addView(Ui.section(this, "选择要维护的一类"));

        screen.body.addView(entryCard(Db.KIND_TYPE, "标头类型",
                "五档参数（宽度 / 料盘 / 收卷 / 放卷 / 功能）组合出的常用型号，可配设备图片",
                R.color.brand, db.catalogCount(Db.KIND_TYPE, true)));
        screen.body.addView(entryCard(Db.KIND_ACC, "配件",
                "登记时勾选的配件清单（电源 / 支架 / 物联模块…），勾选即写快照",
                R.color.ok, db.catalogCount(Db.KIND_ACC, true)));
        screen.body.addView(entryCard(Db.KIND_COMP, "核心部件型号",
                "主板 / 收卷 / 放卷 / PLC / HMI 的可选型号与默认版本，换件只追加历史",
                R.color.brand, db.catalogCount(Db.KIND_COMP, true)));
        screen.body.addView(entryCard(Db.KIND_RULE, "版本兼容规则",
                "部件之间允许的版本组合，如「主板 MB-V2 只允许 HMI 3.*」，不一致只警告",
                R.color.warn, db.catalogCount(Db.KIND_RULE, true)));
    }

    private View entryCard(final String kind, String name, String desc,
                           int accentRes, int count) {
        LinearLayout card = Ui.card(this);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        TextView dot = Ui.text(this, "●", 11, accentRes);
        dot.setPadding(0, 0, Ui.dp(this, 6), 0);
        head.addView(dot);

        TextView title = Ui.text(this, name, 16, R.color.text_main);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(title);
        head.addView(Ui.chip(this, count + " 条",
                count > 0 ? R.color.brand_pale : R.color.muted_pale,
                count > 0 ? R.color.brand : R.color.text_sub));
        if (editable) {
            head.addView(Ui.miniButton(this, "＋ 新增", 0, 0, v -> open(kind)));
        }
        card.addView(head);

        card.addView(Ui.text(this, desc, 12, R.color.text_sub));

        // 主操作只有「进入」一个，浅底不抢眼；点卡片任意位置也能进
        card.addView(Ui.button(this, "进入 " + name + " · 搜索 / 分页",
                R.color.brand_pale, R.color.brand, v -> open(kind)));

        card.setOnClickListener(v -> open(kind));
        return card;
    }

    private void open(String kind) {
        startActivity(Ui.top(this, CatalogListActivity.class)
                .putExtra(CatalogListActivity.K_KIND, kind));
    }

    /** 型号命名规则（原来铺在页面正中占了半屏，现在默认收起）。 */
    private void addDictionary() {
        LinearLayout card = Ui.card(this);
        card.addView(Ui.section(this, "标头型号命名规则"));
        card.addView(Ui.text(this, "标准 300MM 料盘共 " + HeaderModels.combinationCount()
                + " 种组合；料盘只有 300 / 400 / 500 三档，按参数即时生成型号，不必逐条建。",
                12, R.color.text_sub));

        LinearLayout row = Ui.buttonRow(this);
        row.addView(Ui.button(this, showDict ? "收起参数字典" : "展开参数字典",
                R.color.brand_pale, R.color.brand, v -> {
                    showDict = !showDict;
                    build();
                }));
        row.addView(Ui.button(this, "按参数预览型号", R.color.brand_pale, R.color.brand,
                v -> Ui.paramForm(this, "参数预览 · 仅查看", "关闭",
                        DeviceRegisterActivity.modelFields(),
                        DeviceRegisterActivity::modelPreview, null)));
        card.addView(row);

        if (showDict) {
            card.addView(Ui.text(this, HeaderModels.SOURCE, 12, R.color.text_sub));
            for (String[] p : HeaderModels.paramRows()) {
                Ui.kv(card, this, p[0], p[1] + "  →  编码 " + p[2]);
                card.addView(Ui.text(this, p[3], 11, R.color.text_sub));
            }
            card.addView(Ui.text(this, "命名规则：" + HeaderModels.RULE, 12, R.color.text_sub));
            card.addView(Ui.text(this, HeaderModels.NOTE, 11, R.color.text_sub));
        }
        screen.body.addView(card);
    }
}
