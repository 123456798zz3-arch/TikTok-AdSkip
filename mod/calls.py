"""Читает готовый код Android, файл classes.dex, и отвечает, кто в нём кого вызывает. Нужен проверке mod/stealer.py.

Разбирает каждую команду каждого метода по описаниям с сайта Android:
https://source.android.com/docs/core/runtime/dex-format и https://source.android.com/docs/core/runtime/dalvik-bytecode
На незнакомой команде останавливается с ошибкой, поэтому молча пропустить кусок кода не может. Кроме Python ничего не нужно.
"""
import re, struct
from collections import Counter

SIMPLE = {'V': 'void', 'Z': 'boolean', 'B': 'byte', 'S': 'short', 'C': 'char', 'I': 'int', 'J': 'long', 'F': 'float', 'D': 'double'}

# Сколько слов по 16 бит занимает команда. Команд 0xfa–0xff здесь нет нарочно: они вызывают код в обход обычных вызовов, в моде их быть не должно
WIDTH = {}
for words, codes in {
    1: [0x00, 0x01, 0x04, 0x07, *range(0x0a, 0x13), 0x1d, 0x1e, 0x21, 0x27, 0x28, *range(0x7b, 0x90), *range(0xb0, 0xd0)],
    2: [0x02, 0x05, 0x08, 0x13, 0x15, 0x16, 0x19, 0x1a, 0x1c, 0x1f, 0x20, 0x22, 0x23, 0x29, *range(0x2d, 0x3e), *range(0x44, 0x6e),
        *range(0x90, 0xb0), *range(0xd0, 0xe3)],
    3: [0x03, 0x06, 0x09, 0x14, 0x17, 0x1b, 0x24, 0x25, 0x26, 0x2a, 0x2b, 0x2c, *range(0x6e, 0x73), *range(0x74, 0x79)],
    5: [0x18],
}.items(): WIDTH.update(dict.fromkeys(codes, words))

# Команды, которые кладут результат в регистр. NARROW: номер регистра записан в четырёх битах, PAIR: результат занимает и следующий регистр
WRITES = {*range(0x01, 0x0e), *range(0x12, 0x1d), 0x20, 0x21, 0x22, 0x23, *range(0x2d, 0x32), *range(0x44, 0x4b), *range(0x52, 0x59),
          *range(0x60, 0x67), *range(0x7b, 0xe3)}
NARROW = {0x01, 0x04, 0x07, 0x12, 0x20, 0x21, 0x23, *range(0x52, 0x59), *range(0x7b, 0x90), *range(0xb0, 0xd8)}
PAIR = {0x04, 0x05, 0x06, 0x0b, *range(0x16, 0x1a), 0x45, 0x53, 0x61, 0x7d, 0x7e, 0x80, 0x81, 0x83, 0x86, 0x88, 0x89, 0x8b,
        *range(0x9b, 0xa6), *range(0xab, 0xb0), *range(0xbb, 0xc6), *range(0xcb, 0xd0)}
# В параметре такого вида видно, какая именно строка или какой класс туда передан
TOLD = {'Ljava/lang/String;', 'Ljava/lang/CharSequence;', 'Ljava/lang/Class;', 'Ljava/lang/Object;'}


def human(kind):
    """Имя типа как в исходниках: Ljava/net/URL; это java.net.URL, а [I это int[]."""
    name = kind.lstrip('[')
    return (SIMPLE.get(name) or name[1:-1].replace('/', '.')) + '[]' * (len(kind) - len(name))


def signed(value, bits):
    return value - (1 << bits) if value >> bits - 1 else value


