import com.android.tools.smali.dexlib2.AccessFlags;
import com.android.tools.smali.dexlib2.DexFileFactory;
import com.android.tools.smali.dexlib2.Opcodes;
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile;
import com.android.tools.smali.dexlib2.iface.ClassDef;
import com.android.tools.smali.dexlib2.iface.Field;
import com.android.tools.smali.dexlib2.iface.Method;
import com.android.tools.smali.dexlib2.iface.MultiDexContainer;
import com.android.tools.smali.dexlib2.iface.instruction.Instruction;
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction;
import com.android.tools.smali.dexlib2.iface.reference.FieldReference;
import com.android.tools.smali.dexlib2.iface.reference.MethodReference;
import com.android.tools.smali.dexlib2.iface.reference.Reference;
import com.android.tools.smali.dexlib2.util.ReferenceUtil;
import java.io.File;
import java.io.IOException;
import java.lang.invoke.MethodType;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Сверяет вызовы в обе стороны: всё, что мод зовёт в TikTok, есть там с той же подписью, и всё, что TikTok теперь зовёт в моде, есть в моде.
 * Описания классов TikTok пишутся руками, и без сверки ошибка в них видна только на телефоне. Refs android.jar МОД.dex ИЗМЕНЁННЫЙ.dex…
 * Папка с частями TikTok в переменной ADSKIP_APKS. Код выхода 1, если чего-то нет.
 */
public class Refs {
    private static final String OURS = "Lapp/adskip/";
    private static final Map<String, ClassDef> all = new HashMap<>();
    private static final TreeSet<String> bad = new TreeSet<>();
    private static ClassLoader android;

    public static void main(String[] a) throws IOException {
        android = new URLClassLoader(new URL[]{new File(a[0]).toURI().toURL()}, ClassLoader.getPlatformClassLoader());
        File[] parts = new File(System.getenv("ADSKIP_APKS")).listFiles((d, n) -> n.endsWith(".apk"));
        if (parts == null) throw new IOException("нет папки с частями TikTok");
        for (File part : parts) {
            MultiDexContainer<? extends DexBackedDexFile> box;
            try {
                box = DexFileFactory.loadDexContainer(part, Opcodes.getDefault());
            } catch (DexFileFactory.UnsupportedFileTypeException e) {
                continue;
            }
            for (String entry : box.getDexEntryNames()) for (ClassDef c : box.getEntry(entry).getDexFile().getClasses()) all.putIfAbsent(c.getType(), c);
        }
        DexBackedDexFile mod = read(a[1]);
        for (ClassDef c : mod.getClasses()) if (all.putIfAbsent(c.getType(), c) != null) bad.add("класс есть и в моде, и в TikTok: " + c.getType());
        int out = 0, in = 0;
        for (ClassDef c : mod.getClasses()) if (c.getType().startsWith(OURS)) out += scan(c, false);
        for (int i = 2; i < a.length; i++) for (ClassDef c : read(a[i]).getClasses()) if (!c.getType().startsWith(OURS)) in += scan(c, true);
        bad.forEach(System.out::println);
        System.out.println("обращений из мода " + out + ", из TikTok в мод " + in + ", не сошлись " + bad.size());
        if (!bad.isEmpty() || out == 0 || in == 0) System.exit(1);
    }

    private static DexBackedDexFile read(String path) throws IOException {
        return new DexBackedDexFile(Opcodes.getDefault(), Files.readAllBytes(Path.of(path)));
    }

    private static int scan(ClassDef c, boolean onlyOurs) {
        int n = 0;
        for (Method m : c.getMethods()) {
            if (m.getImplementation() == null) continue;
            for (Instruction i : m.getImplementation().getInstructions()) {
                if (!(i instanceof ReferenceInstruction)) continue;
                Reference r = ((ReferenceInstruction) i).getReference();
                String owner = r instanceof MethodReference ? ((MethodReference) r).getDefiningClass() : r instanceof FieldReference ? ((FieldReference) r).getDefiningClass() : "";
                if (!owner.startsWith("L") || onlyOurs && !owner.startsWith(OURS)) continue;
                n++;
                String op = i.getOpcode().name(), why = check(owner, r, op.startsWith("INVOKE_STATIC") || op.startsWith("SGET") || op.startsWith("SPUT"), c.getType());
                if (why != null) bad.add(why + ": " + ReferenceUtil.getReferenceString(r) + "  ← " + c.getType() + "->" + m.getName());
            }
        }
        return n;
    }

