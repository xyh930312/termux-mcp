package com.termux.app.mcp.tools.ble.bridge;

import java.util.Set;
import com.termux.app.mcp.tools.ble.BleManager;
import android.bluetooth.BluetoothDevice;

/** 页面快照所需的 JSON 片段与转义辅助。 */
final class BleJson {
    private BleJson() {}

    static String pairedJson(BleManager mgr) {
        mgr.ensure(null);
        StringBuilder sb = new StringBuilder();
        if (mgr.adapter== null) return "";
        try {
            Set<BluetoothDevice> set = mgr.adapter.getBondedDevices();
            if (set == null) return "";
            boolean first = true;
            for (BluetoothDevice d : set) {
                if (!first) sb.append(',');
                first = false;
                String nm = "";
                try {
                    nm = d.getName() == null ? "" : d.getName();
                } catch (Throwable ignored) {
                }
                String cls = "";
                try {
                    cls = mgr.classText(d);
                } catch (Throwable ignored) {
                }
                sb.append("{\"addr\":\"").append(esc(d.getAddress()))
                    .append("\",\"name\":\"").append(esc(nm))
                    .append("\",\"bond\":").append(d.getBondState())
                    .append(",\"class\":\"").append(esc(cls)).append("\"}");
            }
        } catch (Throwable ignored) {
        }
        return sb.toString();
    }


    static String notifyJson(BleManager mgr) {
        StringBuilder sb = new StringBuilder();
        synchronized (mgr.LOCK) {
            int skip = Math.max(0, mgr.NOTIFY_LOG.size() - 30);
            int i = 0;
            boolean first = true;
            for (String s : mgr.NOTIFY_LOG) {
                if (i++ < skip) continue;
                if (!first) sb.append(',');
                first = false;
                sb.append('"').append(esc(s)).append('"');
            }
        }
        return sb.toString();
    }


    static String classicSummary(BleManager mgr) {
        synchronized (mgr.LOCK) {
            if (mgr.CLASSIC.isEmpty()) return "";
            StringBuilder sb = new StringBuilder();
            for (String v : mgr.CLASSIC.values()) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(v);
            }
            return sb.toString();
        }
    }

    /** 页面通用命令口：{"op":"...","args":{...}}，直接映射到同一批原生能力。 */

    static String esc(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"")
            .replace("\n", "\\n").replace("\r", "").replace("\t", " ");
    }
}
