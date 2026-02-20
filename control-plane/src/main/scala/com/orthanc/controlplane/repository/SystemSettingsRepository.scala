package com.orthanc.controlplane.repository

import scalikejdbc.*

class SystemSettingsRepository:

  def get(key: String)(implicit session: DBSession): Option[String] =
    sql"""SELECT value FROM system_settings WHERE key = $key"""
      .map(_.string("value"))
      .single
      .apply()

  def upsert(key: String, value: String)(implicit session: DBSession): Unit =
    sql"""INSERT INTO system_settings (key, value, updated_at)
          VALUES ($key, $value, now())
          ON CONFLICT (key) DO UPDATE SET value = $value, updated_at = now()"""
      .update
      .apply()
