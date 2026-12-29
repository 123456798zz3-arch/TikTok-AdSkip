import com.android.tools.smali.dexlib2.DexFileFactory;
import com.android.tools.smali.dexlib2.Opcodes;
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile;
import com.android.tools.smali.dexlib2.iface.ClassDef;
import com.android.tools.smali.dexlib2.iface.Method;
import com.android.tools.smali.dexlib2.iface.MultiDexContainer;
import com.android.tools.smali.dexlib2.iface.instruction.Instruction;
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction;
import com.android.tools.smali.dexlib2.util.ReferenceUtil;
import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.stream.Collectors;

/** Кто в коде TikTok обращается к методу, полю, классу или строке. Xref ПОДСТРОКА… Папка с частями TikTok в переменной ADSKIP_APKS. */
public class Xref {
    public static void main(String[] want) throws IOException {
        File[] parts = new File(System.getenv("ADSKIP_APKS")).listFiles((d, n) -> n.endsWith(".apk"));
        if (parts == null) throw new IOException("нет папки с частями TikTok");
        Arrays.sort(parts);
        Arrays.stream(parts).parallel().map(p -> scan(p, want)).collect(Collectors.toList()).forEach(System.out::print);
    }

    private static String scan(File part, String[] want) {
        StringBuilder out = new StringBuilder();
        try {
            MultiDexContainer<? extends DexBackedDexFile> box = DexFileFactory.loadDexContainer(part, Opcodes.getDefault());
            box.getDexEntryNames().parallelStream().map(entry -> scan(part, box, entry, want)).collect(Collectors.toList()).forEach(out::append);
        } catch (DexFileFactory.UnsupportedFileTypeException e) {
            return "";
        } catch (Exception e) {
            out.append("ОШИБКА ").append(part.getName()).append(' ').append(e).append('\n');
        }
        return out.toString();
    }

    private static String scan(File part, MultiDexContainer<? extends DexBackedDexFile> box, String entry, String[] want) {
        StringBuilder out = new StringBuilder();
        try {
            for (ClassDef c : box.getEntry(entry).getDexFile().getClasses()) for (Method m : c.getMethods()) {
                if (m.getImplementation() == null) continue;
                Set<String> hits = new LinkedHashSet<>();
                for (Instruction i : m.getImplementation().getInstructions()) {
                    if (!(i instanceof ReferenceInstruction)) continue;
                    String t = i.getOpcode().name + " " + ReferenceUtil.getReferenceString(((ReferenceInstruction) i).getReference());
                    for (String w : want) if (t.contains(w)) hits.add(t);
                }
                for (String h : hits) out.append(c.getType()).append("->").append(m.getName()).append(m.getParameterTypes().toString().replace(" ", "")).append(m.getReturnType()).append("  ||  ").append(h).append("  ").append(part.getName()).append(' ').append(entry).append('\n');
            }
        } catch (IOException e) {
            out.append("ОШИБКА ").append(part.getName()).append(' ').append(entry).append(' ').append(e).append('\n');
        }
        return out.toString();
    }
}
