-- Native PostgreSQL enum used by travel_plans.status. Same type name and labels as the SQLAlchemy
-- Enum(PlanStatus) of the Python backend. Idempotent: does nothing if the type already exists.
DO 'BEGIN CREATE TYPE planstatus AS ENUM (''PENDING'', ''PROCESSING'', ''COMPLETED'', ''FAILED''); EXCEPTION WHEN duplicate_object THEN NULL; END'
