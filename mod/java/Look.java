import com.android.tools.smali.dexlib2.*;
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile;
import com.android.tools.smali.dexlib2.formatter.DexFormatter;
import com.android.tools.smali.dexlib2.iface.*;
import com.android.tools.smali.dexlib2.iface.instruction.*;
import com.android.tools.smali.dexlib2.iface.instruction.formats.*;
import com.android.tools.smali.dexlib2.iface.reference.*;
import com.android.tools.smali.dexlib2.util.ReferenceUtil;
import java.io.PrintStream;
import java.nio.file.*;
import java.util.*;

/**
 * Выписывает всё, что мод меняет в коде TikTok: Look ПАПКА_ДО ПАПКА_ПОСЛЕ, в обеих одни и те же файлы .dex.
 * Сверяет каждый класс, поле, метод, каждую команду, переход и перехват ошибок. Строка с плюсом это команда, которую добавил мод,
 * а если она переходит в другое место, то после стрелки стоит команда, на которую. Команду, которую мод убрал, или любое другое
 * отличие считает ошибкой и отвечает кодом 3. Не смотрит только на номера строк для отладки: на работу кода они не влияют.
 */
public class Look {
    /** Команда словами и куда она может перейти: номера команд в том же методе. */
    record Step(String text, int[] to) {}
    /** Метод словами: команды и для каждой, какие ошибки в ней ловят и куда тогда идут. Порядок важен: срабатывает первый подходящий. */
    record Body(List<Step> steps, List<List<Map.Entry<String, Integer>>> guards) {}

    static final PrintStream out = new PrintStream(System.out, true, java.nio.charset.StandardCharsets.UTF_8);
    static int classes, methods, touched, added, wrong;

    public static void main(String[] a) throws Exception {
        List<Path> files;
        try (var list = Files.list(Path.of(a[0]))) { files = list.sorted().toList(); }
        out.println("Всё, чем код TikTok в моде отличается от настоящего. Плюс: эту команду добавил мод. Минус: эту команду он убрал.");
        for (Path before : files) {
            String name = before.getFileName().toString();
            Map<String, ClassDef> old = read(before), now = read(Path.of(a[1], name));
            equal(old.keySet(), now.keySet(), "список классов в " + name);
            for (String k : old.keySet()) if (now.containsKey(k)) compare(name, old.get(k), now.get(k));
        }
        out.println("\nФайлов " + files.size() + ", классов " + classes + ", методов " + methods + ". Изменено методов " + touched + ", добавлено команд " + added
            + ", других отличий " + wrong + ".");
        System.exit(wrong == 0 ? 0 : 3);
    }

    static Map<String, ClassDef> read(Path file) throws Exception {
        Map<String, ClassDef> all = new TreeMap<>();
        for (ClassDef c : new DexBackedDexFile(Opcodes.forApi(36), Files.readAllBytes(file)).getClasses()) once(all, c.getType(), c);
        return all;
    }

    /** Двух классов или методов с одним именем быть не должно: сверили бы один, а сработал бы другой. */
    static <T> void once(Map<String, T> all, String name, T it) {
        if (all.put(name, it) != null) equal(1, 2, "повтор " + name);
    }

    static void equal(Object old, Object now, String what) {
        if (old.equals(now)) return;
        wrong++;
        out.println("НЕ СОВПАЛО: " + what);
    }

    static void compare(String file, ClassDef old, ClassDef now) {
        classes++;
        equal(head(old), head(now), "описание класса " + old.getType());
        equal(fields(old), fields(now), "поля " + old.getType());
        Map<String, Method> was = methods(old), is = methods(now);
        equal(was.keySet(), is.keySet(), "методы " + old.getType());
        for (String k : was.keySet()) {
            Method m = was.get(k), n = is.get(k);
            if (n == null) continue;
            methods++;
            equal(head(m), head(n), "описание метода " + old.getType() + "->" + k);
            Body x = body(m), y = body(n);
            if (same(x, y)) continue;
            touched++;
            out.println("\n" + file + "  " + old.getType() + "->" + k);
            changes(x, y);
        }
    }

    static String head(ClassDef c) {
        return c.getAccessFlags() + " " + c.getSuperclass() + " " + c.getInterfaces() + " " + c.getSourceFile() + " " + notes(c.getAnnotations());
    }

