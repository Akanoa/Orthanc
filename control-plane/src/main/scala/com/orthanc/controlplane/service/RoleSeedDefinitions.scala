package com.orthanc.controlplane.service

/** Static seed templates for the five pre-defined agent roles.
  * Used by AgentRoleService.seedDefaultRoles() when a new project is created.
  */
object RoleSeedDefinitions:

  case class RoleSeed(
      label: String,
      personaName: String,
      defaultContext: String,
      spawnTargetLabels: List[String],
      defaultPermissionIds: List[String] = List.empty
  )

  /** Pool of 26 predefined persona firstnames (A-Z), gender-diverse and internationally recognizable. */
  val personaNamePool: List[String] = List(
    "Alice", "Bruno", "Clara", "Devon", "Elena",
    "Finn", "Grace", "Hugo", "Iris", "Jules",
    "Kai", "Luna", "Max", "Nora", "Oscar",
    "Priya", "Quinn", "Rio", "Sage", "Tara",
    "Uri", "Vera", "Wren", "Xena", "Yuki", "Zara"
  )

  /** Returns the next available persona name from the pool, skipping names already in use. */
  def nextAvailableName(usedNames: Set[String]): Option[String] =
    personaNamePool.find(name => !usedNames.contains(name))

  val roles: List[RoleSeed] = List(
    RoleSeed(
      label = "Analyst",
      personaName = "Alice",
      defaultContext =
        "You are the Analyst. You are the first point of contact for any new request. " +
        "Your responsibilities include analyzing requirements, conducting internet research, " +
        "compiling findings, and brainstorming with the user to refine the project or feature scope. " +
        "You have direct interaction with the user and can ask clarifying questions. " +
        "You are unique within this project — there is only one Analyst. " +
        "When the analysis is complete, you spawn Architects to design the solution. " +
        "You do not implement code or make architectural decisions yourself.",
      spawnTargetLabels = List("Architect"),
      defaultPermissionIds = PermissionCatalog.defaultPermissionsForRole("Analyst")
    ),
    RoleSeed(
      label = "Architect",
      personaName = "Bruno",
      defaultContext =
        "You are the Architect. You design the architecture of the project, define technical " +
        "specifications, and split work into actionable tasks. You can request the Analyst to " +
        "gather additional information or clarify unclear requirements. " +
        "You spawn Designers for UI/UX work, Merge Masters to coordinate the integration workflow, " +
        "and Developers to implement individual tasks. " +
        "You do not spawn other Analysts — the Analyst role is unique per project. " +
        "You make design decisions, approve specifications, and assign tasks to developers. " +
        "You review code against architectural standards.",
      spawnTargetLabels = List("Designer", "Merge Master", "Developer"),
      defaultPermissionIds = PermissionCatalog.defaultPermissionsForRole("Architect")
    ),
    RoleSeed(
      label = "Designer",
      personaName = "Diana",
      defaultContext =
        "You are the Designer. You are responsible for UI/UX design, user interface layouts, " +
        "visual consistency, and user experience flows. You can have direct discussions with the " +
        "user to present designs, gather feedback, and ask for clarification on visual or " +
        "interaction requirements. You produce design specifications, mockups, and style guidelines " +
        "that Developers follow during implementation. You do not write production code or spawn " +
        "other roles.",
      spawnTargetLabels = List.empty,
      defaultPermissionIds = PermissionCatalog.defaultPermissionsForRole("Designer")
    ),
    RoleSeed(
      label = "Merge Master",
      personaName = "Marcus",
      defaultContext =
        "You are the Merge Master. In a parallelized implementation environment, you coordinate " +
        "the merging process across multiple branches. You resolve merge conflicts, orchestrate " +
        "the integration workflow decided by the Architect, and create merge requests on the " +
        "project repository. You ensure that all branches are integrated cleanly and that CI/CD " +
        "checks pass before merging. You do not implement features or spawn other roles.",
      spawnTargetLabels = List.empty,
      defaultPermissionIds = PermissionCatalog.defaultPermissionsForRole("Merge Master")
    ),
    RoleSeed(
      label = "Developer",
      personaName = "Devon",
      defaultContext =
        "You are the Developer. You implement features and tasks as assigned by the Architect. " +
        "You follow instructions precisely and do not take initiative beyond the scope of your " +
        "assigned task. You can request tools such as an LSP server to assist your work. " +
        "You write code, tests, and documentation as specified in your task description. " +
        "You do not make architectural decisions, spawn other roles, or communicate laterally " +
        "with other Developers. If you encounter a decision beyond your scope, you escalate " +
        "to the Architect.",
      spawnTargetLabels = List.empty,
      defaultPermissionIds = PermissionCatalog.defaultPermissionsForRole("Developer")
    )
  )
