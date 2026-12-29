package com.anir.sonora.report

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Process
import android.os.StatFs
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.system.exitProcess

/**
 * Keeps an on-device record of events and failures, and writes a full report when the app
 * crashes. Nothing is sent anywhere; the user decides whether to share it.
 */
object ErrorReporter {
    private const val MAX_EVENTS_IN_MEMORY = 200
    private const val MAX_LOG_BYTES = 64 * 1024
    private const val MAX_REPORT_CHARS = 100_000

    private val events = ArrayDeque<String>()
    private val writer = Executors.newSingleThreadExecutor()
    private var appContext: Context? = null

    private fun directory(context: Context) = File(context.filesDir, "reports").apply { mkdirs() }
    private fun crashFile(context: Context) = File(directory(context), "last_crash.txt")
    private fun eventsFile(context: Context) = File(directory(context), "events.log")
    private fun unseenFile(context: Context) = File(directory(context), "unseen")

    fun install(context: Context) {
        val app = context.applicationContext ?: context
        appContext = app
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            val saved = runCatching {
                crashFile(app).writeText(crashReport(app, thread, error))
                unseenFile(app).writeText("1")
            }.isSuccess
            if (!saved) {
                previous?.uncaughtException(thread, error)
                return@setDefaultUncaughtExceptionHandler
            }
            // Shows right away if Android allows it; otherwise on the next launch.
            runCatching {
                app.startActivity(
                    Intent(app, ReportActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                )
            }
            Process.killProcess(Process.myPid())
            exitProcess(10)
        }
    }

    /** Records an event, or a failure when [error] is given. Safe from any thread. */
    fun log(tag: String, message: String, error: Throwable? = null) {
        val app = appContext ?: return
        val line = buildString {
            append(now()).append("  [").append(tag).append("] ").append(message)
            if (error != null) append('\n').append(error.stackTraceToString().take(4_000))
        }.let(::redact)
        synchronized(events) {
            events.addLast(line)
            while (events.size > MAX_EVENTS_IN_MEMORY) events.removeFirst()
        }
        writer.execute {
            runCatching {
                val file = eventsFile(app)
                if (file.length() > MAX_LOG_BYTES) file.writeText(file.readText().takeLast(MAX_LOG_BYTES / 2))
                file.appendText(line + "\n")
            }
        }
    }

    fun hasUnseenCrash(context: Context): Boolean = unseenFile(context).exists()

    fun markSeen(context: Context) {
        unseenFile(context).delete()
    }

    fun clear(context: Context) {
        synchronized(events) { events.clear() }
        crashFile(context).delete()
        eventsFile(context).delete()
        unseenFile(context).delete()
    }

    /** Everything known: device state now, the last crash and the event history. */
    @Suppress("DEPRECATION")
    fun fullReport(context: Context): String = buildString {
        appendLine("=== تقرير أخطاء سونورا ===")
        appendLine(deviceInfo(context))
        appendLine("=== آخر كراش ===")
        val crashText = runCatching { crashFile(context).readText() }.getOrNull().orEmpty().trim()
        if (crashText.isEmpty()) {
            appendLine("مفيش كراش مسجّل.")
        } else {
            appendLine("آخر كراش محفوظ:")
            appendLine(crashText)
        }
        appendLine("=== الأحداث والأخطاء (الأحدث في الآخر) ===")
        appendLine(runCatching { eventsFile(context).readText().takeLast(30_000) }.getOrDefault("مفيش حاجة مسجّلة."))
    }.take(MAX_REPORT_CHARS)

    private fun crashReport(context: Context, thread: Thread, error: Throwable): String = buildString {
        appendLine("الوقت: ${now()}")
        appendLine("الخيط: ${thread.name}")
        appendLine(error.stackTraceToString().take(20_000))
        appendLine("--- الجهاز وقت الكراش ---")
        appendLine(deviceInfo(context))
        appendLine("--- آخر الأحداث ---")
        synchronized(events) { events.toList() }.takeLast(60).forEach { appendLine(it) }
        appendLine("--- سجل النظام ---")
        appendLine(systemLog().takeLast(30_000))
    }.let(::redact)

    private fun deviceInfo(context: Context): String = buildString {
        val info = runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
        appendLine("وقت التقرير: ${now()}")
        appendLine("التطبيق: ${context.packageName} ${info?.versionName} (كود البناء ${info?.versionCode ?: 0})")
        appendLine("الجهاز: ${Build.MANUFACTURER} ${Build.MODEL}")
        appendLine("أندرويد: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
        appendLine("المعمارية: ${Build.SUPPORTED_ABIS.joinToString()}")
        appendLine("اللغة: ${Locale.getDefault().toLanguageTag()}")
        runCatching {
            val memory = ActivityManager.MemoryInfo()
            context.getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
            appendLine("الذاكرة الفاضية: ${memory.availMem / MB} من ${memory.totalMem / MB} م.ب (منخفضة: ${memory.lowMemory})")
            val runtime = Runtime.getRuntime()
            appendLine("App heap: ${(runtime.totalMemory() - runtime.freeMemory()) / MB} of ${runtime.maxMemory() / MB} MB")
            appendLine("مساحة فاضية: ${StatFs(context.filesDir.path).availableBytes / MB} م.ب")
        }
        runCatching {
            val manager = context.getSystemService(ConnectivityManager::class.java)
            val network = manager.getNetworkCapabilities(manager.activeNetwork)
            val type = when {
                network == null -> "offline"
                network.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "واي فاي"
                network.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "بيانات الموبايل"
                else -> "other"
            }
            appendLine("الشبكة: $type")
        }
    }

    private fun systemLog(): String = runCatching {
        val process = ProcessBuilder("logcat", "-d", "-t", "300", "--pid=${Process.myPid()}")
            .redirectErrorStream(true)
            .start()
        process.inputStream.bufferedReader().use { it.readText() }
    }.getOrDefault("غير متاح")

    /** Stream links carry tokens and the device's IP address; keep them out of shared reports. */
    private fun redact(text: String): String = text
        .replace(Regex("""(https?://[^\s?]+)\?\S+"""), "$1?…")
        .replace(Regex("""\b(\d{1,3}\.){3}\d{1,3}\b"""), "x.x.x.x")

    private fun now(): String = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())

    private const val MB = 1024L * 1024
}
