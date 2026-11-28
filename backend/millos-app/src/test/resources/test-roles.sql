-- Test-only: create the application roles with passwords before Flyway runs (V1 skips existing roles).
CREATE ROLE millos_app LOGIN PASSWORD 'test' NOSUPERUSER NOBYPASSRLS;
CREATE ROLE millos_platform LOGIN PASSWORD 'test' NOSUPERUSER NOBYPASSRLS;
