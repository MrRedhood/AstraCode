package com.astracode.editor

/**
 * Editor-facing wrapper around the UTF-8 Piece Table.
 *
 * All document lengths and edit positions are UTF-8 bytes. Platform text-widget
 * indices are translated only at the UI boundary.
 */
class EditorBuffer(
    initialText: String = "",
    historyLimit: Int = 256,
    historyByteLimit: Long = DEFAULT_UNDO_HISTORY_BYTE_LIMIT,
) {
    private val table = PieceTable(initialText, historyLimit, historyByteLimit)

    val length: Int get() = table.byteLength
    val byteLength: Int get() = table.byteLength
    val lineCount: Int get() = table.lineCount()
    val canUndo: Boolean get() = table.canUndo
    val canRedo: Boolean get() = table.canRedo
    val retainedHistoryBytes: Long get() = table.retainedHistoryBytes
    fun consumeHistoryBudgetNotice(): UndoHistoryBudgetNotice? = table.consumeHistoryBudgetNotice()

    fun text(): String = table.toString()
    fun bytes(): ByteArray = table.toByteArray()

    fun insert(byteOffset: Int, text: String) = table.insert(byteOffset, text)
    fun delete(startByteOffset: Int, endByteOffset: Int): String =
        table.delete(startByteOffset, endByteOffset)
    fun replace(startByteOffset: Int, endByteOffset: Int, text: String): String =
        table.replace(startByteOffset, endByteOffset, text)
    fun substring(startByteOffset: Int, endByteOffset: Int): String =
        table.substring(startByteOffset, endByteOffset)
    fun applyTextFieldSnapshot(text: String) = table.replaceDocumentText(text)

    /**
     * Applies one small edit received from Android/Compose text controls.
     * The public range uses Kotlin String (UTF-16) indices; the Piece Table
     * receives only validated UTF-8 byte offsets.
     */
    fun replaceTextRange(textStartIndex: Int, textEndIndex: Int, replacement: String): String {
        require(textStartIndex >= 0 && textEndIndex >= textStartIndex)
        val snapshot = text()
        val startByte = Utf8OffsetMapper.byteOffsetForTextIndex(snapshot, textStartIndex)
        val endByte = Utf8OffsetMapper.byteOffsetForTextIndex(snapshot, textEndIndex)
        return table.replace(startByte, endByte, replacement)
    }

    /**
     * Performs the UTF-16-to-UTF-8 conversion once, checks the resulting size,
     * and only then mutates the Piece Table. A null result means the edit was
     * rejected and the original document was left untouched.
     */
    fun replaceTextRangeWithinLimit(
        textStartIndex: Int,
        textEndIndex: Int,
        replacement: String,
        maximumDocumentByteLength: Long,
    ): String? {
        require(maximumDocumentByteLength >= 0L)
        require(textStartIndex >= 0 && textEndIndex >= textStartIndex)
        val snapshot = text()
        val startByte = Utf8OffsetMapper.byteOffsetForTextIndex(snapshot, textStartIndex)
        val endByte = Utf8OffsetMapper.byteOffsetForTextIndex(snapshot, textEndIndex)
        val nextLength = byteLength.toLong() - (endByte - startByte).toLong() +
            replacement.toByteArray(Charsets.UTF_8).size.toLong()
        if (nextLength > maximumDocumentByteLength) return null
        table.replace(startByte, endByte, replacement)
        return text()
    }

    fun lineOfOffset(byteOffset: Int): Int = table.lineOfOffset(byteOffset)

    fun byteOffsetForTextIndex(textIndex: Int): Int =
        Utf8OffsetMapper.byteOffsetForTextIndex(text(), textIndex)

    fun textIndexForByteOffset(byteOffset: Int): Int =
        Utf8OffsetMapper.textIndexForByteOffset(text(), byteOffset)

    /**
     * Converts a platform text-widget index into an LSP UTF-8 position.
     * The widget index is UTF-16 because that is what Kotlin String APIs use;
     * the returned LSP character coordinate is a UTF-8 byte count.
     */
    fun lspPositionForTextIndex(textIndex: Int): LspPosition =
        LspPositionCodec.positionForByteOffset(
            bytes(),
            byteOffsetForTextIndex(textIndex),
        )

    /** Converts a negotiated UTF-8 LSP position back to a platform text index. */
    fun textIndexForLspPosition(position: LspPosition): Int =
        textIndexForByteOffset(
            LspPositionCodec.byteOffsetForPosition(bytes(), position),
        )

    fun undo(): Boolean = table.undo()
    fun redo(): Boolean = table.redo()
    fun compact() = table.compact()
}