    static String head(Method m) {
        MethodImplementation b = m.getImplementation();
        List<String> in = m.getParameters().stream().map(p -> p.getType() + notes(p.getAnnotations())).toList();
        return m.getAccessFlags() + " " + m.getHiddenApiRestrictions() + " " + notes(m.getAnnotations()) + in + (b == null ? "без тела" : b.getRegisterCount());
    }

    static String notes(Set<? extends Annotation> set) {
        return set.stream().map(a -> a.getVisibility() + a.getType() + a.getElements().stream()
            .map(e -> e.getName() + "=" + DexFormatter.INSTANCE.getEncodedValue(e.getValue())).sorted().toList()).sorted().toList().toString();
    }

    static Map<String, String> fields(ClassDef c) {
        Map<String, String> all = new TreeMap<>();
        for (Field f : c.getFields()) once(all, f.getName() + ":" + f.getType(), f.getAccessFlags() + " " + f.getHiddenApiRestrictions() + " "
            + (f.getInitialValue() == null ? "" : DexFormatter.INSTANCE.getEncodedValue(f.getInitialValue())) + notes(f.getAnnotations()));
        return all;
    }

    static Map<String, Method> methods(ClassDef c) {
        Map<String, Method> all = new TreeMap<>();
        for (Method m : c.getMethods()) once(all, m.getName() + "(" + String.join("", m.getParameterTypes()) + ")" + m.getReturnType(), m);
        return all;
    }

    static Body body(Method m) {
        List<Step> steps = new ArrayList<>();
        List<List<Map.Entry<String, Integer>>> guards = new ArrayList<>();
        MethodImplementation b = m.getImplementation();
        if (b == null) return new Body(steps, guards);
        // Адрес команды → сама команда и её номер. Таблицы и пропуски перед ними не команды, у них номера нет
        TreeMap<Integer, Instruction> at = new TreeMap<>();
        Map<Integer, Integer> number = new HashMap<>();
        int p = 0;
        for (Instruction i : b.getInstructions()) {
            if (i instanceof UnknownInstruction u) throw new IllegalStateException("неизвестная команда " + u.getOriginalOpcode() + " в " + m);
            at.put(p, i);
            if (!(i instanceof PayloadInstruction) && i.getOpcode() != Opcode.NOP) number.put(p, number.size());
            p += i.getCodeUnits();
        }
        for (var e : at.entrySet()) if (number.containsKey(e.getKey())) {
            steps.add(step(e.getKey(), e.getValue(), at, number));
            Map<String, Integer> g = new LinkedHashMap<>();
            for (TryBlock<? extends ExceptionHandler> t : b.getTryBlocks())
                if (e.getKey() >= t.getStartCodeAddress() && e.getKey() < t.getStartCodeAddress() + t.getCodeUnitCount())
                    for (ExceptionHandler h : t.getExceptionHandlers()) g.putIfAbsent(String.valueOf(h.getExceptionType()), goal(h.getHandlerCodeAddress(), at, number));
            guards.add(g.entrySet().stream().map(h -> Map.entry(h.getKey(), h.getValue())).toList());
        }
        return new Body(steps, guards);
    }

    /** Номер команды по адресу. Если там пропуск, то следующей за ним. */
    static int goal(int address, TreeMap<Integer, Instruction> at, Map<Integer, Integer> number) {
        if (!at.containsKey(address)) throw new IllegalStateException("переход в середину команды");
        for (int k : at.tailMap(address, true).keySet()) if (number.containsKey(k)) return number.get(k);
        throw new IllegalStateException("переход за конец метода");
    }

