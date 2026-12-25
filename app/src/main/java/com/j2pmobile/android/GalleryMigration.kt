/*
 * Copyright (C) 2026 WisadelZ
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */
package com.j2pmobile.android

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.annotation.RequiresApi
import java.io.File

/**
 * 一次性把旧版本保存到系统相册的图片从 `Pictures/J2P Mobile/` 迁移合并到 `Pictures/Clovera/`。
 *
 * - Android 10+ 通过 MediaStore 修改自有图片的 `RELATIVE_PATH`，只处理本应用有权修改的条目；
 * - Android 9 及以下在原有外部存储权限下直接移动文件；
 * - 目标目录重名不覆盖，给迁入文件追加 `-1`、`-2` 等后缀；
 * - 只有旧目录为空时才删除旧目录，无法迁移的文件保留原处；
 * - 只尝试一次，结果记在现有 `jm2pdf_prefs` 中，不阻塞首帧、不弹窗。
 */
object GalleryMigration {
    private const val PREFS_NAME = "jm2pdf_prefs"
    private const val PREF_KEY_DONE = "gallery_migrated_to_clovera_v1"
    private const val TAG = "CloveraGalleryMigration"

    private const val OLD_DIR_NAME = "J2P Mobile"
    private const val NEW_DIR_NAME = "Clovera"
    private val OLD_RELATIVE_PATH = "${Environment.DIRECTORY_PICTURES}/$OLD_DIR_NAME/"
    private val NEW_RELATIVE_PATH = "${Environment.DIRECTORY_PICTURES}/$NEW_DIR_NAME/"

    fun migrateIfNeeded(context: Context) {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getBoolean(PREF_KEY_DONE, false)) return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                migrateMediaStore(app)
            } else {
                migrateLegacy(app)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "gallery migration failed", t)
        } finally {
            prefs.edit().putBoolean(PREF_KEY_DONE, true).apply()
        }
    }

    /** 不覆盖已有文件：重名时在扩展名前追加 `-1`、`-2`… */
    internal fun uniqueDisplayName(name: String, used: Set<String>): String {
        if (name !in used) return name
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var index = 1
        while (true) {
            val candidate = "$stem-$index$ext"
            if (candidate !in used) return candidate
            index++
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun migrateMediaStore(context: Context) {
        val resolver = context.contentResolver
        val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val nameColumn = MediaStore.Images.Media.DISPLAY_NAME
        val pathColumn = MediaStore.Images.Media.RELATIVE_PATH

        val used = mutableSetOf<String>()
        runCatching {
            resolver.query(
                collection,
                arrayOf(nameColumn),
                "$pathColumn = ?",
                arrayOf(NEW_RELATIVE_PATH),
                null,
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    cursor.getString(0)?.let { used.add(it) }
                }
            }
        }.onFailure { Log.w(TAG, "query target gallery failed", it) }

        val pending = mutableListOf<Pair<Long, String>>()
        resolver.query(
            collection,
            arrayOf(MediaStore.Images.Media._ID, nameColumn),
            "$pathColumn = ?",
            arrayOf(OLD_RELATIVE_PATH),
            null,
        )?.use { cursor ->
            val idIndex = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val nameIndex = cursor.getColumnIndexOrThrow(nameColumn)
            while (cursor.moveToNext()) {
                val id = cursor.getLong(idIndex)
                val name = cursor.getString(nameIndex)?.takeIf { it.isNotBlank() } ?: "image-$id"
                pending.add(id to name)
            }
        }

        for ((id, originalName) in pending) {
            val targetName = uniqueDisplayName(originalName, used)
            val values = ContentValues().apply {
                put(pathColumn, NEW_RELATIVE_PATH)
                put(nameColumn, targetName)
            }
            try {
                val uri = ContentUris.withAppendedId(collection, id)
                val rows = resolver.update(uri, values, null, null)
                if (rows > 0) {
                    used.add(targetName)
                } else {
                    Log.w(TAG, "skip gallery item $id: update affected 0 rows")
                }
            } catch (t: Throwable) {
                // 非本应用创建或无权限修改的条目保留在旧目录
                Log.w(TAG, "skip gallery item $id: ${t.javaClass.simpleName}")
            }
        }

        // API 29+ 分区存储下直接删除公共目录可能失败；只有旧目录为空时才尝试删除
        runCatching {
            @Suppress("DEPRECATION")
            val oldDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                OLD_DIR_NAME,
            )
            if (oldDir.isDirectory && oldDir.listFiles().isNullOrEmpty()) {
                oldDir.delete()
            }
        }.onFailure { Log.w(TAG, "remove old gallery directory failed", it) }
    }

    private fun migrateLegacy(context: Context) {
        @Suppress("DEPRECATION")
        val pictures = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
        val oldDir = File(pictures, OLD_DIR_NAME)
        if (!oldDir.isDirectory) return
        val newDir = File(pictures, NEW_DIR_NAME)
        if (!newDir.exists() && !newDir.mkdirs()) {
            Log.w(TAG, "create target gallery directory failed")
            return
        }
        val used = (newDir.listFiles()?.map { it.name } ?: emptyList()).toMutableSet()
        val files = oldDir.listFiles()?.filter { it.isFile } ?: emptyList()
        for (source in files) {
            val targetName = uniqueDisplayName(source.name, used)
            val target = File(newDir, targetName)
            val moved = try {
                source.renameTo(target) || run {
                    source.copyTo(target, overwrite = false)
                    if (!source.delete()) {
                        target.delete()
                        false
                    } else {
                        true
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "legacy gallery move failed: ${source.name}", t)
                false
            }
            if (moved) {
                used.add(targetName)
                MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), null, null)
            }
        }
        if (oldDir.listFiles().isNullOrEmpty()) {
            oldDir.delete()
        }
    }
}
