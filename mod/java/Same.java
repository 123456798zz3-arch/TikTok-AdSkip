import com.android.tools.smali.dexlib2.*;
import com.android.tools.smali.dexlib2.dexbacked.*;
import com.android.tools.smali.baksmali.*;
import com.android.tools.smali.baksmali.Adaptors.ClassDefinition;
import com.android.tools.smali.baksmali.formatter.BaksmaliWriter;
import java.io.*; import java.nio.file.*; import java.util.*; import java.util.concurrent.atomic.*;
/** Сверяет два файла кода построчно: Same БЫЛО.dex СТАЛО.dex — печатает только отличия. */
public class Same {
    static String text(DexBackedClassDef c) throws Exception {
        StringWriter w = new StringWriter(); BaksmaliOptions o = new BaksmaliOptions(); o.registerInfo = 0;
        BaksmaliWriter b = new BaksmaliWriter(w, null); new ClassDefinition(o, c).writeTo(b); b.flush(); return w.toString();
    }
    static Map<String, DexBackedClassDef> read(String p) throws Exception {
        Map<String, DexBackedClassDef> m = new TreeMap<>(); for (DexBackedClassDef c : new DexBackedDexFile(Opcodes.getDefault(), Files.readAllBytes(Path.of(p))).getClasses()) m.put(c.getType(), c); return m;
    }
    public static void main(String[] a) throws Exception {
        Map<String, DexBackedClassDef> x = read(a[0]), y = read(a[1]); AtomicInteger diff = new AtomicInteger();
        if (!x.keySet().equals(y.keySet())) System.out.println("СПИСКИ КЛАССОВ РАЗНЫЕ");
        x.keySet().parallelStream().forEach(k -> { try {
            String p = text(x.get(k)), q = text(y.get(k)); if (p.equals(q)) return; diff.incrementAndGet();
            List<String> l = new ArrayList<>(List.of(q.split("\n"))); for (String s : p.split("\n")) l.remove(s);
            List<String> g = new ArrayList<>(List.of(p.split("\n"))); for (String s : q.split("\n")) g.remove(s);
            synchronized (Same.class) { System.out.println(k); l.forEach(s -> { if (!s.isBlank()) System.out.println("  + " + s.trim()); }); g.forEach(s -> { if (!s.isBlank()) System.out.println("  - " + s.trim()); }); }
        } catch (Exception e) { diff.incrementAndGet(); System.out.println("ОШИБКА " + k + " " + e); } });
        System.out.println("классов " + x.size() + ", отличаются " + diff);
    }
}