    static Step step(int address, Instruction i, TreeMap<Integer, Instruction> at, Map<Integer, Integer> number) {
        // У перехода и строки бывает короткая и длинная запись, смысл у них один
        StringBuilder s = new StringBuilder(i.getOpcode().name.replaceFirst("^goto/.*", "goto").replace("const-string/jumbo", "const-string"));
        int[] to = {};
        if (i instanceof FiveRegisterInstruction r) {
            int[] v = {r.getRegisterC(), r.getRegisterD(), r.getRegisterE(), r.getRegisterF(), r.getRegisterG()};
            for (int k = 0; k < r.getRegisterCount(); k++) s.append(" v").append(v[k]);
        } else if (i instanceof RegisterRangeInstruction r) {
            for (int k = 0; k < r.getRegisterCount(); k++) s.append(" v").append(r.getStartRegister() + k);
        } else {
            if (i instanceof OneRegisterInstruction r) s.append(" v").append(r.getRegisterA());
            if (i instanceof TwoRegisterInstruction r) s.append(" v").append(r.getRegisterB());
            if (i instanceof ThreeRegisterInstruction r) s.append(" v").append(r.getRegisterC());
        }
        if (i instanceof WideLiteralInstruction r) s.append(" ").append(r.getWideLiteral());
        if (i instanceof VerificationErrorInstruction r) s.append(" ").append(r.getVerificationError());
        if (i instanceof ReferenceInstruction r) s.append(" ").append(reference(r.getReference()));
        if (i instanceof DualReferenceInstruction r) s.append(" ").append(reference(r.getReference2()));
        if (i instanceof OffsetInstruction r) {
            Instruction there = at.get(address + r.getCodeOffset());
            if (there instanceof SwitchPayload table) {
                to = new int[table.getSwitchElements().size()];
                for (int k = 0; k < to.length; k++) {
                    s.append(" case ").append(table.getSwitchElements().get(k).getKey());
                    to[k] = goal(address + table.getSwitchElements().get(k).getOffset(), at, number);
                }
            } else if (there instanceof ArrayPayload table) s.append(" ").append(table.getElementWidth()).append(table.getArrayElements());
            else to = new int[] {goal(address + r.getCodeOffset(), at, number)};
        }
        return new Step(s.toString(), to);
    }

    static String reference(Reference r) {
        return r instanceof StringReference s ? "\"" + s.getString() + "\"" : ReferenceUtil.getReferenceString(r);
    }

    static boolean same(Body x, Body y) {
        if (x.steps.size() != y.steps.size() || !x.guards.equals(y.guards)) return false;
        for (int i = 0; i < x.steps.size(); i++)
            if (!x.steps.get(i).text.equals(y.steps.get(i).text) || !Arrays.equals(x.steps.get(i).to, y.steps.get(i).to)) return false;
        return true;
    }

    /** Команды TikTok обязаны остаться все и в том же порядке, вести туда же и ловить те же ошибки. Лишние команды и есть вклад мода. */
    static void changes(Body x, Body y) {
        int[] at = place(x.steps, y.steps);
        boolean[] old = new boolean[y.steps.size()];
        for (int i = 0; i < at.length; i++) {
            if (at[i] >= 0) old[at[i]] = true;
            else {
                wrong++;
                out.println("   - " + x.steps.get(i).text);
            }
        }
        for (int j = 0; j < old.length; j++) if (!old[j]) {
            added++;
            StringBuilder s = new StringBuilder(y.steps.get(j).text);
            for (int k : y.steps.get(j).to) s.append(" → ").append(y.steps.get(k).text);
            out.println("   + " + s);
        }
        for (int i = 0; i < at.length; i++) if (at[i] >= 0) {
            int[] was = x.steps.get(i).to, is = y.steps.get(at[i]).to;
            boolean good = was.length == is.length;
            for (int k = 0; good && k < was.length; k++) good = leads(is[k], at[was[k]], old);
            equal(true, good, "куда ведёт " + x.steps.get(i).text);
            var caught = x.guards.get(i);
            var catches = y.guards.get(at[i]);
            good = caught.size() == catches.size();
            for (int k = 0; good && k < caught.size(); k++)
                good = caught.get(k).getKey().equals(catches.get(k).getKey()) && leads(catches.get(k).getValue(), at[caught.get(k).getValue()], old);
            equal(true, good, "перехват ошибок у " + x.steps.get(i).text);
        }
    }

    /** Ведёт ли переход к прежней команде: прямо к ней или к вставке, которая стоит перед ней. */
    static boolean leads(int from, int goal, boolean[] old) {
        while (from < old.length && !old[from]) from++;
        return from == goal;
    }

    /** Где теперь каждая прежняя команда, -1 если её нет: наибольшая общая последовательность. */
    static int[] place(List<Step> x, List<Step> y) {
        int n = x.size(), m = y.size();
        int[][] best = new int[n + 1][m + 1];
        for (int i = n - 1; i >= 0; i--) for (int j = m - 1; j >= 0; j--)
            best[i][j] = x.get(i).text.equals(y.get(j).text) ? best[i + 1][j + 1] + 1 : Math.max(best[i + 1][j], best[i][j + 1]);
        int[] at = new int[n];
        Arrays.fill(at, -1);
        for (int i = 0, j = 0; i < n && j < m; ) {
            if (x.get(i).text.equals(y.get(j).text)) at[i++] = j++;
            else if (best[i + 1][j] >= best[i][j + 1]) i++;
            else j++;
        }
        return at;
    }
}
