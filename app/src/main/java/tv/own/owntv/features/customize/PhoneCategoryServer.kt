package tv.own.owntv.features.customize

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

data class PhoneCategoryDto(
    val key: String,
    val title: String,
    val hidden: Boolean,
)

class PhoneCategoryServer(
    private val scope: CoroutineScope,
    private val port: Int = 8765,
    private val saveLabel: String,
    private val offLabel: String,
    private val onLabel: String,
    private val getCategories: () -> List<PhoneCategoryDto>,
    private val onToggleHidden: (key: String, hidden: Boolean) -> Unit,
    private val onRename: (key: String, newName: String?) -> Unit,
) {
    private var serverJob: Job? = null
    private var serverSocket: ServerSocket? = null

    fun localUrls(): List<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .filter { !it.isLoopbackAddress }
            .map { "http://${it.hostAddress}:$port" }
    }.getOrElse { emptyList() }

    fun start() {
        if (serverJob?.isActive == true) return
        serverJob = scope.launch(Dispatchers.IO) {
            runCatching {
                val socket = ServerSocket(port)
                serverSocket = socket
                while (!socket.isClosed) {
                    val client = socket.accept()
                    launch { handleClient(client) }
                }
            }
        }
    }

    fun stop() {
        serverJob?.cancel()
        serverJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
    }

    private suspend fun handleClient(client: Socket) = withContext(Dispatchers.IO) {
        client.use { sock ->
            val reader = BufferedReader(InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8))
            val requestLine = reader.readLine() ?: return@withContext
            var line: String?
            while (!reader.readLine().also { line = it }.isNullOrEmpty()) {
                // Consume HTTP headers
            }

            val parts = requestLine.split(" ")
            val method = parts.getOrNull(0).orEmpty()
            val rawTarget = parts.getOrNull(1).orEmpty()
            val path = rawTarget.substringBefore("?")
            val query = rawTarget.substringAfter("?", "")

            if (method == "POST" && path == "/api/toggle") {
                val params = parseQuery(query)
                val key = params["key"].orEmpty()
                val hidden = params["hidden"] == "true"
                if (key.isNotBlank()) {
                    withContext(Dispatchers.Main) { onToggleHidden(key, hidden) }
                }
                writeJson(sock, "{\"ok\":true}")
                return@withContext
            }

            if (method == "POST" && path == "/api/rename") {
                val params = parseQuery(query)
                val key = params["key"].orEmpty()
                val name = params["name"]?.trim()
                if (key.isNotBlank()) {
                    withContext(Dispatchers.Main) { onRename(key, name?.ifBlank { null }) }
                }
                writeJson(sock, "{\"ok\":true}")
                return@withContext
            }

            if (path == "/api/categories") {
                val itemsJson = getCategories().joinToString(",") { item ->
                    "{\"key\":\"${escapeJson(item.key)}\",\"title\":\"${escapeJson(item.title)}\",\"hidden\":${item.hidden}}"
                }
                writeJson(sock, "[$itemsJson]")
                return@withContext
            }

            writeHtml(sock, buildHtmlPage())
        }
    }

    private fun parseQuery(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        return query.split("&").mapNotNull { pair ->
            val idx = pair.indexOf("=")
            if (idx <= 0) null
            else {
                val k = URLDecoder.decode(pair.substring(0, idx), "UTF-8")
                val v = URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
                k to v
            }
        }.toMap()
    }

    private fun escapeJson(value: String): String =
        value.replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "")

    private fun escapeHtml(value: String): String =
        value.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")

    private fun writeJson(sock: Socket, json: String) {
        val bytes = json.toByteArray(StandardCharsets.UTF_8)
        val out = OutputStreamWriter(sock.getOutputStream(), StandardCharsets.UTF_8)
        out.write("HTTP/1.1 200 OK\r\n")
        out.write("Content-Type: application/json; charset=utf-8\r\n")
        out.write("Content-Length: ${bytes.size}\r\n")
        out.write("Connection: close\r\n\r\n")
        out.write(json)
        out.flush()
    }

    private fun writeHtml(sock: Socket, html: String) {
        val bytes = html.toByteArray(StandardCharsets.UTF_8)
        val out = OutputStreamWriter(sock.getOutputStream(), StandardCharsets.UTF_8)
        out.write("HTTP/1.1 200 OK\r\n")
        out.write("Content-Type: text/html; charset=utf-8\r\n")
        out.write("Content-Length: ${bytes.size}\r\n")
        out.write("Connection: close\r\n\r\n")
        out.write(html)
        out.flush()
    }

    private fun buildHtmlPage(): String = """
        <!doctype html>
        <html lang="es">
        <head>
          <meta charset="utf-8" />
          <meta name="viewport" content="width=device-width,initial-scale=1" />
          <style>
            body{font-family:system-ui,sans-serif;background:#111418;color:#f1f5f9;margin:0;padding:16px}
            .row{display:flex;flex-wrap:wrap;gap:8px;align-items:center;background:#1b2028;padding:12px;border-radius:10px;margin-bottom:10px}
            .name{flex:1 1 180px;font-weight:600}
            .hidden{opacity:.55}
            input{background:#0f1318;color:#fff;border:1px solid #334155;border-radius:6px;padding:6px 8px}
            button{border:0;border-radius:6px;padding:7px 12px;cursor:pointer;font-weight:600}
            .btn-hide{background:#ef4444;color:#fff}
            .btn-show{background:#10b981;color:#fff}
            .btn-save{background:#3b82f6;color:#fff}
          </style>
        </head>
        <body data-save-label="${escapeHtml(saveLabel)}" data-off-label="${escapeHtml(offLabel)}" data-on-label="${escapeHtml(onLabel)}">
          <div id="list"></div>
          <script>
            async function loadCats(){
              const labels = document.body.dataset;
              const res = await fetch('/api/categories');
              const data = await res.json();
              const root = document.getElementById('list');
              root.innerHTML = '';
              for (const c of data) {
                const div = document.createElement('div');
                div.className = 'row' + (c.hidden ? ' hidden' : '');
                const label = document.createElement('div');
                label.className = 'name';
                label.textContent = c.title;
                const inp = document.createElement('input');
                inp.value = c.title;
                const saveBtn = document.createElement('button');
                saveBtn.className = 'btn-save';
                saveBtn.textContent = labels.saveLabel;
                saveBtn.onclick = async () => {
                  await fetch('/api/rename?key=' + encodeURIComponent(c.key) + '&name=' + encodeURIComponent(inp.value), {method:'POST'});
                  loadCats();
                };
                const visBtn = document.createElement('button');
                visBtn.className = c.hidden ? 'btn-show' : 'btn-hide';
                visBtn.textContent = c.hidden ? labels.offLabel : labels.onLabel;
                visBtn.onclick = async () => {
                  await fetch('/api/toggle?key=' + encodeURIComponent(c.key) + '&hidden=' + (!c.hidden), {method:'POST'});
                  loadCats();
                };
                div.append(label, inp, saveBtn, visBtn);
                root.append(div);
              }
            }
            loadCats();
          </script>
        </body>
        </html>
    """.trimIndent()
}
