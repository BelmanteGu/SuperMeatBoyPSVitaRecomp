/* The port's first screen: the page (GamePage, launcher/index.html) in the game's own look. It puts the player's files (app0) in
 * the data folder (Android/data/<package>/files/fs/app0) from the data file they pick, keeps the port's options, and opens
 * the game (NativActivity, its own process) after Station-Z's cloud had its say about the save. assets/nativ/data.txt:
 *   mode inside   the APK carries the files (assets/nativ-data/app0.zip): unpacked on the first start
 *   mode apart    a data file beside it (<name>-data.zip): picked, or opened with this app
 *   mode own      the player's own copy, as they have it: a .7z, .vpk or .zip (GameFiles); a data file does too
 *   id <hex>      which files: the data file names its id in its first entry; fs/app0.id records the one unpacked */
package org.projectnativ.app;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.StatFs;
import android.provider.OpenableColumns;
import android.util.Log;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;

import br.com.stationz.cloud.StationCloud;
import br.com.stationz.cloud.StationCloudGate;
import br.com.stationz.cloud.StationOnline;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public class LauncherActivity extends Activity implements GamePage.Host {
    private static final String TAG = "SuperMeatBoy";
    static final String EXTRA_PEERS = "room_peers", EXTRA_IP = "room_ip";
    private static final int PICK = 1, PICK_DRIVER = 2, SAVE_LOGS = 3, CLOUD = 4;
    private final HashMap<String, String> info = new HashMap<>();
    private GamePage page;
    private DriverStore drivers;
    private File fs;
    private volatile boolean busy;
    private volatile String error;
    private boolean opening, played;

    private static String say(String pt, String en) { return Locale.getDefault().getLanguage().equals("pt") ? pt : en; }

    private static String read(InputStream in) throws Exception {
        StringBuilder s = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            for (String l; (l = r.readLine()) != null; ) s.append(l).append('\n');
        }
        return s.toString();
    }

    private static void parse(String s, HashMap<String, String> into) {
        for (String l : s.split("\n")) { int i = l.indexOf(' '); if (i > 0) into.put(l.substring(0, i), l.substring(i + 1).trim()); }
    }

    private static long parseLong(String s) { try { return Long.parseLong(s); } catch (Exception e) { return 0; } }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        File ext = getExternalFilesDir(null), data = ext != null ? ext : getFilesDir();
        fs = new File(data, "fs");
        drivers = new DriverStore(this);
        try { parse(read(getAssets().open("nativ/data.txt")), info); } catch (Exception e) { Log.e(TAG, "no data.txt", e); }
        WindowManager.LayoutParams p = getWindow().getAttributes();
        p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES; getWindow().setAttributes(p);
        if (android.os.Build.VERSION.SDK_INT >= 30) getWindow().setDecorFitsSystemWindows(false);   // (the picture reaches under the camera hole too)
        page = new GamePage(this, data, false, this);
        setContentView(page);
        if (!installed() && "inside".equals(info.get("mode"))) unpack(null, parseLong(info.get("bytes")));
        else opened(getIntent());
    }

    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); opened(i); }

    /* the data file, opened with this app from a file manager */
    private void opened(Intent i) {
        if (i != null && Intent.ACTION_VIEW.equals(i.getAction()) && i.getData() != null && !busy && !installed()) fromUri(i.getData());
    }

    @SuppressWarnings("deprecation")
    private void hideBars() {
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) { c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE); c.hide(WindowInsets.Type.systemBars()); }
        } else getWindow().getDecorView().setSystemUiVisibility(android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | android.view.View.SYSTEM_UI_FLAG_FULLSCREEN
                | android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    @Override public void onWindowFocusChanged(boolean on) { super.onWindowFocusChanged(on); if (on) hideBars(); }

    @Override
    protected void onResume() {
        super.onResume();
        page.onResume();
        if (!opening) refresh();
        if (played) {   // back from the game: its save and achievements to the cloud (the game's own process did it as it left; a quit cuts that short)
            played = false;
            new Thread(() -> StationCloud.sync(getApplicationContext()), "cloud-sync").start();
        }
    }

    @Override protected void onPause() { super.onPause(); page.onPause(); }

    @Override protected void onDestroy() { page.destroy(); super.onDestroy(); }

    @Override public boolean dispatchKeyEvent(KeyEvent e) { return page.key(e, () -> moveTaskToBack(true)) || super.dispatchKeyEvent(e); }
    @Override public boolean dispatchGenericMotionEvent(MotionEvent e) { return page.motion(e) || super.dispatchGenericMotionEvent(e); }

    // ---- the page
    private void push(String k, Object v) { try { page.tell(new JSONObject().put(k, v)); } catch (Exception ignored) { } }

    private void refresh() {
        new Thread(() -> {
            JSONObject o = new JSONObject();
            try {
                File data = fs.getParentFile(); String[] save = new File(fs, "savedata0").list();
                o.put("settings", new JSONObject(GamePage.settings(data))).put("trophies", GamePage.trophies(data)).put("wifi", GamePage.lanAddress()).put("played", save != null && save.length > 0);
                state(o);
                int m = StationCloud.footerMode(getApplicationContext());
                o.put("cloud", m == StationCloud.FOOTER_CLOUD ? "ok" : m == StationCloud.FOOTER_PHONE ? "phone" : stationz() != null ? "phone" : "none");
            } catch (Exception e) { Log.w(TAG, "refresh", e); }
            page.tell(o);
        }, "refresh").start();
    }

    @Override
    public void state(JSONObject o) throws Exception {
        JSONArray l = new JSONArray();
        for (DriverStore.Driver d : drivers.list()) l.put(new JSONObject().put("id", d.id).put("label", d.label));
        DriverStore.Driver on = drivers.selected();
        o.put("hasGame", installed()).put("busy", busy).put("error", error == null ? "" : error).put("drivers", l).put("driver", on == null ? "" : on.id);
    }

    @Override public boolean set(String k, String v) { return false; }

    private Intent stationz() {
        for (String p : new String[] {"com.stationz", "com.stationz.testeoff"}) { Intent i = getPackageManager().getLaunchIntentForPackage(p); if (i != null) return i; }
        return null;
    }

    @Override
    public void ask(String what, String arg) {
        switch (what) {
            case "play": play(); break;
            case "quit": finishAndRemoveTask(); break;
            case "pickGame": choose(PICK); break;
            case "pickDriver": choose(PICK_DRIVER); break;
            case "setDriver": pickDriver(arg); break;
            case "logs": saveLogs(); break;
            case "link": open(new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/@belmante"))); break;
            case "cloud": { Intent i = stationz(); if (i != null) open(i); else push("note", say("O StationZ não está instalado neste celular.", "StationZ is not installed on this phone.")); break; }
            default: break;
        }
    }

    private void open(Intent i) { try { startActivity(i); } catch (ActivityNotFoundException e) { Log.w(TAG, "nothing opens " + i); } }

    private boolean installed() {
        try {
            File id = new File(fs, "app0.id");
            return id.isFile() && read(new FileInputStream(id)).trim().equals(info.get("id")) && new File(fs, "app0").isDirectory();
        } catch (Exception e) { return false; }
    }

    // ---- the game: Station-Z's cloud first (it answers at once when it isn't installed, and asks when its save differs)
    private void play() {
        if (busy || opening || !installed()) return;
        opening = true;
        if (NativActivity.running(this)) { launch(); return; }   // (left in the background: straight back to it, its save is the one in use)
        try { startActivityForResult(StationCloudGate.intent(this), CLOUD); }
        catch (RuntimeException e) { Log.w(TAG, "cloud gate", e); launch(); }
    }

    /* a Station-Z online room, if the player is in one for this game: asked off the UI thread, then the game */
    private void launch() {
        new Thread(() -> {
            StationOnline.Room r = null;
            try { r = StationOnline.room(getApplicationContext()); } catch (RuntimeException e) { Log.w(TAG, "online room", e); }
            final StationOnline.Room room = r != null && !r.isForOtherGame(getPackageName()) ? r : null;
            runOnUiThread(() -> launch(room));
        }, "room").start();
    }

    private void launch(StationOnline.Room room) {
        Intent game = new Intent(this, NativActivity.class).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        DriverStore.Driver d = drivers.selected();
        if (d != null) game.putExtra(DriverStore.EXTRA_DRIVER, d.id);
        if (room != null) game.putExtra(EXTRA_IP, room.myIp).putExtra(EXTRA_PEERS, room.peersCsv());
        startActivity(game);
        played = true; opening = false;
    }

    private void pickDriver(String id) {
        DriverStore.Driver d = null;
        if (id != null) for (DriverStore.Driver x : drivers.list()) if (x.id.equals(id)) d = x;
        if (!drivers.select(d)) push("note", say("Não deu para guardar a escolha.", "The choice could not be kept."));
    }

    private void importDriver(Uri u) {
        push("note", say("Importando o driver…", "Importing the driver…"));
        new Thread(() -> {
            JSONObject o = new JSONObject();
            try {
                DriverStore.Driver d = drivers.install(u); drivers.select(d);
                state(o); o.put("note", d.label);
            } catch (Exception e) {
                Log.w(TAG, "driver", e);
                try { o.put("note", say("Este arquivo não serve para a GPU deste celular.", "This file does not fit this phone's GPU.")); } catch (Exception ignored) { }
            }
            page.tell(o);
        }, "driver-import").start();
    }

    private void saveLogs() {
        if (!DiagnosticsExport.hasLogs(fs.getParentFile())) { push("note", say("Ainda não há registros: abra o jogo primeiro.", "No logs yet: open the game first.")); return; }
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/zip").putExtra(Intent.EXTRA_TITLE, "smb-registro.zip");
        try { startActivityForResult(i, SAVE_LOGS); } catch (ActivityNotFoundException e) { Log.w(TAG, "no file picker"); }
    }

    private void choose(int request) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        if (request != PICK) i.putExtra(Intent.EXTRA_MIME_TYPES, new String[] {"application/zip", "application/x-zip-compressed", "application/octet-stream"});   // (.vpk and .7z: no one name for their type)
        try { startActivityForResult(i, request); } catch (ActivityNotFoundException e) { Log.w(TAG, "no file picker"); }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == CLOUD) {
            if (data != null && data.getBooleanExtra(StationCloudGate.EXTRA_RESTORED, false)) CloudMerge.afterRestore(this, fs);
            launch(); return;
        }
        Uri u = res == RESULT_OK && data != null ? data.getData() : null;
        if (u == null) return;
        if (req == PICK && !busy) fromUri(u);
        else if (req == PICK_DRIVER) importDriver(u);
        else if (req == SAVE_LOGS) new Thread(() -> {
            String n;
            try { DiagnosticsExport.save(getApplicationContext(), fs.getParentFile(), u, false); n = say("Registro salvo.", "Log saved."); }
            catch (Exception e) { Log.w(TAG, "logs", e); n = say("Não deu para salvar aí. Tente outra pasta.", "It could not be saved there. Try another folder."); }
            push("note", n);
        }, "logs").start();
    }

    private void fromUri(Uri u) {
        long size = 0;
        try (Cursor c = getContentResolver().query(u, new String[] {OpenableColumns.SIZE}, null, null, null)) {
            if (c != null && c.moveToFirst() && !c.isNull(0)) size = c.getLong(0);
        } catch (Exception ignored) { }
        unpack(u, size > 0 ? size : parseLong(info.get("bytes")));
    }

    private int shown = -1;
    private void progress(int p) { if (p != shown) { shown = p; push("progress", p); } }

    private void fail(String why) {
        busy = false; error = why;
        runOnUiThread(() -> getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON));
        try { JSONObject o = new JSONObject(); state(o); page.tell(o); } catch (Exception ignored) { }
    }

    /* the zip (the APK's own when u is null) into fs/: nativ-data.txt first (its id must be this APK's), then app0/... */
    private void unpack(Uri u, long total) {
        busy = true; error = null; push("busy", true); progress(0);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        new Thread(() -> {
            try {
                if (u != null && !dataFile(u)) { ownCopy(u); return; }
                long need = parseLong(info.get("bytes"));
                if (new StatFs(fs.getParentFile().getPath()).getAvailableBytes() < need + (64L << 20)) {
                    fail(say("Falta espaço: os arquivos do jogo pedem ", "Not enough space: the game's files need ") + (need >> 20) + " MB."); return;
                }
                fs.mkdirs();
                File app0 = new File(fs, "app0"), id = new File(fs, "app0.id");
                id.delete(); delete(app0);
                String base = fs.getCanonicalPath() + File.separator;
                long done = 0; byte[] buf = new byte[1 << 20]; boolean checked = false;
                try (InputStream raw = u == null ? getAssets().open("nativ-data/app0.zip") : getContentResolver().openInputStream(u);
                     ZipInputStream z = new ZipInputStream(raw)) {
                    for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                        String n = e.getName();
                        if (!checked) {
                            if (!n.equals("nativ-data.txt")) { fail(say("Este arquivo não serve.", "This file does not fit.")); return; }
                            HashMap<String, String> d = new HashMap<>(); parse(read(new NonClosing(z)), d);
                            if (!String.valueOf(info.get("id")).equals(d.get("id"))) {
                                fail(say("Este arquivo é de outra versão. Escolha ", "This file is from another version. Choose ") + info.get("file") + "."); return;
                            }
                            checked = true; continue;
                        }
                        File f = new File(fs, n);
                        if (!f.getCanonicalPath().startsWith(base) || !n.startsWith("app0/")) { fail(say("O arquivo tem conteúdo inesperado: ", "The file holds something unexpected: ") + n); return; }
                        if (e.isDirectory()) { f.mkdirs(); continue; }
                        f.getParentFile().mkdirs();
                        try (OutputStream out = new FileOutputStream(f)) {
                            for (int k; (k = z.read(buf)) > 0; ) {
                                out.write(buf, 0, k); done += k;
                                final int p = total > 0 ? (int) Math.min(1000, done * 1000 / total) : 0;
                                progress(p);
                            }
                        }
                    }
                }
                if (!checked) { fail(say("O arquivo está vazio.", "The file is empty.")); return; }
                try (OutputStream out = new FileOutputStream(id)) { out.write((info.get("id") + "\n").getBytes(StandardCharsets.UTF_8)); }
                Log.i(TAG, "the game's files unpacked: " + (done >> 20) + " MB into " + fs);
                fail(null);
            } catch (Exception e) {
                Log.e(TAG, "unpacking the game's files", e);
                fail(say("Não deu para preparar os arquivos: ", "The files could not be prepared: ") + e.getMessage());
            }
        }).start();
    }

    /* one of the port's own data files: a zip that starts with nativ-data.txt */
    private boolean dataFile(Uri u) throws Exception {
        try (InputStream in = getContentResolver().openInputStream(u)) {
            byte[] b = new byte[44]; int k = 0; for (int r; k < b.length && (r = in.read(b, k, b.length - k)) > 0; ) k += r;
            return k == b.length && new String(b, 30, 14, StandardCharsets.US_ASCII).equals("nativ-data.txt");
        }
    }

    /* the player's own copy (GameFiles): made whole beside the files in use, which go only when it is right */
    private void ownCopy(Uri u) {
        File in = new File(fs, "import"), made = new File(fs, "app0.new"), app0 = new File(fs, "app0"), id = new File(fs, "app0.id");
        try (android.os.ParcelFileDescriptor p = getContentResolver().openFileDescriptor(u, "r"); FileInputStream f = new FileInputStream(p.getFileDescriptor())) {
            fs.mkdirs(); delete(in); delete(made); long need = parseLong(info.get("bytes")) * 51 / 50 + (64L << 20);
            if (new StatFs(fs.getPath()).getAvailableBytes() < need) {
                fail(say("Falta espaço: libere ", "Not enough space: free ") + (need >> 20) + say(" MB e tente de novo.", " MB and try again.")); return;
            }
            try { f.getChannel().position(0); } catch (java.io.IOException e) { fail(say("Copie o arquivo para a memória do celular e escolha de novo.", "Copy the file to the phone's storage and choose it again.")); return; }
            in.mkdirs(); long t = System.currentTimeMillis();
            new GameFiles(info.get("title"), read(getAssets().open("nativ/files.txt")), this::progress).run(f.getChannel(), p.getFd(), in, made);
            id.delete(); delete(app0); if (!made.renameTo(app0)) throw new java.io.IOException("rename");
            try (OutputStream out = new FileOutputStream(id)) { out.write((info.get("id") + "\n").getBytes(StandardCharsets.UTF_8)); }
            Log.i(TAG, "the player's copy imported in " + (System.currentTimeMillis() - t) / 1000 + " s" + (LzmaFast.ready ? "" : " (no C decoder)"));
            delete(in); fail(null);
        } catch (GameFiles.Wrong e) { Log.w(TAG, "the player's copy: " + e.en); delete(in); delete(made); fail(say(e.pt, e.en)); }
        catch (Exception e) {
            Log.e(TAG, "the player's copy", e); delete(in); delete(made);
            fail(say("Não deu para preparar os arquivos: ", "The files could not be prepared: ") + e.getMessage());
        }
    }

    private static void delete(File f) {
        File[] l = f.listFiles();
        if (l != null) for (File c : l) delete(c);
        f.delete();
    }

    /* the zip's current entry as a stream whose close() leaves the zip open */
    private static final class NonClosing extends java.io.FilterInputStream {
        NonClosing(InputStream in) { super(in); }
        @Override public void close() { }
    }
}
