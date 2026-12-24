/* The Activity of a game exported by vitarecomp export-apk (pipeline/apk.py): SDL's own (SDLActivity: the window, input,
 * sound, the libraries SDL3 and main), plus the game's start as `vitarecomp run` gives it -- read from the APK's
 * assets/nativ/launch.txt:
 *   arg <value>          one argument of the game's main (its image, entry, import budget)
 *   env <NAME>=<value>   one setting of its environment
 * "$FILES" in a value is where the game's images are (the app's own files folder: assets/nativ/ copied there once per
 * APK), "$DATA" its data folder (the app's external files folder, Android/data/<package>/files: fs/app0 pushed there,
 * its saves, settings and logs). NATIV_DATA names the data folder for the game (runtime/core/main.c changes into it). */
package org.projectnativ.app;

import android.content.res.AssetManager;
import android.os.Bundle;
import android.system.Os;
import android.util.Log;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;

import org.libsdl.app.SDLActivity;

public class NativActivity extends SDLActivity {
    private static final String TAG = "Nativ";
    private final ArrayList<String> args = new ArrayList<>();

    @Override
    protected void onCreate(Bundle state) {
        try { android.webkit.WebView.setDataDirectorySuffix("game"); } catch (RuntimeException ignored) { }   // (the launcher's process has the plain one)
        try { prepare(); } catch (Exception e) { Log.e(TAG, "the game's start could not be prepared", e); }
        prepareDriver();
        super.onCreate(state);
        try {   // LAN play finds other players by broadcast: the Wi-Fi chip drops those without a multicast lock, and dozes between packets without the other
            android.net.wifi.WifiManager w = (android.net.wifi.WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
            multicast = w.createMulticastLock("smb-lan"); multicast.setReferenceCounted(false);
            lowLatency = w.createWifiLock(android.net.wifi.WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "smb-lan"); lowLatency.setReferenceCounted(false);
        } catch (RuntimeException e) { Log.w(TAG, "no Wi-Fi locks", e); }
        refreshRate();
        new android.os.Handler(getMainLooper()).postDelayed(this::makeMenu, 5000);   // (during the game's opening)
    }

    private android.net.wifi.WifiManager.MulticastLock multicast;
    private android.net.wifi.WifiManager.WifiLock lowLatency;

    private void wifi(boolean on) {
        try {
            if (multicast != null) { if (on) multicast.acquire(); else if (multicast.isHeld()) multicast.release(); }
            if (lowLatency != null) { if (on) lowLatency.acquire(); else if (lowLatency.isHeld()) lowLatency.release(); }
        } catch (RuntimeException e) { Log.w(TAG, "Wi-Fi lock", e); }
    }

    @Override protected void onStart() { super.onStart(); wifi(true); }
    @Override protected void onStop() {
        super.onStop(); wifi(false);
        // the save and the achievements to Station-Z's cloud as the game leaves the screen (its library watches the launcher's process only)
        new Thread(() -> br.com.stationz.cloud.StationCloud.sync(getApplicationContext()), "cloud-sync").start();
    }

    /** the game is open (in the background, or behind the launcher) */
    static boolean running(android.content.Context c) {
        android.app.ActivityManager m = (android.app.ActivityManager) c.getSystemService(ACTIVITY_SERVICE);
        java.util.List<android.app.ActivityManager.RunningAppProcessInfo> l = m.getRunningAppProcesses();
        if (l != null) for (android.app.ActivityManager.RunningAppProcessInfo p : l) if (p.processName.equals(c.getPackageName() + ":game")) return true;
        return false;
    }

    /* 120 fps (frame_gen, runtime/gfx/framegen.c): the screen at twice the game's 60, where it can; else its own choice */
    private void refreshRate() {
        File ext = getExternalFilesDir(null); String on = GamePage.settings(ext != null ? ext : getFilesDir()).get("frame_gen");
        android.view.Display d = getWindowManager().getDefaultDisplay(); android.view.Display.Mode now = d.getMode(), best = null;
        if ("1".equals(on)) for (android.view.Display.Mode m : d.getSupportedModes())
            if (m.getPhysicalWidth() == now.getPhysicalWidth() && m.getPhysicalHeight() == now.getPhysicalHeight() && m.getRefreshRate() >= 110
                    && (best == null || Math.abs(m.getRefreshRate() - 120) < Math.abs(best.getRefreshRate() - 120))) best = m;
        android.view.WindowManager.LayoutParams p = getWindow().getAttributes();
        p.preferredDisplayModeId = best == null ? 0 : best.getModeId(); getWindow().setAttributes(p);
    }

    // ---- an achievement just unlocked (port.c, any thread)
    private AchToastView toast;
    public void onAchievement(String title, String text, String icon, boolean all) {
        final android.graphics.Bitmap b = android.graphics.BitmapFactory.decodeFile(icon);
        final int lang = java.util.Arrays.asList("pt", "en", "es").indexOf(java.util.Locale.getDefault().getLanguage());
        runOnUiThread(() -> {
            if (isFinishing()) return;
            if (toast == null) { toast = new AchToastView(this); mLayout.addView(toast, new android.view.ViewGroup.LayoutParams(-1, -1)); }
            toast.push(title, text, b, all, lang < 0 ? 1 : lang);
        });
    }

    // ---- the port's menu over the game (packs/<title>/port.c: port_menu_open, called from the game's window thread)
    static native void nativeMenuClosed();
    static native void nativePortQuit();
    static native void nativeSet(String key, String value);
    private android.app.Dialog menu;
    private GamePage page;

    public void openMenu() { runOnUiThread(this::showMenu); }

    /* the menu's page, made ahead (a WebView takes seconds to start on a slow phone) and kept asleep while the game runs */
    private void makeMenu() {
        if (page != null || isFinishing()) return;
        File ext = getExternalFilesDir(null), data = ext != null ? ext : getFilesDir();
        page = new GamePage(this, data, true, new GamePage.Host() {
            @Override public void ask(String what, String arg) {
                if (what.equals("close")) closeMenu();
                else if (what.equals("toLauncher")) { closeMenu(); finish(); nativePortQuit(); }
            }
            @Override public void state(org.json.JSONObject into) { }
            @Override public boolean set(String k, String v) { nativeSet(k, v); if (k.equals("frame_gen")) runOnUiThread(() -> { GamePage.keep(data, k, v); refreshRate(); }); return true; }
        });
        menu = new android.app.Dialog(this, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen) {
            @Override public boolean dispatchKeyEvent(android.view.KeyEvent e) { return page != null && page.key(e, null) || super.dispatchKeyEvent(e); }
            @Override public boolean dispatchGenericMotionEvent(android.view.MotionEvent e) { return page != null && page.motion(e) || super.dispatchGenericMotionEvent(e); }
        };
        android.view.Window w = menu.getWindow();
        w.getDecorView().setSystemUiVisibility(getWindow().getDecorView().getSystemUiVisibility() | android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | android.view.View.SYSTEM_UI_FLAG_FULLSCREEN | android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        android.view.WindowManager.LayoutParams p = w.getAttributes();
        p.layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES; w.setAttributes(p);
        if (android.os.Build.VERSION.SDK_INT >= 30) w.setDecorFitsSystemWindows(false);
        w.setLayout(-1, -1);
        menu.setCancelable(false); menu.setContentView(page);
        page.postDelayed(() -> { if (page != null && !menuOpen) page.onPause(); }, 4000);
    }

    private boolean menuOpen;
    private void showMenu() {
        if (menuOpen || isFinishing()) return;
        makeMenu(); menuOpen = true;
        page.onResume(); page.evaluateJavascript("window.opened&&opened()", null);
        menu.show();
    }

    private void closeMenu() {
        if (!menuOpen) return;
        menuOpen = false; menu.dismiss(); page.onPause();
        nativeMenuClosed();
    }

    /* this install's own network address for the game (two phones with the same one would be one player) */
    private static String mac(android.content.Context c) {
        String id = android.provider.Settings.Secure.getString(c.getContentResolver(), android.provider.Settings.Secure.ANDROID_ID);
        long h = 1469598103934665603L;
        for (char ch : String.valueOf(id).toCharArray()) h = (h ^ ch) * 1099511628211L;
        return String.format("02:%02x:%02x:%02x:%02x:%02x", h & 255, h >> 8 & 255, h >> 16 & 255, h >> 24 & 255, h >> 32 & 255);
    }

    // Landscape only, either way up: SDL lets a resizable window turn to portrait too, over the manifest's own setting.
    @Override
    public void setOrientationBis(int w, int h, boolean resizable, String hint) {
        setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
    }

    private void prepareDriver() {
        String id = getIntent().getStringExtra(DriverStore.EXTRA_DRIVER);
        if (id == null) {
            Log.i(TAG, "Using the system Vulkan driver");
            return;
        }
        DriverStore.Driver driver = new DriverStore(this).find(id);
        try {
            if (driver != null) {
                String hooks = getApplicationInfo().nativeLibraryDir + File.separator;
                System.loadLibrary("nativ_vulkan");
                if (DriverStore.activate(hooks, driver.directory.getAbsolutePath() + File.separator,
                                         driver.library, driver.family)) {
                    Os.setenv("SDL_VULKAN_LIBRARY", hooks + DriverStore.LOADER, true);
                    Os.setenv("NATIV_CUSTOM_VULKAN", "1", true);
                    return;
                }
            }
        } catch (Exception | LinkageError e) {
            Log.w(TAG, "Could not start the selected Vulkan driver", e);
        }
        Log.w(TAG, "Custom Vulkan driver unavailable. Using the system Vulkan driver.");
        Toast.makeText(this, "Custom GPU driver unavailable. Using the system driver.", Toast.LENGTH_LONG).show();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        // Vulkan loader and driver globals are scoped to :game. Restart that process for the next Play.
        if (page != null) { menu.dismiss(); page.destroy(); page = null; }
        if (isFinishing()) android.os.Process.killProcess(android.os.Process.myPid());
    }

    @Override
    protected String[] getArguments() { return args.toArray(new String[0]); }

    private static String read(InputStream in) throws Exception {
        StringBuilder s = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            for (String l; (l = r.readLine()) != null; ) s.append(l).append('\n');
        }
        return s.toString();
    }

    private void prepare() throws Exception {
        AssetManager am = getAssets();
        File files = new File(getFilesDir(), "nativ");
        File ext = getExternalFilesDir(null);
        File data = ext != null ? ext : getFilesDir();
        new File(data, "fs").mkdirs();
        // the images once per APK: assets/nativ/stamp.txt names its build
        String stamp = read(am.open("nativ/stamp.txt"));
        File have = new File(files, "stamp.txt");
        if (!have.isFile() || !read(new java.io.FileInputStream(have)).equals(stamp)) {
            files.mkdirs();
            byte[] buf = new byte[1 << 20];
            for (String n : am.list("nativ")) {
                if (n.equals("stamp.txt")) continue;
                try (InputStream in = am.open("nativ/" + n); OutputStream out = new FileOutputStream(new File(files, n + ".part"))) {
                    for (int k; (k = in.read(buf)) > 0; ) out.write(buf, 0, k);
                }
                if (!new File(files, n + ".part").renameTo(new File(files, n))) throw new Exception("can't place " + n);
            }
            try (OutputStream out = new FileOutputStream(have)) { out.write(stamp.getBytes(StandardCharsets.UTF_8)); }
            Log.i(TAG, "the game's images copied to " + files);
        }
        Os.setenv("NATIV_DATA", data.getAbsolutePath(), true);
        Os.setenv("RECOMP_NET_MAC", mac(this), true);
        // a Station-Z online room: its members' addresses, where the game's LAN search goes too (the launcher asked for them)
        String peers = getIntent().getStringExtra(LauncherActivity.EXTRA_PEERS), own = getIntent().getStringExtra(LauncherActivity.EXTRA_IP);
        if (own != null) { Os.setenv("RECOMP_NET_ADDR", own, true); if (peers != null) Os.setenv("RECOMP_NET_PEERS", peers, true); }
        for (String l : read(am.open("nativ/launch.txt")).split("\n")) {
            String v = l.length() > 4 ? l.substring(4).replace("$FILES", files.getAbsolutePath()).replace("$DATA", data.getAbsolutePath()) : "";
            if (l.startsWith("arg ")) args.add(v);
            else if (l.startsWith("env ") && v.indexOf('=') > 0) Os.setenv(v.substring(0, v.indexOf('=')), v.substring(v.indexOf('=') + 1), true);
        }
        // env.txt in the data folder (NAME=VALUE lines, over the APK's own): a setting tried on the device without a new APK
        File extra = new File(data, "env.txt");
        if (extra.isFile()) for (String l : read(new java.io.FileInputStream(extra)).split("\n"))
            if (l.startsWith("RECOMP_") && l.indexOf('=') > 0) { Os.setenv(l.substring(0, l.indexOf('=')), l.substring(l.indexOf('=') + 1).trim(), true); Log.i(TAG, "env.txt: " + l); }
        Log.i(TAG, "data folder " + data + ", " + args.size() + " arguments");
    }
}
