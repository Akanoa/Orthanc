pub mod git_cli;

use std::collections::HashMap;
use std::path::{Path, PathBuf};
use std::time::Instant;

use git_cli::GitCli;

/// State of a git workspace on the node.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum WorkspaceState {
    /// Not yet cloned.
    Unprovisioned,
    /// Clone in progress.
    Cloning,
    /// Clone successful, workspace ready for reads.
    Ready,
    /// Clone or fetch failed.
    Failed(String),
}

/// An isolated git clone bound to a Uruk.
#[derive(Debug)]
pub struct GitWorkspace {
    pub uruk_id: String,
    pub project_id: String,
    pub repository_url: String,
    pub branch: String,
    pub clone_depth: u32,
    pub workspace_path: PathBuf,
    pub state: WorkspaceState,
}

/// Manages all git workspaces on the node.
pub struct WorkspaceManager {
    workspaces: HashMap<String, GitWorkspace>,
    base_path: PathBuf,
}

impl WorkspaceManager {
    pub fn new(base_path: PathBuf) -> Self {
        Self {
            workspaces: HashMap::new(),
            base_path,
        }
    }

    /// Provision a new workspace by cloning the repository.
    #[allow(clippy::too_many_arguments)]
    pub async fn provision_workspace(
        &mut self,
        uruk_id: &str,
        project_id: &str,
        repository_url: &str,
        branch: &str,
        clone_depth: u32,
        askpass_bin: &Path,
        cred_socket: &str,
    ) -> Result<&GitWorkspace, String> {
        // Build workspace path: base_path / uruk_id / hash(repo_url)
        let repo_hash = short_hash(repository_url);
        let workspace_path = self.base_path.join(uruk_id).join(&repo_hash);

        let mut workspace = GitWorkspace {
            uruk_id: uruk_id.to_string(),
            project_id: project_id.to_string(),
            repository_url: repository_url.to_string(),
            branch: branch.to_string(),
            clone_depth,
            workspace_path: workspace_path.clone(),
            state: WorkspaceState::Cloning,
        };

        tracing::debug!(
            uruk_id = %uruk_id,
            repository_url = %repository_url,
            branch = %branch,
            clone_depth = clone_depth,
            workspace_path = %workspace_path.display(),
            "provisioning workspace"
        );

        let git = GitCli::new(askpass_bin, cred_socket);
        let clone_start = Instant::now();

        match git
            .clone(repository_url, &workspace_path, branch, clone_depth)
            .await
        {
            Ok(()) => {
                workspace.state = WorkspaceState::Ready;
                let elapsed = clone_start.elapsed();
                tracing::debug!(
                    uruk_id = %uruk_id,
                    workspace_path = %workspace_path.display(),
                    duration_ms = elapsed.as_millis() as u64,
                    operation_type = "FETCH",
                    outcome = "SUCCESS",
                    branch = %branch,
                    project_id = %project_id,
                    "git clone completed (GitOperationEvent)"
                );
            }
            Err(e) => {
                let elapsed = clone_start.elapsed();
                tracing::debug!(
                    uruk_id = %uruk_id,
                    operation_type = "FETCH",
                    outcome = "FAILED",
                    duration_ms = elapsed.as_millis() as u64,
                    error = %e,
                    "git clone failed (GitOperationEvent)"
                );
                workspace.state = WorkspaceState::Failed(e.clone());
                self.workspaces.insert(uruk_id.to_string(), workspace);
                return Err(e);
            }
        }

        self.workspaces.insert(uruk_id.to_string(), workspace);
        self.workspaces
            .get(uruk_id)
            .ok_or_else(|| "workspace disappeared after provisioning".to_string())
    }

    /// Get an existing workspace or provision a new one.
    #[allow(clippy::too_many_arguments)]
    pub async fn get_or_provision(
        &mut self,
        uruk_id: &str,
        project_id: &str,
        repository_url: &str,
        branch: &str,
        clone_depth: u32,
        askpass_bin: &Path,
        cred_socket: &str,
    ) -> Result<&GitWorkspace, String> {
        let needs_provision =
            !matches!(self.workspaces.get(uruk_id), Some(ws) if ws.state == WorkspaceState::Ready);

        if needs_provision {
            self.provision_workspace(
                uruk_id,
                project_id,
                repository_url,
                branch,
                clone_depth,
                askpass_bin,
                cred_socket,
            )
            .await?;
        }

        self.workspaces
            .get(uruk_id)
            .ok_or_else(|| "workspace disappeared after provisioning".to_string())
    }

    /// Switch the workspace to a different branch (fetch + checkout).
    pub async fn switch_branch(
        &mut self,
        uruk_id: &str,
        branch: &str,
        askpass_bin: &Path,
        cred_socket: &str,
    ) -> Result<(), String> {
        let workspace = self
            .workspaces
            .get_mut(uruk_id)
            .ok_or_else(|| "workspace not found".to_string())?;

        if workspace.state != WorkspaceState::Ready {
            return Err(format!(
                "workspace not ready (state: {:?})",
                workspace.state
            ));
        }

        let git = GitCli::new(askpass_bin, cred_socket);

        tracing::debug!(
            uruk_id = %uruk_id,
            from_branch = %workspace.branch,
            to_branch = %branch,
            "switching workspace branch"
        );

        let fetch_start = Instant::now();
        match git.fetch(&workspace.workspace_path).await {
            Ok(()) => {
                let elapsed = fetch_start.elapsed();
                tracing::debug!(
                    uruk_id = %uruk_id,
                    duration_ms = elapsed.as_millis() as u64,
                    operation_type = "FETCH",
                    outcome = "SUCCESS",
                    branch = %branch,
                    project_id = %workspace.project_id,
                    "git fetch completed (GitOperationEvent)"
                );
            }
            Err(e) => {
                let elapsed = fetch_start.elapsed();
                tracing::debug!(
                    uruk_id = %uruk_id,
                    operation_type = "FETCH",
                    outcome = "FAILED",
                    duration_ms = elapsed.as_millis() as u64,
                    error = %e,
                    "git fetch failed (GitOperationEvent)"
                );
                return Err(e);
            }
        }

        git.checkout(&workspace.workspace_path, branch).await?;
        workspace.branch = branch.to_string();
        Ok(())
    }

    /// Clean up a workspace: remove directory from disk.
    pub fn cleanup_workspace(&mut self, uruk_id: &str) {
        if let Some(workspace) = self.workspaces.remove(uruk_id) {
            tracing::debug!(
                uruk_id = %uruk_id,
                workspace_path = %workspace.workspace_path.display(),
                "cleaning up workspace"
            );
            if workspace.workspace_path.exists() {
                if let Err(e) = std::fs::remove_dir_all(&workspace.workspace_path) {
                    tracing::warn!(
                        uruk_id = %uruk_id,
                        error = %e,
                        "failed to remove workspace directory"
                    );
                }
            }
        }
    }

    /// Get the workspace for a uruk, if it exists and is ready.
    pub fn get(&self, uruk_id: &str) -> Option<&GitWorkspace> {
        self.workspaces.get(uruk_id)
    }
}

/// SHA-256 hash truncated to 12 hex chars. Used for workspace directory names.
fn short_hash(input: &str) -> String {
    use std::collections::hash_map::DefaultHasher;
    use std::hash::{Hash, Hasher};

    let mut hasher = DefaultHasher::new();
    input.hash(&mut hasher);
    format!("{:012x}", hasher.finish())
}
