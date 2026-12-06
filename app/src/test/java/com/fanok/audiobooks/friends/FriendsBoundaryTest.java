package com.fanok.audiobooks.friends;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.Test;

/**
 * The friends network plugs into the app at App.onCreate, through its facade, and its screens at the drawer: the entry
 * (MainPresenter) and its counter (MainActivity), and at the book's screen: «Посоветовать другу» (BookActivity). Inside, it never reaches the cloud sync module, and never wears the
 * browser disguise the site clients use: its requests say they are {@code tropa/1}.
 */
public class FriendsBoundaryTest {

    private static final String MODULE = "com.fanok.audiobooks.friends";
    private static final List<String> ALLOWED = Arrays.asList("com/fanok/audiobooks/App.java",
            "com/fanok/audiobooks/activity/BookActivity.java", "com/fanok/audiobooks/activity/MainActivity.java",
            "com/fanok/audiobooks/presenter/MainPresenter.java");

    private static String read(Path file) {
        try {
            return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<Path> sources(Path root) throws IOException {
        try (Stream<Path> files = Files.walk(root)) {
            return files.filter(f -> f.toString().endsWith(".java")).collect(Collectors.toList());
        }
    }

    @Test
    public void onlyTheAppClassReachesIntoTheModule() throws IOException {
        Path sources = Paths.get("src/main/java");
        assertTrue("run from the app module: " + sources.toAbsolutePath(), Files.isDirectory(sources));
        Path module = sources.resolve(MODULE.replace('.', '/'));
        List<String> users = new ArrayList<>();
        for (Path f : sources(sources)) {
            if (!f.startsWith(module) && read(f).contains(MODULE)) {
                users.add(sources.relativize(f).toString().replace('\\', '/'));
            }
        }
        Collections.sort(users);
        assertEquals(ALLOWED, users);
    }

    @Test
    public void theModuleKeepsToItself() throws IOException {
        Path module = Paths.get("src/main/java").resolve(MODULE.replace('.', '/'));
        List<String> found = new ArrayList<>();
        for (Path f : sources(module)) {
            String text = read(f);
            for (String banned : new String[] {"com.fanok.audiobooks.sync", "BrowserHeaders", "USER_AGENT",
                    "ProxySelector.getDefault", "getOkHttpClient"}) {
                if (text.contains(banned)) {
                    found.add(f.getFileName() + ": " + banned);
                }
            }
        }
        assertEquals(new ArrayList<String>(), found);
    }
}
