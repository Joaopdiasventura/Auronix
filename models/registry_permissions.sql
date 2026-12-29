-- Run through psql as the database owner after the V1 initial schema migration.
-- Role identifiers are supplied by the local environment, not embedded here.
GRANT SELECT ON fraud_active_model TO :"app_user";
-- The local Flyway/JPA role owns the schema and is also the Java runtime role.
-- Keep its owner privileges so the SECURITY DEFINER promotion function works.
GRANT ALL ON fraud_model_versions TO :"app_user";
GRANT SELECT, INSERT ON fraud_model_versions TO :"publisher_user";
GRANT EXECUTE ON FUNCTION promote_fraud_model(VARCHAR, VARCHAR, TEXT) TO :"publisher_user";
GRANT SELECT, INSERT, UPDATE ON fraud_transfer_requests TO :"app_user";

REVOKE UPDATE, DELETE ON fraud_model_versions FROM :"publisher_user";
REVOKE SELECT, INSERT, UPDATE, DELETE ON fraud_transfer_requests FROM :"publisher_user";
