-- Run as the database owner after V2__fraud_detection.sql. Provision the role
-- credentials outside this repository and inject them into each runtime.
GRANT SELECT ON fraud_active_model TO auronix_app;
GRANT SELECT, INSERT ON fraud_model_versions TO auronix_model_publisher;
GRANT EXECUTE ON FUNCTION promote_fraud_model(VARCHAR, VARCHAR, TEXT) TO auronix_model_publisher;
GRANT SELECT, INSERT, UPDATE ON fraud_transfer_requests TO auronix_app;

REVOKE ALL ON fraud_model_versions FROM auronix_app;
REVOKE UPDATE, DELETE ON fraud_model_versions FROM auronix_model_publisher;
REVOKE SELECT, INSERT, UPDATE, DELETE ON fraud_transfer_requests FROM auronix_model_publisher;
