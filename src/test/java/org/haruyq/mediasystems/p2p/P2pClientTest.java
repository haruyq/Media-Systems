package org.haruyq.mediasystems.p2p;

import org.haruyq.mediasystems.platform.MsLists;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.haruyq.mediasystems.platform.MsPacket;

/** The client's requests and session lifecycle, with opens held back until each test releases them. */
class P2pClientTest {
    final List<MsPacket> sent = new CopyOnWriteArrayList<>();
    /** Keyed by session id so tests never depend on which opener thread reaches {@link P2pClient#open} first. */
    final Map<Long, CompletableFuture<Void>> opening = new ConcurrentHashMap<>();
    final AtomicInteger opened = new AtomicInteger();
    final AtomicInteger ran = new AtomicInteger();

    @BeforeEach
    void client() {
        P2pClient.game = task -> {
            task.run();
            ran.incrementAndGet();
        };
        P2pClient.server = sent::add;
        P2pClient.open = (session, listener, signal) -> {
            CompletableFuture<Void> failure = new CompletableFuture<>();
            opening.put(session.sessionId(), failure);
            opened.incrementAndGet();
            failure.join();
            throw new IllegalStateException("no natives here");
        };
        P2pClient.logout();
    }

    @Test
    void aSessionForALeftRequestIsNotOpened() {
        int request = host();
        P2pClient.leave();
        assertEquals(List.of(request), leaves());
        P2pClient.session(hostSession(1, request));
        assertEquals(0, opened.get());
    }

    @Test
    void aReplacedSessionFailingLateLeavesNothing() throws Exception {
        int first = host();
        P2pClient.session(hostSession(1, first));
        int second = host();
        P2pClient.session(hostSession(2, second));
        await(() -> opening.containsKey(1L) && opening.containsKey(2L));
        fail(1L);
        assertEquals(List.of(), leaves(), "the second session is not left for the first's failure");
        fail(2L);
        assertEquals(List.of(second), leaves());
    }

    @Test
    void anOldSessionEndingWhileANewRequestIsPendingLeavesOnlyItself() throws Exception {
        int first = host();
        P2pClient.session(hostSession(1, first));
        int second = host();
        await(() -> opening.containsKey(1L));
        fail(1L);
        assertEquals(List.of(first), leaves());
        P2pClient.session(hostSession(2, second));
        await(() -> opening.containsKey(2L));
        fail(2L);
        assertEquals(List.of(first, second), leaves());
    }

    @Test
    void loggingOutDropsWhatIsInFlight() throws Exception {
        int request = host();
        P2pClient.session(hostSession(1, request));
        await(() -> opening.containsKey(1L));
        P2pClient.logout();
        fail(1L);
        P2pClient.session(hostSession(1, request));
        assertEquals(List.of(), leaves());
        assertEquals(1, opened.get());
    }

    @Test
    void aRoomOfItsOwnAndAnothersOpenSideBySide() throws Exception {
        P2pClient.request(P2p.Action.HOST, P2pTest.VIEWER, "");
        int own = ((P2p.Request) MsLists.last(sent)).id();
        P2pClient.request(P2p.Action.JOIN, P2pTest.HOST, "Host");
        int joined = ((P2p.Request) MsLists.last(sent)).id();
        P2pClient.session(new P2p.Session(new Protocol.Session(1, P2pTest.VIEWER, P2pTest.VIEWER, true, List.of()), own));
        P2pClient.session(new P2p.Session(new Protocol.Session(2, P2pTest.VIEWER, P2pTest.HOST, false, List.of()), joined));
        await(() -> opening.containsKey(1L) && opening.containsKey(2L));
        fail(2L);
        assertEquals(List.of(joined), leaves(), "the joined room ending leaves the one it hosts alone");
        fail(1L);
        assertEquals(List.of(joined, own), leaves());
    }

    @Test
    void aRefusedRequestIsAskedForNoLonger() {
        P2pClient.request(P2p.Action.JOIN, P2pTest.HOST, "Host");
        int refused = ((P2p.Request) MsLists.last(sent)).id();
        int own = hostOwn();
        P2pClient.notice(net.minecraft.network.chat.Component.empty(), refused);
        P2pClient.session(new P2p.Session(new Protocol.Session(1, P2pTest.VIEWER, P2pTest.HOST, false, List.of()), refused));
        assertEquals(0, opened.get(), "its session, were one to come, opens nothing");
        P2pClient.leave();
        assertEquals(List.of(own), leaves(), "and there is nothing of it to leave");
    }

    @Test
    void closedWhileOpeningFreesTheSeat() throws Exception {
        int request = host();
        P2pClient.session(hostSession(5, request));
        await(() -> opening.containsKey(5L));
        P2pClient.closed(new P2p.Closed(5, P2pTest.HOST, "The host left"));
        assertEquals(List.of(request), leaves());
        fail(5L);
        assertEquals(List.of(request), leaves(), "failing after close sends no second leave");
    }

    @Test
    void earlierSessionStaysAliveWhenOverlappingSecondRequestIsRefused() throws Exception {
        int first = host();
        int second = host();
        // Server accepts first, refuses second (e.g., cooldown).
        P2pClient.session(hostSession(10, first));
        await(() -> opening.containsKey(10L));
        P2pClient.notice(net.minecraft.network.chat.Component.literal("cooldown"), second);
        assertTrue(P2pClient.active(P2pTest.HOST), "seat must stay active for the accepted first session");
        // Leaving now frees the first session (and does not leak it).
        P2pClient.leave();
        assertEquals(List.of(first), leaves());
        fail(10L);
    }

    private int host() {
        P2pClient.request(P2p.Action.HOST, P2pTest.HOST, "");
        return ((P2p.Request) MsLists.last(sent)).id();
    }

    private int hostOwn() {
        P2pClient.request(P2p.Action.HOST, P2pTest.VIEWER, "");
        return ((P2p.Request) MsLists.last(sent)).id();
    }

    private static P2p.Session hostSession(long id, int request) {
        return new P2p.Session(new Protocol.Session(id, P2pTest.HOST, P2pTest.HOST, true, List.of()), request);
    }

    /** Lets session {@code sessionId}'s open fail, and waits for its outcome on the game thread. */
    private void fail(long sessionId) throws InterruptedException {
        await(() -> opening.containsKey(sessionId));
        int before = ran.get();
        opening.get(sessionId).complete(null);
        await(() -> ran.get() > before);
    }

    private List<Integer> leaves() {
        return sent.stream().filter(P2p.Request.class::isInstance).map(P2p.Request.class::cast)
                .filter(r -> r.action() == P2p.Action.LEAVE).map(P2p.Request::id).toList();
    }

    private static void await(java.util.function.BooleanSupplier condition) throws InterruptedException {
        for (int i = 0; !condition.getAsBoolean(); i++) {
            assertTrue(i < 1000, "timed out");
            Thread.sleep(5);
        }
    }
}
