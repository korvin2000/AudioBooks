package com.fanok.audiobooks;

/**
 * The source offers the book only as a video (a YouTube upload where its audio player would be): its page is there,
 * nothing on it plays here, and asking again gets the same page. Handled as a {@link BookRemovedException} (not
 * repeated, downloaded chapters still play), told apart only by its message.
 */
public class VideoOnlyException extends BookRemovedException {

    /** {@code video}: what the page shows instead of the audio, for the report. */
    public VideoOnlyException(String url, String video) {
        super(url + " (only a video: " + video + ")");
    }
}
