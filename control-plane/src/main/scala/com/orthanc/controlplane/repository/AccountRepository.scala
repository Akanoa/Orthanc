package com.orthanc.controlplane.repository

import com.orthanc.controlplane.model.Account
import scalikejdbc.*

import java.util.UUID

class AccountRepository:

  def findById(id: UUID)(using DBSession): Option[Account] =
    sql"SELECT id, user_handle, is_active, created_at, updated_at FROM accounts WHERE id = ${id.toString}::uuid"
      .map(toAccount)
      .single
      .apply()

  def findByUserHandle(
      userHandle: Array[Byte]
  )(using DBSession): Option[Account] =
    sql"SELECT id, user_handle, is_active, created_at, updated_at FROM accounts WHERE user_handle = $userHandle"
      .map(toAccount)
      .single
      .apply()

  def insert(account: Account)(using DBSession): Unit =
    sql"""INSERT INTO accounts (id, user_handle, is_active, created_at, updated_at)
          VALUES (${account.id.toString}::uuid, ${account.userHandle}, ${account.isActive},
                  ${account.createdAt}, ${account.updatedAt})""".update.apply()

  def updateIsActive(id: UUID, isActive: Boolean)(using DBSession): Int =
    sql"UPDATE accounts SET is_active = $isActive, updated_at = now() WHERE id = ${id.toString}::uuid".update
      .apply()

  def updateTimestamp(id: UUID)(using DBSession): Int =
    sql"UPDATE accounts SET updated_at = now() WHERE id = ${id.toString}::uuid".update
      .apply()

  private def toAccount(rs: WrappedResultSet): Account =
    Account(
      id = UUID.fromString(rs.string("id")),
      userHandle = rs.bytes("user_handle"),
      isActive = rs.boolean("is_active"),
      createdAt = rs
        .timestampOpt("created_at")
        .map(_.toInstant)
        .getOrElse(java.time.Instant.now()),
      updatedAt = rs
        .timestampOpt("updated_at")
        .map(_.toInstant)
        .getOrElse(java.time.Instant.now())
    )
