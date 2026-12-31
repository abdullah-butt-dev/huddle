package com.huddle.core.rules

object Validation {
    const val MAX_ROOM_NAME = 40
    const val MAX_PERSON_NAME = 30
    const val MAX_TEXT = 2000

    /** Returns the cleaned name, or null when nothing usable is left. */
    fun roomName(input: String): String? = singleLine(input).takeIf { it.length in 2..MAX_ROOM_NAME }

    fun personName(input: String): String? = singleLine(input).takeIf { it.length in 2..MAX_PERSON_NAME }

    /** Null when too long. An empty result is only valid alongside a file. */
    fun messageText(input: String): String? = input.trim().takeIf { it.length <= MAX_TEXT }

    private fun singleLine(input: String) =
        input.filter { !it.isISOControl() || it.isWhitespace() }.trim().replace(Regex("\\s+"), " ")
}

object FileRules {
    const val MAX_BYTES = 50L * 1024 * 1024

    private val types = mapOf(
        "jpg" to "image/jpeg",
        "jpeg" to "image/jpeg",
        "png" to "image/png",
        "webp" to "image/webp",
        "gif" to "image/gif",
        "heic" to "image/heic",
        "pdf" to "application/pdf",
        "txt" to "text/plain",
        "csv" to "text/csv",
        "rtf" to "application/rtf",
        "doc" to "application/msword",
        "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "ppt" to "application/vnd.ms-powerpoint",
        "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "xls" to "application/vnd.ms-excel",
        "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "odt" to "application/vnd.oasis.opendocument.text",
        "ods" to "application/vnd.oasis.opendocument.spreadsheet",
        "odp" to "application/vnd.oasis.opendocument.presentation",
    )

    val mimeTypes: List<String> = types.values.distinct()

    /** The type comes from our own table, never from what the other device claims. */
    fun mimeFor(name: String): String? = types[name.substringAfterLast('.', "").lowercase()]

    fun extensionFor(mime: String): String? = types.entries.firstOrNull { it.value == mime }?.key

    fun isAcceptable(name: String, size: Long): Boolean = mimeFor(name) != null && size in 1..MAX_BYTES

    /** Strips folders and unsafe characters, so a received name cannot escape its directory. */
    fun safeName(name: String): String {
        val base = name.substringAfterLast('/').substringAfterLast('\\')
            .map { if (it.isLetterOrDigit() || it in " ._-()") it else '_' }
            .joinToString("")
            .trim(' ', '.')
        val extension = base.substringAfterLast('.', "").take(8)
        val stem = base.substringBeforeLast('.', base).take(60).trim(' ', '.').ifEmpty { "file" }
        return if (extension.isEmpty() || !base.contains('.')) stem else "$stem.$extension"
    }
}
