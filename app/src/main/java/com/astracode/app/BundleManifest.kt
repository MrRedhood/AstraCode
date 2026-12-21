package com.astracode.app

/** Bounded reader for length-delimited AAPT2 XmlNode fields needed by the bundle inventory. */
private fun ByteArray.fields(number: Int): List<ByteArray> {
    var cursor = 0
    fun readInt(): Int {
        var out = 0L
        for (shift in 0..28 step 7) {
            require(cursor < size)
            val b = get(cursor++).toInt() and 255
            out = out or ((b and 127).toLong() shl shift)
            if (b < 128) {
                require(out <= Int.MAX_VALUE)
                return out.toInt()
            }
        }
        error("Oversized manifest integer")
    }
    val found = arrayListOf<ByteArray>()
    while (cursor < size) {
        val key = readInt()
        when (key and 7) {
            0 -> readInt()
            1 -> cursor += 8
            2 -> {
                val length = readInt()
                require(length <= size-cursor)
                if (key ushr 3 == number) {
                    require(found.size < 8192)
                    found += copyOfRange(cursor,cursor+length)
                }
                cursor += length
            }
            5 -> cursor += 4
            else -> error("Invalid manifest field")
        }
        require(cursor <= size)
    }
    return found
}
internal fun bundleManifest(bytes: ByteArray): Pair<String,Set<String>> {
    require(bytes.size in 1..2097152)
    fun ByteArray.string(field: Int) = fields(field).firstOrNull()?.decodeToString()?.take(256).orEmpty()
    fun ByteArray.attribute(name: String) = fields(4).firstOrNull { it.string(2) == name }?.string(3).orEmpty()
    val manifest = bytes.fields(1).single()
    require(manifest.string(3) == "manifest") { "Invalid bundle manifest" }
    val permissions = manifest.fields(5).mapNotNull { node ->
        val element = node.fields(1).singleOrNull() ?: return@mapNotNull null
        if (element.string(3) in setOf("uses-permission","uses-permission-sdk-23"))
            element.attribute("name").takeIf { it.isNotEmpty() } else null
    }.toSet()
    return (manifest.attribute("package") + " " + manifest.attribute("versionName")).trim() to permissions
}
