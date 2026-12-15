package com.febin.header;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 纯 Framework 的界面构件：不依赖 AndroidX / Material / WebView。 */
public final class Ui {

    public static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                c.getResources().getDisplayMetrics()));
    }

    public static int color(Context c, int res) {
        return c.getResources().getColor(res);
    }

    public static GradientDrawable round(Context c, int fill, float radiusDp,
                                         int strokeRes, int strokePx) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(c, radiusDp));
        if (strokePx > 0) g.setStroke(strokePx, color(c, strokeRes));
        return g;
    }

    public static final class Screen {
        public final LinearLayout body;
        public final TextView headerSub;
        /** 固定在底部的操作区（V11 起放草稿条：待提交 N 项 · 提交 / 放弃）。 */
        public final LinearLayout footer;
        /** 内容滚动容器（V15.3：上拉刷新要挂手势）。 */
        public final ScrollView scroll;
        /** 顶部下拉刷新条（V15.4）：平时高度 0，往下拉才展开。 */
        public final TextView refreshHead;
        private final Activity activity;
        private final LinearLayout header;

        Screen(Activity activity, LinearLayout header, LinearLayout body, TextView headerSub,
               LinearLayout footer, ScrollView scroll, TextView refreshHead) {
            this.activity = activity;
            this.header = header;
            this.body = body;
            this.headerSub = headerSub;
            this.footer = footer;
            this.scroll = scroll;
            this.refreshHead = refreshHead;
        }

        /**
         * 面包屑：让人一眼知道"我在哪一层"，例如「首页 › 设备台账 › 设备档案」。
         * 显示在标题上方、副标题下方，小字半透明白，不抢标题的视觉权重。
         */
        public Screen crumb(String path) {
            if (path == null || path.isEmpty()) return this;
            TextView t = new TextView(activity);
            t.setText(path);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            t.setTextColor(0xB3FFFFFF);
            t.setPadding(0, 0, 0, dp(activity, 3));
            header.addView(t, 0);
            return this;
        }
    }

    /** 统一页面骨架：标题栏 + 可滚动内容区。 */
    public static Screen screen(Activity a, String title, String subtitle, boolean back) {
        return screen(a, title, subtitle, back, 0);
    }

    /** logoRes != 0 时在页头标题左侧显示品牌 LOGO（白底圆角衬底）。 */
    public static Screen screen(Activity a, String title, String subtitle, boolean back,
                                int logoRes) {
        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(color(a, R.color.window_bg));

        LinearLayout header = new LinearLayout(a);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setBackgroundColor(color(a, R.color.brand));
        // PDA 屏幕小，页头压到 14dp 内边距，把纵向空间留给内容
        header.setPadding(dp(a, 16), dp(a, 14), dp(a, 16), dp(a, 12));

        LinearLayout titleRow = new LinearLayout(a);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);

        // V9.1：标题栏左侧返回按钮。PDA 上实体返回键不一定是标准返回，页面上给一个更稳。
        // 只在 back=true 的页面出现（首页 / 登录页不出现，避免"退到空白"）。
        if (back) {
            TextView backBtn = new TextView(a);
            backBtn.setText("←");
            backBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
            backBtn.setTextColor(Color.WHITE);
            backBtn.setGravity(Gravity.CENTER);
            backBtn.setContentDescription("返回");
            // 戴手套点，热区给到 44dp
            int pad = dp(a, 8);
            backBtn.setPadding(pad, 0, dp(a, 6), 0);
            backBtn.setMinWidth(dp(a, 44));
            backBtn.setMinHeight(dp(a, 44));
            backBtn.setClickable(true);
            backBtn.setOnClickListener(v -> a.finish());
            titleRow.addView(backBtn);
        }

        if (logoRes != 0) {
            ImageView iv = new ImageView(a);
            iv.setImageResource(logoRes);
            iv.setBackgroundColor(Color.WHITE);
            int pad = dp(a, 4);
            iv.setPadding(pad, pad, pad, pad);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(a, 36), dp(a, 36));
            lp.rightMargin = dp(a, 10);
            titleRow.addView(iv, lp);
        }

        TextView t = new TextView(a);
        t.setText(title);
        t.setTextColor(Color.WHITE);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        titleRow.addView(t);

        header.addView(titleRow);

        TextView s = new TextView(a);
        s.setText(subtitle);
        s.setTextColor(0xCCFFFFFF);
        s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        s.setPadding(0, dp(a, 3), 0, 0);
        header.addView(s);
        root.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout body = new LinearLayout(a);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(a, 12), dp(a, 12), dp(a, 12), dp(a, 28));

        // 下拉刷新条挂在内容外面（body 里的内容会被页面 removeAllViews 清掉，刷新条不能跟着没）
        TextView refreshHead = new TextView(a);
        refreshHead.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        refreshHead.setTextColor(color(a, R.color.text_sub));
        refreshHead.setGravity(Gravity.CENTER);

        LinearLayout wrap = new LinearLayout(a);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.addView(refreshHead, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0));
        wrap.addView(body, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        RefreshScroll sv = new RefreshScroll(a);
        sv.setFillViewport(true);
        sv.addView(wrap, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        // 底部固定操作区：默认隐藏，有草稿时才出现（不占内容空间）
        LinearLayout footer = new LinearLayout(a);
        footer.setOrientation(LinearLayout.VERTICAL);
        footer.setBackgroundColor(color(a, R.color.surface));
        footer.setVisibility(View.GONE);
        root.addView(footer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        a.setContentView(root);
        // 提交成功后默认重建页面（页面可调 Draft.setRefresh 覆盖成更轻的 render）
        Draft.setRefresh(a::recreate);
        return new Screen(a, header, body, s, footer, sv, refreshHead);
    }

    /**
     * 支持下拉刷新的 ScrollView（V15.4）。
     *
     * 在 `onInterceptTouchEvent` 里抢手势，所以手指落在卡片、按钮上也能拉下来 ——
     * 与 SwipeRefreshLayout 同一个道理；只靠 OnTouchListener 会被子 view 先吃掉。
     */
    public static final class RefreshScroll extends ScrollView {
        private final int slop;
        private final int trigger;
        private final int maxH;
        private float downY;
        private boolean pulling;
        private TextView head;
        private Runnable onRefresh;

        public RefreshScroll(Context c) {
            super(c);
            slop = android.view.ViewConfiguration.get(c).getScaledTouchSlop();
            trigger = dp(c, 64);
            maxH = dp(c, 40);
        }

        void bind(TextView head, Runnable onRefresh) {
            this.head = head;
            this.onRefresh = onRefresh;
        }

        @Override public boolean onInterceptTouchEvent(android.view.MotionEvent e) {
            int action = e.getActionMasked();
            if (action == android.view.MotionEvent.ACTION_DOWN) {
                downY = e.getY();
                // 关键：按下时绝不能置 pulling。否则页面停在顶部时，onTouchEvent 会把
                // 之后所有 MOVE 都吃掉（包括上滑），ScrollView 永远滚不动，底部内容看不到。
                pulling = false;
                return super.onInterceptTouchEvent(e);
            }
            if (action == android.view.MotionEvent.ACTION_MOVE && onRefresh != null
                    && e.getY() - downY > slop      // 手指确实在往下拖
                    && !canScrollVertically(-1)) {  // 并且已经顶到最上面
                pulling = true;                     // 这时才接管下拉刷新
                return true;
            }
            return super.onInterceptTouchEvent(e);
        }

        @Override public boolean onTouchEvent(android.view.MotionEvent e) {
            if (!pulling || onRefresh == null) return super.onTouchEvent(e);
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_MOVE: {
                    int dy = (int) (e.getY() - downY);
                    if (dy <= 0) {
                        // 中途改成往上滑：立刻放弃下拉，把事件交回 ScrollView 正常滚动
                        pulling = false;
                        setRefreshHead(head, 0, "");
                        return super.onTouchEvent(e);
                    }
                    int half = dy / 2;
                    setRefreshHead(head, Math.min(maxH, half),
                            half >= trigger ? "松手刷新" : "下拉刷新");
                    return true;
                }
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL: {
                    boolean fire = (int) (e.getY() - downY) / 2 >= trigger;
                    pulling = false;
                    if (fire) {
                        setRefreshHead(head, maxH, "正在刷新…");
                        onRefresh.run();
                    } else {
                        setRefreshHead(head, 0, "");
                    }
                    return true;
                }
                default:
                    return true;
            }
        }
    }

    /**
     * 下拉刷新（V15.4）：内容已经到顶部，还继续往下拉 64dp 松手，就调一次 onRefresh。
     *
     * 顶部那条 `head` 平时高度 0，下拉时跟着手指展开（最多 40dp）：
     * 「下拉刷新」→「松手刷新」→「正在刷新…」；结束由调用方 `endPullRefresh` 收起。
     * 往下拉时事件被吃掉（返回 true），免得 ScrollView 的橡皮筋抢手；向上滚不受影响。
     */
    public static void pullDownRefresh(final ScrollView sv, final TextView head,
                                       final Runnable onRefresh) {
        if (sv instanceof RefreshScroll) {
            ((RefreshScroll) sv).bind(head, onRefresh);
            return;
        }
        final int trigger = dp(sv.getContext(), 64);
        final int maxH = dp(sv.getContext(), 40);
        sv.setOnTouchListener(new android.view.View.OnTouchListener() {
            float downY;
            boolean tracking, armed;

            @Override public boolean onTouch(android.view.View v, android.view.MotionEvent e) {
                switch (e.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        downY = e.getY();
                        tracking = sv.getScrollY() <= 0;
                        armed = false;
                        break;
                    case android.view.MotionEvent.ACTION_MOVE:
                        if (!tracking || sv.getScrollY() > 0) return false;
                        int half = Math.max(0, (int) (e.getY() - downY) / 2);
                        if (half > 0) {
                            armed = half >= trigger;
                            setRefreshHead(head, Math.min(maxH, half),
                                    armed ? "松手刷新" : "下拉刷新");
                            return true;
                        }
                        break;
                    case android.view.MotionEvent.ACTION_UP:
                    case android.view.MotionEvent.ACTION_CANCEL:
                        boolean fire = tracking && armed;
                        tracking = false;
                        armed = false;
                        if (fire) {
                            setRefreshHead(head, maxH, "正在刷新…");
                            onRefresh.run();
                        } else {
                            setRefreshHead(head, 0, "");
                        }
                        break;
                    default:
                        break;
                }
                return false;
            }
        });
    }

    /** 刷新结束收起刷新条（成功失败都要收，不然顶部一直留一行）。 */
    public static void endPullRefresh(TextView head) {
        setRefreshHead(head, 0, "");
    }

    private static void setRefreshHead(TextView head, int hDp, String text) {
        int px = dp(head.getContext(), hDp);
        ViewGroup.LayoutParams lp = head.getLayoutParams();
        if (lp != null && lp.height != px) {
            lp.height = px;
            head.setLayoutParams(lp);
        }
        String cur = head.getText() == null ? "" : head.getText().toString();
        if (!text.equals(cur)) head.setText(text);
    }

    /**
     * 页面统一接法（V15.4）：下拉 → 从服务器拉一次 → 收起刷新条 → 调 after 就地重绘。
     *
     * 只给「内容来自服务器」的列表/看板页用；纯表单页别接（重绘会把正在填的内容冲掉）。
     */
    public static void bindPullDown(final Activity a, final Screen sc, final Runnable after) {
        if (a == null || sc == null) return;
        pullDownRefresh(sc.scroll, sc.refreshHead, () -> {
            if (!Session.loggedIn()) {
                endPullRefresh(sc.refreshHead);
                toast(a, "未登录，先回首页登录再刷新");
                return;
            }
            if (CloudSync.running()) {
                endPullRefresh(sc.refreshHead);
                toast(a, "正在同步，稍等一下");
                return;
            }
            CloudSync.pullAsync(a, () -> {
                endPullRefresh(sc.refreshHead);
                if (a.isFinishing()) return;
                after.run();
                toast(a, "已刷新 · 与服务器一致");
            });
        });
    }

    public static LinearLayout card(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackground(round(c, color(c, R.color.surface), 12, R.color.line, 1));
        l.setPadding(dp(c, 16), dp(c, 14), dp(c, 16), dp(c, 14));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.bottomMargin = dp(c, 12);
        l.setLayoutParams(p);
        return l;
    }

    /** 小节标题：左侧一条品牌色竖条 + 深色加粗字，比原来一片灰字更容易扫读。 */
    public static TextView section(Context c, String text) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextColor(color(c, R.color.text_main));
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        t.setTypeface(null, android.graphics.Typeface.BOLD);

        GradientDrawable bar = new GradientDrawable();
        bar.setColor(color(c, R.color.brand));
        bar.setCornerRadius(dp(c, 2));
        bar.setBounds(0, 0, dp(c, 3), dp(c, 14));
        t.setCompoundDrawables(bar, null, null, null);
        t.setCompoundDrawablePadding(dp(c, 8));

        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(c, 12);
        p.bottomMargin = dp(c, 8);
        t.setLayoutParams(p);
        return t;
    }

    public static TextView text(Context c, String s, int sizeSp, int colorRes) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        t.setTextColor(color(c, colorRes));
        t.setLineSpacing(dp(c, 3), 1f);
        return t;
    }

    public static void kv(LinearLayout card, Context c, String k, String v) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(c, 5), 0, dp(c, 5));
        TextView a = text(c, k, 13, R.color.text_sub);
        a.setLayoutParams(new LinearLayout.LayoutParams(dp(c, 100),
                ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView b = text(c, (v == null || v.isEmpty()) ? "—" : v, 13, R.color.text_main);
        b.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row.addView(a);
        row.addView(b);
        card.addView(row);
    }

    public static View line(Context c) {
        View v = new View(c);
        v.setBackgroundColor(color(c, R.color.line));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 1);
        p.topMargin = dp(c, 10);
        p.bottomMargin = dp(c, 10);
        v.setLayoutParams(p);
        return v;
    }

    /**
     * 页面级提示条：说明「当前角色能做什么 / 这里为什么是只读」。
     * 浅品牌底 + 品牌字，放在标题下方或空态位置，不抢主操作的注意力。
     */
    public static TextView banner(Context c, String s) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        t.setTextColor(color(c, R.color.brand));
        t.setLineSpacing(dp(c, 3), 1f);
        t.setPadding(dp(c, 12), dp(c, 10), dp(c, 12), dp(c, 10));
        t.setBackground(round(c, color(c, R.color.brand_pale), 10, R.color.brand_pale, 0));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.setMargins(dp(c, 0), dp(c, 2), dp(c, 0), dp(c, 8));
        t.setLayoutParams(p);
        return t;
    }

    /**
     * 按钮分三档，靠底色自动判断，调用方不用改：
     * 实心品牌色 = 主操作（更大、加粗）；浅底 = 次操作；警示色 = 需要当心的操作。
     * 高度按戴手套点击给足（主 52dp / 次 46dp），小屏 PDA 上也不会点偏。
     */
    public static TextView button(Context c, String label, int fillRes, int textColorRes,
                                  View.OnClickListener onClick) {
        TextView b = new TextView(c);
        b.setText(label);
        boolean primary = fillRes == R.color.brand;
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, primary ? 15 : 14);
        if (primary) b.setTypeface(null, android.graphics.Typeface.BOLD);
        b.setTextColor(color(c, textColorRes));
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(c, primary ? 52 : 46));
        b.setPadding(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 12));
        b.setBackground(round(c, color(c, fillRes), 10, fillRes, 0));
        // 默认整行宽度：直接加进竖向卡片也能看见；放进 buttonRow 时再改为等分。
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.setMargins(dp(c, 4), dp(c, 4), dp(c, 4), dp(c, 4));
        b.setLayoutParams(p);
        b.setTag("ui_button");
        b.setOnClickListener(onClick);
        return b;
    }

    /**
     * 卡片内的小按钮（V10）：紧凑、圆角、不抢主按钮的视觉权重。
     * 列表里每条都放一个整行大按钮会把页面撑得很长，这个尺寸更适合「编辑 / 加图 / 停用」。
     * textColorRes / fillRes 传 0 时用默认（品牌浅底 + 品牌字）。
     */
    public static TextView miniButton(Context c, String label, int fillRes, int textColorRes,
                                      View.OnClickListener onClick) {
        TextView b = new TextView(c);
        b.setText(label);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        b.setTextColor(color(c, textColorRes == 0 ? R.color.brand : textColorRes));
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(c, 10), dp(c, 6), dp(c, 10), dp(c, 6));
        b.setBackground(round(c, color(c, fillRes == 0 ? R.color.brand_pale : fillRes), 8, 0, 0));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(c, 6);
        b.setLayoutParams(lp);
        if (onClick != null) b.setOnClickListener(onClick);
        else b.setAlpha(0.45f);
        return b;
    }

    /**
     * 两列网格里的小方块按钮（V13.4）：比 button 矮一半，用于「更多功能」这种入口很多的页面。
     *
     * 单个入口用大按钮会让页面拉得很长；这里做成 40dp 高的小块，两个一行，
     * 文字仍然清楚，但整页能少滚一屏。直接加进 buttonRow 就是等分两列。
     */
    public static TextView tile(Context c, String label, int fillRes, int textColorRes,
                                View.OnClickListener onClick) {
        TextView b = new TextView(c);
        b.setText(label);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        b.setTextColor(color(c, textColorRes == 0 ? R.color.brand : textColorRes));
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(c, 40));
        b.setPadding(dp(c, 6), 0, dp(c, 6), 0);
        b.setBackground(round(c, color(c, fillRes == 0 ? R.color.brand_pale : fillRes), 8, 0, 0));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        p.setMargins(dp(c, 4), dp(c, 4), dp(c, 4), dp(c, 4));
        b.setLayoutParams(p);
        b.setTag("ui_button");
        b.setOnClickListener(onClick);
        return b;
    }

    /**
     * 底部动作面板（V13.4）：用于「处理工单」这类"选一个动作"的入口。
     *
     * 系统 AlertDialog 的列表在这里太素，而且和整站卡片风格不一致；
     * 这里做成贴底的白色圆角面板：标题 + 副标题 + 每项一行主文案一行小字，最后「取消」。
     */
    public static void sheet(final Activity a, String title, String sub,
                             String[] labels, String[] notes, final String[] values,
                             final Pick cb) {
        final android.app.Dialog d = new android.app.Dialog(a);
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);

        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(round(a, color(a, R.color.surface), 18, R.color.surface, 0));
        box.setPadding(dp(a, 12), dp(a, 14), dp(a, 12), dp(a, 8));

        TextView t = text(a, title, 17, R.color.text_main);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        box.addView(t);
        if (sub != null && !sub.isEmpty()) {
            box.addView(text(a, sub, 12, R.color.text_sub));
        }

        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            LinearLayout row = new LinearLayout(a);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(dp(a, 12), dp(a, 11), dp(a, 12), dp(a, 11));
            row.setBackground(round(a, color(a, R.color.window_bg), 10, R.color.window_bg, 0));

            LinearLayout r1 = new LinearLayout(a);
            r1.setOrientation(LinearLayout.HORIZONTAL);
            r1.setGravity(Gravity.CENTER_VERTICAL);
            TextView lb = text(a, labels[i], 15, R.color.text_main);
            lb.setLayoutParams(new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            r1.addView(lb);
            r1.addView(text(a, "›", 18, R.color.text_sub));
            row.addView(r1);

            String note = notes != null && idx < notes.length ? notes[idx] : "";
            if (note != null && !note.isEmpty()) {
                row.addView(text(a, note, 12, R.color.text_sub));
            }

            row.setOnClickListener(v -> {
                d.dismiss();
                cb.onPick(values[idx], labels[idx]);
            });
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rp.bottomMargin = dp(a, 6);
            row.setLayoutParams(rp);
            box.addView(row);
        }

        box.addView(button(a, "取消", R.color.window_bg, R.color.text_sub, v -> d.dismiss()));

        android.widget.FrameLayout wrap = new android.widget.FrameLayout(a);
        wrap.setPadding(dp(a, 12), 0, dp(a, 12), dp(a, 14));
        wrap.addView(box);
        d.setContentView(wrap);

        android.view.Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setGravity(Gravity.BOTTOM);
        }
        d.show();
    }

    /**
     * 一排小标签（V13.5）：把「还差哪几项」压成自动折行的彩色小块。
     *
     * 以前设备档案里的缺口是四条「• 配件未勾选」各占一行，光列缺口就吃掉小半屏；
     * 这里 11sp 小块按屏幕宽度自动折行，一眼看完还差什么。
     */
    public static LinearLayout chips(Context c, java.util.List<String> items,
                                     int textColorRes, int bgRes) {
        LinearLayout outer = new LinearLayout(c);
        outer.setOrientation(LinearLayout.VERTICAL);
        int max = c.getResources().getDisplayMetrics().widthPixels - dp(c, 64);
        LinearLayout row = null;
        int used = 0;
        for (String s : items) {
            TextView chip = text(c, s, 11, textColorRes);
            chip.setPadding(dp(c, 9), dp(c, 4), dp(c, 9), dp(c, 4));
            chip.setBackground(round(c, color(c, bgRes), 9, bgRes, 0));
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cp.rightMargin = dp(c, 6);
            cp.bottomMargin = dp(c, 5);
            chip.setLayoutParams(cp);
            chip.measure(android.view.View.MeasureSpec.makeMeasureSpec(max,
                            android.view.View.MeasureSpec.AT_MOST),
                    android.view.View.MeasureSpec.UNSPECIFIED);
            int w = chip.getMeasuredWidth() + dp(c, 6);
            if (row == null || used + w > max) {
                row = new LinearLayout(c);
                row.setOrientation(LinearLayout.HORIZONTAL);
                outer.addView(row);
                used = 0;
            }
            row.addView(chip);
            used += w;
        }
        return outer;
    }

    /**
     * 两列信息网格（V13.5）：一行两项，比逐行 kv 省一半高度。
     *
     * 传 {标签, 值, 标签, 值…}。值为空的那一项直接跳过，不留「——」占位，
     * 免得空字段把页面撑长。
     */
    public static void kvGrid(LinearLayout parent, Context c, String... kv) {
        LinearLayout row = null;
        int n = 0;
        for (int i = 0; i + 1 < kv.length; i += 2) {
            String v = kv[i + 1];
            if (v == null || v.trim().isEmpty() || "—".equals(v)) continue;
            if (n % 2 == 0) {
                row = new LinearLayout(c);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setPadding(0, dp(c, 4), 0, dp(c, 4));
                parent.addView(row);
            }
            LinearLayout cell = new LinearLayout(c);
            cell.setOrientation(LinearLayout.HORIZONTAL);
            cell.setGravity(Gravity.CENTER_VERTICAL);
            cell.setLayoutParams(new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView k = text(c, kv[i], 11, R.color.text_sub);
            k.setSingleLine(true);                 // 标签只占一行，值换行就够了
            k.setPadding(0, dp(c, 1), dp(c, 6), 0);
            TextView val = text(c, v, 13, R.color.text_main);
            val.setMaxLines(2);
            val.setEllipsize(android.text.TextUtils.TruncateAt.END);
            cell.addView(k);
            cell.addView(val, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(cell);
            n++;
        }
    }

    /**
     * 折叠区（V13.5）：标题一行 + 右侧「展开 / 收起」，可设默认收起。
     *
     * 档案里「刷新次数 / ERP 外部 ID / 补录来源」这些一天看不到一次，
     * 却和常用信息一样各占一行；收起来整屏能少滑一截。
     */
    public static void fold(Activity a, LinearLayout parent, String title, boolean open,
                            java.util.function.Consumer<LinearLayout> fill) {
        LinearLayout body = new LinearLayout(a);
        body.setOrientation(LinearLayout.VERTICAL);
        fill.accept(body);
        body.setVisibility(open ? android.view.View.VISIBLE : android.view.View.GONE);

        LinearLayout head = new LinearLayout(a);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(0, dp(a, 6), 0, dp(a, 6));
        TextView t = text(a, title, 12, R.color.text_sub);
        t.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView sw = text(a, open ? "收起 ▴" : "展开 ▾", 11, R.color.brand);
        head.addView(t);
        head.addView(sw);
        head.setOnClickListener(v -> {
            boolean show = body.getVisibility() != android.view.View.VISIBLE;
            body.setVisibility(show ? android.view.View.VISIBLE : android.view.View.GONE);
            sw.setText(show ? "收起 ▴" : "展开 ▾");
        });
        parent.addView(head);
        parent.addView(body);
    }

    /**
     * 紧凑主操作行（V13.5）：约 56dp，替掉 heroButton 那种三行大字块。
     *
     * 设备档案要同时给「验收 / 交接 / 指派」几个动作，每个都做成大块按钮会把页面拉长；
     * 这里左边一句标题 + 一行小字说明，右边一个箭头，信息一样全，高度减半。
     */
    public static LinearLayout actRow(Context c, String label, String sub,
                                      int fillRes, int textColorRes,
                                      View.OnClickListener onClick) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(c, 14), dp(c, 10), dp(c, 12), dp(c, 10));
        row.setBackground(round(c, color(c, fillRes), 10, fillRes, 0));

        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView t = text(c, label, 15, textColorRes);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        col.addView(t);
        if (sub != null && !sub.isEmpty()) {
            col.addView(text(c, sub, 11, textColorRes));
        }
        row.addView(col);
        row.addView(text(c, "›", 18, textColorRes));

        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.bottomMargin = dp(c, 8);
        row.setLayoutParams(p);
        row.setOnClickListener(onClick);
        return row;
    }

    public static LinearLayout buttonRow(Context c) {
        LinearLayout l = new LinearLayout(c) {
            @Override public void addView(View child) {
                if ("ui_button".equals(child.getTag())
                        && child.getLayoutParams() instanceof LinearLayout.LayoutParams) {
                    LinearLayout.LayoutParams p = (LinearLayout.LayoutParams) child.getLayoutParams();
                    p.width = 0;
                    p.weight = 1;
                    child.setLayoutParams(p);
                }
                super.addView(child);
            }
        };
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return l;
    }

    public static EditText input(Context c, String hint, String value, boolean multiline) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setText(value == null ? "" : value);
        e.setSelection(e.getText().length());
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        e.setTextColor(color(c, R.color.text_main));
        e.setHintTextColor(color(c, R.color.text_sub));
        e.setBackground(round(c, Color.WHITE, 8, R.color.line, 1));
        e.setPadding(dp(c, 10), dp(c, 9), dp(c, 10), dp(c, 9));
        if (multiline) {
            e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
            e.setMinLines(3);
            e.setGravity(Gravity.TOP);
        } else {
            e.setSingleLine(true);
        }
        return e;
    }

    public static final class Field {
        public final String key, label, hint, value;
        public final boolean multiline;
        public final boolean picker;
        public final boolean date;
        public final String[] pickLabels, pickValues;

        public Field(String key, String label, String hint, String value, boolean multiline) {
            this(key, label, hint, value, multiline, false, null, null, false);
        }

        private Field(String key, String label, String hint, String value, boolean multiline,
                      boolean picker, String[] pickLabels, String[] pickValues) {
            this(key, label, hint, value, multiline, picker, pickLabels, pickValues, false);
        }

        private Field(String key, String label, String hint, String value, boolean multiline,
                      boolean picker, String[] pickLabels, String[] pickValues, boolean date) {
            this.key = key; this.label = label; this.hint = hint;
            this.value = value; this.multiline = multiline;
            this.picker = picker; this.pickLabels = pickLabels; this.pickValues = pickValues;
            this.date = date;
        }

        public static Field of(String key, String label, String hint, String value) {
            return new Field(key, label, hint, value, false);
        }

        /**
         * 日期字段（V15.13）：点一下弹中文日历，值仍按 epoch 毫秒存（和 installed_at 这类列一致）。
         * 留空就是空 —— 不会写入 1970。
         */
        public static Field date(String key, String label, String value) {
            return new Field(key, label, "未填 · 点这里选日期", value, false,
                    false, null, null, true);
        }
        public static Field area(String key, String label, String hint, String value) {
            return new Field(key, label, hint, value, true);
        }

        /** 选填下拉：值只能来自传入的 values，用户无法自由输入（软件版本受控用）。 */
        public static Field pick(String key, String label, String[] labels,
                                 String[] values, String selected) {
            return new Field(key, label, "", selected == null ? "" : selected,
                    false, true, labels, values);
        }

        public String initialLabel() {
            if (!picker || pickValues == null || pickLabels == null) return "";
            for (int i = 0; i < pickValues.length; i++) {
                if (pickValues[i].equals(value) && i < pickLabels.length) return pickLabels[i];
            }
            return "（未选择 · 选填）";
        }
    }

    public interface FormResult { void onResult(Map<String, String> values); }

    /** 通用表单弹窗，录入类操作全部走这里。 */
    /** epoch → yyyy-MM-dd（日期字段显示用）。 */
    public static String dateText(long epoch) {
        return new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.CHINA)
                .format(new java.util.Date(epoch));
    }

    /**
     * 中文日期选择器（V15.13）：老机补录与设备主档编辑共用，回调 yyyy-MM-dd。
     *
     * <p>两件事保证全中文：资源串（年月 / 星期 / 取消确定）用 ContextThemeWrapper 换成 zh-CN 的
     * Resources；顶部那行「12月14日周一」是 DatePicker 用 ICU + Java 默认 Locale 生成的，
     * 只能把默认 Locale 定成简体中文。范围 2000-01-01 ~ 今天，选不到未来。
     *
     * <p>注意不能用 createConfigurationContext() 直接构造 Dialog —— 那不是可视上下文，
     * show() 会抛 BadTokenException，必须包 ContextThemeWrapper 保留 Activity 的窗口令牌。
     */
    public static void pickDate(final Activity a, String current,
                                final java.util.function.Consumer<String> cb) {
        if (!java.util.Locale.SIMPLIFIED_CHINESE.getLanguage()
                .equals(java.util.Locale.getDefault().getLanguage())) {
            java.util.Locale.setDefault(java.util.Locale.SIMPLIFIED_CHINESE);
        }
        java.util.Calendar c = java.util.Calendar.getInstance();
        long t = Db.parseLooseDate(current);
        if (t > 0) c.setTimeInMillis(t);

        android.view.ContextThemeWrapper zh = new android.view.ContextThemeWrapper(a,
                android.R.style.Theme_Material_Light_Dialog) {
            private android.content.res.Resources localized;

            @Override public android.content.res.Resources getResources() {
                if (localized == null) {
                    android.content.res.Configuration c2 =
                            new android.content.res.Configuration(super.getResources()
                                    .getConfiguration());
                    c2.setLocale(java.util.Locale.SIMPLIFIED_CHINESE);
                    localized = getBaseContext().createConfigurationContext(c2).getResources();
                }
                return localized;
            }
        };

        android.app.DatePickerDialog d = new android.app.DatePickerDialog(zh,
                R.style.AppDatePickerTheme,
                (view, y, m, day) -> cb.accept(String.format(java.util.Locale.CHINA,
                        "%04d-%02d-%02d", y, m + 1, day)),
                c.get(java.util.Calendar.YEAR), c.get(java.util.Calendar.MONTH),
                c.get(java.util.Calendar.DAY_OF_MONTH));
        android.widget.DatePicker p = d.getDatePicker();
        java.util.Calendar min = java.util.Calendar.getInstance();
        min.set(2000, 0, 1, 0, 0, 0);
        min.set(java.util.Calendar.MILLISECOND, 0);
        p.setMinDate(min.getTimeInMillis());
        p.setMaxDate(System.currentTimeMillis());
        p.setCalendarViewShown(true);
        p.setSpinnersShown(false);
        d.show();
    }

    public static void form(Activity a, String title, Field[] fields, FormResult cb) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(a, 20), dp(a, 12), dp(a, 20), dp(a, 4));
        final Map<String, EditText> inputs = new LinkedHashMap<>();
        final Map<String, String> picks = new LinkedHashMap<>();
        for (Field f : fields) {
            TextView l = text(a, f.label, 12, R.color.text_sub);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(a, 8);
            l.setLayoutParams(lp);
            box.addView(l);
            if (f.date) {
                // 日期字段：不弹键盘，点一下弹中文日历；长按清空（清空=真的空，不写 1970）
                final Field ff = f;
                final String origin = f.value == null ? "" : f.value.trim();
                final long t = Db.parseLooseDate(origin);
                picks.put(f.key, t > 0 ? String.valueOf(t) : "");
                final TextView b = new TextView(a);
                b.setText(t > 0 ? dateText(t) : f.hint);
                b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
                b.setTextColor(color(a, t > 0 ? R.color.text_main : R.color.text_sub));
                b.setBackground(round(a, Color.WHITE, 8, R.color.line, 1));
                b.setPadding(dp(a, 10), dp(a, 9), dp(a, 10), dp(a, 9));
                b.setLayoutParams(new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                b.setOnClickListener(v -> pickDate(a, picks.get(ff.key), s -> {
                    picks.put(ff.key, String.valueOf(Db.parseLooseDate(s)));
                    b.setText(s);
                    b.setTextColor(color(a, R.color.text_main));
                }));
                b.setOnLongClickListener(v -> {
                    picks.put(ff.key, "");
                    b.setText(ff.hint);
                    b.setTextColor(color(a, R.color.text_sub));
                    toast(a, "已清空（保存后就是空）");
                    return true;
                });
                box.addView(b);
                continue;
            }
            if (f.picker) {
                picks.put(f.key, f.value == null ? "" : f.value);
                final Field ff = f;
                final TextView b = new TextView(a);
                b.setText(f.initialLabel());
                b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
                b.setTextColor(color(a, R.color.text_main));
                b.setBackground(round(a, Color.WHITE, 8, R.color.line, 1));
                b.setPadding(dp(a, 10), dp(a, 9), dp(a, 10), dp(a, 9));
                b.setLayoutParams(new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                b.setOnClickListener(v -> select(a, ff.label, ff.pickLabels, ff.pickValues,
                        (val, label) -> {
                            picks.put(ff.key, val);
                            b.setText(label);
                        }));
                box.addView(b);
                continue;
            }
            EditText e = input(a, f.hint, f.value, f.multiline);
            box.addView(e, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            inputs.put(f.key, e);
        }
        ScrollView sv = new ScrollView(a);
        sv.addView(box);
        new AlertDialog.Builder(a)
                .setTitle(title)
                .setView(sv)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", (d, w) -> {
                    Map<String, String> r = new LinkedHashMap<>();
                    for (Map.Entry<String, EditText> e : inputs.entrySet()) {
                        r.put(e.getKey(), e.getValue().getText().toString().trim());
                    }
                    r.putAll(picks);
                    cb.onResult(r);
                })
                .show();
    }

    public interface Preview { String text(Map<String, String> values); }

    /** 参数化选择表单：逐项下拉选参数，底部实时显示「按参数生成」的结果（型号等）。 */
    public static void paramForm(Activity a, String title, Field[] fields,
                                 Preview preview, FormResult cb) {
        paramForm(a, title, "使用该型号", fields, preview, cb);
    }

    public static void paramForm(Activity a, String title, String okLabel, Field[] fields,
                                 Preview preview, FormResult cb) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(a, 20), dp(a, 12), dp(a, 20), dp(a, 4));
        final Map<String, String> picks = new LinkedHashMap<>();
        final TextView result = new TextView(a);
        result.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        result.setTextColor(color(a, R.color.brand));
        result.setTypeface(null, android.graphics.Typeface.BOLD);
        result.setPadding(dp(a, 12), dp(a, 10), dp(a, 12), dp(a, 10));
        result.setBackground(round(a, color(a, R.color.brand_pale), 8, R.color.line, 1));
        final Runnable refresh = () -> result.setText(preview == null ? "" : preview.text(picks));
        // V5.1：每个参数一个整行大按钮，点一下弹选项，选完立刻刷新型号预览
        for (Field f : fields) {
            if (f.pickLabels == null || f.pickValues == null) continue;
            picks.put(f.key, f.value == null ? "" : f.value);
            final Field ff = f;
            final TextView b = new TextView(a);
            b.setText(f.label + "\n" + f.initialLabel());
            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            b.setTypeface(null, android.graphics.Typeface.BOLD);
            b.setTextColor(color(a, R.color.text_main));
            b.setLineSpacing(dp(a, 4), 1f);
            b.setBackground(round(a, Color.WHITE, 10, R.color.brand, 2));
            b.setPadding(dp(a, 14), dp(a, 14), dp(a, 14), dp(a, 14));
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bp.bottomMargin = dp(a, 8);
            b.setLayoutParams(bp);
            b.setOnClickListener(v -> select(a, ff.label, ff.pickLabels, ff.pickValues,
                    (val, label) -> {
                        picks.put(ff.key, val);
                        b.setText(ff.label + "\n" + label);
                        refresh.run();
                    }));
            box.addView(b);
        }
        TextView cap = text(a, "选好后自动生成的型号", 12, R.color.text_sub);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cp.topMargin = dp(a, 14);
        cap.setLayoutParams(cp);
        box.addView(cap);
        box.addView(result);
        refresh.run();
        ScrollView sv = new ScrollView(a);
        sv.addView(box);
        new AlertDialog.Builder(a)
                .setTitle(title)
                .setView(sv)
                .setNegativeButton("取消", null)
                .setPositiveButton(okLabel, cb == null ? null : (d, w) -> cb.onResult(picks))
                .show();
    }

    public interface Pick { void onPick(String value, String label); }

    public static void select(Activity a, String title, String[] labels,
                              final String[] values, Pick cb) {
        new AlertDialog.Builder(a)
                .setTitle(title)
                .setItems(labels, (d, i) -> cb.onPick(values[i], labels[i]))
                .setNegativeButton("取消", null)
                .show();
    }

    public static void confirm(Activity a, String title, String msg, Runnable yes) {
        new AlertDialog.Builder(a)
                .setTitle(title)
                .setMessage(msg)
                .setNegativeButton("取消", null)
                .setPositiveButton("确定", (d, w) -> yes.run())
                .show();
    }

    public static void info(Activity a, String title, String msg) {
        new AlertDialog.Builder(a).setTitle(title).setMessage(msg)
                .setPositiveButton("知道了", null).show();
    }

    public static void toast(Context c, String msg) {
        Toast.makeText(c, msg, Toast.LENGTH_SHORT).show();
    }

    public interface MultiPick { void onPick(boolean[] checked); }

    /** 多选弹窗：用于技术员勾选配件。 */
    public static void multiSelect(Activity a, String title, final String[] labels,
                                   final boolean[] checked, MultiPick cb) {
        final boolean[] state = checked.clone();
        new AlertDialog.Builder(a)
                .setTitle(title)
                .setMultiChoiceItems(labels, state, (d, i, isChecked) -> state[i] = isChecked)
                .setNegativeButton("取消", null)
                .setPositiveButton("确定", (d, w) -> cb.onPick(state))
                .show();
    }

    /** 本地图片缩略图（带采样，避免大图 OOM）。 */
    public static android.widget.ImageView thumb(Context c, String path, int sizeDp) {
        android.widget.ImageView iv = new android.widget.ImageView(c);
        int px = dp(c, sizeDp);
        iv.setLayoutParams(new LinearLayout.LayoutParams(px, px));
        iv.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        iv.setBackground(round(c, color(c, R.color.brand_pale), 6, R.color.line, 1));
        if (path == null || path.isEmpty() || !new java.io.File(path).exists()) return iv;
        try {
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeFile(path, o);
            int sample = 1;
            int max = Math.max(o.outWidth, o.outHeight);
            while (max / sample > 512) sample *= 2;
            o.inJustDecodeBounds = false;
            o.inSampleSize = sample;
            android.graphics.Bitmap bm = android.graphics.BitmapFactory.decodeFile(path, o);
            if (bm != null) iv.setImageBitmap(bm);
        } catch (Exception ignored) {}
        return iv;
    }

    /**
     * 带服务端兜底的缩略图（V14.10）：本机没有这个文件、但有 fileId 时，
     * 后台把图取回到缓存再贴上来 —— 换台设备 / 换个账号也能看到缩略图。
     */
    public static android.widget.ImageView thumb(Context c, String path, String mime, int dp,
                                                 final String fileId) {
        final android.widget.ImageView iv = thumb(c, path, mime, dp);
        final boolean local = path != null && !path.isEmpty()
                && new java.io.File(path).exists();
        if (local || fileId == null || fileId.isEmpty() || !(c instanceof Activity)) return iv;
        final String m = mime == null ? "" : mime;
        if (!m.startsWith("image/") && !m.isEmpty()) return iv;   // 视频缩略图不做，免得白下几十兆
        final Activity act = (Activity) c;
        final String name = fileId + (m.contains("png") ? ".png" : ".jpg");
        final java.lang.ref.WeakReference<android.widget.ImageView> ref =
                new java.lang.ref.WeakReference<>(iv);
        new Thread(() -> {
            java.io.File got = RemoteFiles.fetch(act, fileId, name, m);
            if (got == null) return;
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeFile(got.getPath(), o);
            if (o.outWidth <= 0) return;
            int sample = 1;
            int max = Math.max(o.outWidth, o.outHeight);
            while (max / sample > 320) sample *= 2;
            o.inJustDecodeBounds = false;
            o.inSampleSize = sample;
            final android.graphics.Bitmap bm = android.graphics.BitmapFactory.decodeFile(
                    got.getPath(), o);
            if (bm == null) return;
            act.runOnUiThread(() -> {
                android.widget.ImageView v = ref.get();
                if (v != null) v.setImageBitmap(bm);
            });
        }, "thumb-remote").start();
        return iv;
    }

    /** 按最大边采样解码本地图片，避免大图 OOM。 */
    /**
     * 附件缩略图（V12.1）：图片解码、视频抽首帧，都在子线程做，回来再塞进 ImageView。
     * 列表里只给缩略图 + 文件名 + 大小 + 时间 + 人，路径这类内部信息不出现在界面上。
     */
    public static android.widget.ImageView thumb(Context c, final String path, String mime, int dp) {
        android.widget.ImageView iv = new android.widget.ImageView(c);
        int s = dp(c, dp);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(s, s);
        lp.rightMargin = dp(c, 10);
        iv.setLayoutParams(lp);
        iv.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        iv.setBackground(round(c, color(c, R.color.brand_pale), 6, R.color.line, 1));
        iv.setImageResource(android.R.drawable.ic_menu_gallery);
        if (path == null || path.isEmpty()) return iv;
        final java.io.File f = new java.io.File(path);
        if (!f.exists()) return iv;
        final String m = mime == null ? "" : mime;
        final boolean video = m.startsWith("video/");
        iv.setTag(path);
        if (!(c instanceof Activity)) return iv;
        final Activity act = (Activity) c;
        final java.lang.ref.WeakReference<android.widget.ImageView> ref =
                new java.lang.ref.WeakReference<>(iv);
        new Thread(() -> {
            android.graphics.Bitmap bm = null;
            try {
                bm = video ? firstFrame(path, s * 2) : decodeBitmap(path, s * 2);
            } catch (Exception ignored) {}
            if (bm == null) return;
            final android.graphics.Bitmap got = bm;
            act.runOnUiThread(() -> {
                android.widget.ImageView v = ref.get();
                if (v != null && path.equals(v.getTag())) v.setImageBitmap(got);
            });
        }, "thumb").start();
        return iv;
    }

    /** 视频首帧：没有缩略图时列表也得看得出是哪段录像。 */
    private static android.graphics.Bitmap firstFrame(String path, int maxPx) {
        android.media.MediaMetadataRetriever r = new android.media.MediaMetadataRetriever();
        try {
            r.setDataSource(path);
            android.graphics.Bitmap bm = r.getFrameAtTime(0,
                    android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            if (bm == null) return null;
            if (bm.getWidth() > maxPx || bm.getHeight() > maxPx) {
                float k = Math.min((float) maxPx / bm.getWidth(), (float) maxPx / bm.getHeight());
                bm = android.graphics.Bitmap.createScaledBitmap(bm,
                        Math.max(1, (int) (bm.getWidth() * k)),
                        Math.max(1, (int) (bm.getHeight() * k)), true);
            }
            return bm;
        } catch (Exception e) {
            return null;
        } finally {
            try { r.release(); } catch (Exception ignored) {}
        }
    }

    public static android.graphics.Bitmap decodeBitmap(String path, int maxPx) {
        if (path == null || path.isEmpty() || !new java.io.File(path).exists()) return null;
        try {
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeFile(path, o);
            if (o.outWidth <= 0 || o.outHeight <= 0) return null;
            int sample = 1;
            int max = Math.max(o.outWidth, o.outHeight);
            while (max / sample > maxPx && sample < 16) sample *= 2;
            android.graphics.BitmapFactory.Options o2 = new android.graphics.BitmapFactory.Options();
            o2.inSampleSize = sample;
            return android.graphics.BitmapFactory.decodeFile(path, o2);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 点缩略图放大（V10 / V15.7）：全屏黑底、双指缩放 + 拖动 + 双击放大，点空白处关闭。
     *
     * 现场 PDA 屏幕小，目录里的缩略图只有 44dp，看不出主板丝印或标签；给一个不打断操作的大图预览，
     * 比让人去相册里翻文件快得多。图片按最大边 2048 采样，不会因为原图 4000px 直接 OOM。
     *
     * @param onDelete 非空时底部出现「删除」。点它只表示“用户要删这张”，
     *                 <b>确认框由调用方自己弹</b>（各页要提示的风险不同），确认后再真正执行
     */
    public static void zoomImage(final Activity a, final String path, String caption,
                                 final Runnable onDelete) {
        if (path == null || path.isEmpty() || !new java.io.File(path).exists()) {
            toast(a, "图片文件不存在");
            return;
        }
        android.graphics.Bitmap bm = decodeBitmap(path, 2048);
        if (bm == null) {
            toast(a, "图片无法解码");
            return;
        }
        final android.app.Dialog d = new android.app.Dialog(a,
                android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        android.widget.FrameLayout box = new android.widget.FrameLayout(a);
        box.setBackgroundColor(0xFF000000);

        ZoomView zoom = new ZoomView(a);
        zoom.setBitmap(bm);
        box.addView(zoom, new android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT));

        // 底部条：说明 + 删除 + 关闭。放在图片上面，缩放时不会跟着动。
        LinearLayout bar = new LinearLayout(a);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setBackgroundColor(0x99000000);
        bar.setPadding(dp(a, 14), dp(a, 10), dp(a, 14), dp(a, 14));

        TextView tip = text(a, (caption == null || caption.isEmpty() ? "" : caption + "\n")
                + "双指缩放 · 放大后可拖动 · 双击切换 · " + bm.getWidth() + "×" + bm.getHeight(),
                12, R.color.surface);
        tip.setGravity(Gravity.CENTER);
        bar.addView(tip);

        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(a, 10), 0, 0);
        if (onDelete != null) {
            TextView del = text(a, "删除这张", 14, R.color.warn);
            del.setGravity(Gravity.CENTER);
            del.setPadding(0, dp(a, 10), 0, dp(a, 10));
            del.setBackground(round(a, color(a, R.color.warn_pale), 10, R.color.warn, 1));
            LinearLayout.LayoutParams dp1 = new LinearLayout.LayoutParams(
                    0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            dp1.rightMargin = dp(a, 10);
            del.setLayoutParams(dp1);
            del.setOnClickListener(v -> {
                // 确认框由调用方弹：各页要说的风险不一样（型号图 / 档案附件），这里只负责把「已确认」的信号递出去
                d.dismiss();
                onDelete.run();
            });
            row.addView(del);
        }
        TextView close = text(a, "关闭", 14, R.color.surface);
        close.setGravity(Gravity.CENTER);
        close.setPadding(0, dp(a, 10), 0, dp(a, 10));
        close.setBackground(round(a, color(a, R.color.surface), 10, R.color.surface, 1)
        );
        close.setTextColor(0xFF1B1B1B);
        close.setLayoutParams(new LinearLayout.LayoutParams(
                0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        close.setOnClickListener(v -> d.dismiss());
        row.addView(close);
        bar.addView(row);

        android.widget.FrameLayout.LayoutParams bp = new android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        bp.gravity = Gravity.BOTTOM;
        box.addView(bar, bp);

        zoom.setOnTap(() -> d.dismiss());
        d.setContentView(box);
        d.show();
    }

    public static void zoomImage(final Activity a, final String path, String caption) {
        zoomImage(a, path, caption, null);
    }

    /** 给缩略图挂上「点击放大」，没有图片时保持原样（不响应点击）。 */
    public static void zoomable(final Activity a, final android.widget.ImageView iv,
                                final String path, final String caption) {
        if (iv == null || path == null || path.isEmpty()) return;
        iv.setOnClickListener(v -> zoomImage(a, path, caption));
    }

    /** 同上，但预览里多一个「删除」（删除前会先弹确认）。 */
    public static void zoomable(final Activity a, final android.widget.ImageView iv,
                                final String path, final String caption,
                                final Runnable onDelete) {
        if (iv == null || path == null || path.isEmpty()) return;
        iv.setOnClickListener(v -> zoomImage(a, path, caption, onDelete));
    }

    /**
     * V8 型号图片：选型成功后才显示该型号对应的设备图片。
     * 还没上传过的型号不显示任何图片，只给一句提示（有上传权限的人可直接拍 / 选图）。
     */
    public static View modelPhotoBlock(final Activity a, final String modelCode,
                                       final String modelName, final int heightDp) {
        return modelPhotoBlock(a, modelCode, modelName, heightDp, false);
    }

    /**
     * V10.2：只读形态。设备信息页是纯查阅，不该出现「上传」「进图片库」这类写入口，
     * 点图只是放大看，不跳编辑页。
     */
    public static View modelPhotoBlock(final Activity a, final String modelCode,
                                       final String modelName, final int heightDp,
                                       boolean readonly) {
        LinearLayout wrap = new LinearLayout(a);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        if (modelCode == null || modelCode.trim().isEmpty()) return wrap;
        final Db db = Db.get(a);
        final Map<String, String> p = db.primaryModelPhoto(modelCode);
        final boolean canEdit = !readonly && Session.can(Schema.OP_MODEL_PHOTO_EDIT);
        if (p == null) {
            TextView ph = text(a, canEdit
                            ? "这个型号还没有设备图片\n上传一次，以后选到这个型号就显示"
                            : "这个型号还没有设备图片",
                    12, R.color.text_sub);
            ph.setGravity(Gravity.CENTER);
            ph.setPadding(dp(a, 12), dp(a, 22), dp(a, 12), dp(a, 22));
            ph.setBackground(round(a, color(a, R.color.surface), 10, R.color.line, 1));
            LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            pp.bottomMargin = dp(a, 8);
            ph.setLayoutParams(pp);
            wrap.addView(ph);
            if (canEdit) {
                wrap.addView(button(a, "上传这个型号的图片", R.color.brand_pale, R.color.brand,
                        v -> ModelPhotoActivity.open(a, modelCode, modelName, true)));
            }
            return wrap;
        }
        ImageView iv = new ImageView(a);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iv.setAdjustViewBounds(true);
        iv.setMaxHeight(dp(a, heightDp));
        iv.setPadding(dp(a, 2), dp(a, 2), dp(a, 2), dp(a, 2));
        iv.setBackground(round(a, color(a, R.color.surface), 10, R.color.line, 1));
        android.graphics.Bitmap bm = decodeBitmap(p.get("file_path"), dp(a, heightDp * 2));
        if (bm != null) iv.setImageBitmap(bm);
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ip.gravity = Gravity.CENTER_HORIZONTAL;
        iv.setLayoutParams(ip);
        if (readonly) {
            zoomable(a, iv, p.get("file_path"), modelName);
        } else {
            iv.setOnClickListener(v -> ModelPhotoActivity.open(a, modelCode, modelName, false));
        }
        wrap.addView(iv);
        wrap.addView(text(a, "这个型号的设备图片 · " + db.modelPhotoCount(modelCode)
                + " 张（点图看大图）", 11, R.color.text_sub));
        return wrap;
    }

    public static TextView chip(Context c, String s, int fillRes, int textRes) {
        TextView t = text(c, s, 11, textRes);
        t.setBackground(round(c, color(c, fillRes), 12, fillRes, 0));
        t.setPadding(dp(c, 8), dp(c, 3), dp(c, 8), dp(c, 3));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.rightMargin = dp(c, 6);
        p.bottomMargin = dp(c, 4);
        t.setLayoutParams(p);
        return t;
    }

    /* ================= V5.1 傻瓜式引导：一次只问一件事 ================= */

    /** 大号引导按钮：整行可点，带一行小字说明，避免用户找不到「下一步」。 */
    public static TextView heroButton(Context c, String label, String sub,
                                      int fillRes, int textColorRes,
                                      View.OnClickListener onClick) {
        TextView b = new TextView(c);
        b.setText(label + (sub == null || sub.isEmpty() ? "" : "\n" + sub));
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, label.length() > 12 ? 15 : 17);
        b.setTypeface(null, android.graphics.Typeface.BOLD);
        b.setTextColor(color(c, textColorRes));
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(c, 14), dp(c, 18), dp(c, 14), dp(c, 18));
        b.setLineSpacing(dp(c, 4), 1f);
        b.setBackground(round(c, color(c, fillRes), 12, fillRes, 0));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.bottomMargin = dp(c, 10);
        b.setLayoutParams(p);
        b.setOnClickListener(onClick);
        return b;
    }

    /** 大号单选项：点一下即选中，选中态有蓝底，用于「一个问题、几个答案」。 */
    public static TextView optionButton(Context c, String label, String sub,
                                        boolean selected, View.OnClickListener onClick) {
        TextView b = new TextView(c);
        b.setText(label + (sub == null || sub.isEmpty() ? "" : "\n" + sub));
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        b.setTextColor(color(c, selected ? R.color.brand : R.color.text_main));
        b.setTypeface(null, selected ? android.graphics.Typeface.BOLD
                : android.graphics.Typeface.NORMAL);
        b.setPadding(dp(c, 14), dp(c, 14), dp(c, 14), dp(c, 14));
        b.setBackground(round(c, color(c, selected ? R.color.brand_pale : R.color.surface),
                10, selected ? R.color.brand : R.color.line, selected ? 2 : 1));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.bottomMargin = dp(c, 8);
        b.setLayoutParams(p);
        b.setOnClickListener(onClick);
        return b;
    }

    /**
     * 一步一问向导。每屏只渲染一个步骤：顶部进度、当前问题、可跳过步骤、大号下一步。
     * 业务校验交给 Guard.allowNext(index)，提交交给 onFinish；各页面原有提交逻辑不变。
     */
    public static final class Wizard {
        public interface Body { void render(LinearLayout box, Wizard w); }
        public interface Guard { boolean allowNext(int index); }

        public final Activity activity;
        public final Screen screen;
        public final String[] titles;
        public final Body body;
        public final Guard guard;
        public final Runnable onFinish;
        public int index = 0;
        /** 当前步骤是否显示「跳过这步」；由 body.render 每步自行设置。 */
        public boolean skippable = false;
        /** 「跳过这步」是否只做成一行小字提示（V15.23，老机补录用），默认仍是整块按钮。 */
        public boolean skipAsHint = false;
        /** 当前步骤「下一步」按钮文案，最后一步自动改为「完成」。 */
        public String nextLabel = "下一步";

        public Wizard(Activity a, Screen s, String[] titles, Body body,
                      Guard guard, Runnable onFinish) {
            this.activity = a; this.screen = s; this.titles = titles;
            this.body = body; this.guard = guard; this.onFinish = onFinish;
        }

        public boolean isLast() { return index >= titles.length - 1; }

        public void render() {
            screen.body.removeAllViews();
            screen.headerSub.setText("第 " + (index + 1) + " / " + titles.length + " 步 · "
                    + titles[index] + "（不懂就点「跳过」）");

            LinearLayout bar = new LinearLayout(activity);
            bar.setOrientation(LinearLayout.HORIZONTAL);
            bar.setPadding(0, dp(activity, 2), 0, dp(activity, 10));
            for (int i = 0; i < titles.length; i++) {
                View seg = new View(activity);
                seg.setBackgroundColor(color(activity,
                        i <= index ? R.color.brand : R.color.line));
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                        0, dp(activity, 5), 1);
                p.setMargins(dp(activity, 2), 0, dp(activity, 2), 0);
                seg.setLayoutParams(p);
                bar.addView(seg);
            }
            screen.body.addView(bar);

            LinearLayout card = card(activity);
            TextView q = text(activity, titles[index], 19, R.color.text_main);
            q.setTypeface(null, android.graphics.Typeface.BOLD);
            card.addView(q);
            skippable = false;
            nextLabel = "下一步";
            body.render(card, this);
            screen.body.addView(card);

            if (skippable) {
                if (skipAsHint) {
                    // V15.23：跳过这步不再占一整块大按钮，缩成一行小字提示（仍可点）
                    TextView hint = text(activity, "想不起来可以以后再补 · 点这里跳过这步",
                            12, R.color.text_sub);
                    hint.setGravity(android.view.Gravity.CENTER);
                    hint.setPadding(0, dp(activity, 10), 0, dp(activity, 2));
                    hint.setOnClickListener(v -> { index++; render(); });
                    screen.body.addView(hint);
                } else {
                    screen.body.addView(heroButton(activity, "跳过这步",
                            "想不起来可以以后再补", R.color.warn_pale, R.color.warn,
                            v -> { index++; render(); }));
                }
            }
            screen.body.addView(heroButton(activity,
                    isLast() ? "完成" : (nextLabel.isEmpty() ? "下一步" : nextLabel),
                    isLast() ? "确认无误后提交" : "继续",
                    R.color.brand, R.color.surface, v -> next()));
            if (index > 0) {
                screen.body.addView(button(activity, "上一步",
                        R.color.brand_pale, R.color.brand, v -> { index--; render(); }));
            }
        }

        public void next() {
            if (guard != null && !guard.allowNext(index)) return;
            if (isLast()) { if (onFinish != null) onFinish.run(); }
            else { index++; render(); }
        }

        public void refresh() { render(); }
        public void toast(String s) { Ui.toast(activity, s); }
    }

    /**
     * 内部页面跳转统一走这里。
     *
     * 为什么必须带 CLEAR_TOP：这些页面互相都有入口（扫码调档 ⇄ 扫描记录、设备档案 ⇄
     * 部件版本、工单列表 ⇄ 扫码报修…）。用普通 startActivity，每点一次就往返回栈上叠一层，
     * 用户交替点两下就再也退不出去（表现为"两个页面互相跳，一直循环"）。
     * CLEAR_TOP 会先把目标页上面的页面全关掉，再重建目标页。
     *
     * 为什么不加 SINGLE_TOP：加了会复用旧实例、只回调 onNewIntent，
     * 而这些页面都在 onCreate 里读 extras，复用会显示上一台设备的数据。
     * 只加 CLEAR_TOP，实例被重建，extras 一定是新的。
     */
    public static Intent top(Activity from, Class<?> target) {
        return new Intent(from, target).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
    }

    private Ui() {}
}
