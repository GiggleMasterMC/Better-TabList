package com.sennecools.tablist.twitch;

import com.sennecools.tablist.Constants;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.LongSupplier;

public final class TwitchLiveStatus {
    public static final String DEFAULT_BADGE = " &#C084FC[LIVE]&r";
    private static final long POLL_INTERVAL = Duration.ofMinutes(1).toNanos();
    private static final long EXPIRATION = Duration.ofMinutes(2).toNanos();

    private final Settings settings;
    private final List<String> logins;
    private final Function<List<String>, CompletableFuture<Set<String>>> lookup;
    private final LongSupplier nanoTime;
    private volatile Snapshot live;
    // The server thread is the sole owner of polling.
    private CompletableFuture<?> request;
    private long nextPollAt;

    TwitchLiveStatus(Settings settings, Function<List<String>, CompletableFuture<Set<String>>> lookup,
                     LongSupplier nanoTime) {
        this.settings = settings;
        this.logins = settings.channels().values().stream().distinct().toList();
        this.lookup = lookup;
        this.nanoTime = nanoTime;
    }

    public static TwitchLiveStatus start(Settings settings) {
        if (!settings.enabled() || settings.channels().isEmpty()) return null;
        return new TwitchLiveStatus(settings, new TwitchClient()::liveChannels, System::nanoTime);
    }

    public void refresh() {
        long now = nanoTime.getAsLong();
        if (request != null && (!request.isDone() || now - nextPollAt < 0)) return;

        nextPollAt = now + POLL_INTERVAL;
        request = lookup.apply(logins).whenComplete((channels, error) -> {
            if (error == null) {
                live = new Snapshot(channels, nanoTime.getAsLong() + EXPIRATION);
            } else {
                Constants.LOGGER.warn("Could not update Twitch live status. Retrying on the next poll.");
            }
        });
    }

    public String formatName(String playerName) {
        Snapshot snapshot = live;
        if (snapshot == null || nanoTime.getAsLong() - snapshot.expiresAtNanos() >= 0) return playerName;

        String channel = settings.channels().get(playerName.toLowerCase(Locale.ROOT));
        return channel != null && snapshot.channels().contains(channel)
                ? playerName + settings.liveBadge() : playerName;
    }

    public record Settings(boolean enabled, String liveBadge, Map<String, String> channels) {
        public Settings {
            channels = Map.copyOf(channels);
        }
    }

    private record Snapshot(Set<String> channels, long expiresAtNanos) {}
}
