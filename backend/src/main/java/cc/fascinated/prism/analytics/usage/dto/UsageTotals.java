package cc.fascinated.prism.analytics.usage.dto;

public record UsageTotals(long events, long rawBytes, long batches, long rejectedEvents, long metrics) {
}
