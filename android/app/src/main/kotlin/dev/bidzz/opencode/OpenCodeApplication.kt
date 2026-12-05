package dev.bidzz.opencode

import android.app.Application
import android.content.Intent
import android.util.Log
import dev.bidzz.opencode.core.engine.EngineBinary
import dev.bidzz.opencode.core.engine.EngineEnvironment
import dev.bidzz.opencode.core.engine.EngineStartupException
import dev.bidzz.opencode.core.engine.EngineStatus
import dev.bidzz.opencode.core.engine.ProcessManager
import dev.bidzz.opencode.e2b.E2bSettings
import dev.bidzz.opencode.engine.EngineConfigStore
import dev.bidzz.opencode.service.EngineService
import dev.bidzz.opencode.workspace.WorkspaceStore
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/**
 * Owns the process supervisor for the app's lifetime.
 *
 * The supervisor lives here rather than in the service so that the UI can read
 * engine state without binding, and so that state survives the service being
 * torn down and recreated. [EngineService] is what keeps the process alive
 * across a task swipe; this class only holds the handle.
 */
class OpenCodeApplication : Application() {
    companion object {
        private const val TAG = "OpenCodeApp"
    }

    /** Null until [onCreate] finishes, or when the engine binary is unavailable. */
    var processManager: ProcessManager? = null
        private set

    /** User-facing reason the engine is unavailable, or null when it resolved. */
    var startupFailure: String? = null
        private set

    lateinit var workspaceStore: WorkspaceStore
        private set

    /** E2B shell-mode settings; its key is exported into the engine environment on start. */
    lateinit var e2bSettings: E2bSettings
        private set

    /** The engine config file the app merges into (providers, E2B plugin entry). */
    lateinit var engineConfigStore: EngineConfigStore
        private set

    /**
     * The engine's directory layout. Exposed because the config file the app writes
     * lives inside it, and duplicating those paths here would let the two drift.
     */
    lateinit var engineEnvironment: EngineEnvironment
        private set

    /** Resolved engine binary, kept for the bundled `git` used to prepare an E2B workspace. */
    var engineBinary: EngineBinary? = null
        private set

    /**
     * HTTP/SSE layer for the running engine.
     *
     * Separate from [processManager] because the credentials change on every engine
     * restart: the port is dynamic and the password is re-printed to stdout, so the
     * API handle is rebuilt each time rather than cached across restarts.
     */
    lateinit var engineApi: dev.bidzz.opencode.api.EngineApi
        private set

    /**
     * Session the user was last looking at.
     *
     * Held in memory rather than on disk: the engine owns session persistence, and
     * this is only a hint for restoring the screen after the activity is recreated.
     * Writing it to `SharedPreferences` would survive a reboot but point at a
     * session the engine may no longer have.
     */
    var lastSessionID: String? = null

    /** Fallback status published when the binary never resolved. */
    private val unavailableStatus = MutableStateFlow(EngineStatus())

    /**
     * Single source of truth for engine state, read by both the service and the
     * UI. Never null: a broken install reports FAILED with the reason attached
     * instead of forcing every caller to handle absence.
     */
    val engineStatus: StateFlow<EngineStatus>
        get() = processManager?.status ?: unavailableStatus

    override fun onCreate() {
        super.onCreate()

        // A released install cannot be shelled into (`run-as` refuses), so a crash
        // stacktrace would vanish with the process. Leave it on disk instead.
        CrashLog.install(File(filesDir, "crash"))

        val nativeLibraryDir = File(applicationInfo.nativeLibraryDir)
        workspaceStore = WorkspaceStore(this)
        e2bSettings = E2bSettings(this)
        engineApi = dev.bidzz.opencode.api.EngineApi { workspaceStore.resolve().absolutePath }

        // The environment reads the workspace and the E2B settings through lambdas on
        // every access, so changing either does not require a new supervisor or a new
        // engine home. The engine's own state must not live inside the project.
        engineEnvironment = EngineEnvironment(
            filesDir,
            cacheDir,
            { workspaceStore.resolve() },
            { e2bSettings.environment() },
        )
        engineConfigStore = EngineConfigStore(engineEnvironment.configHome)
        val environment = engineEnvironment

        try {
            val binary = EngineBinary.resolve(nativeLibraryDir, filesDir)
            engineBinary = binary
            processManager = ProcessManager(binary, environment)
            Log.i(TAG, "engine resolved at ${binary.executable.absolutePath}")
            Log.i(TAG, "workspace: ${environment.workspace.absolutePath}")
        } catch (e: EngineStartupException) {
            // Keep the app usable so a diagnostics screen can explain the problem
            // instead of the process dying on launch.
            startupFailure = e.message
            unavailableStatus.value = EngineStatus(lastError = e.message)
            Log.e(TAG, "engine unavailable: ${e.message}")
        }
    }

    /**
     * Asks the foreground service to bring the engine up.
     *
     * Returns false when the binary is missing, so the caller can show the reason
     * instead of starting a service that can only fail.
     */
    fun startEngine(): Boolean = sendToService(EngineService.ACTION_START)

    /** Asks the foreground service to stop the engine and itself. */
    fun stopEngine(): Boolean = sendToService(EngineService.ACTION_STOP)

