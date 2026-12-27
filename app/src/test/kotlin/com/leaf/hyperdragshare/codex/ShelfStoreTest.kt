package com.leaf.hyperdragshare.codex

import android.net.Uri
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class ShelfStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private var time = 1_000_000L

    @Test
    fun explicitTextAndImageImportsSurviveReopeningTheStore() {
        val directory = folder.newFolder("shelf")
        val store = ShelfStore(directory) { time }
        val text = "  第一行\n第二行  "
        val textId = id()
        val imageId = id()
        val data = byteArrayOf(1, 2, 3)
        store.saveText(textId, text)
        time++
        store.saveImage(imageId, ShareUriToken.PNG_SUFFIX) { data.inputStream() }

        val reopened = ShelfStore(directory) { time }
        val items = reopened.list()
        assertEquals(listOf(imageId, textId), items.map { it.id })
        assertEquals(ShelfContent.Text(text), items.last().content)
        assertTrue(data.contentEquals(reopened.imageFile(items.first()).readBytes()))
    }

    @Test
    fun rotatingOrRestoringDeliveryDoesNotReimportEvenAfterDeletion() {
        val directory = folder.newFolder("shelf")
        val store = ShelfStore(directory) { time }
        val request = id()
        store.saveText(request, "初次内容")

        val reopened = ShelfStore(directory) { time }
        assertEquals(ShelfContent.Text("初次内容"), reopened.saveText(request, "重复投递").single().content)
        reopened.delete(request)
        assertTrue(ShelfStore(directory) { time }.saveText(request, "恢复旧页面").isEmpty())

        val independent = id()
        assertEquals(independent, reopened.saveText(independent, "初次内容").single().id)
    }

    @Test
    fun expiredImagesAreRemovedAndPinnedItemsStartANewRetentionWindowWhenUnpinned() {
        val store = newStore()
        val pinned = id()
        val image = id()
        store.saveText(pinned, "置顶文字")
        time++
        val imageEntry = store.saveImage(image, ShareUriToken.PNG_SUFFIX) { byteArrayOf(1).inputStream() }
            .first()
        assertEquals(listOf(pinned, image), store.setPinned(pinned, true).map { it.id })
        val imageFile = store.imageFile(imageEntry)

        time += ShelfStore.RETENTION_MS
        assertEquals(pinned, store.list().single().id)
        assertFalse(imageFile.exists())

        assertEquals(time + ShelfStore.RETENTION_MS, store.setPinned(pinned, false).single().expiresAt())
        time += ShelfStore.RETENTION_MS
        assertTrue(store.list().isEmpty())
    }

    @Test
    fun clearUnpinnedPreservesPinnedItemsAndRemovesTheirDeletedPeersFiles() {
        val store = newStore()
        val pinned = id()
        val unpinned = id()
        val data = byteArrayOf(1, 3, 5)
        val pinnedItem = store.saveImage(pinned, ShareUriToken.PNG_SUFFIX) { data.inputStream() }.single()
        val unpinnedItem = store.saveImage(unpinned, ShareUriToken.JPEG_SUFFIX) { data.inputStream() }
            .single { it.id == unpinned }
        val pinnedFile = store.imageFile(pinnedItem)
        val unpinnedFile = store.imageFile(unpinnedItem)
        store.setPinned(pinned, true)

        assertEquals(pinned, store.clearUnpinned().single().id)
        assertTrue(pinnedFile.isFile)
        assertFalse(unpinnedFile.exists())
        assertTrue(store.delete(pinned).isEmpty())
        assertFalse(pinnedFile.exists())
    }

    @Test
    fun failedImageCopyPreservesExistingItemsAndCleansUpPartialFile() {
        val directory = folder.newFolder("shelf")
        val store = ShelfStore(directory) { time }
        val existing = id()
        val incoming = id()
        store.saveText(existing, "保留")
        val broken = object : InputStream() {
            private var firstRead = true

            override fun read(): Int = throw IOException("Source unavailable")

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (!firstRead) throw IOException("Source unavailable")
                firstRead = false
                buffer[offset] = 1
                return 1
            }
        }

        assertThrows(IOException::class.java) {
            store.saveImage(incoming, ShareUriToken.PNG_SUFFIX) { broken }
        }
        assertTrue(directory.resolve("images").listFiles().orEmpty().isEmpty())
        assertEquals(existing, store.list().single().id)
        assertEquals(2, store.saveImage(incoming, ShareUriToken.PNG_SUFFIX) { byteArrayOf(1).inputStream() }.size)
    }

    @Test
    fun entryAndUtf8TextBoundsDoNotRemoveExistingContent() {
        val store = newStore()
        val existing = id()
        store.saveText(existing, "保留")
        val tooLong = assertThrows(ShelfStore.LimitReached::class.java) {
            store.saveText(id(), "中".repeat(ShelfStore.MAX_TEXT_BYTES / 3 + 1))
        }
        assertEquals(ShelfStore.Limit.TEXT, tooLong.limit)
        assertEquals(existing, store.list().single().id)

        repeat(ShelfStore.MAX_ITEMS - 1) { store.saveText(id(), "更多文字") }
        val full = assertThrows(ShelfStore.LimitReached::class.java) {
            store.saveText(id(), "没有空位")
        }
        assertEquals(ShelfStore.Limit.ENTRIES, full.limit)
        assertEquals(ShelfStore.MAX_ITEMS, store.list().size)
        assertTrue(store.list().any { it.id == existing })
    }

    @Test
    fun onlyTheModulesCanonicalPrivateImageUriIsAccepted() {
        val token = id()
        val own = "content://" + ImageStagingClient.AUTHORITY
        assertEquals(ShareUriToken.PNG_SUFFIX, shelfImageSuffix(Uri.parse("$own/shared/$token.png")))
        assertEquals(ShareUriToken.JPEG_SUFFIX, shelfImageSuffix(Uri.parse("$own/shared/$token")))
        assertNull(shelfImageSuffix(Uri.parse("content://media/shared/$token.png")))
        assertNull(shelfImageSuffix(Uri.parse("$own/other/$token.png")))
        assertNull(shelfImageSuffix(Uri.parse("$own/shared/$token.png?other=1")))
        assertNull(shelfImageSuffix(Uri.parse("$own/shared/$token.png#extra")))
        assertNull(shelfImageSuffix(Uri.parse("$own/shared/not-a-uuid.png")))
    }

    private fun newStore(): ShelfStore = ShelfStore(folder.newFolder("shelf")) { time }

    private fun id(): String = UUID.randomUUID().toString()
}
