package in.millos.app.ai;

import java.util.Map;

/**
 * Seam for AI. Today a deterministic rules model answers; tomorrow a Vertex AI endpoint can answer the same
 * question without changing callers. Every prediction is stored with its inputs, model version and later feedback.
 */
public interface PredictionPort {
  Prediction predict(String model, Map<String, Object> features);

  record Prediction(String model, String modelVersion, Map<String, Object> output, double confidence, Map<String, Object> explanation) {}
}
