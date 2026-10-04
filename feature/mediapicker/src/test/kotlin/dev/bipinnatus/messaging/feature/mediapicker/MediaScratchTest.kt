package dev.bipinnatus.messaging.feature.mediapicker

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * scratch 产物(MediaScratchFileProvider 等价物):cacheDir/mediascratchspace 预创建 +
 * content uri(FileProvider authority 与清单一致)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MediaScratchTest {

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test
    fun create_makesFileUnderScratchDir_andContentUri() {
        val output = MediaScratchFiles.create(context, "jpg")
        assertTrue(output.file.exists())
        assertEquals("mediascratchspace", output.file.parentFile?.name)
        assertTrue(
            output.uri.startsWith("content://dev.bipinnatus.messaging.mediapicker.scratch/"),
        )
        assertTrue(output.uri.endsWith(".jpg"))
    }

    @Test
    fun create_isUniquePerCall() {
        val a = MediaScratchFiles.create(context, "3gpp")
        val b = MediaScratchFiles.create(context, "3gpp")
        assertFalse(a.file == b.file)
        assertFalse(a.uri == b.uri)
    }

    @Test
    fun delete_removesPhysicalFile() {
        val output = MediaScratchFiles.create(context, "mp4")
        assertTrue(output.file.exists())
        MediaScratchFiles.delete(output)
        assertFalse(output.file.exists())
    }
}
