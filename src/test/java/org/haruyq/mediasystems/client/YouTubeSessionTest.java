package org.haruyq.mediasystems.client;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class YouTubeSessionTest {
    @Test
    void onlyDirectHttpsYouTubeVideosQualify() {
        for (String page : List.of("www.youtube.com/watch?v=abcdefghijk&t=5", "music.youtube.com/watch?x=1&v=abcdefghijk",
                "youtu.be/abcdefghijk", "m.youtube.com/shorts/abcdefghijk", "youtube.com/live/abcdefghijk")) {
            URI uri = URI.create("https://" + page);
            assertTrue(YouTubeSession.video(uri));
            assertNull(YouTubeSession.forPlayback(uri));
        }
        for (String page : List.of("http://youtube.com/watch?v=abcdefghijk", "https://evil.youtube.com/watch?v=abcdefghijk",
                "https://youtube.com.evil.test/watch?v=abcdefghijk", "https://me@youtube.com/watch?v=abcdefghijk",
                "https://youtube.com:444/watch?v=abcdefghijk", "https://www.youtube.com/playlist?list=a",
                "https://www.youtube.com/redirect?v=abcdefghijk", "https://youtu.be/abcdefghijk/other", "file:///a")) {
            assertFalse(YouTubeSession.video(URI.create(page)), page);
        }
    }

    @Test
    void leavingCancelsPlaybackAndPreventsReusingTheSession(@TempDir Path folder) throws Exception {
        Path file = Files.createFile(folder.resolve("cookies.txt"));
        YouTubeSession session = new YouTubeSession(file);
        var started = new CountDownLatch(1);
        var interrupted = new AtomicBoolean();
        Thread reader = new Thread(() -> {
            try {
                session.use(path -> {
                    started.countDown();
                    Thread.sleep(5000);
                    return "";
                });
            } catch (InterruptedException expected) {
                interrupted.set(true);
            } catch (IOException failed) {
                throw new AssertionError(failed);
            }
        });
        reader.start();
        assertTrue(started.await(3, TimeUnit.SECONDS));
        session.close();
        reader.join(3000);
        assertTrue(interrupted.get());
        assertThrows(IOException.class, () -> session.use(path -> "not expected"));
        assertTrue(Files.exists(file));
    }

    @Test
    void reopeningTheSameFileWaitsForWriteback(@TempDir Path folder) throws Exception {
        Path file = Files.createFile(folder.resolve("cookies.txt"));
        YouTubeSession first = new YouTubeSession(file);
        YouTubeSession next = new YouTubeSession(file);
        var started = new CountDownLatch(1);
        var finished = new CountDownLatch(1);
        var writer = new FutureTask<>(() -> first.use(path -> {
            started.countDown();
            try {
                Thread.sleep(5000);
            } catch (InterruptedException stopping) {
                finished.await(5, TimeUnit.SECONDS);
            }
            Files.writeString(path, "saved");
            return "";
        }));
        new Thread(writer).start();
        assertTrue(started.await(3, TimeUnit.SECONDS));
        first.close();
        var reader = new FutureTask<>(() -> next.use(Files::readString));
        new Thread(reader).start();
        try {
            assertThrows(TimeoutException.class, () -> reader.get(150, TimeUnit.MILLISECONDS));
        } finally {
            finished.countDown();
        }
        assertEquals("saved", reader.get(3, TimeUnit.SECONDS));
        assertInstanceOf(IOException.class, assertThrows(ExecutionException.class, writer::get).getCause());
        next.close();
    }
}
