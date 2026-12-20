package app.talky

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.result.contract.ActivityResultContracts
import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.text.input.PasswordVisualTransformation
import java.net.Inet4Address
import java.net.NetworkInterface
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class Msg(val id: Long, val user: String, val text: String, val ts: Long)

class ChatViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("talky", Context.MODE_PRIVATE)

    var name by mutableStateOf(prefs.getString("name", "") ?: "")
        private set
    var server by mutableStateOf(prefs.getString("server", "") ?: "")
        private set
    var password by mutableStateOf(prefs.getString("password", "") ?: "")
        private set
    var status by mutableStateOf("")
        private set

    val messages = mutableStateListOf<Msg>()

    private var lastId = 0L
    private var pollJob: Job? = null

    init {
        startPolling()
    }

    private fun baseUrl(): String {
        val s = server.trim().trimEnd('/')
        return if (s.startsWith("http://") || s.startsWith("https://")) s else "http://$s"
    }

    private fun http(method: String, url: String, body: String?): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 4000
            c.readTimeout = 4000
            if (password.isNotEmpty()) c.setRequestProperty("X-Talky-Key", password)
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            if (c.responseCode !in 200..299) throw IOException("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    private fun startPolling() {
        pollJob?.cancel()
        if (server.isBlank()) {
            status = "Offline-Modus (nur auf diesem Handy)"
            return
        }
        status = "Verbinde ..."
        pollJob = viewModelScope.launch {
            while (isActive) {
                fetchOnce()
                delay(1500)
            }
        }
    }

    private suspend fun fetchOnce() {
        try {
            val raw = withContext(Dispatchers.IO) {
                http("GET", "${baseUrl()}/messages?since=$lastId", null)
            }
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val m = Msg(o.getLong("id"), o.getString("user"), o.getString("text"), o.getLong("ts"))
                if (m.id > lastId) {
                    messages.add(m)
                    lastId = m.id
                }
            }
            status = "Verbunden"
        } catch (e: Exception) {
            status = if (e.message == "HTTP 401") "Falsches Passwort" else "Keine Verbindung zum Server"
        }
    }

    fun saveSettings(newName: String, newServer: String, newPassword: String) {
        val serverChanged = newServer.trim() != server.trim() || newPassword != password
        name = newName.trim()
        server = newServer.trim()
        password = newPassword
        prefs.edit().putString("name", name).putString("server", server).putString("password", password).apply()
        if (serverChanged) {
            messages.clear()
            lastId = 0L
            startPolling()
        }
        updateService()
    }

    private fun updateService() {
        val ctx = getApplication<Application>()
        try {
            if (server.isNotBlank() && name.isNotBlank()) {
                ChatService.start(ctx)
            } else {
                ctx.stopService(Intent(ctx, ChatService::class.java))
            }
        } catch (e: Exception) {
        }
    }

    private fun probe(ip: String): String? {
        return try {
            val c = URL("http://$ip:3000/ping").openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 400
                c.readTimeout = 600
                if (c.responseCode in 200..299) {
                    val body = c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    if (body.contains("talky")) "$ip:3000" else null
                } else null
            } finally {
                c.disconnect()
            }
        } catch (e: Exception) {
            null
        }
    }

    suspend fun findServer(): String? = withContext(Dispatchers.IO) {
        val prefixes = mutableSetOf<String>()
        try {
            val nis = NetworkInterface.getNetworkInterfaces()
            if (nis != null) {
                for (ni in java.util.Collections.list(nis)) {
                    if (!ni.isUp || ni.isLoopback) continue
                    for (a in java.util.Collections.list(ni.inetAddresses)) {
                        if (a is Inet4Address && a.isSiteLocalAddress) {
                            val h = a.hostAddress
                            if (h != null) prefixes.add(h.substringBeforeLast('.'))
                        }
                    }
                }
            }
        } catch (e: Exception) {
        }
        val sem = Semaphore(64)
        coroutineScope {
            prefixes.flatMap { p ->
                (1..254).map { i -> async { sem.withPermit { probe("$p.$i") } } }
            }.awaitAll().firstOrNull { it != null }
        }
    }

    fun send(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        if (server.isBlank()) {
            messages.add(Msg(System.nanoTime(), name, t, System.currentTimeMillis()))
            return
        }
        viewModelScope.launch {
            try {
                val body = JSONObject().put("user", name).put("text", t).toString()
                withContext(Dispatchers.IO) { http("POST", "${baseUrl()}/messages", body) }
                fetchOnce()
            } catch (e: Exception) {
                status = if (e.message == "HTTP 401") "Falsches Passwort" else "Senden fehlgeschlagen"
            }
        }
    }
}

