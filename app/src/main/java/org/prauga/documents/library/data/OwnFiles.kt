// SPDX-FileCopyrightText: 2026 Debayan G <debz.exe@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later

package org.prauga.documents.library.data

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

internal fun isOwnFile(context: Context, file: File): Boolean {
    val root = context.filesDir.canonicalPath + File.separator
    return runCatching { file.canonicalPath.startsWith(root) }.getOrDefault(false)
}

internal fun sha256(input: InputStream): ByteArray {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    while (true) {
        val read = input.read(buffer)
        if (read < 0) break
        digest.update(buffer, 0, read)
    }
    return digest.digest()
}

// The name comes from another app's provider; it must not be able to step out of the copy's
// own folder into the rest of the app's storage.
internal fun safeFileName(displayName: String): String {
    val name = displayName.substringAfterLast('/').substringAfterLast('\\')
    return if (name.isBlank() || name == "." || name == "..") "document" else name
}

/** Also deletes the now-empty subfolder. */
internal fun deleteOwnCopy(uri: Uri) {
    val path = uri.path ?: return
    val file = File(path)
    file.delete()
    file.parentFile?.delete()
}