class Code:
    """Один файл classes.dex."""

    def __init__(self, data):
        self.data = data
        if not re.match(rb'dex\n0(3[5-9]|40)\0', data) or self.number(0x20) != len(data): raise ValueError('это не целый файл кода Android')
        n = struct.unpack_from('<12I', data, 0x38)
        self.strings = [self.string(self.number(n[1] + 4 * i)) for i in range(n[0])]
        self.types = [self.strings[self.number(n[3] + 4 * i)] for i in range(n[2])]
        self.protos = [struct.unpack_from('<3I', data, n[5] + 12 * i) for i in range(n[4])]
        self.fields = [struct.unpack_from('<HHI', data, n[7] + 8 * i) for i in range(n[6])]
        self.methods = [struct.unpack_from('<HHI', data, n[9] + 8 * i) for i in range(n[8])]
        self.classes, self.parents, self.members, self.virtual, self.bodies = [], {}, set(), {}, []
        for i in range(n[10]):
            kind, _, parent, faces, _, _, inside, _ = struct.unpack_from('<8I', data, n[11] + 32 * i)
            kind = self.types[kind]
            self.classes.append(kind)
            self.parents[kind] = (self.types[parent] if parent != 0xffffffff else None, self.list(faces))
            self.open(kind, inside)

    def number(self, at):
        return struct.unpack_from('<I', self.data, at)[0]

    def string(self, at):
        while self.data[at] & 128: at += 1
        return self.data[at + 1:self.data.index(0, at + 1)].replace(b'\xc0\x80', b'\0').decode('utf-8', 'surrogatepass')

    def list(self, at):
        return [self.types[i] for i in struct.unpack_from(f'<{self.number(at)}H', self.data, at + 4)] if at else []

    def leb(self, at):
        """Число переменной длины: по семь бит в байте. Отвечает числом, местом за ним и числом байтов."""
        value = n = 0
        while True:
            byte = self.data[at + n]
            value |= (byte & 127) << 7 * n
            n += 1
            if byte < 128: return value, at + n, n

    def open(self, kind, at):
        """Поля и методы одного класса."""
        if not at: return
        counts = []
        for _ in range(4):
            n, at, _ = self.leb(at)
            counts.append(n)
        for n in counts[:2]:
            i = 0
            for _ in range(n):
                step, at, _ = self.leb(at)
                i += step
                at = self.leb(at)[1]
                self.members.add((kind, 'field', self.fields[i][1:]))
        for sort, n in enumerate(counts[2:]):
            i = 0
            for _ in range(n):
                step, at, _ = self.leb(at)
                i += step
                flags, at, _ = self.leb(at)
                code, at, _ = self.leb(at)
                self.members.add((kind, 'method', self.methods[i][1:]))
                if sort: self.virtual.setdefault(kind, []).append(self.methods[i][1:])
                self.bodies.append((i, flags, code))

    def owner(self, kind, sort, member):
        """Чьё это на самом деле. Своё: None. Унаследованное от Android: класс Android, ведь this.startActivity() это тоже вызов Android."""
        while kind in self.parents:
            parent, faces = self.parents[kind]
            if any((k, sort, member) in self.members for k in [kind, *faces]): return None
            kind = parent
        return kind

    def hidden(self, kind):
        """Методы Android, которые класс отдаёт через интерфейс мода: [(класс Android, метод)].

        Пусть класс происходит от Activity и обещает интерфейсу мода метод startActivity, а сам его не пишет. Тогда вызов интерфейса это
        вызов Android, хотя по имени он выглядит своим.
        """
        chain, faces = [], []
        while kind in self.parents:
            chain.append(kind)
            faces += self.parents[kind][1]
            kind = self.parents[kind][0]
        if not kind or kind == 'Ljava/lang/Object;': return []
        out = {}
        while faces:
            face = faces.pop()
            if face not in self.parents: continue
            faces += self.parents[face][1]
            for member in self.virtual.get(face, []):
                if not any((k, 'method', member) in self.members for k in chain): out[member] = 1
        return [(kind, member) for member in out]

    def steps(self, code):
        """Команды метода по одной: место, номер команды, её слова."""
        size = self.number(code + 12)
        all = struct.unpack_from(f'<{size}H', self.data, code + 16)
        at = 0
        while at < size:
            first = all[at]
            # Таблицы посреди кода: два вида таблиц для switch и готовые данные для массива
            if first == 0x0100: at += all[at + 1] * 2 + 4
            elif first == 0x0200: at += all[at + 1] * 4 + 2
            elif first == 0x0300: at += (all[at + 1] * (all[at + 2] | all[at + 3] << 16) + 1) // 2 + 4
            elif first & 255 not in WIDTH: raise ValueError(f'незнакомая команда {first & 255:#x}')
            else:
                yield at, first & 255, all[at:at + WIDTH[first & 255]]
                at += WIDTH[first & 255]
        if at != size: raise ValueError('код метода кончился посреди команды')

    def joins(self, code):
        """Места, куда можно прыгнуть из другого места метода. Что лежит в регистрах, там заранее неизвестно."""
        size = self.number(code + 12)
        all = struct.unpack_from(f'<{size}H', self.data, code + 16)
        out = set()
        for at, op, w in self.steps(code):
            if op == 0x28: out.add(at + signed(w[0] >> 8, 8))
            elif op == 0x29 or 0x32 <= op <= 0x3d: out.add(at + signed(w[1], 16))
            elif op == 0x2a: out.add(at + signed(w[1] | w[2] << 16, 32))
            elif op in (0x2b, 0x2c):
                table = at + signed(w[1] | w[2] << 16, 32)
                n = all[table + 1]
                first = table + (4 if op == 0x2b else 2 + 2 * n)
                out |= {at + signed(all[first + 2 * i] | all[first + 2 * i + 1] << 16, 32) for i in range(n)}
        tries = struct.unpack_from('<H', self.data, code + 6)[0]
        if not tries: return out
        lists, at, _ = self.leb(code + 16 + 2 * (size + size % 2) + 8 * tries)
        for _ in range(lists):
            n, at, bytes = self.leb(at)
            n = signed(n, 7 * bytes)
            for _ in range(abs(n)):
                at = self.leb(at)[1]
                where, at, _ = self.leb(at)
                out.add(where)
            if n <= 0:
                where, at, _ = self.leb(at)
                out.add(where)
        return out

    def uses(self):
        """Все обращения: сколько раз встретилось (место, чьё, что, имя).

        Место: класс и метод, в котором стоит обращение. Чьё: out значит чужой код, то есть Android, Java или TikTok, own значит вызов
        своего же метода, has значит, что такой метод у самого места есть. Имя: класс и метод с видами параметров, без известных значений.
        """
        out, called = Counter(), set()
        for kind in self.classes:
            parent, faces = self.parents[kind]
            for word, names in ('extends', [parent] if parent else []), ('implements', faces):
                for name in names:
                    if name not in self.parents and name != 'Ljava/lang/Object;': out[human(kind), 'out', f'{word} {human(name)}', f'{human(name)}.{word}'] += 1
            for real, (proto, name) in self.hidden(kind):
                full = f'{human(real)}.{self.strings[name]}({self.words(proto)})'
                out[f'{human(kind)}.{self.strings[name]}', 'out', full, full] += 1
        for i, flags, code in self.bodies:
            kind, proto, name = self.methods[i]
            kind, name = human(self.types[kind]), self.strings[name]
            place = f'{kind}.{name}'
            full = f'{name}({self.words(proto)})'
            out[kind, 'has', full, full] += 1
            if flags & 0x100: out[place, 'out', f'native {place}', f'{kind}.{full}'] += 1
            if not code: continue
            joins, known = self.joins(code), {}
            for at, op, w in self.steps(code):
                if at in joins: known = {}
                if 0x6e <= op <= 0x72 or 0x74 <= op <= 0x78:
                    called.add(w[1])
                    out[place, *self.call(op, w, known)] += 1
                elif 0x52 <= op <= 0x6d:
                    kind, *member = self.fields[w[1]]
                    kind = self.owner(self.types[kind], 'field', tuple(member))
                    full = f'{human(kind)}.{self.strings[member[1]]}' if kind else ''
                    if kind: out[place, 'out', full + (' =' if 0x59 <= op <= 0x5f or op >= 0x67 else ''), full] += 1
                self.keep(op, w, known)
        lost = [m for i, m in enumerate(self.methods) if i not in called and self.types[m[0]] not in self.parents]
        if lost: raise ValueError('не нашлось, кто вызывает ' + ', '.join(f'{human(self.types[k])}.{self.strings[n]}' for k, _, n in lost))
        return out

    def words(self, proto, told=lambda i, kind: None):
        """Параметры метода через запятую."""
        out, at = [], 0
        for kind in self.list(self.protos[proto][2]):
            out.append(told(at, kind) or human(kind).rsplit('.', 1)[-1])
            at += 2 if kind in 'JD' else 1
        return ', '.join(out)

    def call(self, op, w, known):
        """Вызов: чей метод, как называется и что ему передают, если это записано прямо в коде. Последним то же имя без известных значений."""
        regs = [w[2] & 15, w[2] >> 4 & 15, w[2] >> 8 & 15, w[2] >> 12, w[0] >> 8 & 15][:w[0] >> 12] if op < 0x73 else range(w[2], w[2] + (w[0] >> 8))
        kind, *member = self.methods[w[1]]
        real = self.owner(self.types[kind], 'method', tuple(member))
        # У обычного метода первым идёт сам объект, у статического его нет
        regs = regs if op in (0x71, 0x77) else regs[1:]
        words = self.words(member[0], lambda i, kind: known.get(regs[i]) if kind in TOLD else None)
        kind, name = human(real or self.types[kind]), self.strings[member[1]]
        plain = f'{kind}.{"new" if name == "<init>" else name}({self.words(member[0])})'
        return 'out' if real else 'own', (f'new {kind}' if name == '<init>' else f'{kind}.{name}') + f'({words})', plain

    def keep(self, op, w, known):
        """Следит, в каком регистре лежит известная строка или класс."""
        if op in WRITES:
            to = w[1] if op in (0x03, 0x06, 0x09) else w[0] >> 8 & (15 if op in NARROW else 255)
            what = None
            if op == 0x1a: what = f'"{self.strings[w[1]]}"'
            elif op == 0x1b: what = f'"{self.strings[w[1] | w[2] << 16]}"'
            elif op == 0x1c: what = human(self.types[w[1]]) + '.class'
            elif op in (0x07, 0x08, 0x09): what = known.get({0x07: w[0] >> 12, 0x08: w[-1], 0x09: w[-1]}[op])
            known.pop(to, None)
            if op in PAIR: known.pop(to + 1, None)
            if what: known[to] = what
        # После возврата, ошибки и прыжка следующая команда начинается с чистого листа
        if op in (0x0e, 0x0f, 0x10, 0x11, 0x27, 0x28, 0x29, 0x2a): known.clear()
