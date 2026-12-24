/* The port's page (assets/launcher/index.html, the model of the PC too) in a WebView: the launcher's screens and, with #ingame,
 * the menu over the game. The page and its pieces come from the APK, the achievements' pictures from export/icones/; nothing
 * is fetched from the network (every other address is refused). The page asks through window.Port; the app answers with
 * tell() (onPort in the page). Settings are the runtime's own (settings.ini in the data folder). */
package org.projectnativ.app;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.net.Uri;
import android.util.Log;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

@SuppressLint({"SetJavaScriptEnabled", "ViewConstructor"})
final class GamePage extends WebView {
    private static final String TAG = "SuperMeatBoy", HOST = "smb.port";

    /** what the page asks of the screen that holds it; called on the UI thread */
    interface Host {
        void ask(String what, String arg);
        /** more of the state for the page, off the UI thread */
        void state(JSONObject into) throws Exception;
        /** a setting changed; true: the holder keeps it itself */
        boolean set(String key, String value);
    }

    private final Activity activity;
    private final Host host;
    private final File data;

    GamePage(Activity a, File data, boolean inGame, Host host) {
        super(a);
        activity = a; this.host = host; this.data = data;
        setBackgroundColor(inGame ? Color.TRANSPARENT : Color.rgb(20, 8, 6));
        setOverScrollMode(OVER_SCROLL_NEVER); setVerticalScrollBarEnabled(false); setHorizontalScrollBarEnabled(false);
        WebSettings s = getSettings();
        s.setJavaScriptEnabled(true); s.setMediaPlaybackRequiresUserGesture(false); s.setTextZoom(100);
        s.setAllowFileAccess(false); s.setAllowContentAccess(false); s.setSupportZoom(false);
        addJavascriptInterface(new Port(), "Port");
        setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) { return serve(r); }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) { return !HOST.equals(r.getUrl().getHost()); }
        });
        loadUrl("https://" + HOST + "/index.html" + (inGame ? "#ingame" : ""));
    }

    private static String type(String p) {
        String e = p.substring(p.lastIndexOf('.') + 1);
        switch (e) {
            case "html": return "text/html"; case "png": return "image/png"; case "jpg": return "image/jpeg";
            case "mp4": return "video/mp4"; case "ogg": return "audio/ogg"; case "ttf": return "font/ttf"; default: return "application/octet-stream";
        }
    }

    private WebResourceResponse serve(WebResourceRequest r) {
        Uri u = r.getUrl();
        String p = u.getPath() == null ? "" : u.getPath().replaceFirst("^/+", "");
        try {
            if (!HOST.equals(u.getHost()) || p.contains("..")) throw new IOException("not ours");
            InputStream in = p.startsWith("icones/") ? new FileInputStream(new File(data, "export/" + p)) : activity.getAssets().open("launcher/" + p);
            Map<String, String> h = new HashMap<>();
            h.put("Accept-Ranges", "bytes");
            String range = r.getRequestHeaders().get("Range"); if (range == null) range = r.getRequestHeaders().get("range");
            if (range != null && range.startsWith("bytes=")) {   // (a <video> asks for its file in pieces)
                long size = in.available(), from = Long.parseLong(range.substring(6, range.indexOf('-'))), left = from;
                String to = range.substring(range.indexOf('-') + 1);
                long last = to.isEmpty() ? size - 1 : Math.min(size - 1, Long.parseLong(to));
                while (left > 0) { long k = in.skip(left); if (k <= 0) break; left -= k; }
                h.put("Content-Range", "bytes " + from + "-" + last + "/" + size); h.put("Content-Length", Long.toString(last - from + 1));
                return new WebResourceResponse(type(p), null, 206, "Partial Content", h, in);
            }
            return new WebResourceResponse(type(p), p.endsWith("html") ? "utf-8" : null, 200, "OK", h, in);
        } catch (IOException | RuntimeException e) {
            return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", Collections.emptyMap(), new ByteArrayInputStream(new byte[0]));
        }
    }

    /** news for the page: {"progress": 120}, {"hasGame": true} … */
    void tell(JSONObject o) { post(() -> evaluateJavascript("window.onPort&&onPort(" + o + ")", null)); }

    /** a pad's or keyboard's key as a move in the page; false: not one of ours */
    boolean key(KeyEvent e, Runnable unhandledBack) {
        String d;
        switch (e.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_UP: d = "up"; break;
            case KeyEvent.KEYCODE_DPAD_DOWN: d = "down"; break;
            case KeyEvent.KEYCODE_DPAD_LEFT: d = "left"; break;
            case KeyEvent.KEYCODE_DPAD_RIGHT: d = "right"; break;
            case KeyEvent.KEYCODE_BUTTON_A: case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_BUTTON_START: d = "ok"; break;
            case KeyEvent.KEYCODE_BUTTON_B: case KeyEvent.KEYCODE_BACK: case KeyEvent.KEYCODE_ESCAPE: d = "back"; break;
            case KeyEvent.KEYCODE_BUTTON_L1: d = "l1"; break;
            case KeyEvent.KEYCODE_BUTTON_R1: d = "r1"; break;
            default: return false;
        }
        if (e.getAction() == KeyEvent.ACTION_DOWN && (e.getRepeatCount() == 0 || d.equals("up") || d.equals("down") || d.equals("left") || d.equals("right"))) nav(d, unhandledBack);
        return true;
    }

    private void nav(String d, Runnable unhandledBack) {
        evaluateJavascript("window.nav&&nav('" + d + "')", v -> { if (d.equals("back") && "0".equals(v) && unhandledBack != null) unhandledBack.run(); });
    }

    private int axis;
    /** a stick or a hat as the same moves, once per push */
    boolean motion(MotionEvent e) {
        if ((e.getSource() & InputDevice.SOURCE_CLASS_JOYSTICK) == 0) return false;
        float x = e.getAxisValue(MotionEvent.AXIS_HAT_X), y = e.getAxisValue(MotionEvent.AXIS_HAT_Y);
        if (Math.abs(x) < .5f && Math.abs(y) < .5f) { x = e.getAxisValue(MotionEvent.AXIS_X); y = e.getAxisValue(MotionEvent.AXIS_Y); }
        int now = Math.abs(x) < .5f && Math.abs(y) < .5f ? 0 : Math.abs(x) > Math.abs(y) ? (x < 0 ? 1 : 2) : (y < 0 ? 3 : 4);
        if (now != axis) { axis = now; if (now != 0) nav(new String[] {"left", "right", "up", "down"}[now - 1], null); }
        return true;
    }

    // ---- settings.ini
    static synchronized LinkedHashMap<String, String> settings(File data) {
        LinkedHashMap<String, String> m = new LinkedHashMap<>();
        try {
            for (String l : new String(Files.readAllBytes(new File(data, "settings.ini").toPath()), StandardCharsets.UTF_8).split("\n")) {
                int i = l.indexOf('='); if (i > 0) m.put(l.substring(0, i).trim(), l.substring(i + 1).trim());
            }
        } catch (IOException ignored) { }   // (none yet)
        return m;
    }

    static synchronized void keep(File data, String key, String value) {
        LinkedHashMap<String, String> m = settings(data); m.put(key, value.replace("\n", " "));
        StringBuilder b = new StringBuilder(); for (Map.Entry<String, String> e : m.entrySet()) b.append(e.getKey()).append('=').append(e.getValue()).append('\n');
        File tmp = new File(data, "settings.ini.tmp");
        try (FileOutputStream o = new FileOutputStream(tmp)) { o.write(b.toString().getBytes(StandardCharsets.UTF_8)); }
        catch (IOException e) { Log.w(TAG, "settings", e); return; }
        if (!tmp.renameTo(new File(data, "settings.ini"))) Log.w(TAG, "settings.ini could not be replaced");
    }

    /** this phone's address on its Wi-Fi (or the hotspot it shares), "" with none */
    static String lanAddress() {
        try {
            for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!n.isUp() || n.isLoopback() || !n.getName().matches("(wlan|ap|swlan|eth).*")) continue;
                for (InterfaceAddress a : n.getInterfaceAddresses()) { InetAddress i = a.getAddress(); if (i instanceof Inet4Address) return i.getHostAddress(); }
            }
        } catch (Exception ignored) { }
        return "";
    }

    static JSONArray trophies(File data) {
        JSONArray out = new JSONArray();
        try {
            JSONArray l = new JSONObject(new String(Files.readAllBytes(new File(data, "export/conquistas.json").toPath()), StandardCharsets.UTF_8)).getJSONArray("conquistas");
            for (int i = 0; i < l.length(); i++) {
                JSONObject c = l.getJSONObject(i); boolean on = !c.isNull("desbloqueada_em"); String w = on ? c.getString("desbloqueada_em") : "";
                out.put(new JSONObject().put("name", c.getString("titulo")).put("text", c.getString("texto")).put("grade", c.optInt("tipo")).put("on", on ? 1 : 0)
                        .put("hidden", c.optBoolean("oculta") ? 1 : 0).put("icon", "icones/" + c.getString("id") + ".png").put("when", w.length() >= 10 ? w.substring(8, 10) + "/" + w.substring(5, 7) + "/" + w.substring(0, 4) : ""));
            }
        } catch (Exception ignored) { }   // (the game never opened yet)
        return out;
    }

    /** what the page calls */
    private final class Port {
        @JavascriptInterface public String state() {
            JSONObject o = new JSONObject();
            try {
                float hz = 60; for (android.view.Display.Mode m : ((android.hardware.display.DisplayManager) activity.getSystemService(Context.DISPLAY_SERVICE)).getDisplay(0).getSupportedModes()) hz = Math.max(hz, m.getRefreshRate());
                String[] save = new File(data, "fs/savedata0").list();
                o.put("hasGame", true).put("progress", 0).put("hz", Math.round(hz)).put("wifi", lanAddress()).put("cloud", "").put("played", save != null && save.length > 0)
                        .put("drivers", new JSONArray()).put("driver", "").put("settings", new JSONObject(settings(data))).put("trophies", trophies(data));
                host.state(o);
            } catch (Exception e) { Log.w(TAG, "state", e); }
            return o.toString();
        }
        @JavascriptInterface public void set(String k, String v) { if (k.matches("[a-z0-9_]+") && !host.set(k, v)) keep(data, k, v); }
        private void ask(String what, String arg) { activity.runOnUiThread(() -> host.ask(what, arg)); }
        @JavascriptInterface public void play() { ask("play", null); }
        @JavascriptInterface public void quit() { ask("quit", null); }
        @JavascriptInterface public void pickGame() { ask("pickGame", null); }
        @JavascriptInterface public void pickDriver() { ask("pickDriver", null); }
        @JavascriptInterface public void setDriver(String id) { ask("setDriver", id); }
        @JavascriptInterface public void cloud() { ask("cloud", null); }
        @JavascriptInterface public void logs() { ask("logs", null); }
        @JavascriptInterface public void link() { ask("link", null); }
        @JavascriptInterface public void close() { ask("close", null); }
        @JavascriptInterface public void toLauncher() { ask("toLauncher", null); }
    }
}
