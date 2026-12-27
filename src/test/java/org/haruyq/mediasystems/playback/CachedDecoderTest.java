package org.haruyq.mediasystems.playback;

import static org.junit.jupiter.api.Assertions.*;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CachedDecoderTest {
    @TempDir
    Path temp;

    @Test
    void acceptsOnlyExistingLocalInputsIncludingSeparateAudio() throws Exception {
        URI video = Files.createFile(temp.resolve("video.mp4")).toUri();
        URI audio = Files.createFile(temp.resolve("audio.m4a")).toUri();
        var prepared = new NativeMediaResolver.Prepared(video, false).audio(audio);
        assertDoesNotThrow(() -> CachedDecoder.validate(prepared));
        assertThrows(IllegalArgumentException.class, () -> CachedDecoder.validate(
                new NativeMediaResolver.Prepared(URI.create("https://example.com/video.mp4"), false)));
        assertThrows(IllegalArgumentException.class, () -> CachedDecoder.validate(
                prepared.audio(URI.create("https://example.com/a"))));
        assertThrows(IllegalArgumentException.class, () -> CachedDecoder.validate(
                new NativeMediaResolver.Prepared(temp.resolve("missing.mp4").toUri(), false)));
        assertThrows(IllegalArgumentException.class, () -> CachedDecoder.validate(
                new NativeMediaResolver.Prepared(video, true)));
    }

    @Test
    void decodesThroughItsSpanFromTheFirstTimestamp() {
        long maxMillis = 7_200_000;
        CachedDecoder.Span span = new CachedDecoder.Span(maxMillis);
        assertFalse(span.beyond(5_000_000));
        assertFalse(span.beyond(5_000_000 + maxMillis * 1000 - 1));
        assertTrue(span.beyond(5_000_000 + maxMillis * 1000));
    }
}
