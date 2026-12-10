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
    fun `rejects headers it cannot read`() {
        assertNull(imageHeaderSize(ByteArray(0)))
        assertNull(imageHeaderSize("not an image at all".encodeToByteArray()))
        assertNull(imageHeaderSize(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())))
        assertNull(imageHeaderSize(encode("png", 720, 1200).copyOf(12)))
        // A GIF has a readable size but no PNG or JPEG signature, so it falls back to the default ratio.
        assertNull(imageHeaderSize(encode("gif", 720, 1200)))
    }
}
