import com.android.tools.smali.dexlib2.*;
import com.android.tools.smali.dexlib2.iface.*;
import com.android.tools.smali.dexlib2.iface.instruction.*;
import com.android.tools.smali.dexlib2.iface.reference.StringReference;
import java.io.File; import java.util.*;
/** Классы TikTok, у которых метод key() возвращает постоянную строку: кнопки и каналы панели «Поделиться». */
public class Keys {
    public static void main(String[] a) throws Exception {
        File[] parts = new File(System.getenv("ADSKIP_APKS")).listFiles((d, n) -> n.equals("base.apk") || n.equals("split_df_a_dex.apk"));
        for (File p : parts) { var box = DexFileFactory.loadDexContainer(p, Opcodes.getDefault());
            box.getDexEntryNames().parallelStream().forEach(e -> { try { for (ClassDef c : box.getEntry(e).getDexFile().getClasses()) for (Method m : c.getMethods()) {
                if (!m.getName().equals("key") || !m.getParameterTypes().isEmpty() || !m.getReturnType().equals("Ljava/lang/String;") || m.getImplementation() == null) continue;
                String k = null; for (Instruction i : m.getImplementation().getInstructions()) if (i instanceof ReferenceInstruction r && r.getReference() instanceof StringReference s) k = s.getString();
                synchronized (System.out) { System.out.println(c.getInterfaces() + " < " + c.getSuperclass() + "  " + c.getType() + "  key=" + k + "  " + p.getName().substring(0, 5) + " " + e); }
            } } catch (Exception x) { System.out.println("ОШИБКА " + x); } }); }
    }
}
