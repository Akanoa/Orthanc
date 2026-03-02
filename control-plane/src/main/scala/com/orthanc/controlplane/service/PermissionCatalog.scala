package com.orthanc.controlplane.service

/** Platform-defined permission catalog.
  * These entries mirror the seed data in V024__role_permissions.sql.
  * The database is the source of truth at runtime; this object is used
  * for compile-time references and role-seeding defaults.
  */
object PermissionCatalog:

  case class PermissionDef(id: String, label: String, description: String, category: String)

  // Channel permissions
  val SendOrder: PermissionDef          = PermissionDef("send_order", "Send Order", "Send task orders to subordinate or peer agents", "channel")
  val SendPeerMessage: PermissionDef    = PermissionDef("send_peer_message", "Send Peer Message", "Send messages to peer agents in the workflow", "channel")
  val SendResponse: PermissionDef       = PermissionDef("send_response", "Send Response", "Send responses back to the ordering agent or user", "channel")

  // Git permissions
  val GitCommit: PermissionDef          = PermissionDef("git_commit", "Git Commit", "Commit changes to the assigned feature branch", "git")
  val GitRead: PermissionDef            = PermissionDef("git_read", "Git Read", "Read files from the project git repository", "git")
  val CreateBranch: PermissionDef       = PermissionDef("create_branch", "Create Branch", "Create new feature branches in the repository", "git")
  val MergeFeature: PermissionDef       = PermissionDef("merge_feature", "Merge Feature", "Merge feature branches into integration branches", "git")
  val RequestProtectedMerge: PermissionDef = PermissionDef("request_protected_merge", "Request Protected Merge", "Request human approval for protected branch merges", "git")

  // File I/O permissions
  val FileRead: PermissionDef           = PermissionDef("file_read", "File Read", "Read files within the task scoped workspace", "file_io")
  val FileWrite: PermissionDef          = PermissionDef("file_write", "File Write", "Write files within the task scoped workspace", "file_io")
  val FilePermission: PermissionDef     = PermissionDef("file_permission", "File Permission", "Modify file permissions within the task scoped workspace", "file_io")

  // Operational permissions
  val AiComplete: PermissionDef         = PermissionDef("ai_complete", "AI Completion", "Call AI providers for text completion and reasoning", "operational")
  val ShellExec: PermissionDef          = PermissionDef("shell_exec", "Shell Execute", "Execute shell commands in sandboxed environments", "operational")
  val ShellExecInternet: PermissionDef  = PermissionDef("shell_exec_internet", "Shell Execute (Internet)", "Execute shell commands in sandboxed environments with network access", "operational")
  val SpawnChild: PermissionDef         = PermissionDef("spawn_child", "Spawn Child", "Create child tasks in the task execution tree", "operational")
  val InternetSearch: PermissionDef     = PermissionDef("internet_search", "Internet Search", "Perform web searches for research purposes", "operational")
  val WebFetch: PermissionDef           = PermissionDef("web_fetch", "Web Fetch", "Fetch and read web page content", "operational")
  val PresentDesign: PermissionDef      = PermissionDef("present_design", "Present Design", "Present UI/UX designs to users for feedback", "operational")
  val Escalate: PermissionDef           = PermissionDef("escalate", "Escalate", "Escalate decisions to the ordering organizer agent", "operational")
  val RequestTools: PermissionDef       = PermissionDef("request_tools", "Request Tools", "Request development tools such as LSP servers", "operational")
  val TaskComplete: PermissionDef       = PermissionDef("task_complete", "Task Complete", "Signal task completion via tool invocation", "operational")

  // Spawn permissions
  val SpawnArchitect: PermissionDef     = PermissionDef("spawn_architect", "Spawn Architect", "Create new Architect agent instances", "spawn")
  val SpawnDesigner: PermissionDef      = PermissionDef("spawn_designer", "Spawn Designer", "Create new Designer agent instances", "spawn")
  val SpawnMergeMaster: PermissionDef   = PermissionDef("spawn_merge_master", "Spawn Merge Master", "Create new Merge Master agent instances", "spawn")
  val SpawnDeveloper: PermissionDef     = PermissionDef("spawn_developer", "Spawn Developer", "Create new Developer agent instances", "spawn")

  // Authority grants
  val InitiateAnalysis: PermissionDef   = PermissionDef("initiate_analysis", "Initiate Analysis", "Authority to begin the analysis workflow", "authority")
  val RefineScope: PermissionDef        = PermissionDef("refine_scope", "Refine Scope", "Authority to refine project scope with the user", "authority")
  val ApproveDesign: PermissionDef      = PermissionDef("approve_design", "Approve Design", "Authority to approve architectural design decisions", "authority")
  val AssignTask: PermissionDef         = PermissionDef("assign_task", "Assign Task", "Authority to assign implementation tasks to agents", "authority")
  val ApproveMerge: PermissionDef       = PermissionDef("approve_merge", "Approve Merge", "Authority to approve branch merge decisions", "authority")
  val ApproveUxReview: PermissionDef    = PermissionDef("approve_ux_review", "Approve UX Review", "Authority to approve UX design feedback", "authority")
  val ApproveSecurityReview: PermissionDef = PermissionDef("approve_security_review", "Approve Security Review", "Authority to approve security review findings", "authority")

  /** All 32 platform permissions. */
  val all: List[PermissionDef] = List(
    SendOrder, SendPeerMessage, SendResponse,
    GitCommit, GitRead, CreateBranch, MergeFeature, RequestProtectedMerge,
    FileRead, FileWrite, FilePermission,
    AiComplete, ShellExec, ShellExecInternet, SpawnChild, InternetSearch, WebFetch, PresentDesign, Escalate, RequestTools, TaskComplete,
    SpawnArchitect, SpawnDesigner, SpawnMergeMaster, SpawnDeveloper,
    InitiateAnalysis, RefineScope, ApproveDesign, AssignTask, ApproveMerge, ApproveUxReview, ApproveSecurityReview
  )

  /** Set of all valid permission IDs for quick validation. */
  val allIds: Set[String] = all.map(_.id).toSet

  /** Default permissions for each seeded role (from ADR-0011). */
  val defaultPermissionsForRole: Map[String, List[String]] = Map(
    "Analyst" -> List(
      SendOrder.id, SendPeerMessage.id, SendResponse.id,
      InternetSearch.id, WebFetch.id, SpawnArchitect.id,
      InitiateAnalysis.id, RefineScope.id
    ),
    "Architect" -> List(
      SendOrder.id, SendPeerMessage.id, SendResponse.id,
      GitCommit.id, CreateBranch.id,
      SpawnDesigner.id, SpawnMergeMaster.id, SpawnDeveloper.id,
      ApproveDesign.id, AssignTask.id
    ),
    "Designer" -> List(
      SendResponse.id, SendPeerMessage.id,
      PresentDesign.id, ApproveUxReview.id
    ),
    "Merge Master" -> List(
      SendOrder.id, SendPeerMessage.id, SendResponse.id,
      GitCommit.id, CreateBranch.id,
      MergeFeature.id, RequestProtectedMerge.id,
      ApproveMerge.id
    ),
    "Developer" -> List(
      SendResponse.id, Escalate.id,
      GitCommit.id, CreateBranch.id,
      FileRead.id, FileWrite.id,
      WebFetch.id, RequestTools.id
    )
  )
