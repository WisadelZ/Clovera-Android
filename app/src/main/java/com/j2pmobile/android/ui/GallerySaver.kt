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
package com.j2pmobile.android.ui

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import java.io.File

/** 保存图片/动图到系统相册（`Pictures/Clovera`）：Android 10+ 走 MediaStore，更早写公共目录并扫描。 */
object GallerySaver {

    const val GALLERY_DIRNAME = "Clovera"

    fun hasPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED

    /** 保存字节到相册，返回显示文件名；失败抛出异常。 */
    fun save(context: Context, baseName: String, data: ByteArray): String {
        val extension = imageExtension(data)
        val name = "%s.%s".format(sanitizeFileName(baseName), extension)
        val mime = when (extension) {
            "jpg" -> "image/jpeg"
            "gif" -> "image/gif"
            "png" -> "image/png"
            "webp" -> "image/webp"
            else -> "image/$extension"
        }
        val resolver = context.contentResolver
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, mime)
                put(
                    MediaStore.Images.Media.RELATIVE_PATH,
                    Environment.DIRECTORY_PICTURES + "/" + GALLERY_DIRNAME,
                )
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri: Uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("无法写入相册")
            try {
                resolver.openOutputStream(uri)?.use { it.write(data) }
                    ?: throw IllegalStateException("无法写入相册")
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } catch (exc: Throwable) {
                resolver.delete(uri, null, null)
                throw exc
            }
        } else {
            @Suppress("DEPRECATION")
            val pictures = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
            val folder = File(pictures, GALLERY_DIRNAME)
            if (!folder.isDirectory && !folder.mkdirs()) {
                throw IllegalStateException("无法创建相册目录")
            }
            val target = File(folder, name)
            target.outputStream().use { it.write(data) }
            MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), arrayOf(mime), null)
        }
        return name
    }

    private fun sanitizeFileName(text: String): String {
        val cleaned = text.trim().replace(Regex("[\\\\/:*?\"<>|\\x00-\\x1f]"), "_")
        return cleaned.ifEmpty { "image" }
    }

    private fun imageExtension(data: ByteArray): String = when {
        data.size >= 8 && data[0] == 0xFF.toByte() && data[1] == 0xD8.toByte() -> "jpg"
        data.size >= 8 && data[1] == 'P'.code.toByte() && data[2] == 'N'.code.toByte() -> "png"
        data.size >= 12 && data[8] == 'W'.code.toByte() && data[9] == 'E'.code.toByte() -> "webp"
        data.size >= 6 && data[0] == 'G'.code.toByte() && data[1] == 'I'.code.toByte() -> "gif"
        else -> "jpg"
    }
}
