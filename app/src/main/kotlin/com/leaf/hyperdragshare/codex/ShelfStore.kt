package com.leaf.hyperdragshare.codex

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.PersistableBundle
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal sealed interface ShelfContent {
    data class Text(val value: String) : ShelfContent
    data class Image(val suffix: String, val byteCount: Long) : ShelfContent
}

internal data class ShelfItem(
    val id: String,
    val addedAt: Long,
    val content: ShelfContent,
    val pinned: Boolean = false,
    val retainedSince: Long = addedAt,
) {
    fun expiresAt(): Long? = if (pinned) null else retainedSince + ShelfStore.RETENTION_MS
}

internal class ShelfStore(
    private val directory: File,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val indexFile = File(directory, "index.json")
    private val imageDirectory = File(directory, "images")

    private data class State(
        val items: List<ShelfItem> = emptyList(),
        val importedIds: List<String> = emptyList(),
    )

    enum class Limit { ENTRIES, TEXT, IMAGE, STORAGE }

    class LimitReached(val limit: Limit) : IOException()

    fun list(): List<ShelfItem> = synchronized(lock) {
        readActive().items
    }

    fun saveText(requestId: String, text: String): List<ShelfItem> = append(requestId) {
        require(text.isNotBlank())
        if (text.length > MAX_TEXT_BYTES || text.toByteArray(Charsets.UTF_8).size > MAX_TEXT_BYTES) {
            throw LimitReached(Limit.TEXT)
        }
        ShelfContent.Text(text)
    }

    fun saveImage(
        requestId: String,
        suffix: String,
        openStream: () -> InputStream,
    ): List<ShelfItem> = append(requestId) { items ->
        require(suffix == ShareUriToken.PNG_SUFFIX || suffix == ShareUriToken.JPEG_SUFFIX)
        val imageBytes = items.sumOf { (it.content as? ShelfContent.Image)?.byteCount ?: 0L }
        val remaining = MAX_TOTAL_IMAGE_BYTES - imageBytes
        if (remaining <= 0L) throw LimitReached(Limit.STORAGE)

        ensureDirectory(imageDirectory)
        val temporary = File(imageDirectory, "$requestId.pending")
        try {
            val bytes = openStream().use { input ->
                FileOutputStream(temporary).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var copied = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        copied += count
                        if (copied > MAX_IMAGE_BYTES) throw LimitReached(Limit.IMAGE)
                        if (copied > remaining) throw LimitReached(Limit.STORAGE)
                        output.write(buffer, 0, count)
                    }
                    if (copied == 0L) throw IOException("Empty shelf image")
                    output.fd.sync()
                    copied
                }
            }
            replaceFile(temporary, imageFile(requestId, suffix))
            ShelfContent.Image(suffix, bytes)
        } finally {
            temporary.delete()
        }
    }

    fun setPinned(id: String, pinned: Boolean): List<ShelfItem> = change { current ->
        val time = now()
        current.map {
            if (it.id == id && it.pinned != pinned) {
                it.copy(pinned = pinned, retainedSince = if (pinned) it.retainedSince else time)
            } else {
                it
            }
        }
    }

    fun delete(id: String): List<ShelfItem> = change { items -> items.filterNot { it.id == id } }

    fun clearUnpinned(): List<ShelfItem> = change { items -> items.filter { it.pinned } }

    fun imageFile(item: ShelfItem): File = imageFile(item.id, (item.content as ShelfContent.Image).suffix)

    private fun imageFile(id: String, suffix: String): File =
        File(imageDirectory, ShareUriToken.fileName(id, suffix))

    private fun append(
        requestId: String,
        createContent: (List<ShelfItem>) -> ShelfContent,
    ): List<ShelfItem> = synchronized(lock) {
        require(validRequestId(requestId))
        val time = now()
        val state = readActive(time)
        if (requestId in state.importedIds || state.items.any { it.id == requestId }) {
            return@synchronized state.items
        }
        if (state.items.size >= MAX_ITEMS) throw LimitReached(Limit.ENTRIES)

        val content = createContent(state.items)
        val items = order(listOf(ShelfItem(requestId, time, content)) + state.items)
        val next = State(items, (state.importedIds + requestId).takeLast(MAX_IMPORT_IDS))
        try {
            writeIndex(next)
        } catch (error: Exception) {
            if (content is ShelfContent.Image) imageFile(requestId, content.suffix).delete()
            throw error
        }
        items
    }

    private fun change(edit: (List<ShelfItem>) -> List<ShelfItem>): List<ShelfItem> = synchronized(lock) {
        val state = readActive()
        val items = order(edit(state.items))
        if (items != state.items) {
            writeIndex(state.copy(items = items))
            clearOrphanImages(items)
        }
        items
    }

    private fun readActive(time: Long = now()): State {
        val state = readIndex()
        val items = order(state.items.filter { it.expiresAt()?.let { expiry -> expiry > time } ?: true })
        val active = state.copy(items = items)
        if (items.size != state.items.size) writeIndex(active)
        clearOrphanImages(items)
        return active
    }

    private fun clearOrphanImages(items: List<ShelfItem>) {
        val keep = items.mapNotNull {
            if (it.content is ShelfContent.Image) imageFile(it).name else null
        }.toSet()
        imageDirectory.listFiles()?.forEach { file ->
            if (file.isFile && file.name !in keep) file.delete()
        }
        // An interrupted index replacement can leave a temporary index beside the committed one.
        File(directory, "index.pending").delete()
    }

    private fun readIndex(): State {
        if (!indexFile.exists()) return State()
        val index = JSONObject(indexFile.readText(Charsets.UTF_8))
        require(index.getInt("version") == INDEX_VERSION)
        val entries = index.getJSONArray("items")
        val imports = index.getJSONArray("importedIds")
        val items = List(entries.length()) { position ->
            val entry = entries.getJSONObject(position)
            val id = entry.getString("id")
            require(validRequestId(id))
            val content = when (entry.getString("type")) {
                "text" -> ShelfContent.Text(entry.getString("text"))
                "image" -> {
                    val suffix = entry.getString("suffix")
                    require(suffix == ShareUriToken.PNG_SUFFIX || suffix == ShareUriToken.JPEG_SUFFIX)
                    val bytes = entry.getLong("bytes")
                    require(bytes in 1L..MAX_IMAGE_BYTES)
                    ShelfContent.Image(suffix, bytes)
                }
                else -> throw IOException("Unknown shelf entry type")
            }
            ShelfItem(
                id, entry.getLong("addedAt"), content, entry.getBoolean("pinned"), entry.getLong("retainedSince"),
            )
        }
        return State(items, List(imports.length(), imports::getString))
    }

    private fun writeIndex(state: State) {
        ensureDirectory(directory)
        val entries = state.items.map { item ->
            JSONObject()
                .put("id", item.id)
                .put("addedAt", item.addedAt)
                .put("pinned", item.pinned)
                .put("retainedSince", item.retainedSince)
                .apply {
                    when (val content = item.content) {
                        is ShelfContent.Text -> put("type", "text").put("text", content.value)
                        is ShelfContent.Image -> put("type", "image")
                            .put("suffix", content.suffix)
                            .put("bytes", content.byteCount)
                    }
                }
        }
        val index = JSONObject()
            .put("version", INDEX_VERSION)
            .put("items", JSONArray(entries))
            .put("importedIds", JSONArray(state.importedIds))
        val temporary = File(directory, "index.pending")
        try {
            FileOutputStream(temporary).use { output ->
                output.write(index.toString().toByteArray(Charsets.UTF_8))
                output.fd.sync()
            }
            replaceFile(temporary, indexFile)
        } finally {
            temporary.delete()
        }
    }

    companion object {
        private val lock = Any()
        private const val INDEX_VERSION = 1
        private const val MAX_IMPORT_IDS = 64
        const val RETENTION_MS = 7L * 24 * 60 * 60 * 1000
        const val MAX_ITEMS = 30
        const val MAX_TEXT_BYTES = 64 * 1024
        const val MAX_IMAGE_BYTES = 32L * 1024 * 1024
        const val MAX_TOTAL_IMAGE_BYTES = 128L * 1024 * 1024

        fun validRequestId(id: String?): Boolean = try {
            id != null && UUID.fromString(id).toString() == id
        } catch (_: IllegalArgumentException) {
            false
        }

        private fun order(items: List<ShelfItem>): List<ShelfItem> = items.sortedWith(
            compareByDescending<ShelfItem> { it.pinned }.thenByDescending { it.addedAt },
        )

        private fun ensureDirectory(directory: File) {
            if (!directory.isDirectory && !directory.mkdirs()) {
                throw IOException("Unable to create shelf directory")
            }
        }

        private fun replaceFile(temporary: File, destination: File) {
            Files.move(
                temporary.toPath(),
                destination.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        }
    }
}

