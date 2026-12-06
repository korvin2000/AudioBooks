package com.fanok.audiobooks;

/**
 * The source refuses to play the book for now, and says so itself (akniga's player answer {@code {"error":true}}
 * without a reason, which its own page shows as «Аудиокнига временно недоступна»): its page is there, the site has
 * not changed and has not taken the book down. Asking again at once gets the same answer; later it may play again.
 */
public class BookUnavailableException extends IllegalStateException {

    public BookUnavailableException(String url) {
        super(url);
    }
}
