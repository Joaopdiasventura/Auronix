package dev.joaopdias.auronix.core.fraud;

import dev.joaopdias.auronix.core.fraud.model.FraudModel;

import java.util.List;
import java.util.Map;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.util.concurrent.atomic.AtomicReference;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import dev.joaopdias.auronix.core.fraud.model.FraudFeatureSchema;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

@Service
public class FraudModelRegistry {
    private static final Logger logger = LoggerFactory.getLogger(FraudModelRegistry.class);
    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    private final AtomicReference<FraudModel> activeModel = new AtomicReference<>();

    @PostConstruct
    public void loadAtStartup() {
        refreshActiveModel();
    }

    @Scheduled(fixedDelayString = "${app.fraud.model-refresh-ms:5000}", initialDelayString = "${app.fraud.model-initial-delay-ms:0}")
    public void refreshActiveModel() {
        try {
            List<FraudModel> models = jdbcTemplate.query(
                "SELECT model_version, algorithm, feature_schema_version, feature_names::text, artifact_payload, checksum " +
                    "FROM fraud_active_model",
                (result, row) -> load(
                    result.getString("model_version"),
                    result.getString("algorithm"),
                    result.getInt("feature_schema_version"),
                    result.getString("feature_names"),
                    result.getString("artifact_payload"),
                    result.getString("checksum")
                )
            );
            if (models.isEmpty()) activeModel.set(null);
            else if (models.size() == 1) activeModel.set(models.getFirst());
            else throw new IllegalStateException("multiple active fraud models were returned");
        } catch (RuntimeException exception) {
            // Keep the last verified parameters through transient database outages.
            // A startup without a verified active model remains unavailable to scoring.
            logger.warn("Could not refresh the active fraud model; retaining the last verified model", exception);
        }
    }

    public FraudModel requireActiveModel() {
        FraudModel model = activeModel.get();
        if (model == null) throw new FraudModelUnavailableException("no valid active fraud model is available");
        return model;
    }

    public FraudModel activeModelOrNull() {
        return activeModel.get();
    }

    private FraudModel load(String version, String algorithm, int schemaVersion, String featureNamesJson, String artifactJson, String checksum) {
        try {
            if (!"logistic-regression".equals(algorithm) || schemaVersion != FraudFeatureSchema.VERSION) {
                throw new IllegalArgumentException("unsupported fraud model algorithm or feature schema");
            }
            if (checksum == null || !checksum.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("invalid model checksum");
            if (!checksum.equals(sha256(artifactJson))) throw new IllegalArgumentException("active fraud model checksum mismatch");
            Map<String, Object> artifact = objectMapper.readValue(artifactJson, new TypeReference<>() {});
            List<String> registryFeatures = objectMapper.readValue(featureNamesJson, new TypeReference<>() {});
            List<String> features = stringList(artifact.get("features"));
            if (!FraudFeatureSchema.FEATURES.equals(features) || !registryFeatures.equals(features)) {
                throw new IllegalArgumentException("fraud model feature order mismatch");
            }
            if (!version.equals(artifact.get("modelVersion")) || !"logistic-regression".equals(artifact.get("algorithm")) ||
                number(artifact.get("featureSchemaVersion")) != FraudFeatureSchema.VERSION) {
                throw new IllegalArgumentException("fraud model artifact metadata mismatch");
            }
            double[] means = doubles(artifact.get("means"), features.size());
            double[] scales = doubles(artifact.get("scales"), features.size());
            double[] coefficients = doubles(artifact.get("coefficients"), features.size());
            for (double scale : scales) if (scale <= 0) throw new IllegalArgumentException("fraud model scales must be positive");
            double intercept = number(artifact.get("intercept"));
            double threshold = number(artifact.get("reviewThreshold"));
            if (threshold < 0 || threshold > 1) throw new IllegalArgumentException("fraud review threshold is out of range");
            return new FraudModel(version, checksum, features, means, scales, coefficients, intercept, threshold);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("could not parse active fraud model", exception);
        }
    }

    private List<String> stringList(Object value) {
        if (!(value instanceof List<?> list) || list.stream().anyMatch(item -> !(item instanceof String))) {
            throw new IllegalArgumentException("fraud feature list is malformed");
        }
        return list.stream().map(String.class::cast).toList();
    }

    private double[] doubles(Object value, int expected) {
        if (!(value instanceof List<?> list) || list.size() != expected) throw new IllegalArgumentException("fraud model parameter length mismatch");
        double[] result = new double[expected];
        for (int index = 0; index < expected; index++) result[index] = number(list.get(index));
        return result;
    }

    private double number(Object value) {
        if (!(value instanceof Number number) || !Double.isFinite(number.doubleValue())) throw new IllegalArgumentException("fraud model parameter is not finite");
        return number.doubleValue();
    }

    private String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is not available", exception);
        }
    }
}
