package com.termux.app.mcp.ui.settings;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/**
 * 日志列表适配器。以"视觉分组"为复用单位：
 * <ul>
 *   <li>{@link Item#GROUP}——一个分钟分组（分组头 + 卡片 + 行 + 分隔线），整体作为一个 View；</li>
 *   <li>{@link Item#SCENE}——崩溃现场卡片；</li>
 *   <li>{@link Item#TAIL}——"只显示最近 N 条"提示；</li>
 *   <li>{@link Item#EMPTY}——空态卡。</li>
 * </ul>
 * 视图由 Activity 既有方法构建，经 {@link Host} 回调取回，展开/详情/折叠语义完全沿用原逻辑。
 */
final class LogAdapter extends RecyclerView.Adapter<LogAdapter.VH> {

    interface Host {
        View makeView(Item item, int position);
    }

    static final int GROUP = 0;
    static final int SCENE = 1;
    static final int TAIL = 2;
    static final int EMPTY = 3;

    static final class Item {
        final int type;
        /** 分组：每行一个 String[]；场景：第一个元素是下标；尾/空：文本槽位。 */
        final List<String[]> rows;
        String key;
        Item(int type, List<String[]> rows) {
            this.type = type;
            this.rows = rows;
        }
        static Item group(List<String[]> rows) { return new Item(GROUP, rows); }
        static Item scene(String idx) {
            List<String[]> r = new ArrayList<String[]>();
            r.add(new String[]{idx});
            return new Item(SCENE, r);
        }
        static Item tail(String text) {
            List<String[]> r = new ArrayList<String[]>();
            r.add(new String[]{text});
            return new Item(TAIL, r);
        }
        static Item empty(String title, String sub) {
            List<String[]> r = new ArrayList<String[]>();
            r.add(new String[]{title, sub == null ? "" : sub});
            return new Item(EMPTY, r);
        }
    }

    private String signature = null;
    private final List<Item> items = new ArrayList<Item>();
    private final Host host;

    LogAdapter(Host host) {
        this.host = host;
    }

    /** 内容签名相同则跳过刷新（配合 ticker 降频，无变化时零重绘）。 */
    void setItems(List<Item> next, String sig) {
        if (sig.equals(signature)) return;
        signature = sig;
        items.clear();
        items.addAll(next);
        notifyDataSetChanged();
    }

    @Override public int getItemViewType(int position) {
        return items.get(position).type;
    }

    @Override public VH onCreateViewHolder(ViewGroup parent, int viewType) {
        FrameLayout frame = new FrameLayout(parent.getContext());
        frame.setLayoutParams(new RecyclerView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return new VH(frame);
    }

    @Override public void onBindViewHolder(VH holder, int position) {
        Item it = items.get(position);
        FrameLayout frame = (FrameLayout) holder.itemView;
        String key = itemKey(it, position);
        if (!key.equals(holder.boundKey)) {
            frame.removeAllViews();
            View v = host.makeView(it, position);
            if (v != null) {
                frame.addView(v, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            holder.boundKey = key;
        }
    }

    private static String itemKey(Item it, int position) {
        if (it.key == null) {
            StringBuilder sb = new StringBuilder().append(it.type).append('#').append(position);
            for (String[] r : it.rows) {
                sb.append('|');
                for (String s : r) sb.append(s).append('\u0002');
            }
            it.key = sb.toString();
        }
        return it.key;
    }

    @Override public int getItemCount() {
        return items.size();
    }

    static final class VH extends RecyclerView.ViewHolder {
        String boundKey;
        VH(View v) {
            super(v);
        }
    }

    /**
     * 全展开布局：measure 所有 item，高度=内容总高，嵌在外层 ScrollView 里由它统一滚动，
     * 避免嵌套滚动冲突。ViewHolder 仍在 bind 时复用容器视图。
     */
    static final class ExpandLayoutManager extends LinearLayoutManager {
        ExpandLayoutManager(Context c) {
            super(c, VERTICAL, false);
        }

        @Override public void onMeasure(RecyclerView.Recycler recycler, RecyclerView.State state,
                                        int widthSpec, int heightSpec) {
            int width = View.MeasureSpec.getSize(widthSpec);
            int height = 0;
            int count = getItemCount();
            for (int i = 0; i < count; i++) {
                try {
                    View v = recycler.getViewForPosition(i);
                    measureChildWithMargins(v, 0, 0);
                    height += getDecoratedMeasuredHeight(v);
                } catch (Throwable ignored) {
                }
            }
            setMeasuredDimension(width, Math.max(0, height));
        }
    }
}
