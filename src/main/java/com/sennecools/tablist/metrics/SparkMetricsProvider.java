package com.sennecools.tablist.metrics;

import me.lucko.spark.api.Spark;
import me.lucko.spark.api.SparkProvider;
import me.lucko.spark.api.statistic.StatisticWindow.CpuUsage;
import me.lucko.spark.api.statistic.StatisticWindow.MillisPerTick;
import me.lucko.spark.api.statistic.StatisticWindow.TicksPerSecond;
import me.lucko.spark.api.statistic.misc.DoubleAverageInfo;

final class SparkMetricsProvider {

    private SparkMetricsProvider() {
    }

    static ServerMetrics poll(Object server) {
        Spark spark = SparkProvider.get();
        var tps = spark.tps();
        var mspt = spark.mspt();
        if (tps == null || mspt == null) return null;

        // Spark sorts the sample window for both median and p95 when building this snapshot.
        ServerMetricsResolver.MsptSnapshot snapshot = ServerMetricsResolver.sampleSparkMspt(
                server, System.nanoTime(), () -> {
                    DoubleAverageInfo values = mspt.poll(MillisPerTick.MINUTES_1);
                    return values == null ? null : new ServerMetricsResolver.MsptSnapshot(values.mean(), values.percentile95th());
                });
        if (snapshot == null) return null;

        double tps1m = tps.poll(TicksPerSecond.MINUTES_1);
        var cpu = spark.cpuProcess();
        return new ServerMetrics(
                tps1m, tps1m,
                tps.poll(TicksPerSecond.MINUTES_5),
                snapshot.mean(), snapshot.percentile95th(),
                cpu == null ? Double.NaN : cpu.poll(CpuUsage.MINUTES_1) * 100.0
        );
    }
}
