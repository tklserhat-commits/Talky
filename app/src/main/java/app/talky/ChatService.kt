package app.talky

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

object AppState {
    @Volatile
    var foreground = false
}

private const val CH_MSG = "messages"
private const val CH_SERVICE = "service"
private const val ID_SERVICE = 1
private const val ID_MSG = 2

class ChatService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var unread = 0

    companion object {
        fun start(ctx: Context) {
            ContextCompat.startForegroundService(ctx, Intent(ctx, ChatService::class.java))
        }

        fun startIfConfigured(ctx: Context) {
            val p = ctx.getSharedPreferences("talky", Context.MODE_PRIVATE)
            val hasServer = !p.getString("server", "").isNullOrBlank()
            val hasName = !p.getString("name", "").isNullOrBlank()
            if (hasServer && hasName) {
                try {
                    start(ctx)
                } catch (e: Exception) {
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CH_MSG, "Nachrichten", NotificationManager.IMPORTANCE_HIGH)
            )
            nm.createNotificationChannel(
                NotificationChannel(CH_SERVICE, "Hintergrund-Verbindung", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = NotificationCompat.Builder(this, CH_SERVICE)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle("Talky")
            .setContentText("Wartet auf neue Nachrichten")
            .setOngoing(true)
            .setContentIntent(openIntent())
            .build()
        ServiceCompat.startForeground(this, ID_SERVICE, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        if (job?.isActive != true) {
            job = scope.launch { pollLoop() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun openIntent(): PendingIntent {
        val i = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private suspend fun pollLoop() {
        var lastId = -1L
        var lastKey = ""
        while (scope.isActive) {
            try {
                val p = getSharedPreferences("talky", Context.MODE_PRIVATE)
                val server = p.getString("server", "") ?: ""
                val name = p.getString("name", "") ?: ""
                val pw = p.getString("password", "") ?: ""

                if (AppState.foreground && unread > 0) {
                    unread = 0
                    getSystemService(NotificationManager::class.java).cancel(ID_MSG)
                }

                if (server.isNotBlank() && name.isNotBlank()) {
                    val key = "$server|$pw"
                    if (key != lastKey) {
                        lastKey = key
                        lastId = -1L
                    }
                    val first = lastId < 0
                    val since = if (first) 0L else lastId
                    val raw = get("${baseUrl(server)}/messages?since=$since", pw)
                    val arr = JSONArray(raw)
                    var newest = if (lastId < 0) 0L else lastId
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        val id = o.getLong("id")
                        val user = o.getString("user")
                        val text = o.getString("text")
                        if (id > newest) newest = id
                        if (!first && id > lastId && !AppState.foreground && user != name) {
                            showMessage(user, text)
                        }
                    }
                    lastId = newest
                }
            } catch (e: Exception) {
                // Server nicht erreichbar: später nochmal probieren
            }
            delay(3000)
        }
    }

    private fun showMessage(user: String, text: String) {
        unread++
        val title = if (unread == 1) user else "$unread neue Nachrichten"
        val body = if (unread == 1) text else "$user: $text"
        val n = NotificationCompat.Builder(this, CH_MSG)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openIntent())
            .build()
        getSystemService(NotificationManager::class.java).notify(ID_MSG, n)
    }

    private fun baseUrl(server: String): String {
        val s = server.trim().trimEnd('/')
        return if (s.startsWith("http://") || s.startsWith("https://")) s else "http://$s"
    }

    private fun get(url: String, pw: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 5000
            c.readTimeout = 5000
            if (pw.isNotEmpty()) c.setRequestProperty("X-Talky-Key", pw)
            if (c.responseCode !in 200..299) throw IOException("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            c.disconnect()
        }
    }
}
