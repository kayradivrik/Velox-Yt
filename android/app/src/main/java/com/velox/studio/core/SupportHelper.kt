package com.velox.studio.core

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import com.velox.studio.BuildConfig

/**
 * 1-Tap Developer Support & Bug Report helper.
 * Pre-fills email to projects.kayra@gmail.com with app version, Android model/API,
 * error details, and the latest diagnostic log entries.
 */
object SupportHelper {
    const val SUPPORT_EMAIL = "projects.kayra@gmail.com"

    fun sendDeveloperEmail(
        context: Context,
        subject: String,
        failedItemInfo: String = "",
        errorMessage: String = ""
    ): Boolean {
        val recentLogs = VeloxLog.entries.value.takeLast(15).joinToString("\n") { it.formatLine() }
        val body = buildString {
            appendLine("VELOX Studio Support / Bug Report")
            appendLine("---------------------------------")
            appendLine("App Version : v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("Device      : ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})")
            if (failedItemInfo.isNotBlank()) {
                appendLine("Media       : $failedItemInfo")
            }
            if (errorMessage.isNotBlank()) {
                appendLine("Error       : $errorMessage")
            }
            appendLine()
            appendLine("Description (optional):")
            appendLine()
            if (recentLogs.isNotBlank()) {
                appendLine("--- Recent VELOX Diagnostic Logs ---")
                appendLine(recentLogs)
            }
        }

        return try {
            val intent = Intent(Intent.ACTION_SENDTO).apply {
                data = Uri.parse("mailto:")
                putExtra(Intent.EXTRA_EMAIL, arrayOf(SUPPORT_EMAIL))
                putExtra(Intent.EXTRA_SUBJECT, subject)
                putExtra(Intent.EXTRA_TEXT, body)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (t: Throwable) {
            VeloxLog.warn("Support", "No email app found; copied report & email to clipboard", "MAIL_FALLBACK", t)
            try {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("VELOX Support", "$SUPPORT_EMAIL\n\n$body"))
            } catch (clipErr: Throwable) {
                VeloxLog.error("Support", "Clipboard fallback failed", "CLIP_ERR", clipErr)
            }
            false
        }
    }

    fun copySupportEmail(context: Context) {
        try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("VELOX Support Email", SUPPORT_EMAIL))
            VeloxLog.info("Support", "Copied $SUPPORT_EMAIL to clipboard", "EMAIL_COPY")
        } catch (t: Throwable) {
            VeloxLog.error("Support", "Failed copying support email", "EMAIL_COPY_ERR", t)
        }
    }
}
