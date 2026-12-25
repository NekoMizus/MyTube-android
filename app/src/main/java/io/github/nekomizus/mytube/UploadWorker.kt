package io.github.nekomizus.mytube

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.net.toUri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.work.*
import io.github.nekomizus.mytube.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

internal data class Upload(val video: String, val timestamp: Long, val title: String) {
    val key get() = "$video:$timestamp"
}

internal suspend fun Api.previewUploads(owner: Long): List<Upload> {
    val data = http.request(instance.api("notifications", "inbox")).data
    if (data.getLong("user") != owner) throw ApiError(403)
    return data.getJSONArray("videos").mapItems {
        if (!it.optBoolean("unread")) null else Upload(
            it.getString("id"), it.getLong("timestamp"), it.getString("title"),
        )
    }.filterNotNull().distinctBy { it.key }
}

internal object UploadAlerts {
    private const val CHANNEL = "uploads"
    private const val ID = 710
    private fun prefs(context: Context) = context.getSharedPreferences(CHANNEL, Context.MODE_PRIVATE)
    fun enabled(context: Context, key: String) = prefs(context).getString("active", null) == key

    fun allowed(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context,
                Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        val manager = NotificationManagerCompat.from(context)
        return manager.areNotificationsEnabled() &&
            manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    @Synchronized fun enable(context: Context, key: String): Boolean {
        if (Build.VERSION.SDK_INT >= 26) {
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "Channel uploads", NotificationManager.IMPORTANCE_DEFAULT))
        }
        if (!allowed(context)) return false
        prefs(context).edit { putString("active", key) }
        val request = PeriodicWorkRequestBuilder<UploadWorker>(15, TimeUnit.MINUTES)
            .setInputData(workDataOf("key" to key))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(CHANNEL, ExistingPeriodicWorkPolicy.UPDATE, request)
        return true
    }

    @Synchronized fun stop(context: Context, key: String? = null) {
        if (!prefs(context).contains("active") || key != null && !enabled(context, key)) return
        prefs(context).edit { clear() }
        WorkManager.getInstance(context).cancelUniqueWork(CHANNEL)
        NotificationManagerCompat.from(context).cancel(ID)
    }

    // Logout and posting share a lock so an in-flight poll cannot post after logout.
    @Synchronized fun post(context: Context, key: String, instance: Instance, unread: List<Upload>) {
        if (!enabled(context, key)) return
        if (!allowed(context)) return stop(context, key)
        val seen = prefs(context).getStringSet("seen", emptySet()).orEmpty()
        val fresh = unread.filterNot { it.key in seen }
        if (fresh.isEmpty()) return
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .setData(instance.shareLink(fresh.first().video).toUri())
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_upload_alert)
            .setContentTitle(if (fresh.size == 1) "New upload" else "${fresh.size} new uploads")
            .setContentText(fresh.first().title)
            .setContentIntent(open).setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .build()
        try {
            context.getSystemService(NotificationManager::class.java).notify(ID, notification)
            prefs(context).edit { putStringSet("seen", (unread.map { it.key } + seen).distinct().take(200).toSet()) }
        } catch (_: SecurityException) {
            stop(context, key)
        }
    }
}

class UploadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val context = applicationContext
        val key = inputData.getString("key") ?: return@withContext Result.failure()
        if (!UploadAlerts.enabled(context, key)) return@withContext Result.success()
        try {
            val login = SessionStore(context).load()
            if (login == null || login.deviceKey != key || login.token.startsWith("mt_", true) ||
                !UploadAlerts.allowed(context)) {
                UploadAlerts.stop(context, key)
            } else {
                val unread = Api(login.instance, login.token).previewUploads(requireNotNull(login.owner))
                UploadAlerts.post(context, key, login.instance, unread)
            }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiError) {
            if (e.status == 401 || e.status == 403) UploadAlerts.stop(context, key)
            Result.success()
        } catch (_: Exception) {
            if (runAttemptCount < 2) Result.retry() else Result.success()
        }
    }
}