    /** null, если всё сошлось. */
    private static String check(String owner, Reference r, boolean still, String from) {
        List<String> line = new ArrayList<>(List.of(owner));
        for (int k = 0; k < line.size(); k++) {
            String type = line.get(k);
            ClassDef c = all.get(type);
            if (c == null) {
                Boolean known = system(type, r, still);
                if (known == null) return "нет класса " + type;
                if (known) return null;
                continue;
            }
            if (k == 0 && !AccessFlags.PUBLIC.isSet(c.getAccessFlags()) && !near(type, from)) return "закрытый класс";
            int flags = find(c, r);
            if (flags >= 0) {
                if (AccessFlags.STATIC.isSet(flags) != still) return "статический перепутан с обычным";
                return AccessFlags.PUBLIC.isSet(flags) || near(type, from) ? null : "закрыто";
            }
            if (c.getSuperclass() != null) line.add(c.getSuperclass());
            line.addAll(c.getInterfaces());
        }
        return "нет";
    }

    private static boolean near(String type, String from) {
        return type.substring(0, type.lastIndexOf('/') + 1).equals(from.substring(0, from.lastIndexOf('/') + 1));
    }

    private static int find(ClassDef c, Reference r) {
        if (r instanceof MethodReference) {
            MethodReference want = (MethodReference) r;
            for (Method m : c.getMethods()) if (m.getName().equals(want.getName()) && m.getReturnType().equals(want.getReturnType()) && String.join("", m.getParameterTypes()).equals(String.join("", want.getParameterTypes()))) return m.getAccessFlags();
        } else {
            FieldReference want = (FieldReference) r;
            for (Field f : c.getFields()) if (f.getName().equals(want.getName()) && f.getType().equals(want.getType())) return f.getAccessFlags();
        }
        return -1;
    }

    /** Класс самого Android: null, если его нет. */
    private static Boolean system(String type, Reference r, boolean still) {
        Class<?> c;
        try {
            c = Class.forName(type.substring(1, type.length() - 1).replace('/', '.'), false, android);
        } catch (ClassNotFoundException e) {
            return null;
        }
        for (Class<?> x = c; x != null; x = x.getSuperclass()) if (own(x, r, still)) return true;
        if (r instanceof MethodReference) for (java.lang.reflect.Method m : c.getMethods()) if (same(m.getName(), m.getReturnType(), m.getParameterTypes(), m.getModifiers(), (MethodReference) r, still)) return true;
        return c.isInterface() && own(Object.class, r, still);
    }

    private static boolean own(Class<?> c, Reference r, boolean still) {
        if (r instanceof FieldReference) {
            FieldReference want = (FieldReference) r;
            for (java.lang.reflect.Field f : c.getDeclaredFields()) if (f.getName().equals(want.getName()) && f.getType().descriptorString().equals(want.getType()) && java.lang.reflect.Modifier.isStatic(f.getModifiers()) == still) return true;
            return false;
        }
        MethodReference want = (MethodReference) r;
        if (want.getName().equals("<init>")) {
            for (java.lang.reflect.Constructor<?> m : c.getDeclaredConstructors()) if (same("<init>", void.class, m.getParameterTypes(), m.getModifiers(), want, still)) return true;
            return false;
        }
        for (java.lang.reflect.Method m : c.getDeclaredMethods()) if (same(m.getName(), m.getReturnType(), m.getParameterTypes(), m.getModifiers(), want, still)) return true;
        return false;
    }

    private static boolean same(String name, Class<?> ret, Class<?>[] types, int flags, MethodReference want, boolean still) {
        return name.equals(want.getName()) && java.lang.reflect.Modifier.isStatic(flags) == still && MethodType.methodType(ret, types).toMethodDescriptorString().equals("(" + String.join("", want.getParameterTypes()) + ")" + want.getReturnType());
    }
}
