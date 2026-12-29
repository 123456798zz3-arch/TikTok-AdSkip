import com.android.tools.smali.baksmali.Adaptors.ClassDefinition;
import com.android.tools.smali.baksmali.BaksmaliOptions;
import com.android.tools.smali.baksmali.formatter.BaksmaliWriter;
import com.android.tools.smali.dexlib2.DexFileFactory;
import com.android.tools.smali.dexlib2.Opcodes;
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile;
import com.android.tools.smali.dexlib2.iface.ClassDef;
import com.android.tools.smali.dexlib2.iface.MultiDexContainer;
import java.io.File;
import java.io.IOException;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/** Код классов TikTok. Аргументы: куда писать и классы вида LX/0BeC;. Папка с частями TikTok в переменной ADSKIP_APKS: в аргументах Java на Windows теряет русские буквы. */
public class Show {
    public static void main(String[] a) throws IOException {
        Set<String> want = new HashSet<>(Arrays.asList(a).subList(1, a.length));
        File[] parts = new File(System.getenv("ADSKIP_APKS")).listFiles((d, n) -> n.endsWith(".apk"));
        if (parts == null) throw new IOException("нет папки с частями TikTok");
        for (File part : parts) {
            MultiDexContainer<? extends DexBackedDexFile> box;
            try {
                box = DexFileFactory.loadDexContainer(part, Opcodes.getDefault());
            } catch (DexFileFactory.UnsupportedFileTypeException e) {
                continue;
            }
            for (String entry : box.getDexEntryNames()) for (ClassDef c : box.getEntry(entry).getDexFile().getClasses()) {
                if (!want.remove(c.getType())) continue;
                StringWriter text = new StringWriter();
                BaksmaliOptions options = new BaksmaliOptions();
                try (BaksmaliWriter w = new BaksmaliWriter(text)) {
                    new ClassDefinition(options, c).writeTo(w);
                }
                Path to = Paths.get(a[0], c.getType().substring(1, c.getType().length() - 1) + ".smali");
                Files.createDirectories(to.getParent());
                Files.write(to, text.toString().getBytes(StandardCharsets.UTF_8));
                System.out.println(to.toString().replace('\\', '/') + "\t" + part.getName() + " " + entry);
                if (want.isEmpty()) return;
            }
        }
        System.out.println("не найдены: " + want);
    }
}
