import com.android.tools.smali.dexlib2.*;
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation;
import com.android.tools.smali.dexlib2.builder.instruction.*;
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile;
import com.android.tools.smali.dexlib2.iface.*;
import com.android.tools.smali.dexlib2.immutable.*;
import com.android.tools.smali.dexlib2.builder.Label;
import com.android.tools.smali.dexlib2.iface.instruction.*;
import com.android.tools.smali.dexlib2.iface.reference.*;
import com.android.tools.smali.dexlib2.immutable.reference.*;
import com.android.tools.smali.dexlib2.util.ReferenceUtil;
import com.android.tools.smali.dexlib2.writer.io.FileDataStore;
import com.android.tools.smali.dexlib2.writer.pool.DexPool;
import java.nio.file.*; import java.util.*;
/** Вписывает вызовы нашего класса в код TikTok.
 *  Patch ВХОД.dex ВЫХОД.dex правки.txt ; строка правки: Lкласс;->метод(параметры)ответ  Lнаш;->метод(типы)V  регистр
 *  Четвёртым словом regs=N: сколько регистров в методе, иначе это не та версия TikTok.
 *  Место: pN — первой инструкцией, с входным параметром N (p0 это this) и следующими за ним, сколько просит наш метод;
 *  seek:поле+поле+метод()+метод()+метод(F)V — первой инструкцией: наш вызов с двумя полями, двумя ответами this и самим this,
 *  и если он ответил не меньше нуля, это число уходит в последний метод;
 *  after:Lкласс;->метод(..)ответ — сразу после этого вызова, с его результатом. Если наш метод отвечает тем же, дальше идёт его ответ;
 *  skip:строка:Lкласс;->поле:тип+Lкласс;->поле:тип — после проверки «равно ли строке»: наш вызов с двумя полями параметра p1,
 *  и если он ответил «да», выход;
 *  off:Lкласс;->поле:Z — настройка TikTok в этом методе читается как выключенная. Вызова нет, вместо него «-»;
 *  ret — ответ метода проходит через наш вызов: он получает его и возвращает свой;
 *  end — перед каждым выходом из метода без ответа: наш вызов с this. */
