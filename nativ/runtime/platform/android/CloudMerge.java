/* After the cloud's save took the phone's place (Station-Z's gate): the achievements of the save that was here are added back,
 * from the backup the library makes first. trophy/<set>.dat: "NTR1", 128 flag bits, 128 times (RTC ticks, little endian);
 * the union keeps the earlier time of each. Restoring an older save never takes an achievement away. */
package org.projectnativ.app;

import android.content.Context;
import android.util.Log;

import br.com.stationz.cloud.StationCloud;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.Collections;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

final class CloudMerge {
    private static final int SIZE = 4 + 16 + 8 * 128;
    private CloudMerge() { }

    static byte[] union(byte[] a, byte[] b) {
        if (a == null || a.length < SIZE) return b;
        if (b == null || b.length < SIZE || b[0] != 'N' || b[3] != '1') return a;
        ByteBuffer x = ByteBuffer.wrap(a.clone()).order(ByteOrder.LITTLE_ENDIAN), y = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < 128; i++) {
            int w = 4 + 4 * (i / 32), bit = 1 << (i % 32), t = 20 + 8 * i;
            if ((y.getInt(w) & bit) == 0) continue;
            boolean had = (x.getInt(w) & bit) != 0;
            if (!had || y.getLong(t) != 0 && y.getLong(t) < x.getLong(t)) x.putLong(t, y.getLong(t));
            x.putInt(w, x.getInt(w) | bit);
        }
        return x.array();
    }

    static void afterRestore(Context c, File fs) {
        try {
            File zip = StationCloud.lastBackup(c);
            if (zip == null || !zip.isFile()) return;
            try (ZipFile z = new ZipFile(zip)) {
                for (ZipEntry e : Collections.list(z.entries())) {
                    String n = e.getName().substring(e.getName().lastIndexOf('/') + 1);
                    if (!e.getName().startsWith("save/trophy/") || !n.matches("[A-Z0-9_]+\\.dat")) continue;
                    ByteArrayOutputStream b = new ByteArrayOutputStream(); byte[] buf = new byte[4096];
                    try (InputStream in = z.getInputStream(e)) { for (int k; (k = in.read(buf)) > 0; ) b.write(buf, 0, k); }
                    File f = new File(fs, "trophy/" + n), tmp = new File(f.getPath() + ".tmp");
                    //noinspection ResultOfMethodCallIgnored
                    f.getParentFile().mkdirs();
                    Files.write(tmp.toPath(), union(f.isFile() ? Files.readAllBytes(f.toPath()) : null, b.toByteArray()));
                    if (!tmp.renameTo(f)) Log.w("SuperMeatBoy", "could not replace " + f);
                }
            }
        } catch (Exception e) { Log.w("SuperMeatBoy", "achievements after the restore", e); }
    }
}
