package com.termux.app.mcp.ui.settings;
import com.termux.app.mcp.infra.ui.BridgeUi;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/** 日志页三张统计卡的更新辅助。 */
final class LogStatsView {
    private final BridgeSettingsActivity owner;
    private LinearLayout[] cards;
    LogStatsView(BridgeSettingsActivity owner) { this.owner = owner; }
    void bind(LinearLayout[] c) { cards = c; }
    boolean bound() { return cards != null; }
    void updateEntries(int total, String sub, String rate, int fails) {
        if (cards == null) return;
        ((TextView) cards[0].getChildAt(1)).setText(String.valueOf(total));
        ((TextView) cards[0].getChildAt(2)).setText(sub);
        ((TextView) cards[1].getChildAt(1)).setText(rate);
        TextView f = (TextView) cards[2].getChildAt(1);
        f.setText(String.valueOf(fails));
        f.setTextColor(fails > 0 ? BridgeUi.RED : BridgeUi.TX);
    }
    void updateScene(int count, int fails) {
        if (cards == null) return;
        ((TextView) cards[0].getChildAt(1)).setText(String.valueOf(count));
        ((TextView) cards[1].getChildAt(1)).setText("—");
        TextView f = (TextView) cards[2].getChildAt(1);
        f.setText(String.valueOf(fails));
        f.setTextColor(fails > 0 ? BridgeUi.RED : BridgeUi.TX);
    }
}
