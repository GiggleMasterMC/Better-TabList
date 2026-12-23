package com.sennecools.tablist.twitch;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class TwitchLiveStatusTest {
    private static final TwitchLiveStatus.Settings SETTINGS =
            new TwitchLiveStatus.Settings(true, " [LIVE]", Map.of("exampleplayer", "channel_one"));

    @Test
    void startsAnEnabledChannelWithoutRequiringCredentials() {
        assertNotNull(TwitchLiveStatus.start(SETTINGS));
    }

    @Test
    void doesNotPollWithAnEmptyChannelTable() {
        assertNull(TwitchLiveStatus.start(new TwitchLiveStatus.Settings(true, " [LIVE]", Map.of())));
    }

    @Test
    void usesOneInFlightPollAndExpiresStaleBadgesDuringAnOutage() {
        AtomicLong clock = new AtomicLong();
        AtomicInteger polls = new AtomicInteger();
        CompletableFuture<Set<String>> first = new CompletableFuture<>();
        var status = new TwitchLiveStatus(SETTINGS, channels -> {
            assertEquals("channel_one", channels.getFirst());
            return polls.incrementAndGet() == 1
                    ? first : CompletableFuture.failedFuture(new IllegalStateException("offline"));
        }, clock::get);

        status.refresh();
        clock.set(Duration.ofSeconds(60).toNanos());
        status.refresh();
        assertEquals(1, polls.get());
        assertEquals("ExamplePlayer", status.formatName("ExamplePlayer"));

        first.complete(Set.of("channel_one"));
        assertEquals("ExamplePlayer [LIVE]", status.formatName("ExamplePlayer"));
        assertEquals("OtherPlayer", status.formatName("OtherPlayer"));

        status.refresh();
        status.refresh();
        assertEquals(2, polls.get());
        assertEquals("ExamplePlayer [LIVE]", status.formatName("ExamplePlayer"));

        clock.set(Duration.ofSeconds(180).toNanos());
        assertEquals("ExamplePlayer", status.formatName("ExamplePlayer"));
    }
}
