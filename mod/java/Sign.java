/** Запускает apksigner. После --ks стоит имя переменной окружения с путём к ключу: русские буквы в командной строке Java на Windows теряет. */
public class Sign {
    public static void main(String[] a) throws Exception {
        String[] b = a.clone();
        for (int i = 1; i < b.length; i++) if (b[i - 1].equals("--ks")) {
            b[i] = System.getenv(b[i]);
            if (b[i] == null || !new java.io.File(b[i]).isFile()) throw new IllegalStateException("нет файла ключа подписи");
        }
        Class.forName("com.android.apksigner.ApkSignerTool").getMethod("main", String[].class).invoke(null, (Object) b);
    }
}
