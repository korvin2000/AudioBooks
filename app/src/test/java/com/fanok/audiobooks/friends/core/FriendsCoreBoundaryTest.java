package com.fanok.audiobooks.friends.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.Test;

/**
 * The core is plain Java that the JVM tests run as is: no Android, no OkHttp, and nothing of the app outside it, so
 * the network, storage and screens build on it and never the other way round.
 */
public class FriendsCoreBoundaryTest {

    private static final String CORE = "com.fanok.audiobooks.friends.core";
    private static final Pattern FOREIGN = Pattern.compile(
            "\\b(?:android|androidx|okhttp3)\\.\\w|\\bcom\\.fanok\\.audiobooks\\.(?!friends\\.core\\b)\\w");

    @Test
    public void coreReachesNothingOfAndroidOrTheApp() throws IOException {
        Path sources = Paths.get("src/main/java");
        assertTrue("run from the app module: " + sources.toAbsolutePath(), Files.isDirectory(sources));
        Path core = sources.resolve(CORE.replace('.', '/'));
        List<Path> files;
        try (Stream<Path> walk = Files.walk(core)) {
            files = walk.filter(f -> f.toString().endsWith(".java")).collect(Collectors.toList());
        }
        assertTrue("core sources: " + core, files.size() > 5);
        List<String> found = new ArrayList<>();
        for (Path f : files) {
            Matcher m = FOREIGN.matcher(new String(Files.readAllBytes(f), StandardCharsets.UTF_8));
            while (m.find()) {
                found.add(f.getFileName() + ": " + m.group());
            }
        }
        assertEquals(new ArrayList<String>(), found);
    }
}
