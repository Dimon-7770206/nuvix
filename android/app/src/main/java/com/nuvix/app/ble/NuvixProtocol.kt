package com.nuvix.app.ble

import java.util.UUID

enum class EyeMode(val code: Byte, val label: String) {
    AUTO(0x00, "Auto"),
    NORMAL(0x01, "Normal"),
    HAPPY(0x02, "Happy"),
    SURPRISED(0x03, "Surprised"),
    SLEEPY(0x04, "Sleepy"),
    WINK(0x05, "Wink")
}

object NuvixProtocol {
    const val DEVICE_NAME = "NUVIX"
    const val TARGET_MTU = 517
    const val DEFAULT_MTU = 23
    const val MAX_ATTRIBUTE_LENGTH = 512
    const val MAX_TEXT_BYTES = 32_768 // ~16,000 Cyrillic or 32,768 ASCII chars (matches ESP32-C3 firmware)

    val SERVICE_UUID: UUID = UUID.fromString("6E400001-B5A3-F393-E0A9-E50E24DCCA9E")
    val CHAR_RX_UUID: UUID = UUID.fromString("6E400002-B5A3-F393-E0A9-E50E24DCCA9E")
    val CHAR_TX_UUID: UUID = UUID.fromString("6E400003-B5A3-F393-E0A9-E50E24DCCA9E")
    val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    // Framing opcodes (matches nuvix_esp32c3.ino)
    const val OP_START: Byte = 0x01
    const val OP_CHUNK: Byte = 0x02
    const val OP_END: Byte = 0x03
    const val OP_CLEAR: Byte = 0x04
    const val OP_EYES: Byte = 0x05

    /**
     * Returns the maximum UTF-8 payload bytes allowed in a single frame
     * (accounting for 3-byte ATT header, 512-byte characteristic limit, and 1-byte opcode).
     */
    fun maxPayloadBytesForMtu(mtu: Int): Int {
        val effectiveAttPayload = (mtu - 3).coerceIn(20, MAX_ATTRIBUTE_LENGTH)
        return (effectiveAttPayload - 1).coerceAtLeast(1)
    }

    /**
     * Splits text into safe UTF-8 chunks without breaking multi-byte characters (Cyrillic, emoji, etc.).
     */
    fun splitUtf8Safely(text: String, maxChunkBytes: Int): List<ByteArray> {
        val allBytes = text.toByteArray(Charsets.UTF_8)
        if (allBytes.isEmpty()) return emptyList()

        val safeLimit = maxChunkBytes.coerceAtLeast(4) // at least 4 bytes for any UTF-8 character
        val chunks = mutableListOf<ByteArray>()
        var offset = 0

        while (offset < allBytes.size) {
            var end = (offset + safeLimit).coerceAtMost(allBytes.size)

            // Back up if we landed inside a UTF-8 continuation sequence (10xxxxxx)
            if (end < allBytes.size) {
                var safeEnd = end
                while (safeEnd > offset && (allBytes[safeEnd].toInt() and 0xC0) == 0x80) {
                    safeEnd--
                }
                if (safeEnd > offset) {
                    end = safeEnd
                }
            }

            chunks.add(allBytes.copyOfRange(offset, end))
            offset = end
        }

        return chunks
    }

    /**
     * Builds the full packet sequence [START(+chunk0), CHUNK(+chunk1)..., END].
     */
    fun buildFramedPackets(text: String, mtu: Int): Pair<List<ByteArray>, Int> {
        val maxPayload = maxPayloadBytesForMtu(mtu)
        val rawChunks = splitUtf8Safely(text, maxPayload)
        val totalBytes = rawChunks.sumOf { it.size }
        val packets = mutableListOf<ByteArray>()

        if (rawChunks.isEmpty()) {
            packets.add(byteArrayOf(OP_START))
            packets.add(byteArrayOf(OP_END))
            return packets to 0
        }

        rawChunks.forEachIndexed { index, chunk ->
            val opcode = if (index == 0) OP_START else OP_CHUNK
            val packet = ByteArray(1 + chunk.size)
            packet[0] = opcode
            System.arraycopy(chunk, 0, packet, 1, chunk.size)
            packets.add(packet)
        }
        packets.add(byteArrayOf(OP_END))

        return packets to totalBytes
    }
}
