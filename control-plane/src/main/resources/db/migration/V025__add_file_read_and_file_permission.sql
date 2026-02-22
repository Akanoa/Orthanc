-- Add missing file_io permissions: file_read and file_permission
INSERT INTO platform_permissions (id, label, description, category) VALUES
('file_read',       'File Read',       'Read files within the task scoped workspace',              'file_io'),
('file_permission', 'File Permission', 'Modify file permissions within the task scoped workspace', 'file_io');