    /**
     * Points the engine at a different project directory and restarts it.
     *
     * The engine takes its working directory at process start, so storing the new
     * path is not enough: without the restart the agent keeps editing the previous
     * project, which is the worst kind of bug because nothing looks wrong.
     *
     * The restart goes through the foreground service, so the notification stays
     * up and the process is never left without a supervisor.
     */
    fun switchWorkspace(dir: File): Boolean {
        if (!workspaceStore.isAcceptableWorkspace(dir)) {
            Log.w(TAG, "refusing workspace: ${dir.absolutePath}")
            return false
        }
        val previous = workspaceStore.selectedPath
        if (previous == dir.absolutePath) {
            Log.i(TAG, "workspace already ${dir.absolutePath}")
            return true
        }
        workspaceStore.selectedPath = dir.absolutePath
        Log.i(TAG, "workspace switched to ${dir.absolutePath}, restarting engine")
        sendToService(EngineService.ACTION_RESTART)
        return true
    }

    /**
     * Turns E2B shell mode on or off.
     *
     * Enabling requires a key and a git repository: the plugin refuses to sync a
     * folder that is not one, and without a key it fails at the first sandbox
     * creation. A folder that is not a repository is initialised here, because the
     * alternative is a working sandbox that reports every command as failed.
     *
     * The environment (key) is read at process start, so the engine is restarted
     * after the config write. Settings are only persisted when the write succeeds;
     * otherwise the switch would claim a state the engine never saw.
     */
    suspend fun setE2bEnabled(enabled: Boolean): Result<Unit> = withContext(Dispatchers.IO) {
        val result = runCatching {
            if (enabled) {
                check(e2bSettings.hasKey) { "E2B API key is not set" }
                check(!engineConfigStore.isShadowed()) { "opencode.jsonc overrides the app config" }
                ensureGitRepository(engineEnvironment.workspace)
                engineConfigStore.setPlugin(E2bSettings.PACKAGE, e2bSettings.pluginOptions())
            } else {
                engineConfigStore.removePlugin(E2bSettings.PACKAGE)
            }
        }
        if (result.isSuccess) {
            e2bSettings.enabled = enabled
            restartEngine()
        }
        result
    }

    /**
     * Rewrites the plugin entry after a key, region or template change.
     *
     * A disabled integration has nothing to reapply: its key is not in the engine
     * environment and its plugin entry was already removed.
     */
    suspend fun reapplyE2b(): Result<Unit> = withContext(Dispatchers.IO) {
        if (!e2bSettings.enabled) return@withContext Result.success(Unit)
        setE2bEnabled(true)
    }

    /**
     * Runs `git init` in [dir] when it is not inside any repository.
     *
     * Checking the whole tree (not just `dir/.git`) matters: a project opened from a
     * subdirectory of an existing repository already has a root, and initialising a
     * nested repository there would hide that history from the sandbox sync.
     */
    private fun ensureGitRepository(dir: File) {
        val binary = engineBinary ?: throw IOException("Engine binary is unavailable")
        val git = File(binary.toolBinDir, "git")
        if (!git.exists()) throw IOException("Bundled git is missing")

        fun run(vararg args: String): Pair<Int, String> = ProcessBuilder(git.absolutePath, *args)
            .directory(dir)
            .redirectErrorStream(true)
            .apply {
                val env = environment()
                env["HOME"] = engineEnvironment.home.absolutePath
                env["TMPDIR"] = engineEnvironment.tmp.absolutePath
                env["PATH"] = "${binary.toolBinDir.absolutePath}:/system/bin:/system/xbin"
                env["GIT_TERMINAL_PROMPT"] = "0"
            }
            .start()
            .let { process ->
                val output = process.inputStream.bufferedReader().use { it.readText() }
                process.waitFor() to output
            }

        val (code, _) = run("rev-parse", "--show-toplevel")
        if (code == 0) return

        val (initCode, initOutput) = run("init", "--quiet")
        if (initCode != 0) {
            throw IOException("git init failed ($initCode): ${initOutput.takeLast(500)}")
        }
        Log.i(TAG, "initialised git repository in ${dir.absolutePath}")
    }

    /**
     * Restarts the engine so it re-reads its own config.
     *
     * Provider entries are resolved at startup, so writing the config file does
     * nothing until the process comes back — the same class of trap as a workspace
     * change that skips its restart.
     */
    fun restartEngine() {
        Log.i(TAG, "restarting engine for config change")
        sendToService(EngineService.ACTION_RESTART)
    }

    /** Opens the system folder picker. The result arrives in the activity. */
    fun requestWorkspaceFolder() {
        workspaceFolderRequest.value = System.currentTimeMillis()
    }

    /** Opens the all-files-access settings screen. */
    fun requestAllFilesAccess() {
        allFilesAccessRequest.value = System.currentTimeMillis()
    }

    /**
     * Signals that the UI wants a system dialog.
     *
     * A counter rather than a boolean: repeated taps must re-trigger the flow, and
     * a boolean would need resetting by the observer.
     */
    val workspaceFolderRequest = MutableStateFlow(0L)
    val allFilesAccessRequest = MutableStateFlow(0L)

    /**
     * Delivers a command to [EngineService].
     *
     * `startForegroundService` is used for both actions, not just start: the
     * service must call `startForeground` within five seconds of being started,
     * and going through the same entry point keeps that obligation in one place
     * instead of depending on which action arrived. `minSdk` is 29, so the API
     * needs no version branch.
     */
    private fun sendToService(action: String): Boolean {
        if (processManager == null) {
            Log.w(TAG, "engine command $action ignored: ${startupFailure ?: "supervisor not initialised"}")
            return false
        }
        startForegroundService(Intent(this, EngineService::class.java).setAction(action))
        return true
    }
}
