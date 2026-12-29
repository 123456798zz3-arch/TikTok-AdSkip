package app.adskip;

/**
 * Реклама ли это место. Каждая примета из Traits умножается на свой вес, сумма даёт балл: больше нуля значит «скорее да».
 * У мест, найденных по монтажу, и у плашек, найденных по словам, веса разные: у вторых сюжет идёт дальше, и монтаж о них
 * ничего не говорит. Третьи веса выбирают самые точные края. Все подобраны на размеченных роликах и лежат в Weights.
 */
final class Verdict {
    /** С таким баллом место пропускаем, когда прочитано всё, что рядом с ним. */
    static final double LEAST = 2;

    /** Приметы из надписей. Пока текст не прочитан, о них ничего не известно. */
    private static final String[] TEXT = {"words", "brand", "mark", "name", "link", "talk", "fresh", "stuck", "sum", "empty", "leak", "barewords"};

    /** Модели оборотов: голос и надписи на плашке. */
    final Speech.Model voice, plate;
    private final Table scenes, words, edges;
    private final boolean[] text = new boolean[Traits.NAMES.length];

    /** Строки «примета вес», первая строка сдвиг. */
    private static final class Table {
        final double[] weights;
        final double base;

        Table(String table, String[] names) {
            weights = new double[names.length];
            String[] rows = table.trim().split("\n");
            base = Double.parseDouble(rows[0].trim());
            for (int i = 1; i < rows.length; i++) {
                String[] part = rows[i].trim().split(" ");
                weights[place(part[0], names)] = Double.parseDouble(part[1]);
            }
        }

        double sum(double[] x) {
            double sum = base;
            for (int i = 0; i < weights.length; i++) sum += weights[i] * x[i];
            return sum;
        }
    }

    Verdict(String scenes, String words, String edges, String voice, String plate) {
        this.scenes = new Table(scenes, Traits.NAMES);
        this.words = new Table(words, Traits.NAMES);
        this.edges = new Table(edges, Traits.EDGES);
        this.voice = new Speech.Model(voice);
        this.plate = new Speech.Model(plate);
        for (String name : TEXT) text[place(name, Traits.NAMES)] = true;
    }

    /** Веса, с которыми мод работает на телефоне. Разбираются при первом обращении, поэтому просим их не из главного потока. */
    static Verdict ready() {
        return Ready.ONE;
    }

    private static final class Ready {
        static final Verdict ONE = new Verdict(Weights.SCENES, Weights.WORDS, Weights.EDGES, String.join("", Weights.VOICE), String.join("", Weights.PLATE));
    }

    private static int place(String name, String[] names) {
        for (int i = 0; i < names.length; i++) if (names[i].equals(name)) return i;
        throw new IllegalArgumentException("нет приметы " + name);
    }

    double score(Traits t, boolean told) {
        return (told ? words : scenes).sum(t.x);
    }

    /** Балл по монтажу и голосу: насколько место похоже на рекламу ещё до чтения. */
    double early(Traits t) {
        double sum = scenes.base;
        for (int i = 0; i < text.length; i++) if (!text[i]) sum += scenes.weights[i] * t.x[i];
        return sum;
    }

    /** Насколько точны края. Сравнивать можно только варианты одной вставки. */
    double edge(Traits t) {
        return edges.sum(t.edge);
    }
}
