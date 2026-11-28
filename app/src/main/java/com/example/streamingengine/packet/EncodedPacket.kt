package com.example.streamingengine.packet

import java.nio.ByteBuffer

enum class PacketKind {
    VIDEO_CONFIG,
    VIDEO_FRAME,
    AUDIO_CONFIG,
    AUDIO_FRAME
}

data class EncodedPacket(
    val kind: PacketKind,
    val ptsUs: Long,
    val dtsUs: Long,
    val isKeyFrame: Boolean,
    val data: ByteArray,
    val width: Int = 0,
    val height: Int = 0,
    val fps: Int = 30,
    val sampleRate: Int = 44100,
    val channelCount: Int = 2
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is EncodedPacket) return false
        return kind == other.kind && ptsUs == other.ptsUs && isKeyFrame == other.isKeyFrame && data.contentEquals(other.data)
    }

    override fun hashCode(): Int {
        var result = kind.hashCode()
        result = 31 * result + ptsUs.hashCode()
        result = 31 * result + isKeyFrame.hashCode()
        result = 31 * result + data.contentHashCode()
        return result
    }
}

object AvcConfigParser {

    fun parseAnnexBNalus(data: ByteArray): List<ByteArray> {
        val nalus = mutableListOf<ByteArray>()
        var i = 0
        var naluStart = -1
        while (i < data.size) {
            val scLen = startCodeLength(data, i)
            if (scLen > 0) {
                if (naluStart >= 0 && i > naluStart) {
                    nalus.add(data.copyOfRange(naluStart, i))
                }
                i += scLen
                naluStart = i
            } else {
                i++
            }
        }
        if (naluStart in 0 until data.size) {
            nalus.add(data.copyOfRange(naluStart, data.size))
        }
        if (nalus.isEmpty() && data.isNotEmpty()) {
            nalus.add(data)
        }
        return nalus
    }

    fun extractSpsPps(csd0: ByteArray, csd1: ByteArray? = null): Pair<ByteArray, ByteArray>? {
        val combined = parseAnnexBNalus(csd0).toMutableList()
        if (csd1 != null && csd1.isNotEmpty()) {
            combined.addAll(parseAnnexBNalus(csd1))
        }
        val sps = combined.firstOrNull { (it.firstOrNull()?.toInt()?.and(0x1F)) == 7 } ?: return null
        val pps = combined.firstOrNull { (it.firstOrNull()?.toInt()?.and(0x1F)) == 8 } ?: return null
        return sps to pps
    }

    fun buildAvcDecoderConfigRecord(sps: ByteArray, pps: ByteArray): ByteArray {
        val profile = if (sps.size > 1) sps[1] else 0x42.toByte()
        val compat = if (sps.size > 2) sps[2] else 0xC0.toByte()
        val level = if (sps.size > 3) sps[3] else 0x1F.toByte()
        val totalSize = 11 + sps.size + pps.size
        val buf = ByteBuffer.allocate(totalSize)
        buf.put(0x01) // configurationVersion = 1
        buf.put(profile) // AVCProfileIndication
        buf.put(compat) // profile_compatibility
        buf.put(level) // AVCLevelIndication
        buf.put(0xFF.toByte()) // lengthSizeMinusOne = 3 (4 bytes)
        buf.put(0xE1.toByte()) // numOfSequenceParameterSets = 1
        buf.putShort(sps.size.toShort())
        buf.put(sps)
        buf.put(0x01) // numOfPictureParameterSets = 1
        buf.putShort(pps.size.toShort())
        buf.put(pps)
        return buf.array()
    }

    fun annexBToAvcc(data: ByteArray): ByteArray {
        val nalus = parseAnnexBNalus(data).filter {
            val type = it.firstOrNull()?.toInt()?.and(0x1F) ?: 0
            type != 7 && type != 8 && type != 9 // strip SPS/PPS/AUD when sending frame tags if needed, or keep IDR/non-IDR
        }
        val effective = if (nalus.isNotEmpty()) nalus else parseAnnexBNalus(data)
        val totalBytes = effective.sumOf { 4 + it.size }
        val out = ByteBuffer.allocate(totalBytes)
        for (nalu in effective) {
            out.putInt(nalu.size)
            out.put(nalu)
        }
        return out.array()
    }

    private fun startCodeLength(data: ByteArray, index: Int): Int {
        if (index + 3 <= data.size &&
            data[index] == 0.toByte() &&
            data[index + 1] == 0.toByte() &&
            data[index + 2] == 1.toByte()
        ) {
            return 3
        }
        if (index + 4 <= data.size &&
            data[index] == 0.toByte() &&
            data[index + 1] == 0.toByte() &&
            data[index + 2] == 0.toByte() &&
            data[index + 3] == 1.toByte()
        ) {
            return 4
        }
        return 0
    }
}
