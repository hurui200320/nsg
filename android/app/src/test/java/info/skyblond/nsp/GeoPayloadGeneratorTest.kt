package info.skyblond.nsp.ble

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.ZoneOffset
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

class GeoPayloadGeneratorTest {

    @Test
    fun generatedPayloadIs41Bytes() {
        val payload = GeoPayloadGenerator.buildFake()
        assertEquals(41, payload.size)
    }

    @Test
    fun headerIsCorrect() {
        val payload = GeoPayloadGenerator.buildFake()
        // 0x007F little-endian: first byte 0x7F, second byte 0x00
        assertEquals(0x7F.toByte(), payload[0])
        assertEquals(0x00.toByte(), payload[1])
    }

    @Test
    fun standardFieldIsWgs84() {
        val payload = GeoPayloadGenerator.buildFake()
        val standard = payload.copyOfRange(25, 31).toString(Charsets.US_ASCII)
        assertEquals("WGS-84", standard)
    }

    @Test
    fun buildEncodesPositiveCoordinatesAndAltitude() {
        val timestamp = ZonedDateTime.of(2026, 7, 15, 12, 34, 56, 0, ZoneOffset.UTC)
        val payload = GeoPayloadGenerator.build(
            latitude = 39.9042,
            longitude = 116.4074,
            altitude = 52.4,
            timestamp = timestamp
        )
        assertEquals(41, payload.size)
        val buffer = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0x007F.toShort(), buffer.getShort(0))
        assertEquals('N'.code.toByte(), payload[2])
        assertEquals(39.toByte(), payload[3])
        assertEquals('E'.code.toByte(), payload[7])
        assertEquals(116.toByte(), payload[8])
        assertEquals('P'.code.toByte(), payload[13])
        assertEquals(52.toShort(), buffer.getShort(14))
        assertEquals(2026.toShort(), buffer.getShort(16))
        assertEquals(7.toByte(), payload[18])
        assertEquals(15.toByte(), payload[19])
        assertEquals(12.toByte(), payload[20])
        assertEquals(34.toByte(), payload[21])
        assertEquals(56.toByte(), payload[22])
    }

    @Test
    fun buildEncodesNegativeCoordinatesAndAltitudeWithMRef() {
        val timestamp = ZonedDateTime.of(2026, 1, 2, 3, 4, 5, 0, ZoneOffset.UTC)
        val payload = GeoPayloadGenerator.build(
            latitude = -33.8688,
            longitude = -151.2093,
            altitude = -154.6,
            timestamp = timestamp
        )
        val buffer = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals('S'.code.toByte(), payload[2])
        assertEquals(33.toByte(), payload[3])
        assertEquals('W'.code.toByte(), payload[7])
        assertEquals(151.toByte(), payload[8])
        assertEquals('M'.code.toByte(), payload[13])
        assertEquals(155.toShort(), buffer.getShort(14))
    }

    @Test
    fun buildEncodesNearZeroNegativeAltitudeAsPositiveZero() {
        val timestamp = ZonedDateTime.of(2026, 1, 2, 3, 4, 5, 0, ZoneOffset.UTC)
        val payload = GeoPayloadGenerator.build(
            latitude = 0.0,
            longitude = 0.0,
            altitude = -0.4,
            timestamp = timestamp
        )
        val buffer = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals('P'.code.toByte(), payload[13])
        assertEquals(0.toShort(), buffer.getShort(14))
    }
}
