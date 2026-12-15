package com.febin.header;

import android.app.Activity;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;
import java.util.Map;

/**
 * 订单台账：客户、使用部门、销售、调试人员都在这里维护，设备绑定后自动带入。
 *
 * 权限（V10.2 修正）：
 *  · 进入页面要 order.view（技术员可查，用于核对订单号与人员）；
 *  · 新建 / 编辑要 order.edit —— 只有主管与总监有；
 *  · 无编辑权时页面为只读：不渲染「新建订单」，卡片不可点，顶部与空态都写明只读，
 *    绝不再出现「按钮点得下去、点了才告诉你没权限」这种假入口。
 */
public class OrderListActivity extends Activity {

    private Ui.Screen screen;
    private LinearLayout listBox;
    private String keyword = "";
    private boolean editable;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!Session.guard(this, Schema.OP_ORDER_VIEW)) {
            Ui.toast(this, "当前账号无权查看订单台账，已记入审计流水");
            finish();
            return;
        }
        editable = Session.can(Schema.OP_ORDER_EDIT);

        screen = Ui.screen(this, "订单台账",
                editable ? "客户、使用部门、销售、调试人员都记在订单上，设备绑定后自动带出"
                        : "只读查看 · 订单由主管 / 总监维护",
                true)
                .crumb("首页 › 流程与单据 › 订单台账");

        EditText search = Ui.input(this, "搜索订单号 / 客户 / 部门 / 人员", "", false);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int c, int d) {}
            @Override public void onTextChanged(CharSequence s, int a, int c, int d) {}
            @Override public void afterTextChanged(Editable e) {
                keyword = e.toString();
                reload();
            }
        });
        screen.body.addView(search);

        if (editable) {
            LinearLayout row = Ui.buttonRow(this);
            row.addView(Ui.button(this, "＋ 新建订单", R.color.brand, R.color.surface,
                    v -> editOrder(null)));
            screen.body.addView(row);
        } else {
            screen.body.addView(Ui.banner(this,
                    "当前角色（" + Schema.roleLabel(Session.role())
                            + "）只能查看订单台账。新建与修改请找主管或总监。"));
        }

        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        screen.body.addView(listBox);
    }

    @Override protected void onResume() {
        super.onResume();
        reload();
    }

    private void reload() {
        if (listBox == null) return;
        Draft.setRefresh(this::reload);   // 提交成功后就地刷新本页
        listBox.removeAllViews();
        List<Map<String, String>> orders = Db.get(this).orders(keyword);
        if (orders.isEmpty()) {
            LinearLayout empty = Ui.card(this);
            empty.addView(Ui.text(this,
                    editable ? "还没有订单。先建订单台账，绑定设备时会自动带入人员与部门。"
                            : "没有匹配的订单。台账由主管 / 总监维护，你这里只能查看。",
                    13, R.color.text_sub));
            listBox.addView(empty);
            return;
        }
        // 订单号唯一性提示对维护者才有意义，只读视角不展示
        for (Map<String, String> o : orders) {
            LinearLayout c = Ui.card(this);
            TextView t = Ui.text(this, o.get("order_no"), 16, R.color.text_main);
            t.setTypeface(null, android.graphics.Typeface.BOLD);
            c.addView(t);
            c.addView(Ui.text(this, "客户 " + o.getOrDefault("customer", ""),
                    12, R.color.text_sub));
            Ui.kv(c, this, "使用部门", o.get("using_dept"));
            Ui.kv(c, this, "销售人员", o.get("sales_person"));
            Ui.kv(c, this, "调试人员", o.get("debug_person"));
            Ui.kv(c, this, "来源", Schema.SRC_ERP.equals(o.get("source")) ? "ERP 同步" : "手工录入");
            if (editable) {
                final Map<String, String> target = o;
                c.setOnClickListener(v -> editOrder(target));
            } else {
                c.addView(Ui.line(this));
                c.addView(Ui.text(this, "只读 · 如需修改请联系主管 / 总监", 11, R.color.text_sub));
            }
            listBox.addView(c);
        }
    }

    private void editOrder(Map<String, String> o) {
        // 双保险：入口已按 editable 隐藏，这里再拦一次并记审计
        if (!Session.guard(this, Schema.OP_ORDER_EDIT)) {
            Ui.toast(this, "当前角色不能维护订单台账，已记入审计");
            return;
        }
        boolean isNew = o == null;
        String id = isNew ? "" : o.get("order_id");
        Ui.form(this, isNew ? "新建订单" : "编辑订单 " + o.get("order_no"),
                new Ui.Field[]{
                        Ui.Field.of("no", "订单号", "必填，唯一", isNew ? "" : o.get("order_no")),
                        Ui.Field.of("customer", "客户名称", "客户", isNew ? "" : o.get("customer")),
                        Ui.Field.of("dept", "使用部门", "按订单确定", isNew ? "" : o.get("using_dept")),
                        Ui.Field.of("sales", "销售人员", "按订单确定", isNew ? "" : o.get("sales_person")),
                        Ui.Field.of("debug", "调试人员", "按订单确定", isNew ? "" : o.get("debug_person")),
                        Ui.Field.of("ext", "ERP 外部ID（预留）", "选填", isNew ? "" : o.get("external_id")),
                        Ui.Field.area("note", "备注", "选填", isNew ? "" : o.get("note"))
                },
                r -> {
                    if (r.getOrDefault("no", "").trim().isEmpty()) {
                        Ui.toast(this, "订单号不能为空");
                        return;
                    }
                    org.json.JSONObject p = Draft.put(Draft.put(
                            Draft.put(Draft.put(Draft.put(Draft.put(Draft.put(Draft.json(),
                                    "id", id), "no", r.get("no")), "customer", r.get("customer")),
                                    "dept", r.get("dept")), "sales", r.get("sales")),
                            "debug", r.get("debug")), "note", r.get("note"));
                    Draft.put(p, "ext", r.get("ext"));
                    Draft.action(this, Draft.PAGE_ORDERS, "order.save",
                            isNew ? Draft.token() : id,
                            (isNew ? "新建订单 " : "修改订单 ") + r.get("no"),
                            isNew ? "无" : o.get("order_no"),
                            r.get("no") + " / " + r.get("customer"), p);
                    reload();
                });
    }
}
