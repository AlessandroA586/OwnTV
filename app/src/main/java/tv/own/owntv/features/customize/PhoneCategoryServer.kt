package tv.own.owntv.features.customize

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tv.own.owntv.core.customize.MoveKind
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class PhoneCategoryDto(
    val key: String,
    val title: String,
    val hidden: Boolean,
    val originalTitle: String,
)

class PhoneCategoryServer(
    private val scope: CoroutineScope,
    private val port: Int = 8765,
    private val saveLabel: String,
    private val showLabel: String,
    private val hideLabel: String,
    private val showAllLabel: String,
    private val hideAllLabel: String,
    private val moveFirstLabel: String,
    private val moveUpLabel: String,
    private val moveDownLabel: String,
    private val moveLastLabel: String,
    private val moveFirstShortLabel: String,
    private val moveUpShortLabel: String,
    private val moveDownShortLabel: String,
    private val moveLastShortLabel: String,
    private val authTitle: String,
    private val authDescription: String,
    private val continueLabel: String,
    private val invalidPinLabel: String,
    private val lockedLabel: String,
    private val editorTitle: String,
    private val editorDescription: String,
    private val updateFailedLabel: String,
    private val savedLabel: String,
    private val getCategories: () -> List<PhoneCategoryDto>,
    private val onToggleHidden: suspend (key: String, hidden: Boolean) -> Unit,
    private val onRename: suspend (key: String, newName: String?) -> Unit,
    private val onSetAllHidden: suspend (hidden: Boolean) -> Unit,
    private val onMove: suspend (key: String, kind: MoveKind) -> Unit,
) {
    private data class PinAttempts(val count: Int, val blockedUntil: Long)

    val pin: String = secureRandom.nextInt(1_000_000).toString().padStart(6, '0')
    private var serverJob: Job? = null
    private var serverSocket: ServerSocket? = null
    private val loginAttempts = mutableMapOf<String, PinAttempts>()
    private val loginAttemptsLock = Any()
    private val sessions = ConcurrentHashMap<String, Long>()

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
            val headers = mutableMapOf<String, String>()
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                val separator = line.indexOf(':')
                if (separator > 0) {
                    headers[line.substring(0, separator).trim().lowercase()] =
                        line.substring(separator + 1).trim()
                }
            }

            val rawContentLength = headers["content-length"]
            val contentLength = rawContentLength?.toIntOrNull() ?: if (rawContentLength == null) 0 else {
                writeJson(sock, "{\"error\":\"invalid_request\"}", 400)
                return@withContext
            }
            if (contentLength < 0 || contentLength > MAX_REQUEST_BODY) {
                writeJson(sock, "{\"error\":\"request_too_large\"}", 413)
                return@withContext
            }
            val body = readBody(reader, contentLength)
            if (body == null) {
                writeJson(sock, "{\"error\":\"invalid_request\"}", 400)
                return@withContext
            }

            val parts = requestLine.split(" ", limit = 3)
            val method = parts.getOrNull(0).orEmpty()
            val rawTarget = parts.getOrNull(1).orEmpty()
            val path = rawTarget.substringBefore("?")
            val params = parseQuery(body)
            val host = headers["host"].orEmpty()

            if (!isAllowedHost(host)) {
                writeJson(sock, "{\"error\":\"invalid_host\"}", 403)
                return@withContext
            }

            if (method == "POST" && !isSameOrigin(headers, host)) {
                writeJson(sock, "{\"error\":\"invalid_origin\"}", 403)
                return@withContext
            }

            if (method == "POST" && path == "/api/unlock") {
                val pinResult = unlock(
                    address = sock.inetAddress.hostAddress.orEmpty(),
                    submittedPin = params["pin"].orEmpty(),
                )
                val response = pinResult.token?.let { "{\"token\":\"$it\"}" }
                    ?: "{\"error\":\"${pinResult.error}\"}"
                writeJson(sock, response, pinResult.status)
                return@withContext
            }

            if (path.startsWith("/api/") && !isAuthorized(headers)) {
                writeJson(sock, "{\"error\":\"unauthorized\"}", 401)
                return@withContext
            }

            if (method == "POST" && path == "/api/toggle") {
                val key = params["key"].orEmpty()
                val hidden = params["hidden"] == "true"
                if (key.isBlank() || params["hidden"] !in setOf("true", "false")) {
                    writeJson(sock, "{\"error\":\"invalid_request\"}", 400)
                    return@withContext
                }
                if (getCategories().none { it.key == key }) {
                    writeJson(sock, "{\"error\":\"not_found\"}", 404)
                    return@withContext
                }
                try {
                    withContext(Dispatchers.Main) { onToggleHidden(key, hidden) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    android.util.Log.e(TAG, "Failed to update category visibility", error)
                    writeJson(sock, "{\"error\":\"update_failed\"}", 500)
                    return@withContext
                }
                writeJson(sock, "{\"ok\":true,\"hidden\":$hidden}")
                return@withContext
            }

            if (method == "POST" && path == "/api/bulk-visibility") {
                val hidden = params["hidden"] == "true"
                if (params["hidden"] !in setOf("true", "false")) {
                    writeJson(sock, "{\"error\":\"invalid_request\"}", 400)
                    return@withContext
                }
                try {
                    withContext(Dispatchers.Main) { onSetAllHidden(hidden) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    android.util.Log.e(TAG, "Failed to update all category visibility", error)
                    writeJson(sock, "{\"error\":\"update_failed\"}", 500)
                    return@withContext
                }
                writeJson(sock, "{\"ok\":true,\"hidden\":$hidden}")
                return@withContext
            }

            if (method == "POST" && path == "/api/rename") {
                val key = params["key"].orEmpty()
                val name = params["name"]?.trim()
                if (key.isBlank()) {
                    writeJson(sock, "{\"error\":\"invalid_request\"}", 400)
                    return@withContext
                }
                if (getCategories().none { it.key == key }) {
                    writeJson(sock, "{\"error\":\"not_found\"}", 404)
                    return@withContext
                }
                try {
                    withContext(Dispatchers.Main) { onRename(key, name?.ifBlank { null }) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    android.util.Log.e(TAG, "Failed to rename category", error)
                    writeJson(sock, "{\"error\":\"update_failed\"}", 500)
                    return@withContext
                }
                writeJson(sock, "{\"ok\":true}")
                return@withContext
            }

            if (method == "POST" && path == "/api/move") {
                val key = params["key"].orEmpty()
                val kind = when (params["action"]) {
                    "first" -> MoveKind.TOP
                    "up" -> MoveKind.UP
                    "down" -> MoveKind.DOWN
                    "last" -> MoveKind.BOTTOM
                    else -> null
                }
                if (key.isBlank() || kind == null) {
                    writeJson(sock, "{\"error\":\"invalid_request\"}", 400)
                    return@withContext
                }
                if (getCategories().none { it.key == key }) {
                    writeJson(sock, "{\"error\":\"not_found\"}", 404)
                    return@withContext
                }
                try {
                    withContext(Dispatchers.Main) { onMove(key, kind) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    android.util.Log.e(TAG, "Failed to move category", error)
                    writeJson(sock, "{\"error\":\"update_failed\"}", 500)
                    return@withContext
                }
                writeJson(sock, "{\"ok\":true}")
                return@withContext
            }

            if (method == "GET" && path == "/api/categories") {
                writeJson(sock, categoriesJson())
                return@withContext
            }

            if (method == "GET" && path == "/") {
                writeHtml(sock, buildHtmlPage())
                return@withContext
            }

            writeJson(sock, "{\"error\":\"not_found\"}", 404)
        }
    }

    private fun categoriesJson(): String = getCategories().joinToString(
        prefix = "[",
        postfix = "]",
        separator = ",",
    ) { item ->
        "{\"key\":\"${escapeJson(item.key)}\",\"title\":\"${escapeJson(item.title)}\",\"hidden\":${item.hidden},\"originalTitle\":\"${escapeJson(item.originalTitle)}\"}"
    }

    private data class UnlockResult(val status: Int, val token: String? = null, val error: String? = null)

    private fun unlock(address: String, submittedPin: String): UnlockResult = synchronized(loginAttemptsLock) {
        val now = System.currentTimeMillis()
        val previous = loginAttempts[address]
        if (previous != null && previous.blockedUntil > now) {
            return@synchronized UnlockResult(429, error = "too_many_attempts")
        }

        if (MessageDigest.isEqual(
                pin.toByteArray(StandardCharsets.UTF_8),
                submittedPin.toByteArray(StandardCharsets.UTF_8),
            )
        ) {
            loginAttempts.remove(address)
            val token = UUID.randomUUID().toString().replace("-", "") +
                UUID.randomUUID().toString().replace("-", "")
            sessions[token] = now + SESSION_LIFETIME_MS
            return@synchronized UnlockResult(200, token = token)
        }

        val attempts = if (previous == null || previous.blockedUntil > 0L) 1 else previous.count + 1
        if (attempts >= MAX_PIN_ATTEMPTS) {
            loginAttempts[address] = PinAttempts(0, now + PIN_LOCKOUT_MS)
            UnlockResult(429, error = "too_many_attempts")
        } else {
            loginAttempts[address] = PinAttempts(attempts, 0)
            UnlockResult(401, error = "invalid_pin")
        }
    }

    private fun isAuthorized(headers: Map<String, String>): Boolean {
        val authorization = headers["authorization"] ?: return false
        if (!authorization.startsWith("Bearer ", ignoreCase = true)) return false
        val token = authorization.substringAfter(' ').trim()
        val expiresAt = sessions[token] ?: return false
        if (expiresAt <= System.currentTimeMillis()) {
            sessions.remove(token, expiresAt)
            return false
        }
        return true
    }

    private fun isAllowedHost(hostHeader: String): Boolean {
        val separator = hostHeader.lastIndexOf(':')
        if (separator <= 0 || hostHeader.substring(separator + 1).toIntOrNull() != port) return false
        val requestedHost = hostHeader.substring(0, separator).trim('[', ']')
        val allowedHosts = localUrls().map { it.substringAfter("http://").substringBefore(':') }
        return requestedHost in allowedHosts || requestedHost == "localhost" || requestedHost == "127.0.0.1"
    }

    private fun isSameOrigin(headers: Map<String, String>, host: String): Boolean {
        val origin = headers["origin"] ?: return false
        return runCatching {
            val uri = URI(origin)
            uri.scheme == "http" && uri.rawAuthority.equals(host, ignoreCase = true)
        }.getOrDefault(false)
    }

    private fun readBody(reader: BufferedReader, contentLength: Int): String? {
        if (contentLength == 0) return ""
        val chars = CharArray(contentLength)
        var offset = 0
        while (offset < chars.size) {
            val count = reader.read(chars, offset, chars.size - offset)
            if (count < 0) return null
            offset += count
        }
        return String(chars)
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

    private fun writeJson(sock: Socket, json: String, status: Int = 200) =
        writeResponse(sock, json, "application/json; charset=utf-8", status)

    private fun writeHtml(sock: Socket, html: String) =
        writeResponse(sock, html, "text/html; charset=utf-8", 200, html = true)

    private fun writeResponse(
        sock: Socket,
        content: String,
        contentType: String,
        status: Int,
        html: Boolean = false,
    ) {
        val bytes = content.toByteArray(StandardCharsets.UTF_8)
        val statusText = when (status) {
            200 -> "OK"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            403 -> "Forbidden"
            404 -> "Not Found"
            413 -> "Content Too Large"
            429 -> "Too Many Requests"
            else -> "Internal Server Error"
        }
        val out = OutputStreamWriter(sock.getOutputStream(), StandardCharsets.UTF_8)
        out.write("HTTP/1.1 $status $statusText\r\n")
        out.write("Content-Type: $contentType\r\n")
        out.write("Content-Length: ${bytes.size}\r\n")
        out.write("Connection: close\r\n")
        out.write("Cache-Control: no-store\r\n")
        out.write("X-Content-Type-Options: nosniff\r\n")
        out.write("Referrer-Policy: no-referrer\r\n")
        if (html) {
            out.write(
                "Content-Security-Policy: default-src 'none'; script-src 'unsafe-inline'; " +
                    "style-src 'unsafe-inline'; connect-src 'self'; base-uri 'none'; " +
                    "form-action 'self'; frame-ancestors 'none'\r\n",
            )
        }
        out.write("\r\n")
        out.write(content)
        out.flush()
    }

    private fun buildHtmlPage(): String = """
        <!doctype html>
        <html lang="es">
        <head>
          <meta charset="utf-8" />
          <meta name="viewport" content="width=device-width,initial-scale=1" />
          <meta name="theme-color" content="#06110c" />
          <title>OwnTV</title>
          <style>
            :root{color-scheme:dark;font-family:system-ui,-apple-system,BlinkMacSystemFont,"Segoe UI",sans-serif;background:#06110c;color:#eef4f0}
            *{box-sizing:border-box}
            body{min-height:100vh;margin:0;padding:32px 20px 56px;background:radial-gradient(ellipse at 50% -20%,#12351f 0,#07160e 42%,#030a07 82%);color:#eef4f0}
            .shell{width:min(100%,1440px);margin:0 auto}
            .brand{display:flex;align-items:center;gap:14px;margin:0 0 30px}
            .brand-mark{display:grid;width:48px;height:48px;place-items:center;border-radius:14px;background:#4dd7c6}
            .brand-mark:after{content:"";width:0;height:0;margin-left:4px;border-top:9px solid transparent;border-bottom:9px solid transparent;border-left:13px solid #07332d}
            .brand-name{font-family:Georgia,"Times New Roman",serif;font-size:28px;font-weight:700;letter-spacing:-.4px}
            .card{padding:34px 32px 30px;border:1px solid #35413b;border-radius:26px;background:#1b2422;box-shadow:0 24px 70px #0005}
            h1{margin:0 0 12px;font-family:Georgia,"Times New Roman",serif;font-size:clamp(28px,5vw,36px);line-height:1.15;letter-spacing:-.5px}
            .description{margin:0 0 24px;color:#c0cbc5;font-size:18px;line-height:1.5}
            .pin-input{display:block;width:100%;height:100px;margin:0 0 22px;border:2px solid #79e51b;border-radius:19px;outline:none;background:#0a120e;color:#eef4f0;text-align:center;font-size:30px;font-weight:700;letter-spacing:.55em;box-shadow:0 0 0 4px #79e51b22}
            .pin-input:focus{box-shadow:0 0 0 5px #79e51b35}
            .primary-button{width:100%;min-height:68px;border:0;border-radius:17px;background:#88ed20;color:#162111;font-size:19px;font-weight:800;cursor:pointer}
            .primary-button:hover{background:#9af23e}
            .primary-button:disabled{opacity:.55;cursor:wait}
            .message{min-height:24px;margin:12px 0 0;color:#ffb6a9;font-size:15px}
            .message.success{color:#8ce5b5}
            .bulk-actions{display:flex;justify-content:flex-end;gap:10px;margin:0 0 16px}
            .bulk-button{min-height:46px;padding:0 18px;border:1px solid #405149;border-radius:13px;background:#202a26;color:#dce7e1;font:inherit;font-size:15px;font-weight:750;cursor:pointer}
            .bulk-button.primary{border-color:#68d7c6;background:#4dd7c6;color:#07332d}
            .bulk-button:disabled,.action-button:disabled,.move-button:disabled{opacity:.45;cursor:wait}
            .list{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,320px),1fr));align-items:start;gap:12px}
            .row{min-width:0;padding:13px;border:1px solid #303d37;border-radius:16px;background:linear-gradient(145deg,#141e19,#101713)}
            .row.hidden{border-color:#39413d;background:#111714}
            .row-head{display:grid;grid-template-columns:minmax(0,1fr) auto;gap:9px}
            .name-input{width:100%;min-width:0;min-height:44px;padding:10px 12px;border:1px solid #3c4a43;border-radius:11px;background:#0a120e;color:#eef4f0;font:inherit}
            .name-input:focus{outline:2px solid #4dd7c6;outline-offset:1px}
            .action-button{min-height:44px;padding:0 13px;border:0;border-radius:11px;font:inherit;font-size:14px;font-weight:800;cursor:pointer}
            .btn-save{background:#303b35;color:#eef4f0}
            .row-tools{display:grid;grid-template-columns:minmax(92px,auto) minmax(0,1fr);gap:9px;margin-top:10px}
            .btn-hide{background:#e4f6df;color:#16351d}
            .btn-show{background:#303b35;color:#eef4f0}
            .move-actions{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));gap:7px}
            .move-button{display:flex;min-width:0;min-height:50px;flex-direction:column;align-items:center;justify-content:center;gap:2px;border:1px solid #35443d;border-radius:11px;background:#202a26;color:#75decf;font:inherit;cursor:pointer}
            .move-icon{font-size:19px;line-height:1}
            .move-label{color:#c3d0c9;font-size:10px;line-height:1.05;text-align:center}
            .move-button:hover,.bulk-button:hover:not(:disabled){border-color:#75decf;background:#263631}
            .row.hidden .name-input{color:#aab7af}
            @media(max-width:600px){body{padding:22px 14px 40px}.brand{margin-bottom:20px}.card{padding:25px 20px 22px;border-radius:21px}.description{font-size:16px}.bulk-actions{display:grid;grid-template-columns:1fr 1fr}.bulk-button{padding:0 8px;font-size:14px}.list{grid-template-columns:repeat(2,minmax(0,1fr));gap:8px}.row{padding:9px}.row-head{gap:5px}.name-input{padding:8px;font-size:13px}.action-button{min-height:40px;padding:0 6px;font-size:12px}.row-tools{grid-template-columns:1fr;gap:6px;margin-top:7px}.btn-hide,.btn-show{width:100%}.move-actions{gap:4px}.move-button{min-height:44px}.move-label{font-size:9px}.pin-input{height:82px}}
            @media(max-width:390px){.list{grid-template-columns:1fr}}
          </style>
        </head>
        <body
          data-save-label="${escapeHtml(saveLabel)}"
          data-auth-title="${escapeHtml(authTitle)}"
          data-auth-description="${escapeHtml(authDescription)}"
          data-continue-label="${escapeHtml(continueLabel)}"
          data-show-label="${escapeHtml(showLabel)}"
          data-hide-label="${escapeHtml(hideLabel)}"
          data-show-all-label="${escapeHtml(showAllLabel)}"
          data-hide-all-label="${escapeHtml(hideAllLabel)}"
          data-move-first-label="${escapeHtml(moveFirstLabel)}"
          data-move-up-label="${escapeHtml(moveUpLabel)}"
          data-move-down-label="${escapeHtml(moveDownLabel)}"
          data-move-last-label="${escapeHtml(moveLastLabel)}"
          data-move-first-short-label="${escapeHtml(moveFirstShortLabel)}"
          data-move-up-short-label="${escapeHtml(moveUpShortLabel)}"
          data-move-down-short-label="${escapeHtml(moveDownShortLabel)}"
          data-move-last-short-label="${escapeHtml(moveLastShortLabel)}"
          data-invalid-pin="${escapeHtml(invalidPinLabel)}"
          data-locked-label="${escapeHtml(lockedLabel)}"
          data-editor-title="${escapeHtml(editorTitle)}"
          data-editor-description="${escapeHtml(editorDescription)}"
          data-update-failed="${escapeHtml(updateFailedLabel)}"
          data-saved-label="${escapeHtml(savedLabel)}">
          <div class="shell">
            <header class="brand">
              <span class="brand-mark" aria-hidden="true"></span>
              <span class="brand-name">OwnTV</span>
            </header>
            <main>
              <section id="login" class="card">
                <h1 id="auth-title"></h1>
                <p id="auth-description" class="description"></p>
                <form id="auth-form">
                  <input id="pin-input" class="pin-input" type="password" inputmode="numeric" autocomplete="one-time-code" maxlength="6" pattern="[0-9]{6}" aria-label="" required autofocus />
                  <button id="continue-button" class="primary-button" type="submit"></button>
                </form>
                <p id="auth-message" class="message" aria-live="polite"></p>
              </section>
              <section id="editor" class="card" hidden>
                <h1 id="editor-title"></h1>
                <p id="editor-description" class="description"></p>
                <p id="editor-message" class="message" aria-live="polite"></p>
                <div class="bulk-actions">
                  <button id="show-all" class="bulk-button primary" type="button"></button>
                  <button id="hide-all" class="bulk-button" type="button"></button>
                </div>
                <div id="list" class="list"></div>
              </section>
            </main>
          </div>
          <script>
            const labels = document.body.dataset;
            const login = document.getElementById('login');
            const editor = document.getElementById('editor');
            const authForm = document.getElementById('auth-form');
            const pinInput = document.getElementById('pin-input');
            const authMessage = document.getElementById('auth-message');
            const editorMessage = document.getElementById('editor-message');
            const root = document.getElementById('list');
            const showAllButton = document.getElementById('show-all');
            const hideAllButton = document.getElementById('hide-all');
            let categories = [];
            let token = sessionStorage.getItem('owntv-category-session');
            document.getElementById('auth-title').textContent = labels.authTitle;
            document.getElementById('auth-description').textContent = labels.authDescription;
            document.getElementById('continue-button').textContent = labels.continueLabel;
            pinInput.setAttribute('aria-label', labels.authTitle);
            document.getElementById('editor-title').textContent = labels.editorTitle;
            document.getElementById('editor-description').textContent = labels.editorDescription;
            showAllButton.textContent = labels.showAllLabel;
            hideAllButton.textContent = labels.hideAllLabel;
            pinInput.addEventListener('input', () => { pinInput.value = pinInput.value.replace(/\D/g, '').slice(0, 6); });

            async function post(path, values, withSession) {
              const headers = {'Content-Type':'application/x-www-form-urlencoded'};
              if (withSession) headers.Authorization = 'Bearer ' + token;
              return fetch(path, {method:'POST', headers, body:new URLSearchParams(values)});
            }

            function setEditorMessage(text, success) {
              editorMessage.textContent = text;
              editorMessage.className = success ? 'message success' : 'message';
            }

            function renderCategories(focusTarget = null) {
              root.replaceChildren();
              categories.forEach((category, index) => {
                const row = document.createElement('article');
                row.className = 'row' + (category.hidden ? ' hidden' : '');
                row.dataset.key = category.key;
                const head = document.createElement('div');
                head.className = 'row-head';
                const name = document.createElement('input');
                name.className = 'name-input';
                name.value = category.draftTitle ?? category.title;
                name.setAttribute('aria-label', category.title);
                name.addEventListener('input', () => { category.draftTitle = name.value; });
                const saveButton = document.createElement('button');
                saveButton.className = 'action-button btn-save';
                saveButton.textContent = labels.saveLabel;
                saveButton.addEventListener('click', async () => {
                  saveButton.disabled = true;
                  setEditorMessage('', false);
                  try {
                    const result = await post('/api/rename', {key:category.key, name:name.value}, true);
                    if (!result.ok) throw new Error('rename');
                    category.title = name.value.trim() || category.originalTitle;
                    category.draftTitle = category.title;
                    name.value = category.title;
                    setEditorMessage(labels.savedLabel, true);
                  } catch (error) {
                    setEditorMessage(labels.updateFailed, false);
                  } finally {
                    saveButton.disabled = false;
                  }
                });
                const visibilityButton = document.createElement('button');
                visibilityButton.className = 'action-button';
                const renderVisibility = () => {
                  visibilityButton.classList.toggle('btn-show', category.hidden);
                  visibilityButton.classList.toggle('btn-hide', !category.hidden);
                  visibilityButton.textContent = category.hidden ? labels.showLabel : labels.hideLabel;
                  visibilityButton.setAttribute('aria-label', category.hidden ? labels.showLabel : labels.hideLabel);
                  row.classList.toggle('hidden', category.hidden);
                };
                renderVisibility();
                visibilityButton.addEventListener('click', async () => {
                  visibilityButton.disabled = true;
                  setEditorMessage('', false);
                  const nextHidden = !category.hidden;
                  try {
                    const result = await post('/api/toggle', {key:category.key, hidden:String(nextHidden)}, true);
                    if (!result.ok) throw new Error('toggle');
                    category.hidden = nextHidden;
                    renderVisibility();
                    setEditorMessage(labels.savedLabel, true);
                  } catch (error) {
                    setEditorMessage(labels.updateFailed, false);
                  } finally {
                    visibilityButton.disabled = false;
                  }
                });
                head.append(name, saveButton);

                const rowTools = document.createElement('div');
                rowTools.className = 'row-tools';
                const moveActions = document.createElement('div');
                moveActions.className = 'move-actions';
                const moves = [
                  ['first', labels.moveFirstLabel, labels.moveFirstShortLabel, '⇈', index === 0],
                  ['up', labels.moveUpLabel, labels.moveUpShortLabel, '↑', index === 0],
                  ['down', labels.moveDownLabel, labels.moveDownShortLabel, '↓', index === categories.length - 1],
                  ['last', labels.moveLastLabel, labels.moveLastShortLabel, '⇊', index === categories.length - 1],
                ];
                for (const [action, label, shortLabel, icon, disabled] of moves) {
                  const moveButton = document.createElement('button');
                  moveButton.type = 'button';
                  moveButton.className = 'move-button';
                  moveButton.dataset.action = action;
                  const iconElement = document.createElement('span');
                  iconElement.className = 'move-icon';
                  iconElement.textContent = icon;
                  const labelElement = document.createElement('span');
                  labelElement.className = 'move-label';
                  labelElement.textContent = shortLabel;
                  moveButton.append(iconElement, labelElement);
                  moveButton.title = label;
                  moveButton.setAttribute('aria-label', label);
                  moveButton.disabled = disabled;
                  moveButton.addEventListener('click', async () => {
                    moveButton.disabled = true;
                    setEditorMessage('', false);
                    try {
                      const result = await post('/api/move', {key:category.key, action}, true);
                      if (!result.ok) throw new Error('move');
                      const oldIndex = categories.indexOf(category);
                      categories.splice(oldIndex, 1);
                      if (action === 'first') categories.unshift(category);
                      else if (action === 'last') categories.push(category);
                      else if (action === 'up') categories.splice(Math.max(0, oldIndex - 1), 0, category);
                      else categories.splice(Math.min(categories.length, oldIndex + 1), 0, category);
                      renderCategories({key:category.key, action});
                      setEditorMessage(labels.savedLabel, true);
                    } catch (error) {
                      setEditorMessage(labels.updateFailed, false);
                    }
                  });
                  moveActions.append(moveButton);
                }
                rowTools.append(visibilityButton, moveActions);
                row.append(head, rowTools);
                root.append(row);
              });
              if (focusTarget) {
                const row = [...root.querySelectorAll('.row')].find(item => item.dataset.key === focusTarget.key);
                const buttons = row ? [...row.querySelectorAll('button')] : [];
                const target = buttons.find(button => button.dataset.action === focusTarget.action && !button.disabled)
                  ?? row?.querySelector('.move-button:not(:disabled)')
                  ?? row?.querySelector('.name-input');
                target?.focus({preventScroll:true});
              }
            }

            async function setAllHidden(hidden) {
              showAllButton.disabled = true;
              hideAllButton.disabled = true;
              setEditorMessage('', false);
              try {
                const result = await post('/api/bulk-visibility', {hidden:String(hidden)}, true);
                if (!result.ok) throw new Error('bulk-visibility');
                categories.forEach(category => { category.hidden = hidden; });
                renderCategories();
                setEditorMessage(labels.savedLabel, true);
              } catch (error) {
                setEditorMessage(labels.updateFailed, false);
              } finally {
                showAllButton.disabled = false;
                hideAllButton.disabled = false;
              }
            }

            showAllButton.addEventListener('click', () => setAllHidden(false));
            hideAllButton.addEventListener('click', () => setAllHidden(true));

            async function loadCats() {
              const response = await fetch('/api/categories', {headers:{Authorization:'Bearer ' + token}});
              if (response.status === 401) {
                sessionStorage.removeItem('owntv-category-session');
                token = null;
                editor.hidden = true;
                login.hidden = false;
                return;
              }
              if (!response.ok) throw new Error('categories');
              const drafts = new Map(categories.map(category => [category.key, category.draftTitle ?? category.title]));
              categories = (await response.json()).map(category => ({
                ...category,
                draftTitle: drafts.get(category.key) ?? category.title,
              }));
              renderCategories();
            }

            authForm.addEventListener('submit', async (event) => {
              event.preventDefault();
              const button = document.getElementById('continue-button');
              button.disabled = true;
              authMessage.textContent = '';
              try {
                const response = await post('/api/unlock', {pin:pinInput.value}, false);
                const result = await response.json();
                if (!response.ok) {
                  authMessage.textContent = response.status === 429 ? labels.lockedLabel : labels.invalidPin;
                  pinInput.select();
                  return;
                }
                token = result.token;
                sessionStorage.setItem('owntv-category-session', token);
                login.hidden = true;
                editor.hidden = false;
                await loadCats();
              } catch (error) {
                authMessage.textContent = labels.updateFailed;
              } finally {
                button.disabled = false;
              }
            });

            if (token) {
              login.hidden = true;
              editor.hidden = false;
              loadCats().catch(() => {
                setEditorMessage(labels.updateFailed, false);
              });
            }
          </script>
        </body>
        </html>
    """.trimIndent()

    private companion object {
        const val TAG = "PhoneCategoryServer"
        const val MAX_REQUEST_BODY = 8 * 1024
        const val MAX_PIN_ATTEMPTS = 5
        const val PIN_LOCKOUT_MS = 30_000L
        const val SESSION_LIFETIME_MS = 30 * 60 * 1000L
        val secureRandom = SecureRandom()
    }
}
