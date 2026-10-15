package com.vsulimov.resonance.core.crash

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import androidx.core.content.pm.PackageInfoCompat
import com.vsulimov.resonance.core.utils.sanitizeSensitiveData
import com.vsulimov.resonance.core.utils.takeSurrogateSafe
import com.vsulimov.resonance.ui.screens.crash.CrashActivity
import java.io.FileInputStream
import java.io.PrintWriter
import java.io.Writer
import kotlin.system.exitProcess

/** Maximum lines of stack trace to include in the crash report. */
private const val MAX_STACK_TRACE_LINES = 50

/** Maximum character length of the crash report intent payload to prevent TransactionTooLargeException. */
private const val MAX_REPORT_CHAR_LENGTH = 10_000

/** Exit code used when the application process is terminated after a crash. */
private const val CRASH_EXIT_CODE = 10

/** Default version name fallback if package manager resolution fails. */
private const val DEFAULT_VERSION_NAME = "unknown"

/** Default version code fallback if package manager resolution fails. */
private const val DEFAULT_VERSION_CODE = 0L

/** Suffix of the isolated crash handler process declared in the manifest. */
private const val CRASH_HANDLER_PROCESS_SUFFIX = ":crash_handler"

/** Buffer size in bytes for reading `/proc/self/cmdline` on API levels below 28. */
private const val CMDLINE_BUFFER_SIZE = 256

/** Linux procfs path used to resolve the current process name on API levels below 28. */
private const val PROC_CMDLINE_PATH = "/proc/self/cmdline"

/** NUL terminator byte marking the end of the process name in `/proc/self/cmdline`. */
private const val CMDLINE_NULL_BYTE: Byte = 0

/** Fallback exception message when the uncaught throwable has no message. */
private const val DEFAULT_EXCEPTION_MESSAGE = "No message provided"

/** Suffix appended when a crash report exceeds [MAX_REPORT_CHAR_LENGTH]. */
private const val TRUNCATED_REPORT_SUFFIX = "\n... [Truncated]"

/**
 * Global uncaught exception handler for Resonance.
 * Catches application-wide crashes, constructs a detailed crash report containing
 * device details, app version, and stack trace (with sensitive credentials redacted),
 * launches [CrashActivity] when the app is in the foreground, or delegates background
 * crashes to the system default handler before process termination.
 *
 * @property context The application context.
 * @property defaultHandler System or previous default uncaught exception handler.
 */
