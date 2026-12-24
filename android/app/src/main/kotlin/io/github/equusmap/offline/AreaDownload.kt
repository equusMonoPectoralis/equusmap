package io.github.equusmap.offline

import android.content.Context
import android.content.Intent
import io.github.equusmap.net.AppJson
import io.github.equusmap.net.AreaJob
import io.github.equusmap.net.Problem
import io.github.equusmap.net.Region
import io.github.equusmap.net.ServerClient
import io.github.equusmap.net.ServerException
import java.io.File
import java.io.IOException
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException

/** What was asked, kept on disk so that an interrupted download can go on. */
@Serializable
data class AreaRequest(val name: String, val bounds: Region, val storage: Long, val replaces: String? = null, val job: AreaJob? = null)

enum class Phase { PREPARING, DOWNLOADING, INSTALLING }

data class Download(val request: AreaRequest, val phase: Phase = Phase.PREPARING, val done: Long = 0, val total: Long = 0, val problem: Problem? = null) {
    val running get() = problem == null
}

/** Downloads one area at a time. It belongs to the application: [DownloadService] keeps it alive in the background. */
class AreaDownload(private val context: Context, private val backend: Backend) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val areas get() = backend.areas
    private val note = File(areas.pending, "request.json")
    private val state = MutableStateFlow(unfinished())
    val current: StateFlow<Download?> = state.asStateFlow()
    private var work: Job? = null

    private fun unfinished(): Download? = try {
        Download(AppJson.decodeFromString<AreaRequest>(note.readText()), problem = Problem.INTERRUPTED)
    } catch (_: IOException) { null } catch (_: SerializationException) { null }

    fun start(request: AreaRequest) {
        if (work?.isActive == true) return
        state.value = Download(request)
        work = scope.launch {
            try {
                run(request)
                state.value = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: ServerException) {
                state.update { it?.copy(problem = e.problem) }
            } catch (_: IOException) {
                // The network has its own exceptions: this one comes from the storage.
                state.update { it?.copy(problem = Problem.NO_SPACE) }
            }
        }
        context.startForegroundService(Intent(context, DownloadService::class.java))
    }

    fun retry() { state.value?.request?.let(::start) }

    fun cancel() {
        val running = work
        val job = saved()?.job
        scope.launch {
            running?.cancelAndJoin()
            areas.pending.deleteRecursively()
            state.value = null
            if (job != null) forget(job)
        }
    }

    private fun saved(): AreaRequest? = unfinished()?.request

    private suspend fun forget(job: AreaJob) {
        try { backend.client?.dropArea(job.id) } catch (_: ServerException) { /* the server deletes it by itself within a day */ }
    }

    private fun save(request: AreaRequest) {
        areas.pending.mkdirs()
        note.writeText(AppJson.encodeToString(AreaRequest.serializer(), request))
    }

    private suspend fun run(asked: AreaRequest) = withContext(Dispatchers.IO) {
        val client = backend.client ?: throw ServerException(Problem.UNREACHABLE)
        val old = saved()?.takeIf { it.bounds == asked.bounds }
        if (old == null) areas.pending.deleteRecursively()
        if (context.noBackupFilesDir.usableSpace < asked.storage * 5 / 4) throw ServerException(Problem.NO_SPACE)
        save(asked.copy(job = old?.job))
        val job = ready(client, asked, old?.job)
        save(asked.copy(job = job))

        val total = job.files.sumOf { it.bytes }
        var before = 0L
        for (file in job.files) {
            val dest = File(areas.pending, file.name)
            client.download("api/v1/offline/${job.id}/${file.name}", dest, file.sha256) { n ->
                state.update { it?.copy(phase = Phase.DOWNLOADING, done = before + n, total = total) }
            }
            before += file.bytes
        }
        state.update { it?.copy(phase = Phase.INSTALLING) }
        drawingFiles(client)
        val folder = File(areas.pending, "area").apply { deleteRecursively(); mkdirs() }
        unzip(File(areas.pending, AreaJob.ROADS), File(folder, Areas.ROADS))
        GZIPInputStream(File(areas.pending, AreaJob.PLACES).inputStream().buffered(), BUFFER).bufferedReader().use { lines ->
            PlaceIndex.build(lines, File(folder, Areas.PLACES)) { ensureActive() }
        }
        if (!File(areas.pending, AreaJob.MAP).renameTo(File(folder, Areas.MAP))) throw IOException("The map could not be stored")
        val bytes = folder.walk().filter { it.isFile }.sumOf { it.length() }
        areas.add(Area(job.id, asked.name, asked.bounds, job.data, bytes, System.currentTimeMillis()), folder, asked.replaces)
        areas.pending.deleteRecursively()
        forget(job)
    }

    /** Waits until the server has prepared the files, starting again when it has forgotten them. */
    private suspend fun ready(client: ServerClient, asked: AreaRequest, known: AreaJob?): AreaJob {
        var job = known?.let { try { client.areaJob(it.id) } catch (e: ServerException) { if (e.problem == Problem.AREA_GONE) null else throw e } }
            ?: client.requestArea(asked.bounds).also { save(asked.copy(job = it)) }
        while (true) {
            if (!job.safe) throw ServerException(Problem.SERVER)
            when (job.status) {
                "ready" -> return job
                "preparing" -> delay(POLL_MILLIS)
                "empty" -> throw ServerException(Problem.EMPTY_AREA)
                else -> throw ServerException(Problem.SERVER)
            }
            job = client.areaJob(job.id)
        }
    }

    /** Styles and letters, shared by all areas. */
    private suspend fun drawingFiles(client: ServerClient) {
        val fonts = File(areas.look, "fonts")
        for (font in FONTS) for (start in 0 until 65536 step 256) {
            val range = "$start-${start + 255}"
            val dest = File(fonts, "$font/$range.pbf")
            if (dest.exists()) continue
            dest.parentFile?.mkdirs()
            // The map waits for every letter it needs: rare alphabets get an empty file instead of a failure.
            if (LETTERS.any { start in it }) client.save(client.url("map/fonts/$font/$range.pbf"), dest) else dest.createNewFile()
        }
        for (dark in listOf(false, true)) client.save(client.styleUrl(dark, Areas.STYLE_BASE), File(areas.look, if (dark) "dark.json" else "light.json"))
    }

    private suspend fun unzip(from: File, to: File) = withContext(Dispatchers.IO) {
        GZIPInputStream(from.inputStream().buffered(), BUFFER).use { input ->
            to.outputStream().use { out ->
                val buffer = ByteArray(BUFFER)
                while (true) {
                    ensureActive()
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                }
            }
        }
    }

    private companion object {
        const val POLL_MILLIS = 1_000L
        const val BUFFER = 256 * 1024
        val FONTS = listOf("Noto Sans Regular", "Noto Sans Bold")

        /** Latin, Greek, Cyrillic, their accents, and punctuation. */
        val LETTERS = listOf(0..1279, 7680..8703)
    }
}
