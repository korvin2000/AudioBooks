package com.fanok.audiobooks.source;

import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okio.ByteString;

/**
 * audio-lib.club (probed live, 2026-12-08): lis10book.com's engine ({@link Lis10book}) with a catalog of its own (other
 * totals, about 128 thousand books, partly the books of knizhin.net) and its own covers. Every HTML page is the site's
 * own Turnstile guard, so the app reads only its open JSON API, where an HTML answer is an error; a book is its public
 * page {@code /book/<slug>}, read as {@code /api/books/<slug>}.
 * <ul>
 * <li>books {@code /api/books} ({@code audio=full} is ignored: a book without audio is listed too, its playlist says
 * {@code blocked}), {@code &genre=<slug>}, sorts {@code sort=popular|rating|duration} (else newest), no periods,
 * {@code dur=short|medium|long}; 24 cards a page, without readers.</li>
 * <li>the books API ignores {@code q}: the book search is the header's suggestions {@code /api/search?q=<words>}, at
 * most 24 cards of a slug, title and author name (null for some), one page.</li>
 * <li>authors {@code /api/authors} and readers {@code /api/narrators}, 48 a page, their search {@code ?q=}; the books
 * of one {@code /api/authors/<slug>}, a series {@code /api/series/<slug>}, genres {@code /api/genres}.</li>
 * <li>book {@code /api/books/<slug>} (its {@code narrators} often join the readers of the book's other narrations),
 * {@code /similar}, {@code /comments} (all in one answer). Covers by slug ({@link Site#slugCovers}):
 * {@code /covers/<slug>/thumb.webp?v=2}, {@code full.webp?v=2}.</li>
 * <li>chapters {@code /api/p/<slug>}: each {@code src} a relative {@code /api/s/<token>.<signature>} (about 6 h, else
 * 403) that answers 302 to a signed MP3 on s2.knizhin.net, which answers 403 without a Referer of the site: the
 * default one, the book page, goes along with the redirect. The token is base64 of {@code <chapter id>.<expiry ms>},
 * so the chapter id names the file across signatures ({@link #mediaFileName}). A taken-down book is
 * {@code blocked}.</li>
 * </ul>
 */
public final class AudioLib extends Lis10book {

    public static final String SERVER = "https://audio-lib.club";
    public static final String INDEX = SERVER + "/api/books?audio=full";
    public static final String GENRES = SERVER + "/api/genres";
    public static final String AUTHORS = SERVER + "/api/authors";
    public static final String READERS = SERVER + "/api/narrators";
    /** The header's suggestions: the book search. */
    public static final String SUGGESTIONS = SERVER + "/api/search?q=";

    /** {@code /api/s/<base64 of "<chapter id>.<expiry ms>">.<signature>}. */
    private static final Pattern SIGNED = Pattern.compile("^" + Pattern.quote(SERVER) + "/api/s/([A-Za-z0-9+/=_-]+)\\.");

    public AudioLib() {
        super(new Site(SERVER, "/book/", SERVER + "/covers/").suggestionSearch().slugCovers());
    }

    @Override
    public String referer() {
        return SERVER + "/";
    }

    /** The chapter id inside the signed token: a fresh playlist signs the same file anew every time. */
    @Override
    public String mediaFileName(String url) {
        Matcher m = url == null ? null : SIGNED.matcher(url);
        ByteString token = m != null && m.find() ? ByteString.decodeBase64(m.group(1)) : null;
        String plain = token == null ? "" : token.string(StandardCharsets.UTF_8);
        int dot = plain.lastIndexOf('.');
        return dot > 0 ? plain.substring(0, dot) : null;
    }
}
