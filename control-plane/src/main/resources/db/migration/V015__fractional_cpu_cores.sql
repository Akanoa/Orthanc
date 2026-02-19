-- Widen CPU columns from INTEGER to NUMERIC(10,2) for fractional core support.
-- This is a lossless conversion: existing integer values (e.g., 4) become 4.00.
ALTER TABLE enrollment_tokens
  ALTER COLUMN requested_cpu_cores TYPE NUMERIC(10,2);

ALTER TABLE node_registrations
  ALTER COLUMN reserved_cpu_cores TYPE NUMERIC(10,2);
