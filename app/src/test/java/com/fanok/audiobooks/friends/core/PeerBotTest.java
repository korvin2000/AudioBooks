package com.fanok.audiobooks.friends.core;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.Test;

/**
 * A second phone for a check on a device: a bot that asks the human named {@code FRIENDS_BOT_NICK} with the add code
 * {@code FRIENDS_BOT_CODE} to be friends on the relay {@code FRIENDS_BOT_RELAY}, then publishes a status "playing"
 * and its lists with their cards, through the app's own logic. Its identity comes from {@code FRIENDS_BOT_SEED}
 * ("bot" by default), so every run is the same participant: it reads itself back first, as a restored install, and
 * goes on from there. {@code FRIENDS_POW}: the relay's proof of work (22 by default). Skipped without the three.
 */
public class PeerBotTest {

    private static final String[] ADJECTIVES = {"Тихий", "Последний", "Северный", "Красный", "Забытый", "Ночной",
            "Старый", "Белый", "Далёкий", "Летний"};
    private static final String[] NOUNS = {"дом", "берег", "ветер", "город", "сад", "остров", "лес", "путь", "свет",
            "мост"};
    private static final String[] FIRST = {"Анна", "Борис", "Вера", "Глеб", "Дарья", "Евгений", "Жанна", "Захар",
            "Ирина", "Кирилл", "Лидия", "Марк"};
    private static final String[] LAST = {"Морозов", "Соколова", "Лебедев", "Ковалёва", "Орлов", "Зайцева",
            "Волков", "Павлова", "Никитин", "Фёдорова", "Белов", "Тарасова"};

    private static String setting(String name, String otherwise) {
        String v = RelayLiveTest.setting(name);
        return v == null || v.isEmpty() ? otherwise : v;
    }

    private static Card book(int i, String title) throws TrException {
        String person = FIRST[i % FIRST.length] + " " + LAST[(i * 7) % LAST.length];
        String slug = Bytes.hex(Arrays.copyOf(Bytes.sha256(Bytes.utf8(title)), 5));
        return Card.book("https://akniga.org/" + slug + "-kniga-" + i, title, person,
                FIRST[(i + 3) % FIRST.length] + " " + LAST[(i * 5 + 1) % LAST.length],
                "https://akniga.org/uploads/media/topic/2025/" + slug + ".jpg", i % 3 == 0 ? "Фантастика"
                        : i % 3 == 1 ? "Детектив" : "Классика", (5 + i % 9) + ":" + (10 + i % 50) + ":00");
    }

    /** {@code s} with a Latin spelling after it: the test's output may lose Cyrillic on the way to the report. */
    private static String shown(String s) {
        String from = "абвгдеёжзийклмнопрстуфхцчшщъыьэюя";
        String[] to = {"a", "b", "v", "g", "d", "e", "e", "zh", "z", "i", "y", "k", "l", "m", "n", "o", "p", "r", "s",
                "t", "u", "f", "kh", "ts", "ch", "sh", "shch", "", "y", "", "e", "yu", "ya"};
        StringBuilder latin = new StringBuilder();
        for (char c : s.toCharArray()) {
            int i = from.indexOf(Character.toLowerCase(c));
            String l = i < 0 ? String.valueOf(c) : to[i];
            latin.append(Character.isUpperCase(c) && !l.isEmpty() ? Character.toUpperCase(l.charAt(0)) + l.substring(1)
                    : l);
        }
        return latin.toString().equals(s) ? s : s + " [" + latin + "]";
    }

    private static String relation(int r) {
        return r == Peer.FRIEND ? "FRIEND" : r == Peer.OUTGOING ? "OUTGOING" : r == Peer.INCOMING ? "INCOMING" : "NONE";
    }

