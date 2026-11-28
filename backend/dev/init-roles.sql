-- Runs once when the local Docker database is first created (before Flyway). Local passwords only.
CREATE ROLE millos_app LOGIN PASSWORD 'millos' NOSUPERUSER NOBYPASSRLS;
CREATE ROLE millos_platform LOGIN PASSWORD 'millos' NOSUPERUSER NOBYPASSRLS;
