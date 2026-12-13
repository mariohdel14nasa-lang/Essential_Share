package com.sameerasw.medrop

import com.sameerasw.medrop.domain.model.EssentialShareSettings
import com.sameerasw.medrop.domain.model.NfcFileDescriptor
import com.sameerasw.medrop.domain.model.NfcTransferPayload
import com.sameerasw.medrop.domain.model.SharedFileItem
import com.sameerasw.medrop.services.EssentialShareServer
import com.sameerasw.medrop.utils.FileShareUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EssentialShareUnitTest {

    @Test
    fun formatFileSize_formatsAllUnits() {
        assertEquals("0 B", FileShareUtils.formatFileSize(0L))
        assertEquals("512 B", FileShareUtils.formatFileSize(512L))
        assertTrue(FileShareUtils.formatFileSize(1536L).contains("KB"))
        assertTrue(FileShareUtils.formatFileSize(5L * 1024L * 1024L).contains("MB"))
    }

    @Test
    fun sanitizeFileName_removesPathTraversalAndInvalidChars() {
        assertEquals("report_2026.pdf", FileShareUtils.sanitizeFileName("../../dir/report:2026.pdf"))
        assertTrue(FileShareUtils.sanitizeFileName("///").startsWith("essential_file_"))
    }

    @Test
    fun isImageFile_detectsByMimeOrExtension() {
        assertTrue(FileShareUtils.isImageFile("image/png", "photo.bin"))
        assertTrue(FileShareUtils.isImageFile("application/octet-stream", "vacation.JPG"))
        assertFalse(FileShareUtils.isImageFile("application/pdf", "notes.pdf"))
    }

    @Test
    fun settings_filtersActiveFilesAndComputesTotals() {
        val f1 = SharedFileItem("1", "content://1", "a.pdf", 1000L, "application/pdf", isSelected = true)
        val f2 = SharedFileItem("2", "content://2", "b.zip", 2500L, "application/zip", isSelected = false)
        val f3 = SharedFileItem("3", "content://3", "c.jpg", 3000L, "image/jpeg", isSelected = true)

        val settings = EssentialShareSettings(selectedFiles = listOf(f1, f2, f3))
        assertEquals(2, settings.activeSelectedFiles().size)
        assertEquals(4000L, settings.totalSelectedSize())
        assertEquals("2 Files", settings.effectiveBundleTitle("Empty", "%1\$d Files"))
    }

    @Test
    fun server_payloadToBundleBuildsDownloadUrls() {
        val payload = NfcTransferPayload(
            transferId = "abc123",
            senderName = "Pixel 9",
            baseUrl = "http://192.168.1.15:8473/",
            files = listOf(
                NfcFileDescriptor(0, "photo.jpg", 2048L, "image/jpeg"),
                NfcFileDescriptor(1, "doc.pdf", 4096L, "application/pdf"),
            ),
        )

        val bundle = EssentialShareServer.payloadToBundle(payload)
        assertEquals("Pixel 9", bundle.senderName)
        assertEquals(6144L, bundle.totalSizeBytes)
        assertEquals("http://192.168.1.15:8473/d/abc123/file/0", bundle.files[0].downloadUrl)
        assertEquals("http://192.168.1.15:8473/d/abc123/file/1", bundle.files[1].downloadUrl)
        assertFalse(bundle.isAlreadySaved)
    }
}
