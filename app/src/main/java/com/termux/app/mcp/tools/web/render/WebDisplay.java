package com.termux.app.mcp.tools.web.render;
import com.termux.app.mcp.tools.web.WebOverlayManager;
import android.content.Context;

/** 窗口外观与页面操作门面：窗口控制与页面动作分别委托子模块。 */
public final class WebDisplay {
    private final WebOverlayManager owner;
    private final WebWindowActions window;
    private final WebPageActions page;
    public WebDisplay(WebOverlayManager owner) {
        this.owner = owner;
        this.window = new WebWindowActions(owner);
        this.page = new WebPageActions(owner);
    }

    public String minimize() { return window.minimize(); }
    public String restore() { return window.restore(); }
    public void restoreOnUi() { window.restoreOnUi(); }
    public String blur() { return window.blur(); }
    public String focus() { return window.focus(); }
    public String resizeTest(String id, int dx) { return window.resizeTest(id, dx); }
    public String hide() { return window.hide(); }
    public String setSize(int wDp, int hDp) { return window.setSize(wDp, hDp); }
    public String blePage(Context c, int wDp, int hDp) { return page.blePage(c, wDp, hDp); }
    public String setUa(String spec) { return page.setUa(spec); }
    public String nav(String url) { return page.nav(url); }
    public String js(String code) { return page.js(code); }
    public String shot(String format, int quality) { return page.shot(format, quality); }
    public String click(String selector) { return page.click(selector); }
    public String type(String selector, String text, boolean submit) { return page.type(selector, text, submit); }
    public String read(String selector, String attr, int max) { return page.read(selector, attr, max); }
    public String setDark(boolean on) { return page.setDark(on); }
    public String setOpacity(float alpha) { return page.setOpacity(alpha); }
}
