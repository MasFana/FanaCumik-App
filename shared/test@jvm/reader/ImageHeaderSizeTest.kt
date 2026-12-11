package com.masfana.fanacumik.reader

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ImageHeaderSizeTest {

    private fun encode(format: String, width: Int, height: Int): ByteArray {
        val out = ByteArrayOutputStream()
        ImageIO.write(BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), format, out)
        return out.toByteArray()
    }

    @Test
    fun `reads png and jpeg dimensions`() {
        val png = imageHeaderSize(encode("png", 720, 1200))
        assertEquals(720, png?.width)
        assertEquals(1200, png?.height)
        assertEquals(0.6f, png?.aspectRatio)

        val jpeg = imageHeaderSize(encode("jpg", 800, 1000))
        assertEquals(800, jpeg?.width)
        assertEquals(1000, jpeg?.height)
        assertEquals(0.8f, jpeg?.aspectRatio)
    }

    @Test
    fun `walks past a leading jpeg segment`() {
        val jpeg = encode("jpg", 540, 1080)
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
        // APP0 with a 2002 byte payload, so the frame header sits well past the start of the file.
        out.write(byteArrayOf(0xFF.toByte(), 0xE0.toByte(), 0x07, 0xD0.toByte()))
        out.write(ByteArray(1998))
        out.write(jpeg.drop(2).toByteArray())

        val size = imageHeaderSize(out.toByteArray())
        assertEquals(540, size?.width)
        assertEquals(1080, size?.height)
    }

    @Test
    fun `reads gif and bmp dimensions`() {
        val gif = imageHeaderSize(encode("gif", 720, 1200))
        assertEquals(720, gif?.width)
        assertEquals(1200, gif?.height)

        val bmp = imageHeaderSize(encode("bmp", 640, 480))
        assertEquals(640, bmp?.width)
        assertEquals(480, bmp?.height)
    }

    @Test
    fun `reads webp dimensions in all three layouts`() {
        val extended = imageHeaderSize(webp("VP8X", vp8xPayload(1024, 768)))
        assertEquals(1024, extended?.width)
        assertEquals(768, extended?.height)

        val lossy = imageHeaderSize(webp("VP8 ", vp8Payload(800, 600) + ByteArray(32)).copyOf(30))
        assertEquals(800, lossy?.width)
        assertEquals(600, lossy?.height)

        val lossless = imageHeaderSize(webp("VP8L", vp8lPayload(320, 240)))
        assertEquals(320, lossless?.width)
        assertEquals(240, lossless?.height)

        // A chunk it does not know is skipped by its own length, so a later frame chunk is still read.
        val afterJunk = imageHeaderSize(webp("VP8L", vp8lPayload(320, 240), junk = byteArrayOf(1, 2, 3)))
        assertEquals(320, afterJunk?.width)
        assertEquals(240, afterJunk?.height)
    }

    private fun webp(fourcc: String, payload: ByteArray, junk: ByteArray? = null): ByteArray {
        fun chunk(type: String, data: ByteArray) = type.encodeToByteArray() + le32(data.size) +
            data + ByteArray(data.size % 2)
        val image = chunk(fourcc, payload)
        val chunks = if (junk == null) image else chunk("JUNK", junk) + image
        return "RIFF".encodeToByteArray() + le32(chunks.size + 4) + "WEBP".encodeToByteArray() + chunks
    }

    private fun vp8xPayload(width: Int, height: Int): ByteArray =
        byteArrayOf(0, 0, 0, 0) + le24(width - 1) + le24(height - 1)

    private fun vp8Payload(width: Int, height: Int): ByteArray =
        byteArrayOf(0, 0, 0, 0x9D.toByte(), 0x01, 0x2A) + le16(width) + le16(height)

    private fun vp8lPayload(width: Int, height: Int): ByteArray =
        byteArrayOf(0x2F) + le32((width - 1) or ((height - 1) shl 14))

    private fun le16(value: Int): ByteArray = byteArrayOf(value.toByte(), (value shr 8).toByte())

    private fun le24(value: Int): ByteArray =
        byteArrayOf(value.toByte(), (value shr 8).toByte(), (value shr 16).toByte())

    private fun le32(value: Int): ByteArray =
        byteArrayOf(value.toByte(), (value shr 8).toByte(), (value shr 16).toByte(), (value shr 24).toByte())


    @Test
    fun `rejects headers it cannot read`() {
        assertNull(imageHeaderSize(ByteArray(0)))
        assertNull(imageHeaderSize("not an image at all".encodeToByteArray()))
        assertNull(imageHeaderSize(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())))
        assertNull(imageHeaderSize(encode("png", 720, 1200).copyOf(12)))
        // A RIFF container with no chunk inside it carries no size anywhere.
        assertNull(imageHeaderSize("RIFF\u0000\u0000\u0000\u0000WEBP".encodeToByteArray()))
        // A WebP lossy chunk without its start code is not a frame header either.
        assertNull(imageHeaderSize(webp("VP8 ", byteArrayOf(0, 0, 0, 0x11, 0x22, 0x33, 0, 0, 0, 0))))
        assertNull(imageHeaderSize(webp("VP8X", vp8xPayload(1024, 768)).copyOf(29)))
        val oversizedChunk = webp("JUNK", byteArrayOf(0)).also { le32(Int.MAX_VALUE).copyInto(it, 16) }
        assertNull(imageHeaderSize(oversizedChunk))
    }
}
