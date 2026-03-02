-- Add shell_exec_internet permission (operational category)
INSERT INTO platform_permissions (id, label, description, category) VALUES
('shell_exec_internet', 'Shell Execute (Internet)', 'Execute shell commands in sandboxed environments with network access', 'operational');