    @Test
    public void bot() throws Exception {
        String url = setting("FRIENDS_BOT_RELAY", "");
        String human = setting("FRIENDS_BOT_NICK", "");
        String code = setting("FRIENDS_BOT_CODE", "");
        assumeTrue("FRIENDS_BOT_RELAY, FRIENDS_BOT_NICK, FRIENDS_BOT_CODE not set",
                !url.isEmpty() && !human.isEmpty() && !code.isEmpty());
        int bits = Integer.parseInt(setting("FRIENDS_POW", String.valueOf(Identity.POW_BITS)));
        String name = setting("FRIENDS_BOT_NAME", "Бот Тест");
        byte[] master = Bytes.sha256(Bytes.utf8("tropa peer bot|" + setting("FRIENDS_BOT_SEED", "bot")));
        Keys keys = new Keys(master);
        MemoryLocal local = new MemoryLocal();
        Sync.create(local, master, name);
        local.value(Sync.POW, Identity.solve(keys.pk, bits));
        // the same install every run: its own status from the last run is no other install's
        byte[] install = Arrays.copyOf(Bytes.sha256(master, Bytes.utf8("install")), 4);
        Sync sync = new Sync(local, keys, install, System::currentTimeMillis, () -> {
        });
        sync.restored(); // reads itself back before publishing anything
        RelayLiveTest.Meter node = new RelayLiveTest.Meter(request -> RelayLiveTest.post(url, request));
        for (int i = 0; i < 6 && !sync.registered(); i++) {
            sync.round(node, false);
        }
        assertTrue("registered", sync.registered());
        if (!sync.nick().equals(name)) {
            sync.nick(name);
        }
        AddCode own = AddCode.of(keys.pk, keys.codeSecret(sync.code()));
        System.out.println("bot: " + shown(name) + "#" + own.toString().substring(0, 4) + ", add code " + own);

        Sync.Added added = sync.add(node, human, code);
        System.out.println("adding " + shown(human) + " " + code + ": " + added);
        assertTrue("the human is not on this relay under that name and code: " + added,
                added == Sync.Added.DONE || added == Sync.Added.ALREADY);
        AddCode theirs = AddCode.parse(code);
        byte[] pk = null;
        for (Identity id : local.identities.values()) {
            if (theirs.matches(id.pk) && id.nick.equalsIgnoreCase(human.trim())) {
                pk = id.pk;
            }
        }

        Card playing = Card.book("https://akniga.org/strugackie-arkadiy-i-boris-piknik-na-obochine",
                "Пикник на обочине", "Аркадий и Борис Стругацкие", "Олег Булдаков",
                "https://akniga.org/uploads/media/topic/2016/01/24/piknik-na-obochine.jpg", "Фантастика", "07:12:00");
        sync.status(new Status(Status.PLAYING, 5, false, playing.ref(), 65535 * 37 / 100, 0,
                Collections.<Field>emptyList()), System.currentTimeMillis() / 1000, playing);
        int today = Shelf.day(System.currentTimeMillis() / 1000);
        List<Card> cards = new ArrayList<>();
        Map<Integer, List<Shelf.Entry>> lists = new HashMap<>();
        for (int list = 0; list < Shelf.LISTS; list++) {
            lists.put(list, new ArrayList<Shelf.Entry>());
        }
        for (int i = 0; i < 60; i++) {
            Card c = book(i, ADJECTIVES[i % 10] + " " + NOUNS[(i / 10 + i) % 10] + ", книга " + (i + 1));
            cards.add(c);
            lists.get(Shelf.FAVORITES).add(new Shelf.Entry(c.ref(), Shelf.UNKNOWN, today - i % 30));
        }
        cards.add(playing);
        lists.get(Shelf.HISTORY).add(new Shelf.Entry(playing.ref(), 37, today));
        for (int i = 1; i < 25; i++) {
            Card c = book(100 + i, NOUNS[i % 10].substring(0, 1).toUpperCase(Locale.ROOT) + NOUNS[i % 10].substring(1)
                    + " у моря, том " + i);
            cards.add(c);
            lists.get(Shelf.HISTORY).add(new Shelf.Entry(c.ref(), (i * 23) % 101, today - (i * 30) / 25));
        }
        for (int i = 0; i < 6; i++) {
            for (int kind : new int[] {Card.AUTHOR, Card.NARRATOR}) {
                String first = FIRST[(i * 2 + kind) % FIRST.length];
                String last = LAST[(i * 3 + kind * 5) % LAST.length];
                Card c = Card.person(kind, last.toLowerCase(Locale.ROOT) + "|" + first.substring(0, 1)
                        .toLowerCase(Locale.ROOT), first + " " + last, "https://akniga.org/"
                        + (kind == Card.AUTHOR ? "author" : "performer") + "/" + Bytes.hex(Bytes.utf8(last)).substring(0, 12));
                cards.add(c);
                lists.get(kind == Card.AUTHOR ? Shelf.AUTHORS : Shelf.NARRATORS)
                        .add(new Shelf.Entry(c.ref(), Shelf.UNKNOWN, today - i * 4));
            }
        }
        sync.lists(lists, cards, null);
        for (int round = 1; round <= 10; round++) {
            sync.round(node, false);
            Peer p = pk == null ? null : local.peer(pk);
            System.out.println("round " + round + ": " + shown(human) + " is " + relation(p == null ? Peer.NONE : p.relation())
                    + (sync.unpublished() ? ", something still to publish" : ", everything acknowledged"));
            if (!sync.unpublished()) {
                break;
            }
        }
        System.out.println("totals: " + node);
        assertFalse("everything published", sync.unpublished());
    }
}
