package com.sennecools.tablist.twitch;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Pattern;

final class TwitchClient {
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(8);
    private static final Pattern UPTIME = Pattern.compile("[1-9][0-9]* (?:year|month|week|day|hour|minute|second)s?");
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(REQUEST_TIMEOUT)
            .build();

    private final URI uptimeEndpoint;

    TwitchClient() {
        this(URI.create("https://decapi.me/twitch/uptime/"));
    }

    TwitchClient(URI uptimeEndpoint) {
        this.uptimeEndpoint = uptimeEndpoint;
    }

    CompletableFuture<Set<String>> liveChannels(List<String> logins) {
        Set<String> live = new HashSet<>();
        CompletableFuture<Void> refresh = CompletableFuture.completedFuture(null);
        // The uptime endpoint accepts one channel per request. Keep one request in flight.
        for (String login : logins) {
            refresh = refresh.thenCompose(ignored -> readLiveStatus(login).thenAccept(isLive -> {
                if (isLive) live.add(login);
            }));
        }
        return refresh.thenApply(ignored -> Set.copyOf(live));
    }

    private CompletableFuture<Boolean> readLiveStatus(String login) {
        HttpRequest request = HttpRequest.newBuilder(uptimeEndpoint.resolve(login + "?precision=1"))
                .timeout(REQUEST_TIMEOUT)
                .GET()
                .build();
        return HTTP.sendAsync(request, HttpResponse.BodyHandlers.ofString()).thenApply(response -> {
            if (response.statusCode() != 200) {
                throw new IllegalStateException("DecAPI returned HTTP " + response.statusCode());
            }
            return UPTIME.matcher(response.body().strip()).matches();
        });
    }
}
