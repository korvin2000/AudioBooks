package com.fanok.audiobooks;

/**
 * The source has the book without its audio (an e-book only: bookinfo's record with no audio files): its page is
 * there, nothing on it plays, and asking again gets the same page. Handled as a {@link BookRemovedException} (not
 * repeated, downloaded chapters still play), told apart only by its message: nobody took it down.
 */
public class NoAudioException extends BookRemovedException {

    public NoAudioException(String url) {
        super(url + " (no audio)");
    }
}
