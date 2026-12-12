package com.sennecools.tablist.metrics;

import com.sennecools.tablist.config.TabListConfig;
import com.sennecools.tablist.platform.Services;
import net.minecraft.server.MinecraftServer;

import java.lang.management.ManagementFactory;
import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Supplier;

/** Performance placeholders inspired by MihailDenisov's LPintegration branch. */
public final class ServerMetricsResolver {

    private static final long SPARK_MSPT_MAX_AGE_NANOS = TimeUnit.SECONDS.toNanos(5);

    // Longer names must be replaced before their shorter aliases.
    private static final List<MetricPlaceholder> PLACEHOLDERS = List.of(
            new MetricPlaceholder("#CTPS_1M", metrics -> coloredTps(metrics.tps1m())),
            new MetricPlaceholder("#CTPS_5M", metrics -> coloredTps(metrics.tps5m())),
            new MetricPlaceholder("#CMSPT_P95", metrics -> coloredMspt(metrics.mspt95p())),
            new MetricPlaceholder("#TPS_1M", metrics -> format(metrics.tps1m())),
            new MetricPlaceholder("#TPS_5M", metrics -> format(metrics.tps5m())),
            new MetricPlaceholder("#MSPT_P95", metrics -> format(metrics.mspt95p())),
            new MetricPlaceholder("#CTPS", metrics -> coloredTps(metrics.tps())),
            new MetricPlaceholder("#CMSPT", metrics -> coloredMspt(metrics.mspt())),
            new MetricPlaceholder("#CCPU", metrics -> coloredCpu(metrics.cpu())),
            new MetricPlaceholder("#TPS", metrics -> format(metrics.tps())),
            new MetricPlaceholder("#MSPT", metrics -> format(metrics.mspt())),
            new MetricPlaceholder("#CPU", metrics -> format(metrics.cpu()))
    );

    private static WeakReference<Object> cachedServer = new WeakReference<>(null);
    private static ServerMetrics cachedMetrics;
    private static ServerMetrics formattedFor;
    private static final Map<String, String> formattedValues = new HashMap<>();
    private static CachedSparkMspt cachedSparkMspt;

    private ServerMetricsResolver() {
    }

    public static void reset() {
        resetSample();
        cachedSparkMspt = null;
    }

    public static void resetSample() {
        cachedServer.clear();
        cachedMetrics = null;
        formattedFor = null;
        formattedValues.clear();
    }

    public static String replacePlaceholders(String text, MinecraftServer server) {
        return replacePlaceholders(text, () -> resolve(server));
    }

    static String replacePlaceholders(String text, Supplier<ServerMetrics> supplier) {
        if (!text.contains("#TPS") && !text.contains("#CTPS")
                && !text.contains("#MSPT") && !text.contains("#CMSPT")
                && !text.contains("#CPU") && !text.contains("#CCPU")) return text;

        ServerMetrics metrics = supplier.get();
        if (formattedFor != metrics) {
            formattedFor = metrics;
            formattedValues.clear();
        }

        for (MetricPlaceholder placeholder : PLACEHOLDERS) {
            String token = placeholder.token();
            if (!text.contains(token)) continue;

            String value = formattedValues.get(token);
            if (value == null) {
                value = placeholder.formatter().apply(metrics);
                formattedValues.put(token, value);
            }
            text = text.replace(token, value);
        }
        return text;
    }

    private static ServerMetrics resolve(MinecraftServer server) {
        return sample(server, () -> {
            if (TabListConfig.useSparkMetrics && Services.PLATFORM.isModLoaded("spark")) {
                ServerMetrics metrics = pollSpark(server);
                if (metrics != null) return metrics;
            } else {
                cachedSparkMspt = null;
            }
            return vanillaMetrics(server.getAverageTickTimeNanos() / 1_000_000.0, getProcessCpuLoad());
        });
    }

    static ServerMetrics pollSpark(Object server) {
        // Keep the call itself inside the guard: optional API types may fail class verification.
        try {
            ServerMetrics metrics = SparkMetricsProvider.poll(server);
            if (metrics != null) return metrics;
        } catch (IllegalStateException | LinkageError ignored) {
            // Spark is unavailable. Use the same fallback as when the provider returns no data.
        }
        cachedSparkMspt = null;
        return null;
    }

    static MsptSnapshot sampleSparkMspt(Object server, long nowNanos, Supplier<MsptSnapshot> poll) {
        CachedSparkMspt cached = cachedSparkMspt;
        if (cached != null && cached.server().get() == server
                && nowNanos - cached.sampledAtNanos() < SPARK_MSPT_MAX_AGE_NANOS) {
            return cached.snapshot();
        }

        MsptSnapshot snapshot = poll.get();
        cachedSparkMspt = snapshot == null ? null : new CachedSparkMspt(new WeakReference<>(server), nowNanos, snapshot);
        return snapshot;
    }

    static ServerMetrics vanillaMetrics(double mspt, double cpu) {
        double tps = mspt <= 0.0 ? 20.0 : Math.min(1000.0 / mspt, 20.0);
        // Vanilla's average cannot stand in for rolling TPS or a 95th percentile.
        return new ServerMetrics(tps, Double.NaN, Double.NaN, mspt, Double.NaN, cpu);
    }

    static ServerMetrics sample(Object source, Supplier<ServerMetrics> supplier) {
        // All players and both header/footer share one sample per update cycle.
        if (cachedServer.get() != source || cachedMetrics == null) {
            cachedMetrics = supplier.get();
            cachedServer = new WeakReference<>(source);
        }
        return cachedMetrics;
    }

    private static double getProcessCpuLoad() {
        if (ManagementFactory.getOperatingSystemMXBean()
                instanceof com.sun.management.OperatingSystemMXBean operatingSystem) {
            double load = operatingSystem.getProcessCpuLoad();
            return load < 0.0 ? Double.NaN : load * 100.0;
        }
        return Double.NaN;
    }

    private static String coloredTps(double value) {
        return colored(value, value >= 18.0 ? "&a" : value >= 15.0 ? "&e" : "&c");
    }

    private static String coloredMspt(double value) {
        return colored(value, value <= 40.0 ? "&a" : value <= 50.0 ? "&e" : "&c");
    }

    private static String coloredCpu(double value) {
        return colored(value, value <= 60.0 ? "&a" : value <= 85.0 ? "&e" : "&c");
    }

    private static String colored(double value, String color) {
        return Double.isFinite(value) ? color + format(value) : "N/A";
    }

    private static String format(double value) {
        return Double.isFinite(value) ? String.format(Locale.ROOT, "%.1f", value) : "N/A";
    }

    private record MetricPlaceholder(String token, Function<ServerMetrics, String> formatter) {}

    record MsptSnapshot(double mean, double percentile95th) {}

    private record CachedSparkMspt(WeakReference<Object> server, long sampledAtNanos, MsptSnapshot snapshot) {}
}
