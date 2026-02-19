-- Rename disk I/O throughput columns to disk storage capacity
ALTER TABLE enrollment_tokens RENAME COLUMN requested_disk_io_mbps TO requested_disk_storage_mb;
ALTER TABLE node_registrations RENAME COLUMN reserved_disk_io_mbps TO reserved_disk_storage_mb;
