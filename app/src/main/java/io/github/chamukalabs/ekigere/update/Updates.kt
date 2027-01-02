package io.github.chamukalabs.ekigere.update

import android.content.Intent
import android.content.pm.PackageInstaller
import android.util.Log
import io.github.chamukalabs.ekigere.EkigereApp
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException

private const val MAX_TRIES = 5

/** Doubled with each try in a row, so about a minute passes before giving up. */
private const val RETRY_MS = 2_000L

/** The download, Android's own copy of it, and the unpacked app. */
private const val SPACE_FACTOR = 3

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class Nothing(val message: String) : UpdateState
    data class Available(val build: Build) : UpdateState
    data class Downloading(val build: Build, val bytes: Long) : UpdateState
    data class Ready(val build: Build) : UpdateState
    data class Installing(val build: Build) : UpdateState

    /** With a [build] the download can go on from where it stopped. */
    data class Failed(val message: String, val build: Build? = null) : UpdateState
}

/** Lives with the app, so closing the panel does not stop a download. Nothing here runs until a button is pressed. */
class Updates(private val app: EkigereApp) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val installer = Installer(app)
    private val folder = File(app.cacheDir, "update")
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state
    private var work: Job? = null

    @Volatile private var session: Int? = null

    val mayInstall: Boolean get() = installer.allowed

    fun check() = begin(UpdateState.Checking) {
        _state.value = try {
            look(app.settings.testBuilds)
        } catch (e: Refused) {
            Log.w("Ekigere", "Update check refused", e)
            UpdateState.Failed(if (e.busy) "GitHub is busy. Try again in an hour." else "GitHub did not answer as expected. Try again later.")
        } catch (e: IOException) {
            Log.w("Ekigere", "Update check failed", e)
            UpdateState.Failed("Could not reach GitHub. Check the internet connection.")
        } catch (e: SerializationException) {
            Log.w("Ekigere", "Update check not understood", e)
            UpdateState.Failed("GitHub did not answer as expected. Try again later.")
        }
    }

    private fun look(testBuilds: Boolean): UpdateState {
        val builds = if (testBuilds) Releases.list(GitHub.recent()) else Releases.one(GitHub.stable() ?: return UpdateState.Nothing("There is no stable version yet."))
        val newer = Releases.newer(builds, installer.installedCode, testBuilds) ?: return UpdateState.Nothing("You have the newest version.")
        // Downloaded before the app was closed.
        val file = fileOf(newer)
        return if (file.length() == newer.bytes && installer.problem(file, newer) == null) UpdateState.Ready(newer) else UpdateState.Available(newer)
    }

    fun download(build: Build) = begin(UpdateState.Downloading(build, fileOf(build).length())) {
        val file = fileOf(build)
        folder.mkdirs()
        folder.listFiles { f -> f != file }.orEmpty().forEach { it.delete() }
        if (folder.usableSpace < build.bytes * SPACE_FACTOR - file.length()) {
            _state.value = UpdateState.Failed("Not enough free space. The update needs about ${megabytes(build.bytes * SPACE_FACTOR)} MB.", build)
            return@begin
        }
        val stopped = try {
            fetch(build, file)
        } catch (e: CancellationException) {
            _state.value = UpdateState.Available(build)
            throw e
        }
        if (stopped != null) {
            _state.value = UpdateState.Failed(stopped, build)
            return@begin
        }
        val problem = installer.problem(file, build)
        if (problem != null) file.delete()
        _state.value = if (problem == null) UpdateState.Ready(build) else UpdateState.Failed(problem, build)
    }

    /** Null when the whole file is there. A weak connection drops often, so only tries that bring nothing count. */
    private suspend fun CoroutineScope.fetch(build: Build, file: File): String? {
        var tries = 0
        while (file.length() < build.bytes) {
            val before = file.length()
            try {
                GitHub.download(build.url, file, build.bytes) { size ->
                    ensureActive()
                    _state.value = UpdateState.Downloading(build, size)
                }
            } catch (e: IOException) {
                Log.w("Ekigere", "Download stopped at ${file.length()}", e)
                tries = if (file.length() > before) 0 else tries + 1
                if (tries >= MAX_TRIES) return "The connection was lost. What was downloaded is kept."
                delay(RETRY_MS shl tries)
            }
        }
        return null
    }

    fun cancelDownload() {
        if (_state.value is UpdateState.Downloading) work?.cancel()
    }

    /** Installing closes the app, so never while something is being recorded or written. */
    fun install(build: Build) {
        if (app.busy() == null) begin(UpdateState.Installing(build)) { hand(build) }
    }

    private fun hand(build: Build) {
        endSession()
        val file = fileOf(build)
        val problem = installer.problem(file, build)
        if (problem != null) {
            file.delete()
            _state.value = UpdateState.Failed(problem, build)
            return
        }
        try {
            installer.start(file) { session = it }
        } catch (e: Exception) {
            Log.w("Ekigere", "Install not started", e)
            _state.value = UpdateState.Failed("Android did not start the install. ${e.message.orEmpty()}".trim(), build)
        }
    }

    fun onAnswer(id: Int, status: Int, question: Intent?, message: String?) {
        val build = (_state.value as? UpdateState.Installing)?.build
        if (build == null || id != session) return
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                // Cleared, because a question left open earlier would come back instead, and its session is gone.
                val flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                if (app.busy() != null || question == null) standDown() else app.startActivity(question.addFlags(flags))
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_FAILURE_ABORTED -> _state.value = UpdateState.Ready(build)
            else -> _state.value = UpdateState.Failed("Android did not install the update. ${message.orEmpty()}".trim(), build)
        }
    }

    /** A walk begins: an install that still waits for its answer must not end it. The file stays. */
    fun standDown() {
        val build = (_state.value as? UpdateState.Installing)?.build ?: return
        endSession()
        _state.value = UpdateState.Ready(build)
    }

    /** The other channel has another answer. */
    fun forget() {
        if (_state.value !is UpdateState.Downloading && _state.value !is UpdateState.Installing) _state.value = UpdateState.Idle
    }

    /** At the start of the app: files at or below the installed version are of no more use. */
    fun tidy() {
        installer.abandonAll()
        folder.listFiles { f -> (f.nameWithoutExtension.toLongOrNull() ?: 0) <= installer.installedCode }.orEmpty().forEach { it.delete() }
    }

    private fun endSession() {
        session?.let(installer::abandon)
        session = null
    }

    private fun fileOf(build: Build) = File(folder, "${build.code}.apk")

    /** One thing at a time. Stopped work is waited for, so that two downloads never write the same file. */
    private fun begin(first: UpdateState, block: suspend CoroutineScope.() -> Unit) {
        val before = work
        if (before?.isActive == true) return
        _state.value = first
        work = scope.launch {
            before?.join()
            _state.value = first
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("Ekigere", "Update", e)
                _state.value = UpdateState.Failed("The update stopped. ${e.message.orEmpty()}".trim())
            }
        }
    }
}

private const val BYTES_PER_MB = 1_000_000

fun megabytes(bytes: Long): Long = bytes / BYTES_PER_MB
