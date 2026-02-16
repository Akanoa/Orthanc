package com.orthanc.controlplane.model

enum Permission:
  case ManageTenant, TransferOwnership, ManageMembers, InviteMembers
  case CreateTenantEnrollmentToken, ManageAnyProject, ManageNodes
  case CreateProject, CreateProjectEnrollmentToken, ViewProjects, ViewNodes,
    ViewAudit

enum TenantRole(val permissions: Set[Permission]):
  case Owner extends TenantRole(Permission.values.toSet) // All permissions
  case Admin
      extends TenantRole(
        Set(
          Permission.ManageMembers,
          Permission.InviteMembers,
          Permission.CreateTenantEnrollmentToken,
          Permission.ManageAnyProject,
          Permission.ManageNodes,
          Permission.CreateProject,
          Permission.CreateProjectEnrollmentToken,
          Permission.ViewProjects,
          Permission.ViewNodes,
          Permission.ViewAudit
        )
      )
  case Member
      extends TenantRole(
        Set(
          Permission.CreateProject,
          Permission.CreateProjectEnrollmentToken,
          Permission.ViewProjects,
          Permission.ViewNodes
        )
      )
  case Viewer
      extends TenantRole(
        Set(
          Permission.ViewProjects,
          Permission.ViewNodes
        )
      )

object TenantRole:
  def hasPermission(role: TenantRole, perm: Permission): Boolean =
    role.permissions.contains(perm)

  def fromString(s: String): Option[TenantRole] = s.toUpperCase match
    case "OWNER"  => Some(Owner)
    case "ADMIN"  => Some(Admin)
    case "MEMBER" => Some(Member)
    case "VIEWER" => Some(Viewer)
    case _        => None
