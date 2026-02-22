-- Platform permission catalog (global, immutable at runtime)
CREATE TABLE platform_permissions (
    id          VARCHAR(50)  PRIMARY KEY,
    label       VARCHAR(100) NOT NULL,
    description VARCHAR(500) NOT NULL,
    category    VARCHAR(50)  NOT NULL
);

-- Role-permission join table (per project, via role)
CREATE TABLE project_agent_role_permissions (
    role_id       UUID        NOT NULL REFERENCES project_agent_roles(id) ON DELETE CASCADE,
    permission_id VARCHAR(50) NOT NULL REFERENCES platform_permissions(id) ON DELETE CASCADE,
    PRIMARY KEY (role_id, permission_id)
);

CREATE INDEX idx_role_permissions_role ON project_agent_role_permissions(role_id);
CREATE INDEX idx_role_permissions_perm ON project_agent_role_permissions(permission_id);

-- Seed the 30 platform permissions
INSERT INTO platform_permissions (id, label, description, category) VALUES
-- Channel permissions
('send_order',              'Send Order',              'Send task orders to subordinate or peer agents',              'channel'),
('send_peer_message',       'Send Peer Message',       'Send messages to peer agents in the workflow',                'channel'),
('send_response',           'Send Response',           'Send responses back to the ordering agent or user',          'channel'),
-- Git permissions
('git_commit',              'Git Commit',              'Commit changes to the assigned feature branch',              'git'),
('git_read',                'Git Read',                'Read files from the project git repository',                 'git'),
('create_branch',           'Create Branch',           'Create new feature branches in the repository',             'git'),
('merge_feature',           'Merge Feature',           'Merge feature branches into integration branches',          'git'),
('request_protected_merge', 'Request Protected Merge', 'Request human approval for protected branch merges',        'git'),
-- File I/O permissions
('file_read',               'File Read',               'Read files within the task scoped workspace',                'file_io'),
('file_write',              'File Write',              'Write files within the task scoped workspace',               'file_io'),
('file_permission',         'File Permission',         'Modify file permissions within the task scoped workspace',   'file_io'),
-- Operational permissions
('ai_complete',             'AI Completion',           'Call AI providers for text completion and reasoning',        'operational'),
('shell_exec',              'Shell Execute',           'Execute shell commands in sandboxed environments',           'operational'),
('spawn_child',             'Spawn Child',             'Create child tasks in the task execution tree',              'operational'),
('internet_search',         'Internet Search',         'Perform web searches for research purposes',                'operational'),
('present_design',          'Present Design',          'Present UI/UX designs to users for feedback',               'operational'),
('escalate',                'Escalate',                'Escalate decisions to the ordering organizer agent',         'operational'),
('request_tools',           'Request Tools',           'Request development tools such as LSP servers',              'operational'),
('task_complete',           'Task Complete',            'Signal task completion via tool invocation',                 'operational'),
-- Spawn permissions
('spawn_architect',         'Spawn Architect',         'Create new Architect agent instances',                      'spawn'),
('spawn_designer',          'Spawn Designer',          'Create new Designer agent instances',                       'spawn'),
('spawn_merge_master',      'Spawn Merge Master',      'Create new Merge Master agent instances',                   'spawn'),
('spawn_developer',         'Spawn Developer',         'Create new Developer agent instances',                      'spawn'),
-- Authority grants
('initiate_analysis',       'Initiate Analysis',       'Authority to begin the analysis workflow',                  'authority'),
('refine_scope',            'Refine Scope',            'Authority to refine project scope with the user',           'authority'),
('approve_design',          'Approve Design',          'Authority to approve architectural design decisions',       'authority'),
('assign_task',             'Assign Task',             'Authority to assign implementation tasks to agents',        'authority'),
('approve_merge',           'Approve Merge',           'Authority to approve branch merge decisions',               'authority'),
('approve_ux_review',       'Approve UX Review',       'Authority to approve UX design feedback',                   'authority'),
('approve_security_review', 'Approve Security Review', 'Authority to approve security review findings',             'authority');
