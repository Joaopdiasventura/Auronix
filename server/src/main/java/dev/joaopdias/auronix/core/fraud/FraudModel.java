package dev.joaopdias.auronix.core.fraud;

import java.util.List;

import dev.joaopdias.auronix.models.FraudFeatureSchema;

public record FraudModel(
    String modelVersion,
    String checksum,
    List<String> features,
    double[] means,
    double[] scales,
    double[] coefficients,
    double intercept,
    double reviewThreshold
) {
    public FraudModel {
        features = List.copyOf(features);
        means = means.clone();
        scales = scales.clone();
        coefficients = coefficients.clone();
    }

    @Override
    public double[] means() { return means.clone(); }

    @Override
    public double[] scales() { return scales.clone(); }

    @Override
    public double[] coefficients() { return coefficients.clone(); }

    public double score(double[] values) {
        if (!features.equals(FraudFeatureSchema.FEATURES) || values.length != features.size()) {
            throw new IllegalArgumentException("fraud feature schema or order mismatch");
        }
        double linear = intercept;
        for (int index = 0; index < values.length; index++) {
            if (!Double.isFinite(values[index])) throw new IllegalArgumentException("fraud features must be finite");
            linear += ((values[index] - means[index]) / scales[index]) * coefficients[index];
        }
        if (linear >= 0) return 1.0 / (1.0 + Math.exp(-linear));
        double exp = Math.exp(linear);
        return exp / (1.0 + exp);
    }
}
