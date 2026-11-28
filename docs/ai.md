# AI readiness

- **Data:** every operational fact becomes an event (outbox → Pub/Sub → BigQuery `events`, partitioned by day). This is the training set.
- **Features:** `ai_feature_snapshot` stores point-in-time inputs per subject (lot, token, agreement, vehicle) so training never leaks future data.
- **Predictions:** `ai_prediction` stores model, version, output, confidence, explanation and user feedback (correct / incorrect / ignored) for evaluation and retraining.
- **Serving:** `PredictionPort` has a rules adapter (default, deterministic, explainable) and a Vertex AI adapter (`millos.ai.provider=vertex`, endpoint per model).
- **Retrieval:** `document_embedding` holds text chunks (circulars, SOPs, CMR orders) with embeddings; on Cloud SQL enable the `vector` extension and migrate the column to `vector(768)` with an HNSW index.
- **First models, in order:** CMR deadline risk (rules now), tare anomaly per vehicle, next-day head rice yield per variety and line, stock-loss risk per godown, maintenance downtime trend.