internal object ShelfWork {
    val io = Dispatchers.IO.limitedParallelism(1)
    val scope = CoroutineScope(SupervisorJob() + io)
    private const val CLEANUP_JOB_ID = 0x48534846
    private const val EXPIRY_KEY = "expiry"

    fun store(context: Context): ShelfStore = ShelfStore(File(context.noBackupFilesDir, "shelf"))

    fun refreshCleanup(context: Context) {
        val app = context.applicationContext
        scope.launch {
            runCatching { scheduleCleanup(app, store(app).list()) }
        }
    }

    fun scheduleCleanup(context: Context, items: List<ShelfItem>) {
        val expiry = items.mapNotNull { it.expiresAt() }.minOrNull()
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        // The next shelf access also prunes expired entries if the system declines the job.
        runCatching {
            val existing = scheduler.getPendingJob(CLEANUP_JOB_ID)
            if (expiry == null) {
                if (existing != null) scheduler.cancel(CLEANUP_JOB_ID)
            } else if (existing?.extras?.getLong(EXPIRY_KEY) != expiry) {
                val job = JobInfo.Builder(CLEANUP_JOB_ID, ComponentName(context, ShelfCleanupJob::class.java))
                    .setMinimumLatency((expiry - System.currentTimeMillis()).coerceAtLeast(1L))
                    .setExtras(PersistableBundle().apply { putLong(EXPIRY_KEY, expiry) })
                    .build()
                scheduler.schedule(job)
            }
        }
    }
}

class ShelfCleanupJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val app = applicationContext
        work = scope.launch {
            val result = withContext(ShelfWork.io) { runCatching { ShelfWork.store(app).list() } }
            jobFinished(params, result.isFailure)
            if (result.isSuccess) ShelfWork.refreshCleanup(app)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return true
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
