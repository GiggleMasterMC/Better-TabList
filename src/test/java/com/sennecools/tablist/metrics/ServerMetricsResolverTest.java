package com.sennecools.tablist.metrics;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

class ServerMetricsResolverTest {

    @AfterEach
    void clearSample() {
        ServerMetricsResolver.reset();
    }

    @Test
    void vanillaDoesNotInventRollingAveragesOrPercentiles() {
        String result = ServerMetricsResolver.replacePlaceholders(
                "#TPS #CTPS #MSPT #CMSPT #TPS_1M #CTPS_5M #MSPT_P95 #CMSPT_P95",
                () -> ServerMetricsResolver.vanillaMetrics(40.0, Double.NaN));
        assertEquals("20.0 &a20.0 40.0 &a40.0 N/A N/A N/A N/A", result);
    }

    @Test
    void samplesOncePerUpdateAndResetsForNextUpdate() {
        Object server = new Object();
        AtomicInteger polls = new AtomicInteger();
        Supplier<ServerMetrics> supplier = () -> ServerMetricsResolver.sample(server,
                () -> ServerMetricsResolver.vanillaMetrics(polls.incrementAndGet() == 1 ? 100.0 : 50.0, Double.NaN));
        assertEquals("&c10.0 &c100.0", ServerMetricsResolver.replacePlaceholders("#CTPS #CMSPT", supplier));
        assertEquals("100.0", ServerMetricsResolver.replacePlaceholders("#MSPT", supplier));
        assertEquals(1, polls.get());
        ServerMetricsResolver.resetSample();
        assertEquals("&a20.0 &e50.0", ServerMetricsResolver.replacePlaceholders("#CTPS #CMSPT", supplier));
        assertEquals(2, polls.get());
    }

    @Test
    void sharesSparkMsptAcrossUpdatesButPollsAgainAtFiveSeconds() {
        Object server = new Object();
        AtomicInteger polls = new AtomicInteger();
        Supplier<ServerMetricsResolver.MsptSnapshot> poll = () -> {
            int count = polls.incrementAndGet();
            return new ServerMetricsResolver.MsptSnapshot(20.0 + count, 35.0 + count);
        };
        long fiveSeconds = TimeUnit.SECONDS.toNanos(5);

        var first = ServerMetricsResolver.sampleSparkMspt(server, 0, poll);
        ServerMetricsResolver.resetSample();
        assertSame(first, ServerMetricsResolver.sampleSparkMspt(server, fiveSeconds - 1, poll));
        assertEquals(1, polls.get());
        assertEquals(new ServerMetricsResolver.MsptSnapshot(22.0, 37.0),
                ServerMetricsResolver.sampleSparkMspt(server, fiveSeconds, poll));
        assertEquals(2, polls.get());
    }

    @Test
    void reloadAndServerIdentityBothInvalidateTheSparkSnapshot() {
        Object firstServer = new Object();
        Object secondServer = new Object();
        var first = new ServerMetricsResolver.MsptSnapshot(20.0, 35.0);
        var second = new ServerMetricsResolver.MsptSnapshot(25.0, 40.0);

        assertSame(first, ServerMetricsResolver.sampleSparkMspt(firstServer, 0, () -> first));
        assertSame(second, ServerMetricsResolver.sampleSparkMspt(secondServer, 1, () -> second));
        ServerMetricsResolver.reset();
        assertSame(first, ServerMetricsResolver.sampleSparkMspt(secondServer, 2, () -> first));
    }

    @Test
    void retriesAnUnavailableMsptPollWithoutCachingTheFailure() {
        Object server = new Object();
        var snapshot = new ServerMetricsResolver.MsptSnapshot(20.0, 35.0);
        long fiveSeconds = TimeUnit.SECONDS.toNanos(5);

        assertSame(snapshot, ServerMetricsResolver.sampleSparkMspt(server, 0, () -> snapshot));
        assertNull(ServerMetricsResolver.sampleSparkMspt(server, fiveSeconds, () -> null));
        assertSame(snapshot, ServerMetricsResolver.sampleSparkMspt(server, fiveSeconds + 1, () -> snapshot));
    }

    @Test
    void sharesFormattedValuesAcrossTemplatesAndRefreshesWhenTheSampleChanges() {
        ServerMetrics first = new ServerMetrics(20.0, 19.0, 18.0, 35.0, 47.0, 55.0);
        assertEquals("&a19.0 &a20.0 &e47.0 &a35.0",
                ServerMetricsResolver.replacePlaceholders("#CTPS_1M #CTPS #CMSPT_P95 #CMSPT", () -> first));
        assertEquals("&a20.0 18.0 &e47.0",
                ServerMetricsResolver.replacePlaceholders("#CTPS #TPS_5M #CMSPT_P95", () -> first));

        ServerMetrics second = new ServerMetrics(14.0, 16.0, 17.0, 55.0, 63.0, 95.0);
        assertEquals("&c14.0 17.0 &c63.0",
                ServerMetricsResolver.replacePlaceholders("#CTPS #TPS_5M #CMSPT_P95", () -> second));
    }

    @Test
    void leavesTemplatesWithoutMetricsUntouched() {
        assertEquals("{name} #AFK", ServerMetricsResolver.replacePlaceholders("{name} #AFK", () -> {
            throw new AssertionError("Templates without metrics must not poll the provider");
        }));
    }

    @Test
    void numbersAreLocaleIndependent() {
        Locale original = Locale.getDefault();
        try {
            Locale.setDefault(Locale.GERMANY);
            assertEquals("42.5", ServerMetricsResolver.replacePlaceholders("#MSPT",
                    () -> ServerMetricsResolver.vanillaMetrics(42.5, Double.NaN)));
        } finally {
            Locale.setDefault(original);
        }
    }

    @Test
    void optionalSparkApiCanBeAbsentAtRuntime() {
        assertNull(getClass().getClassLoader().getResource("me/lucko/spark/api/SparkProvider.class"));
        Object server = new Object();
        var before = new ServerMetricsResolver.MsptSnapshot(20.0, 35.0);
        var after = new ServerMetricsResolver.MsptSnapshot(25.0, 40.0);

        assertSame(before, ServerMetricsResolver.sampleSparkMspt(server, 0, () -> before));
        assertNull(ServerMetricsResolver.pollSpark(server));
        assertSame(after, ServerMetricsResolver.sampleSparkMspt(server, 1, () -> after));
    }
}