public class Patch {
    record Edit(String at, String owner, String name, List<String> types, String ret, String place, int regs, boolean[] done) {}
    static List<String> types(String s) {
        List<String> r = new ArrayList<>(); int i = 0;
        while (i < s.length()) { int j = i; while (s.charAt(j) == '[') j++; j = s.charAt(j) == 'L' ? s.indexOf(';', j) + 1 : j + 1; r.add(s.substring(i, j)); i = j; }
        return r;
    }
    static Edit edit(String line) {
        String[] w = line.trim().split("\\s+"); String c = w[1].equals("-") ? "L-;->-()V" : w[1]; int a = c.indexOf("->"), b = c.indexOf('('), e = c.indexOf(')');
        return new Edit(w[0], c.substring(0, a), c.substring(a + 2, b), types(c.substring(b + 1, e)), c.substring(e + 1), w[2], Integer.parseInt(w[3].substring(5)), new boolean[1]);
    }
    static String id(Method m) { return m.getDefiningClass() + "->" + m.getName() + "(" + String.join("", m.getParameterTypes()) + ")" + m.getReturnType(); }
    static int input(Method m, int p) {
        int self = AccessFlags.STATIC.isSet(m.getAccessFlags()) ? 0 : 1, r = self; int[] at = new int[self + m.getParameterTypes().size()];
        for (int i = 0; i < m.getParameterTypes().size(); i++) { at[self + i] = r; String t = m.getParameterTypes().get(i).toString(); r += t.equals("J") || t.equals("D") ? 2 : 1; }
        return m.getImplementation().getRegisterCount() - r + at[p];
    }
    static ImmutableFieldReference field(String s) {
        int a = s.indexOf("->"), b = s.indexOf(':');
        return new ImmutableFieldReference(s.substring(0, a), s.substring(a + 2, b), s.substring(b + 1));
    }
    static ImmutableMethodReference method(String s) {
        int a = s.indexOf("->"), b = s.indexOf('('), c = s.indexOf(')');
        return new ImmutableMethodReference(s.substring(0, a), s.substring(a + 2, b), types(s.substring(b + 1, c)), s.substring(c + 1));
    }
    /** Место обязано быть ровно одно. */
    static int only(MutableMethodImplementation body, String ref) {
        int hit = -1, n = 0;
        for (int i = 0; i < body.getInstructions().size(); i++) if (body.getInstructions().get(i) instanceof ReferenceInstruction x) {
            String t = x.getReference() instanceof StringReference q ? q.getString() : ReferenceUtil.getReferenceString(x.getReference());
            if (ref.equals(t)) { hit = i; n++; }
        }
        if (n != 1) throw new IllegalStateException("мест " + n + " вместо одного: " + ref);
        return hit;
    }
    static Method apply(Method m, List<Edit> edits) {
        MutableMethodImplementation body = null;
        for (Edit e : edits) if (e.at.equals(id(m))) {
            if (m.getImplementation() == null) throw new IllegalStateException("нет тела " + e.at);
            if (body == null) body = new MutableMethodImplementation(m.getImplementation());
            if (m.getImplementation().getRegisterCount() != e.regs) throw new IllegalStateException("другой код в " + e.at);
            ImmutableMethodReference call = new ImmutableMethodReference(e.owner, e.name, e.types, e.ret);
            int first;
            if (e.place.startsWith("p")) {
                first = input(m, Integer.parseInt(e.place.substring(1)));
                if (e.types.contains("J") || e.types.contains("D")) throw new IllegalStateException("двойные регистры здесь не разобраны: " + e.at);
                if (first + e.types.size() > e.regs) throw new IllegalStateException("параметров меньше, чем просит вызов: " + e.at);
                body.addInstruction(0, new BuilderInstruction3rc(Opcode.INVOKE_STATIC_RANGE, first, e.types.size(), call));
            } else if (e.place.startsWith("after:")) {
                int k = only(body, e.place.substring(6)) + 1;
                Instruction next = body.getInstructions().get(k);
                if (next.getOpcode() != Opcode.MOVE_RESULT_OBJECT) throw new IllegalStateException("нет результата вызова в " + e.at);
                first = ((OneRegisterInstruction) next).getRegisterA();
                body.addInstruction(k + 1, new BuilderInstruction3rc(Opcode.INVOKE_STATIC_RANGE, first, 1, call));
                if (!e.ret.equals("V")) {
                    if (!e.place.endsWith(")" + e.ret) || !String.join("", e.types).equals(e.ret)) throw new IllegalStateException("не тот ответ в " + e.at);
                    body.addInstruction(k + 2, new BuilderInstruction11x(Opcode.MOVE_RESULT_OBJECT, first));
                }
            } else if (e.place.startsWith("seek:")) {
                String[] w = e.place.substring(5).split("\\+"); first = input(m, 0);
                // v0–v6 свободны: в начале метода в них ещё ничего нет. this обязан быть после них и в четырёх битах.
                if (w.length != 5 || first < 7 || first > 15 || !String.join("", e.types).equals("Ljava/lang/String;IJJLjava/lang/Object;") || !e.ret.equals("F")) throw new IllegalStateException("не тот вызов в " + e.at);
                Label go = body.newLabelForIndex(0); int k = 0;
                body.addInstruction(k++, new BuilderInstruction22c(Opcode.IGET_OBJECT, 0, first, field(w[0])));
                body.addInstruction(k++, new BuilderInstruction22c(Opcode.IGET, 1, first, field(w[1])));
                for (int i = 2; i < 4; i++) {
                    body.addInstruction(k++, new BuilderInstruction35c(Opcode.INVOKE_VIRTUAL, 1, first, 0, 0, 0, 0, method(w[i])));
                    body.addInstruction(k++, new BuilderInstruction11x(Opcode.MOVE_RESULT_WIDE, i * 2 - 2));
                }
                body.addInstruction(k++, new BuilderInstruction12x(Opcode.MOVE_OBJECT, 6, first));
                body.addInstruction(k++, new BuilderInstruction3rc(Opcode.INVOKE_STATIC_RANGE, 0, 7, call));
                body.addInstruction(k++, new BuilderInstruction11x(Opcode.MOVE_RESULT, 0));
                body.addInstruction(k++, new BuilderInstruction11n(Opcode.CONST_4, 1, 0));
                body.addInstruction(k++, new BuilderInstruction23x(Opcode.CMPL_FLOAT, 1, 0, 1));
                body.addInstruction(k++, new BuilderInstruction21t(Opcode.IF_LTZ, 1, go));
                body.addInstruction(k, new BuilderInstruction35c(Opcode.INVOKE_VIRTUAL, 2, first, 0, 0, 0, 0, method(w[4])));
            } else if (e.place.equals("ret")) {
                String kind = m.getReturnType(); first = -1;
                if (!String.join("", e.types).equals(kind) || !e.ret.equals(kind)) throw new IllegalStateException("не тот ответ в " + e.at);
                // На return ведут переходы. Поэтому наш вызов встаёт на его место, а не перед ним: иначе часть путей прошла бы мимо.
                for (int i = body.getInstructions().size() - 1; i >= 0; i--) {
                    if (body.getInstructions().get(i).getOpcode() != Opcode.RETURN_OBJECT) continue;
                    first = ((OneRegisterInstruction) body.getInstructions().get(i)).getRegisterA();
                    body.replaceInstruction(i, new BuilderInstruction3rc(Opcode.INVOKE_STATIC_RANGE, first, 1, call));
                    body.addInstruction(i + 1, new BuilderInstruction11x(Opcode.MOVE_RESULT_OBJECT, first));
                    body.addInstruction(i + 2, new BuilderInstruction11x(Opcode.RETURN_OBJECT, first));
                }
                if (first < 0) throw new IllegalStateException("метод не возвращает объект: " + e.at);
            } else if (e.place.equals("end")) {
                int self = first = input(m, 0);
                if (!m.getReturnType().equals("V") || !String.join("", e.types).equals("Ljava/lang/Object;") || !e.ret.equals("V")) throw new IllegalStateException("не тот вызов в " + e.at);
                // К концу метода в регистре обязан быть всё ещё this.
                for (Instruction i : m.getImplementation().getInstructions()) if (i.getOpcode().setsRegister() && i instanceof OneRegisterInstruction x
                    && (x.getRegisterA() == self || i.getOpcode().setsWideRegister() && x.getRegisterA() + 1 == self)) throw new IllegalStateException("this занят другим в " + e.at);
                int outs = 0;
                // На return ведут переходы, поэтому вызов встаёт на его место.
                for (int i = body.getInstructions().size() - 1; i >= 0; i--) {
                    if (body.getInstructions().get(i).getOpcode() != Opcode.RETURN_VOID) continue;
                    body.replaceInstruction(i, new BuilderInstruction3rc(Opcode.INVOKE_STATIC_RANGE, self, 1, call));
                    body.addInstruction(i + 1, new BuilderInstruction10x(Opcode.RETURN_VOID)); outs++;
                }
                if (outs == 0) throw new IllegalStateException("метод не выходит: " + e.at);
            } else if (e.place.equals("no")) {
                // Настройка, которая у нас всегда выключена.
                if (!m.getReturnType().equals("Z")) throw new IllegalStateException("ответ не да или нет: " + e.at);
                first = 0;
                body.addInstruction(0, new BuilderInstruction11n(Opcode.CONST_4, 0, 0));
                body.addInstruction(1, new BuilderInstruction11x(Opcode.RETURN, 0));
            } else if (e.place.startsWith("off:")) {
                int k = only(body, e.place.substring(4)); Instruction read = body.getInstructions().get(k);
                if (read.getOpcode() != Opcode.IGET_BOOLEAN || body.getInstructions().get(k + 1).getOpcode() != Opcode.IF_EQZ) throw new IllegalStateException("не та настройка в " + e.at);
                first = ((TwoRegisterInstruction) read).getRegisterA();
                body.addInstruction(k + 1, new BuilderInstruction11n(Opcode.CONST_4, first, 0));
            } else {
                String[] w = e.place.split(":", 3); int k = only(body, w[1]);
                Opcode[] want = {Opcode.CONST_STRING, Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT, Opcode.IF_EQZ};
                for (int i = 0; i < want.length; i++) if (body.getInstructions().get(k + i).getOpcode() != want[i]) throw new IllegalStateException("не та проверка в " + e.at);
                int last = body.getInstructions().size() - 1; while (body.getInstructions().get(last).getOpcode() != Opcode.RETURN_VOID) last--;
                Label out = body.newLabelForIndex(last); first = input(m, 1); k += want.length;
                // v0 и v1 в этом месте свободны: следующий код их перезаписывает.
                String[] fields = w[2].split("\\+");
                if (fields.length != e.types.size()) throw new IllegalStateException("полей не столько, сколько параметров");
                for (int i = 0; i < fields.length; i++) {
                    body.addInstruction(k++, new BuilderInstruction22c(Opcode.IGET_OBJECT, i, first, field(fields[i])));
                }
                body.addInstruction(k, new BuilderInstruction3rc(Opcode.INVOKE_STATIC_RANGE, 0, fields.length, call));
                body.addInstruction(k + 1, new BuilderInstruction11x(Opcode.MOVE_RESULT, 0));
                body.addInstruction(k + 2, new BuilderInstruction21t(Opcode.IF_NEZ, 0, out));
            }
            e.done[0] = true; System.out.println("вписано в " + e.at + " v" + first);
        }
        return body == null ? m : new ImmutableMethod(m.getDefiningClass(), m.getName(), m.getParameters(), m.getReturnType(), m.getAccessFlags(), m.getAnnotations(), m.getHiddenApiRestrictions(), body);
    }
    public static void main(String[] a) throws Exception {
        List<Edit> edits = Files.readAllLines(Path.of(a[2])).stream().filter(s -> !s.isBlank() && !s.startsWith("#")).map(Patch::edit).toList();
        byte[] raw = Files.readAllBytes(Path.of(a[0]));
        Opcodes ops = Opcodes.forDexVersion(Integer.parseInt(new String(raw, 4, 3)));
        DexBackedDexFile in = new DexBackedDexFile(ops, raw);
        Set<String> touched = new HashSet<>(); for (Edit e : edits) touched.add(e.at.substring(0, e.at.indexOf("->")));
        DexPool pool = new DexPool(ops); int n = 0;
        for (ClassDef c : in.getClasses()) {
            n++;
            if (!touched.contains(c.getType())) { pool.internClass(c); continue; }
            List<Method> ms = new ArrayList<>(); for (Method m : c.getMethods()) ms.add(apply(m, edits));
            pool.internClass(new ImmutableClassDef(c.getType(), c.getAccessFlags(), c.getSuperclass(), c.getInterfaces(), c.getSourceFile(), c.getAnnotations(), c.getFields(), ms));
        }
        if (pool.hasOverflowed()) throw new IllegalStateException("в файле кода не хватило места для новых ссылок");
        pool.writeTo(new FileDataStore(new java.io.File(a[1])));
        for (Edit e : edits) if (!e.done[0]) throw new IllegalStateException("место не найдено: " + e.at);
        System.out.println("классов " + n);
    }
}
