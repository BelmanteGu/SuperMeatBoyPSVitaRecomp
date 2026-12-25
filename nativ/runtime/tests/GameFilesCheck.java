/* The import of a player's archive, on a PC: GameFilesCheck <archive> <title> <decrypted app0> <empty work folder>
 *   javac -d out runtime/platform/android/{Lzma,LzmaFast,GameFiles}.java runtime/tests/GameFilesCheck.java && java -Xmx192m -cp out org.projectnativ.app.GameFilesCheck ...
 * Every file it makes must be byte for byte the one vitadecrypt made on this computer. */
package org.projectnativ.app;

import java.io.File;
import java.io.FileInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;

final class GameFilesCheck {
    static boolean data(String n) { return !n.startsWith("sce_sys/") && !n.startsWith("sce_module/") && !n.startsWith("eboot.bin") && !n.endsWith(".elf") && !n.equals("game.json"); }
    /* the descriptor's number, for the C decoder (-Djava.library.path=<libgamefiles.so's folder>); -1 without the library */
    static int fd(String name) throws Exception {
        if (!LzmaFast.ready) return -1; Path want = Path.of(name).toRealPath();
        try (var s = Files.list(Path.of("/proc/self/fd"))) { return s.filter(p -> { try { return Files.readSymbolicLink(p).equals(want); } catch (Exception e) { return false; } }).mapToInt(p -> Integer.parseInt(p.getFileName().toString())).findFirst().orElse(-1); }
    }
    public static void main(String[] a) throws Exception {
        Path ref = Path.of(a[2]); File w = new File(a[3]), tmp = new File(w, "import"), app0 = new File(w, "app0"); tmp.mkdirs(); List<String> l;
        try (var s = Files.walk(ref)) { l = s.filter(Files::isRegularFile).map(p -> ref.relativize(p).toString()).sorted().collect(Collectors.toList()); }
        StringBuilder want = new StringBuilder(); for (String n : l) if (data(n)) want.append(Files.size(ref.resolve(n))).append(' ').append(n).append('\n');
        long t = System.nanoTime(); int[] last = {0};
        try (FileInputStream f = new FileInputStream(a[0])) { new GameFiles(a[1], want.toString(), p -> { if (p < last[0]) throw new IllegalStateException("progress goes back"); last[0] = p; }).run(f.getChannel(), fd(a[0]), tmp, app0); }
        catch (GameFiles.Wrong e) { System.out.println("refused: " + e.pt); System.exit(3); }
        t = System.nanoTime() - t; int same = 0, bad = 0;
        for (String n : l) { if (n.endsWith(".elf") || n.equals("game.json")) continue; Path p = app0.toPath().resolve(n); if (Files.isRegularFile(p) && Files.mismatch(p, ref.resolve(n)) < 0) same++; else { bad++; System.out.println("differs: " + n); } }
        System.out.printf("%s: %d files the same, %d not, %.1f s, progress %d%s%n", a[1], same, bad, t / 1e9, last[0], LzmaFast.ready ? ", C" : ""); System.exit(bad == 0 ? 0 : 1);
    }
}
