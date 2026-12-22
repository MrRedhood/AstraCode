package com.astracode.app

internal data class SourceHealthMark(
    val checkedAt: Long,
    val files: Int,
    val tests: Int,
    val maintenanceMarkers: Int,
    val mergeConflictFiles: Int,
    val dependencyWarnings: Int,
) {
    init {
        require(checkedAt > 0 && listOf(files, tests, maintenanceMarkers, mergeConflictFiles, dependencyWarnings).all { it >= 0 })
        require(tests <= files && mergeConflictFiles <= files)
    }
}

internal fun Health.sourceMark(at: Long): SourceHealthMark =
    SourceHealthMark(at, files, testFiles, notes, conflicts.size, risks.size)

internal fun decodeSourceHealth(value: String?): List<SourceHealthMark> =
    value.orEmpty().lineSequence().take(12).mapNotNull { row ->
        val columns = row.split(',')
        if (columns.size != 6) return@mapNotNull null
        runCatching {
            SourceHealthMark(columns[0].toLong(), columns[1].toInt(), columns[2].toInt(), columns[3].toInt(),
                columns[4].toInt(), columns[5].toInt())
        }.getOrNull()
    }.distinctBy { it.checkedAt }.sortedByDescending { it.checkedAt }.toList()

internal fun encodeSourceHealth(existing: String?, next: SourceHealthMark): String =
    (listOf(next) + decodeSourceHealth(existing)).distinctBy { it.checkedAt }
        .sortedByDescending { it.checkedAt }.take(12)
        .joinToString("\n") { mark ->
            listOf(mark.checkedAt, mark.files, mark.tests, mark.maintenanceMarkers, mark.mergeConflictFiles, mark.dependencyWarnings)
                .joinToString(",")
        }

internal fun sourceHealthDeltas(newer: SourceHealthMark, older: SourceHealthMark): List<Pair<String, Int>> = listOf(
    "Saved files" to (newer.files - older.files),
    "Test files detected" to (newer.tests - older.tests),
    "Maintenance markers" to (newer.maintenanceMarkers - older.maintenanceMarkers),
    "Files with conflict markers" to (newer.mergeConflictFiles - older.mergeConflictFiles),
    "Dependency warnings" to (newer.dependencyWarnings - older.dependencyWarnings),
)