class GlobalCrashHandler private constructor(
    private val context: Context,
    private val defaultHandler: Thread.UncaughtExceptionHandler?
) : Thread.UncaughtExceptionHandler {

    /** Synchronization lock preventing concurrent crash handling races across threads. */
    private val crashLock = Any()

    /** Re-entrancy guard indicating crash handling is currently in progress on the owning thread. */
    private var isHandlingCrash = false

    override fun uncaughtException(thread: Thread, throwable: Throwable) {
        synchronized(crashLock) {
            if (isHandlingCrash || !isAppInForeground()) {
                delegateOrTerminate(thread, throwable)
                return
            }
            isHandlingCrash = true

            try {
                val crashReport = generateCrashReport(context, throwable)
                val intent = Intent(context, CrashActivity::class.java).apply {
                    putExtra(CrashActivity.EXTRA_CRASH_LOG, crashReport)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                }
                context.startActivity(intent)
                terminateProcess()
            } catch (_: Throwable) {
                delegateOrTerminate(thread, throwable)
            }
        }
    }

    /**
     * Checks whether the current process has a visible foreground UI so that [CrashActivity]
     * is never blocked by Background Activity Launch restrictions or shown over other apps.
     *
     * @return True if the process importance is [ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND].
     */
    private fun isAppInForeground(): Boolean = try {
        val processInfo = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(processInfo)
        processInfo.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    } catch (_: Throwable) {
        false
    }

    /**
     * Delegates uncaught exception handling to [defaultHandler] when present,
     * or terminates the process directly if no default handler is registered.
     *
     * @param thread Thread where the exception occurred.
     * @param throwable Uncaught exception.
     */
    private fun delegateOrTerminate(thread: Thread, throwable: Throwable) {
        if (defaultHandler != null) {
            defaultHandler.uncaughtException(thread, throwable)
        } else {
            terminateProcess()
        }
    }

    /**
     * Immediately kills the current OS process and exits the JVM with [CRASH_EXIT_CODE].
     */
    private fun terminateProcess() {
        Process.killProcess(Process.myPid())
        exitProcess(CRASH_EXIT_CODE)
    }

    companion object {
        /**
         * Initializes and registers the global crash handler for the application.
         * Skips registration when running inside the isolated `:crash_handler` process
         * to prevent recursive crash loops.
         *
         * @param context Application context.
         */
        @Synchronized
        fun init(context: Context) {
            if (isCrashHandlerProcess()) {
                return
            }
            val currentDefault = Thread.getDefaultUncaughtExceptionHandler()
            if (currentDefault !is GlobalCrashHandler) {
                val handler = GlobalCrashHandler(context.applicationContext, currentDefault)
                Thread.setDefaultUncaughtExceptionHandler(handler)
            }
        }

        /**
         * Checks whether the current process is the isolated crash handler process.
         *
         * @return True if running in `:crash_handler`, false otherwise.
         */
        fun isCrashHandlerProcess(): Boolean {
            val processName = resolveCurrentProcessName()
            return processName?.endsWith(CRASH_HANDLER_PROCESS_SUFFIX) == true
        }

        /**
         * Generates a detailed crash report string containing device details, OS version,
         * app version, and up to the first 50 lines of the stack trace, with sensitive
         * credentials and tokens redacted.
         *
         * @param context Application context used for version resolution.
         * @param throwable The uncaught exception.
         * @return Formatted crash report string.
         */
        fun generateCrashReport(context: Context, throwable: Throwable): String {
            val (versionName, versionCode) = resolveAppVersion(context)

            val boundedWriter = BoundedLineWriter(
                maxLines = MAX_STACK_TRACE_LINES,
                maxChars = MAX_REPORT_CHAR_LENGTH
            )
            PrintWriter(boundedWriter).use { printWriter ->
                throwable.printStackTrace(printWriter)
            }
            val truncatedStackTrace = boundedWriter.toString()
            val capturedLineCount = boundedWriter.lineCount()

            val rawReport = StringBuilder().apply {
                appendLine("=== Resonance Crash Report ===")
                appendLine("App Version: $versionName ($versionCode)")
                appendLine("Android OS: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
                appendLine("Exception: ${throwable.javaClass.name}")
                appendLine("Message: ${throwable.message ?: DEFAULT_EXCEPTION_MESSAGE}")
                appendLine()
                appendLine("=== Stack Trace (First $capturedLineCount lines) ===")
                appendLine(truncatedStackTrace)
            }.toString()

            val sanitizedReport = rawReport.sanitizeSensitiveData()

            return if (sanitizedReport.length > MAX_REPORT_CHAR_LENGTH) {
                sanitizedReport.takeSurrogateSafe(MAX_REPORT_CHAR_LENGTH) + TRUNCATED_REPORT_SUFFIX
            } else {
                sanitizedReport
            }
        }

        /**
         * Resolves the current Linux/Android process name safely across API 24+.
         *
         * @return Process name or null if unavailable.
         */
        private fun resolveCurrentProcessName(): String? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Application.getProcessName()
        } else {
            try {
                FileInputStream(PROC_CMDLINE_PATH).use { stream ->
                    val buffer = ByteArray(CMDLINE_BUFFER_SIZE)
                    val bytesRead = stream.read(buffer)
                    if (bytesRead > 0) {
                        val endIndex = buffer.indexOf(CMDLINE_NULL_BYTE).let { idx ->
                            if (idx in 0 until bytesRead) idx else bytesRead
                        }
                        String(buffer, 0, endIndex, Charsets.UTF_8).trim()
                    } else {
                        null
                    }
                }
            } catch (_: Exception) {
                null
            }
        }

        /**
         * Resolves the app's version name and version code safely.
         *
         * @param context Application context.
         * @return Pair of versionName (String) and versionCode (Long).
         */
        private fun resolveAppVersion(context: Context): Pair<String, Long> = try {
            val packageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
            val name = packageInfo.versionName ?: DEFAULT_VERSION_NAME
            val code = PackageInfoCompat.getLongVersionCode(packageInfo)
            Pair(name, code)
        } catch (_: Exception) {
            Pair(DEFAULT_VERSION_NAME, DEFAULT_VERSION_CODE)
        }
    }

    /**
     * Bounded character [Writer] that captures at most [maxLines] lines and [maxChars]
     * characters without buffering unbounded stack traces (such as [StackOverflowError]).
     *
     * @property maxLines Maximum number of newline-delimited lines to capture.
     * @property maxChars Maximum number of characters to retain.
     */
    private class BoundedLineWriter(private val maxLines: Int, private val maxChars: Int) : Writer() {

        private val builder = StringBuilder()
        private var lineCount = 0
        private var limitReached = false

        override fun write(cbuf: CharArray, off: Int, len: Int) {
            if (limitReached || len <= 0) return
            val end = off + len
            for (index in off until end) {
                if (builder.length >= maxChars) {
                    limitReached = true
                    return
                }
                val ch = cbuf[index]
                if (ch == '\n') {
                    lineCount++
                    if (lineCount >= maxLines) {
                        limitReached = true
                        return
                    }
                }
                builder.append(ch)
            }
        }

        override fun flush() = Unit

        override fun close() = Unit

        /**
         * Returns the total number of lines captured in the buffer.
         */
        fun lineCount(): Int = when {
            builder.isEmpty() -> 0
            limitReached || builder[builder.length - 1] == '\n' -> lineCount
            else -> lineCount + 1
        }

        override fun toString(): String = builder.toString().trimEnd()
    }
}
