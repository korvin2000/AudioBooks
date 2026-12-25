package com.fanok.audiobooks.search;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * Two spellings of one word beyond a typo: its case and number forms ("братьев" and "братья") and the same name in the
 * other script ("Potter" and "Поттер"). Both take words in the search form ({@link TextNorm#tokens}) and need no
 * dictionary: a wrong "yes" costs one more card at the end of the list.
 */
final class WordForms {

    /** Endings of declension alone, Russian and Ukrainian: "дэвид" is no form of "дэви", nor "кингс" of "кинг". */
    private static final Set<String> ENDINGS = new HashSet<>(Arrays.asList("",
            "а", "я", "о", "е", "ы", "и", "у", "ю", "й", "ь", "х", "м",
            "ой", "ей", "ом", "ем", "ам", "ям", "ах", "ях", "ов", "ев", "ый", "ий", "ая", "яя", "ое", "ее",
            "ые", "ие", "ую", "юю", "ым", "им", "ых", "их", "ью", "ья", "ье", "ьи",
            "ого", "его", "ому", "ему", "ыми", "ими", "ами", "ями", "ьев", "ьям", "ьях",
            "і", "ї", "є", "ів", "їв", "ою", "ею", "ій", "іх"));
    /** After these "и" is the ending of a hard stem too ("рука", "руки"); after others it is the stem's own letter. */
    private static final String BEFORE_I = "гкхжчшщ";

    private static final String CYRILLIC = "абвгдежзийклмнопрстуфхцчшщъыьэюяіїєґў";
    private static final String[] LATIN = {"a", "b", "v", "g", "d", "e", "j", "z", "i", "i", "k", "l", "m", "n", "o",
            "p", "r", "s", "t", "u", "v", "g", "ts", "k", "s", "sk", "", "i", "", "e", "iu", "ia", "i", "i", "e", "g",
            "u"};
    /**
     * Latin spellings brought to the letters of {@link #LATIN}, in this order: "ch" is к and ч alike, h is г and х, f is
     * в and ф ("Stephen", "Стивен").
     */
    private static final String[][] SOUNDS = {{"shch", "sk"}, {"sch", "s"}, {"tch", "k"}, {"sh", "s"}, {"ch", "k"},
            {"zh", "j"}, {"kh", "g"}, {"ph", "v"}, {"f", "v"}, {"th", "t"}, {"ck", "k"}, {"oo", "u"}, {"ee", "i"},
            {"ce", "se"}, {"ci", "si"}, {"cy", "si"}, {"c", "k"}, {"q", "k"}, {"w", "v"}, {"x", "ks"}, {"h", "g"}, {"y", "i"}};

    private WordForms() {
    }

    /**
     * Forms of one word: a common beginning of three letters or more, both rests an ending of declension. A beginning of
     * three letters is one word's only when a rest is empty or both are one letter ("кот" and "кота", "дюна" and
     * "дюны"). э and е are one letter here.
     */
    static boolean sameStem(String a, String b) {
        String x = a.replace('э', 'е');
        String y = b.replace('э', 'е');
        int common = 0;
        while (common < Math.min(x.length(), y.length()) && x.charAt(common) == y.charAt(common)) {
            common++;
        }
        for (int stem = common; stem >= 3 && stem >= common - 2; stem--) {
            String p = x.substring(stem);
            String q = y.substring(stem);
            if (!ENDINGS.contains(p) || !ENDINGS.contains(q)) {
                continue;
            }
            boolean sure = !p.equals("и") && !q.equals("и") || BEFORE_I.indexOf(x.charAt(stem - 1)) >= 0;
            if (stem >= 4 || sure && (p.isEmpty() || q.isEmpty() || p.length() == 1 && q.length() == 1)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The same name in Latin and in Cyrillic letters, as it sounds, with one letter off from five sounds and two from
     * nine ("harry" and "гарри", "chekhov" and "чехов"); false for two words of one script.
     */
    static boolean sameSound(String a, String b) {
        if (isLatin(a) == isLatin(b)) {
            return false;
        }
        String x = sound(a);
        String y = sound(b);
        int shorter = Math.min(x.length(), y.length());
        int off = shorter >= 9 ? 2 : shorter >= 5 ? 1 : 0;
        return shorter >= 3 && StringSim.osa(x, y, off) <= off;
    }

    private static boolean isLatin(String word) {
        char c = word.isEmpty() ? ' ' : word.charAt(0);
        return c >= 'a' && c <= 'z';
    }

    private static String sound(String word) {
        String s = word;
        if (isLatin(word)) {
            for (String[] pair : SOUNDS) {
                s = s.replace(pair[0], pair[1]);
            }
        } else {
            StringBuilder latin = new StringBuilder();
            for (int i = 0; i < word.length(); i++) {
                int at = CYRILLIC.indexOf(word.charAt(i));
                latin.append(at < 0 ? String.valueOf(word.charAt(i)) : LATIN[at]);
            }
            s = latin.toString();
        }
        StringBuilder out = new StringBuilder(); // a double letter sounds as one
        for (int i = 0; i < s.length(); i++) {
            if (i == 0 || s.charAt(i) != s.charAt(i - 1)) {
                out.append(s.charAt(i));
            }
        }
        return out.toString();
    }
}