class MainActivity : ComponentActivity() {
    private val notifPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onStart() {
        super.onStart()
        AppState.foreground = true
    }

    override fun onStop() {
        AppState.foreground = false
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        ChatService.startIfConfigured(this)
        setContent {
            MaterialTheme(
                colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()
            ) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    TalkyApp()
                }
            }
        }
    }
}

@Composable
fun TalkyApp(vm: ChatViewModel = viewModel()) {
    if (vm.name.isBlank()) {
        WelcomeScreen(onDone = { vm.saveSettings(it, vm.server, vm.password) })
    } else {
        ChatScreen(vm)
    }
}

@Composable
fun WelcomeScreen(onDone: (String) -> Unit) {
    var n by remember { mutableStateOf("") }
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("Talky", style = MaterialTheme.typography.displayMedium, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(8.dp))
        Text("Wie sollen dich die anderen nennen?")
        Spacer(Modifier.height(16.dp))
        OutlinedTextField(
            value = n,
            onValueChange = { n = it.take(30) },
            singleLine = true,
            label = { Text("Dein Name") }
        )
        Spacer(Modifier.height(16.dp))
        Button(onClick = { onDone(n.trim()) }, enabled = n.isNotBlank()) {
            Text("Los geht's")
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(vm: ChatViewModel) {
    var text by remember { mutableStateOf("") }
    var showSettings by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    LaunchedEffect(vm.messages.size) {
        if (vm.messages.isNotEmpty()) listState.animateScrollToItem(vm.messages.lastIndex)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Talky", fontWeight = FontWeight.Bold)
                        Text(vm.status, style = MaterialTheme.typography.labelSmall)
                    }
                },
                actions = {
                    TextButton(onClick = { showSettings = true }) { Text("⚙ Einstellungen") }
                }
            )
        }
    ) { pad ->
        Column(modifier = Modifier.padding(pad).fillMaxSize()) {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                state = listState,
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(vm.messages, key = { it.id }) { m ->
                    Bubble(m, mine = m.user == vm.name)
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Nachricht ...") },
                    maxLines = 4
                )
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = {
                        vm.send(text)
                        text = ""
                    },
                    enabled = text.isNotBlank()
                ) { Text("Senden") }
            }
        }
    }

    if (showSettings) {
        var n by remember { mutableStateOf(vm.name) }
        var s by remember { mutableStateOf(vm.server) }
        var p by remember { mutableStateOf(vm.password) }
        var searching by remember { mutableStateOf(false) }
        var hint by remember { mutableStateOf("") }
        val scope = rememberCoroutineScope()
        AlertDialog(
            onDismissRequest = { showSettings = false },
            title = { Text("Einstellungen") },
            text = {
                Column {
                    OutlinedTextField(
                        value = n,
                        onValueChange = { n = it.take(30) },
                        singleLine = true,
                        label = { Text("Dein Name") }
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = s,
                        onValueChange = { s = it },
                        singleLine = true,
                        label = { Text("Server (leer = Offline)") },
                        placeholder = { Text("192.168.0.5:3000") }
                    )
                    Spacer(Modifier.height(8.dp))
                    TextButton(
                        onClick = {
                            scope.launch {
                                searching = true
                                hint = ""
                                val r = vm.findServer()
                                if (r != null) {
                                    s = r
                                    hint = "Server gefunden"
                                } else {
                                    hint = "Kein Server gefunden"
                                }
                                searching = false
                            }
                        },
                        enabled = !searching
                    ) { Text(if (searching) "Suche läuft ..." else "Server im WLAN suchen") }
                    if (hint.isNotEmpty()) {
                        Text(hint, style = MaterialTheme.typography.labelMedium)
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = p,
                        onValueChange = { p = it },
                        singleLine = true,
                        label = { Text("Passwort (falls der Server eins hat)") },
                        visualTransformation = PasswordVisualTransformation()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (n.isNotBlank()) vm.saveSettings(n, s, p)
                        showSettings = false
                    }
                ) { Text("Speichern") }
            },
            dismissButton = {
                TextButton(onClick = { showSettings = false }) { Text("Abbrechen") }
            }
        )
    }
}

@Composable
fun Bubble(m: Msg, mine: Boolean) {
    val bg = if (mine) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant
    val fg = if (mine) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
    val time = remember(m.ts) { SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(m.ts)) }
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (mine) Alignment.End else Alignment.Start
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = bg,
            modifier = Modifier.widthIn(max = 300.dp)
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                if (!mine) {
                    Text(
                        m.user,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Text(m.text, color = fg)
                Text(time, style = MaterialTheme.typography.labelSmall, color = fg)
            }
        }
    }
}
