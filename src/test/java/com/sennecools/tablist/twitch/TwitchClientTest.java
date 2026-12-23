package com.sennecools.tablist.twitch;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TwitchClientTest {
    private HttpServer server;
    private TwitchClient client;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        client = new TwitchClient(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/twitch/uptime/"));
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void usesAnonymousRequestsAndOnlyPositiveUptimeCountsAsLive() throws Exception {
        List<Request> requests = new CopyOnWriteArrayList<>();
        server.createContext("/twitch/uptime/", exchange -> {
            var uri = exchange.getRequestURI();
            requests.add(new Request(exchange.getRequestMethod(), uri.getPath(), uri.getRawQuery(),
                    exchange.getRequestHeaders().getFirst("Authorization")));
            String body = switch (uri.getPath()) {
                case "/twitch/uptime/channel_one" -> " 3 hours\n";
                case "/twitch/uptime/channel_two" -> "channel_two is offline";
                case "/twitch/uptime/channel_three" -> "<html>Unexpected response</html>";
                case "/twitch/uptime/channel_four" -> "0 seconds";
                default -> "Channel not found";
            };
            send(exchange, 200, body);
        });

        List<String> logins = List.of("channel_one", "channel_two", "channel_three", "channel_four", "missing");
        assertEquals(Set.of("channel_one"), client.liveChannels(logins).get(5, TimeUnit.SECONDS));
        assertEquals(logins.stream().map(login -> new Request("GET", "/twitch/uptime/" + login, "precision=1", null)).toList(),
                requests);
        assertEquals(Set.of(), client.liveChannels(List.of()).get(5, TimeUnit.SECONDS));
        assertEquals(5, requests.size());
    }

    @Test
    void reportsAnHttpFailureInsteadOfAnOfflineChannel() {
        server.createContext("/twitch/uptime/", exchange -> send(exchange, 503, "Unavailable"));

        var refresh = client.liveChannels(List.of("channel_one"));
        var failure = assertThrows(ExecutionException.class, () -> refresh.get(5, TimeUnit.SECONDS));
        assertEquals("DecAPI returned HTTP 503", failure.getCause().getMessage());
    }

    private static void send(HttpExchange exchange, int code, String body) throws IOException {
        byte[] response = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "text/plain");
        exchange.sendResponseHeaders(code, response.length);
        try (var output = exchange.getResponseBody()) {
            output.write(response);
        }
    }

    private record Request(String method, String path, String query, String authorization) {}
}
