package com.astracode.app

internal data class IdlePoseBeat(val pose: MascotPose, val milliseconds: Int = 3300) {
    init {
        require(pose in mascotIdlePoses)
        require(milliseconds in IdlePoseDurations)
    }
}

internal const val MAX_IDLE_POSE_BEATS=16
internal val IdlePoseDurations = listOf(1900,3300,4700)
internal val defaultIdlePoseSequence by lazy { mascotIdlePoses.map { IdlePoseBeat(it) } }

internal fun idlePoseSequenceEncode(beats: List<IdlePoseBeat>): String {
    require(beats.size in 1..MAX_IDLE_POSE_BEATS)
    return beats.joinToString(";") { it.pose.name + ":" + it.milliseconds }
}

internal fun idlePoseSequenceDecode(raw: String?): List<IdlePoseBeat> {
    if (raw.isNullOrBlank() || raw.length > 400) return defaultIdlePoseSequence
    return runCatching {
        val records = raw.split(';')
        require(records.size in 1..MAX_IDLE_POSE_BEATS)
        records.map { record ->
            val (name,millis) = record.split(':').also { require(it.size == 2) }
            IdlePoseBeat(MascotPose.valueOf(name),millis.toInt())
        }
    }.getOrElse { defaultIdlePoseSequence }
}

internal fun moveIdlePoseBeat(beats: List<IdlePoseBeat>, index: Int, offset: Int): List<IdlePoseBeat> {
    if (index !in beats.indices || index+offset !in beats.indices || offset !in listOf(-1,1)) return beats
    return beats.toMutableList().apply { add(index+offset,removeAt(index)) }
}
