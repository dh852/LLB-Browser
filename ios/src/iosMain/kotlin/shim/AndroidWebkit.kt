package android.webkit

import platform.UniformTypeIdentifiers.UTType

class MimeTypeMap {
    fun getMimeTypeFromExtension(ending: String): String? = MORE[ending] ?: ending.ifEmpty { null }?.let { UTType.typeWithFilenameExtension(it)?.preferredMIMEType }
    fun getExtensionFromMimeType(type: String?): String? =
        type?.let { MORE.entries.firstOrNull { (_, known) -> known == it }?.key ?: UTType.typeWithMIMEType(it)?.preferredFilenameExtension?.let { ending -> if (ending == "jpeg") "jpg" else ending } }
    companion object {
        private val MORE = mapOf("epub" to "application/epub+zip", "apk" to "application/vnd.android.package-archive", "mkv" to "video/x-matroska", "webm" to "video/webm", "ogg" to "audio/ogg")
        private val one = MimeTypeMap()
        fun getSingleton() = one
    }
}
