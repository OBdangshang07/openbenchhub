package io.openbenchhub.ranking;

/** A transparent ranking policy, not a confidence interval or a measurement of untested abilities. */
public final class EvidenceScore {
    private EvidenceScore() {}
    public static final double BENCHMARK_COEFFICIENT=15;
    public static final double SAMPLE_COEFFICIENT=15;
    public record Result(double score,double benchmarkDeduction,double sampleDeduction) {}
    public static Result calculate(double observed,int benchmarkFamilies,int independentSamples) {
        if(!Double.isFinite(observed)||benchmarkFamilies<1||independentSamples<1)
            throw new IllegalArgumentException("A ranked score requires qualified benchmark families and independent evidence");
        double benchmarks=BENCHMARK_COEFFICIENT/Math.sqrt(benchmarkFamilies);
        double samples=SAMPLE_COEFFICIENT/Math.sqrt(independentSamples);
        return new Result(Math.max(0,Math.min(100,observed-benchmarks-samples)),benchmarks,samples);
    }
}
