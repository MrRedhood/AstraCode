package com.astracode.app

import java.util.Base64
import kotlin.math.abs

internal class ScreenPixelBaseline(val width: Int, val height: Int, private val samples: ByteArray) {
    init { require(width in 1..8192 && height in 1..8192 && samples.size == Bytes) }

    data class Comparison(val basisPoints: Int, val matchingSize: Boolean) {
        fun passes(maximumPercent: Int): Boolean {
            require(maximumPercent in 0..10)
            return matchingSize && basisPoints <= maximumPercent * 100
        }
    }

    fun compare(other: ScreenPixelBaseline): Comparison {
        var changed = 0
        for (i in samples.indices step 4) {
            if ((0..3).any { abs((samples[i+it].toInt() and 255) - (other.samples[i+it].toInt() and 255)) > 12 }) changed++
        }
        val roundedUp = (changed * 10000 + Cells - 1) / Cells
        return Comparison(roundedUp, width == other.width && height == other.height)
    }

    fun record(): Map<String,String> = mapOf("version" to "1","width" to width.toString(),"height" to height.toString(),
        "pixels" to Base64.getEncoder().encodeToString(samples))

    companion object {
        private const val Columns = 48
        private const val Rows = 64
        private const val Cells = Columns*Rows
        private const val Bytes = Cells*4

        fun decode(data: Map<String,String>): ScreenPixelBaseline? {
            if (data.isEmpty()) return null
            require(data["version"] == "1")
            val encoded = data.getValue("pixels")
            require(encoded.length == ((Bytes+2)/3)*4)
            return ScreenPixelBaseline(data.getValue("width").toInt(),data.getValue("height").toInt(),
                Base64.getDecoder().decode(encoded))
        }

        fun sample(width: Int, height: Int, pixel: (Int,Int) -> Int): ScreenPixelBaseline {
            require(width in 1..8192 && height in 1..8192)
            val data = ByteArray(Bytes)
            var i = 0
            for (y in 0 until Rows) for (x in 0 until Columns) {
                val argb = pixel((2*x+1)*width/(2*Columns),(2*y+1)*height/(2*Rows))
                for (bit in 0..24 step 8) data[i++] = (argb ushr bit).toByte()
            }
            return ScreenPixelBaseline(width,height,data)
        }
    }
}
