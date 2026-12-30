package com.example.questvr

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File

/** Guarda o motivo de um fechamento inesperado, para mostrar na próxima abertura. */
object CrashReport {
    private fun file(context: Context) = File(context.filesDir, "erro.txt")

    fun install(context: Context) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { file(context).writeText(error.stackTraceToString()) }
            previous?.uncaughtException(thread, error)
        }
    }

    /** Devolve o relatório do último fechamento (uma vez só) ou null. */
    fun take(context: Context): String? {
        val saved = file(context)
        val java = runCatching { saved.readText() }.getOrNull()
        saved.delete()

        var exit: String? = null
        if (Build.VERSION.SDK_INT >= 30) {
            val prefs = context.getSharedPreferences("erro", Context.MODE_PRIVATE)
            val last = context.getSystemService(ActivityManager::class.java)
                .getHistoricalProcessExitReasons(context.packageName, 0, 1).firstOrNull()
            val crashed = last != null && last.reason in intArrayOf(
                ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE,
                ApplicationExitInfo.REASON_INITIALIZATION_FAILURE, ApplicationExitInfo.REASON_SIGNALED)
            if (crashed && last!!.timestamp > prefs.getLong("visto", 0)) {
                prefs.edit().putLong("visto", last.timestamp).apply()
                exit = "motivo=${last.reason} status=${last.status} ${last.description.orEmpty()}"
            }
        }
        if (java == null && exit == null) return null

        // O logcat só mostra as linhas do próprio app, inclusive as do processo que caiu.
        val log = runCatching {
            val words = Regex("ALVR|QuestVR|FATAL|panic|AndroidRuntime|Fatal signal| [EF] ")
            Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-t", "600"))
                .inputStream.bufferedReader().readLines()
                .filter(words::containsMatchIn).takeLast(80).joinToString("\n")
        }.getOrDefault("")
        return "QuestVR ${version(context)} - ${Build.MODEL} Android ${Build.VERSION.RELEASE}\n" +
            listOfNotNull(exit, java, log).joinToString("\n\n").take(12000)
    }

    private fun version(context: Context) =
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
}

class QuestApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashReport.install(this)
    }
}

/** Tela simples (fora do modo VR) com o erro e um botão para copiar. */
class CrashActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val report = intent.getStringExtra("report").orEmpty()

        fun button(label: String, action: () -> Unit) = Button(this).apply {
            text = label
            setOnClickListener { action() }
        }
        val buttons = LinearLayout(this).apply {
            addView(button("Copiar erro") {
                getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("erro", report))
                Toast.makeText(this@CrashActivity, "Copiado", Toast.LENGTH_SHORT).show()
            })
            addView(button("Abrir o app") {
                startActivity(Intent(this@CrashActivity, MainActivity::class.java))
                finish()
            })
        }
        val text = TextView(this).apply {
            text = "O app fechou da última vez. Toque em Copiar erro e mande o texto.\n\n$report"
            setTextIsSelectable(true)
            textSize = 11f
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 24)
            addView(buttons)
            addView(ScrollView(this@CrashActivity).apply { addView(text) })
        })
    }
}
