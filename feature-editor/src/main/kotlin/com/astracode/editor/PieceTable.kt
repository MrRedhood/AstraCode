package com.astracode.editor

import java.nio.charset.StandardCharsets
import java.util.ArrayDeque

internal const val DEFAULT_UNDO_HISTORY_BYTE_LIMIT = 8L * 1024L * 1024L

/** The accepted document edit remains intact; only recoverable edit history was shortened. */
enum class UndoHistoryBudgetNotice { OLDER_EDITS_EVICTED, EDIT_TOO_LARGE }

/**
 * Piece Table whose only document coordinate is a UTF-8 byte offset.
 *
 * Inserts and deletes must begin and end on UTF-8 code-point boundaries. The
 * table stores raw UTF-8 bytes; Strings are created only at API boundaries.
 */
class PieceTable(
    initialText: String = "",
    private val historyLimit: Int = 256,
    private val historyByteLimit: Long = DEFAULT_UNDO_HISTORY_BYTE_LIMIT,
) {
    private enum class Source { ORIGINAL, ADD }

    private data class Piece(val source: Source, val start: Int, val length: Int)

    private data class Edit(
        val offset: Int,
        val removed: ByteArray,
        val inserted: ByteArray,
    ) {
        val payloadBytes: Long get() = removed.size.toLong() + inserted.size.toLong()
    }

    private class AppendBuffer(initialCapacity: Int = 1024) {
        private var storage = ByteArray(initialCapacity.coerceAtLeast(1))
        var size: Int = 0
            private set

        fun append(bytes: ByteArray): Int {
            val start = size
            val required = size.toLong() + bytes.size.toLong()
            require(required <= Int.MAX_VALUE.toLong()) { "Document is too large" }
            ensureCapacity(required.toInt())
            bytes.copyInto(storage, start)
            size = required.toInt()
            return start
        }

        operator fun get(index: Int): Byte = storage[index]

        fun copyInto(sourceStart: Int, destination: ByteArray, destinationStart: Int, length: Int) {
            storage.copyInto(destination, destinationStart, sourceStart, sourceStart + length)
        }

        fun reset(bytes: ByteArray) {
            storage = ByteArray(maxOf(1024, bytes.size))
            bytes.copyInto(storage)
            size = bytes.size
        }

        private fun ensureCapacity(required: Int) {
            if (required <= storage.size) return
            var capacity = storage.size
            while (capacity < required) {
                val nextCapacity = (capacity.toLong() * 2L)
                    .coerceAtMost(Int.MAX_VALUE.toLong())
                require(nextCapacity > capacity.toLong()) { "Document is too large" }
                capacity = nextCapacity.toInt()
            }
            storage = storage.copyOf(capacity)
        }
    }

    private var original = initialText.toByteArray(StandardCharsets.UTF_8)
    private val additions = AppendBuffer()
    private val pieces = mutableListOf<Piece>()
    private val undoHistory = ArrayDeque<Edit>()
    private val redoHistory = ArrayDeque<Edit>()
    private var documentLength = original.size
    private var historyPayloadBytes = 0L
    private var olderEvictionNotified = false
    private var pendingHistoryBudgetNotice: UndoHistoryBudgetNotice? = null

    init {
        require(historyLimit >= 0) { "historyLimit must not be negative" }
        require(historyByteLimit >= 0L) { "historyByteLimit must not be negative" }
        if (original.isNotEmpty()) pieces += Piece(Source.ORIGINAL, 0, original.size)
    }

    /** Number of UTF-8 bytes in the document. All edit offsets use this unit. */
    val length: Int get() = documentLength
    val byteLength: Int get() = documentLength
    val isEmpty: Boolean get() = documentLength == 0
    val canUndo: Boolean get() = undoHistory.isNotEmpty()
    val canRedo: Boolean get() = redoHistory.isNotEmpty()
    /** Exact retained UTF-8 payload bytes across both history stacks. */
    val retainedHistoryBytes: Long get() = historyPayloadBytes
    fun consumeHistoryBudgetNotice(): UndoHistoryBudgetNotice? = pendingHistoryBudgetNotice.also {
        pendingHistoryBudgetNotice = null
    }
    val pieceCount: Int get() = pieces.size

    /** Returns one raw UTF-8 byte at [byteOffset]. */
    operator fun get(byteOffset: Int): Byte {
        require(byteOffset in 0 until documentLength) { "Byte offset is outside the document" }
        var logicalOffset = 0
        for (piece in pieces) {
            val pieceEnd = logicalOffset + piece.length
            if (byteOffset < pieceEnd) {
                return byteAt(piece.source, piece.start + byteOffset - logicalOffset)
            }
            logicalOffset = pieceEnd
        }
        throw IndexOutOfBoundsException("Byte offset is outside the document")
    }

    fun insert(byteOffset: Int, text: String) {
        replace(byteOffset, byteOffset, text)
    }

    fun delete(startByteOffset: Int, endByteOffset: Int): String =
        replace(startByteOffset, endByteOffset, "")

    /** Replaces [startByteOffset, endByteOffset) and returns removed UTF-8 text. */
    fun replace(startByteOffset: Int, endByteOffset: Int, replacement: String): String {
        validateRange(startByteOffset, endByteOffset)
        val replacementBytes = replacement.toByteArray(StandardCharsets.UTF_8)
        val removedBytes = sliceBytesUnchecked(startByteOffset, endByteOffset)
        if (removedBytes.contentEquals(replacementBytes)) return decode(removedBytes)

        applyEdit(startByteOffset, endByteOffset, replacementBytes)
        // A new branch invalidates redo. Keep both the existing edit-count
        // bound and a strict combined byte bound; count alone allowed a few
        // repeated multi-MiB pastes to exhaust Android heap.
        discardRedoHistory()
        if (historyLimit > 0) {
            val edit = Edit(startByteOffset, removedBytes, replacementBytes)
            if (edit.payloadBytes > historyByteLimit) {
                // Skipping this edit while keeping older offsets would make
                // Undo replay against an incompatible document. Preserve the
                // accepted edit itself and reset that history chain.
                discardAllHistory()
                pendingHistoryBudgetNotice = UndoHistoryBudgetNotice.EDIT_TOO_LARGE
            } else {
                if (undoHistory.size >= historyLimit) discardOldestUndo()
                var byteEvicted = false
                while (undoHistory.isNotEmpty() && historyPayloadBytes > historyByteLimit - edit.payloadBytes) {
                    discardOldestUndo()
                    byteEvicted = true
                }
                undoHistory.addLast(edit)
                historyPayloadBytes += edit.payloadBytes
                if (byteEvicted && !olderEvictionNotified) {
                    olderEvictionNotified = true
                    if (pendingHistoryBudgetNotice != UndoHistoryBudgetNotice.EDIT_TOO_LARGE)
                        pendingHistoryBudgetNotice = UndoHistoryBudgetNotice.OLDER_EDITS_EVICTED
                }
            }
        }
        compactIfNeeded()
        return decode(removedBytes)
    }

    fun substring(startByteOffset: Int, endByteOffset: Int): String {
        validateRange(startByteOffset, endByteOffset)
        return decode(sliceBytesUnchecked(startByteOffset, endByteOffset))
    }

    fun sliceBytes(startByteOffset: Int, endByteOffset: Int): ByteArray {
        validateRange(startByteOffset, endByteOffset)
        return sliceBytesUnchecked(startByteOffset, endByteOffset)
    }

    fun lineCount(): Int {
        if (documentLength == 0) return 1
        var lines = 1
        forEachByte { value -> if (value == NEWLINE_BYTE) lines++ }
        return lines
    }

    /** Returns the zero-based line containing this UTF-8 byte offset. */
    fun lineOfOffset(byteOffset: Int): Int {
        require(byteOffset in 0..documentLength) { "Byte offset is outside the document" }
        require(isBoundary(byteOffset)) { "Byte offset splits a UTF-8 character" }

        // Walk each physical piece once. Calling get(index) for every byte would
        // rescan the piece list repeatedly and become very slow after many edits.
        var line = 0
        var logicalOffset = 0
        for (piece in pieces) {
            if (logicalOffset >= byteOffset) break
            val bytesToScan = minOf(piece.length, byteOffset - logicalOffset)
            val sourceStart = piece.start
            for (index in 0 until bytesToScan) {
                if (byteAt(piece.source, sourceStart + index) == NEWLINE_BYTE) line++
            }
            logicalOffset += piece.length
        }
        return line
    }

    fun undo(): Boolean {
        if (undoHistory.isEmpty()) return false
        val edit = undoHistory.removeLast()
        applyEdit(edit.offset, edit.offset + edit.inserted.size, edit.removed)
        redoHistory.addLast(edit)
        compactIfNeeded()
        return true
    }

    fun redo(): Boolean {
        if (redoHistory.isEmpty()) return false
        val edit = redoHistory.removeLast()
        applyEdit(edit.offset, edit.offset + edit.removed.size, edit.inserted)
        undoHistory.addLast(edit)
        compactIfNeeded()
        return true
    }

    /**
     * Applies a Compose/String snapshot as a minimal UTF-8 byte edit.
     * The common prefix/suffix is moved to complete code-point boundaries.
     */
    fun replaceDocumentText(nextText: String) {
        val currentBytes = toByteArray()
        val nextBytes = nextText.toByteArray(StandardCharsets.UTF_8)
        if (currentBytes.contentEquals(nextBytes)) return

        var prefix = 0
        val commonLimit = minOf(currentBytes.size, nextBytes.size)
        while (prefix < commonLimit && currentBytes[prefix] == nextBytes[prefix]) prefix++
        while (prefix > 0 && (!isBoundary(currentBytes, prefix) || !isBoundary(nextBytes, prefix))) {
            prefix--
        }

        var suffix = 0
        while (
            suffix < currentBytes.size - prefix &&
            suffix < nextBytes.size - prefix &&
            currentBytes[currentBytes.size - 1 - suffix] == nextBytes[nextBytes.size - 1 - suffix]
        ) suffix++
        while (
            suffix > 0 &&
            (!isBoundary(currentBytes, currentBytes.size - suffix) ||
                !isBoundary(nextBytes, nextBytes.size - suffix))
        ) suffix--

        val replacement = decode(nextBytes.copyOfRange(prefix, nextBytes.size - suffix))
        replace(prefix, currentBytes.size - suffix, replacement)
    }

    /** Compacts all pieces into one original UTF-8 buffer and clears history. */
    fun compact() {
        compactInternal(clearHistory = true)
    }

    /**
     * Rebuilds the piece storage without changing logical document contents.
     * Edit history remains valid because every stored edit uses document byte
     * offsets and the document snapshot itself has not changed.
     */
    private fun compactInternal(clearHistory: Boolean) {
        val snapshot = toByteArray()
        original = snapshot
        additions.reset(byteArrayOf())
        pieces.clear()
        if (snapshot.isNotEmpty()) pieces += Piece(Source.ORIGINAL, 0, snapshot.size)
        documentLength = snapshot.size
        if (clearHistory) {
            discardAllHistory()
            pendingHistoryBudgetNotice = null
            olderEvictionNotified = false
        }
    }

    private fun discardOldestUndo() {
        historyPayloadBytes -= undoHistory.removeFirst().payloadBytes
    }

    private fun discardRedoHistory() {
        redoHistory.forEach { historyPayloadBytes -= it.payloadBytes }
        redoHistory.clear()
    }

    private fun discardAllHistory() {
        undoHistory.clear()
        redoHistory.clear()
        historyPayloadBytes = 0L
    }

    fun toByteArray(): ByteArray = sliceBytesUnchecked(0, documentLength)

    override fun toString(): String = decode(toByteArray())

    private fun applyEdit(startByteOffset: Int, endByteOffset: Int, replacement: ByteArray) {
        val startIndex = splitAt(startByteOffset)
        val endIndex = splitAt(endByteOffset)
        pieces.subList(startIndex, endIndex).clear()

        if (replacement.isNotEmpty()) {
            val addStart = additions.append(replacement)
            pieces.add(startIndex, Piece(Source.ADD, addStart, replacement.size))
        }
        documentLength += replacement.size - (endByteOffset - startByteOffset)
        coalesceAdjacentPieces()
    }

    private fun splitAt(byteOffset: Int): Int {
        if (byteOffset == 0) return 0
        if (byteOffset == documentLength) return pieces.size

        var logicalOffset = 0
        for (index in pieces.indices) {
            val piece = pieces[index]
            val pieceEnd = logicalOffset + piece.length
            when {
                byteOffset == logicalOffset -> return index
                byteOffset == pieceEnd -> return index + 1
                byteOffset in (logicalOffset + 1) until pieceEnd -> {
                    val leftLength = byteOffset - logicalOffset
                    pieces[index] = piece.copy(length = leftLength)
                    pieces.add(
                        index + 1,
                        piece.copy(
                            start = piece.start + leftLength,
                            length = piece.length - leftLength,
                        ),
                    )
                    return index + 1
                }
            }
            logicalOffset = pieceEnd
        }
        return pieces.size
    }

    private fun coalesceAdjacentPieces() {
        var index = 1
        while (index < pieces.size) {
            val previous = pieces[index - 1]
            val current = pieces[index]
            if (
                previous.source == current.source &&
                previous.start + previous.length == current.start
            ) {
                pieces[index - 1] = previous.copy(length = previous.length + current.length)
                pieces.removeAt(index)
            } else {
                index++
            }
        }
    }

    private fun compactIfNeeded() {
        val retainedAddBytes = additions.size.toLong()
        val threshold = maxOf(256L * 1024L, documentLength.toLong() * 4L)
        if (retainedAddBytes > threshold) compactInternal(clearHistory = false)
    }

    private fun byteAt(source: Source, index: Int): Byte =
        if (source == Source.ORIGINAL) original[index] else additions[index]

    private fun copyBytes(
        source: Source,
        sourceStart: Int,
        destination: ByteArray,
        destinationStart: Int,
        length: Int,
    ) {
        if (source == Source.ORIGINAL) {
            original.copyInto(destination, destinationStart, sourceStart, sourceStart + length)
        } else {
            additions.copyInto(sourceStart, destination, destinationStart, length)
        }
    }

    private fun sliceBytesUnchecked(start: Int, end: Int): ByteArray {
        if (start == end) return byteArrayOf()
        val result = ByteArray(end - start)
        var logicalOffset = 0
        var destinationOffset = 0
        for (piece in pieces) {
            val pieceEnd = logicalOffset + piece.length
            val overlapStart = maxOf(start, logicalOffset)
            val overlapEnd = minOf(end, pieceEnd)
            if (overlapStart < overlapEnd) {
                val count = overlapEnd - overlapStart
                copyBytes(
                    piece.source,
                    piece.start + overlapStart - logicalOffset,
                    result,
                    destinationOffset,
                    count,
                )
                destinationOffset += count
            }
            if (pieceEnd >= end) break
            logicalOffset = pieceEnd
        }
        return result
    }

    private inline fun forEachByte(action: (Byte) -> Unit) {
        for (piece in pieces) {
            for (index in 0 until piece.length) {
                action(byteAt(piece.source, piece.start + index))
            }
        }
    }

    private fun validateRange(start: Int, end: Int) {
        require(start >= 0 && end >= start && end <= documentLength) {
            "Invalid UTF-8 byte range"
        }
        require(isBoundary(start) && isBoundary(end)) {
            "Edit offsets must be at UTF-8 character boundaries"
        }
    }

    private fun isBoundary(offset: Int): Boolean =
        offset == documentLength || !isContinuation(get(offset))

    private fun isBoundary(bytes: ByteArray, offset: Int): Boolean =
        offset == bytes.size || !isContinuation(bytes[offset])

    private fun isContinuation(value: Byte): Boolean = (value.toInt() and 0xC0) == 0x80

    private fun decode(bytes: ByteArray): String = String(bytes, StandardCharsets.UTF_8)

    private companion object {
        val NEWLINE_BYTE: Byte = 0x0A
    }
}
