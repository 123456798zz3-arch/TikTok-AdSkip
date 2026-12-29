package app.adskip;

import java.util.*;

/** Адрес сайта в речи, где звучит рекламная фраза, опечатки чтения. */
public class SpeechTest {
    static int good, bad;

    static void check(String name, boolean ok, Object got) {
        if (ok) good++;
        else {
            bad++;
            System.out.println("НЕТ " + name + ": " + got);
        }
    }

    public static void main(String[] a) {
        Speech.Model plain = new Speech.Model("0");
        String[] site = {"на мультикаст точка джи джи", "заходи на растер точка джиджи", "сайт бла точка ру там", "заходи на bigballs.gg", "example.com", "ТОЧКА КОМ", "ай пи кют точка пв", "переходи на playerok.com, там"},
            not = {"у меня теперь карточка онлайн", "це точка твій хід наступний", "ленточка фан клуба порвалась", "крапка і точка мій друже", "это крайняя точка россии", "точка роста", "точка комната", "версия 1.21 вышла", "и точка", "она сказала точка руками не трогать", "точка гоголь", "т.е. так", "отточка руля", "это конец.Меня зовут", "сказал он.Мельница"};
        for (String s : site) check("адрес: " + s, plain.score(s) == 3, plain.score(s));
        for (String s : not) check("не адрес: " + s, plain.score(s) == 0, plain.score(s));
        // Строка без пробелов не должна подвесить поиск адреса.
        StringBuilder huge = new StringBuilder();
        for (int i = 0; i < 20000; i++) huge.append(i % 7 == 0 ? '-' : 'a');
        long since = System.nanoTime();
        plain.score(huge.toString());
        check("длинная строка", System.nanoTime() - since < 1_500_000_000L, (System.nanoTime() - since) / 1_000_000 + " мс");
        String[][] same = {{"shevpudge", "shevdddge"}, {"shevpudge", "shavpude"}, {"shevpudge", "shevpu"}, {"multicast", "cmulticast"}}, other = {{"shevpudge", "multicast"}, {"которые", "корабли"}, {"привет", "приз"}, {"играешь", "играла"}};
        for (String[] p : same) check("опечатка " + p[0] + " " + p[1], Words.typo(p[0], p[1]), "");
        for (String[] p : other) check("разные " + p[0] + " " + p[1], !Words.typo(p[0], p[1]), "");
        System.out.println("верно " + good + ", неверно " + bad);
        System.exit(bad == 0 ? 0 : 1);
    }
}
