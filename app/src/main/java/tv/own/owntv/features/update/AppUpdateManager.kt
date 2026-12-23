package tv.own.owntv.features.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.text.HtmlCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import tv.own.owntv.core.CoreBuildInfo
import tv.own.owntv.core.settings.SettingsRepository
import java.io.File
import java.io.IOException

class AppUpdateManager(
    private val context: Context,
    private val client: OkHttpClient,
    private val settings: SettingsRepository,
) {
    enum class ReleaseChannel { STABLE, BETAS }

    data class UpdateInfo(val version: String, val notes: String, val apkUrl: String)

    sealed interface Failure {
        data class CheckHttp(val code: Int) : Failure
        data object NoCompatibleApk : Failure
        data object InvalidReleaseResponse : Failure
        data object NoBetaRelease : Failure
        data class SelectedReleaseOlder(val version: String) : Failure
        data object CheckNetwork : Failure
        data class DownloadHttp(val code: Int) : Failure
        data object EmptyDownload : Failure
        data object DownloadNetwork : Failure
        data object Install : Failure
        data class NotEnoughSpace(val requiredBytes: Long) : Failure
        data object DamagedDownload : Failure
        data class InstallRejected(val message: String?) : Failure
    }

    sealed interface State {
        data object Idle : State
        data object Checking : State
        data object UpToDate : State
        data class Available(val info: UpdateInfo) : State
        data class Downloading(val percent: Int) : State
        data class Failed(val failure: Failure, val retryInfo: UpdateInfo? = null) : State
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    private val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
    private val _releaseChannel = MutableStateFlow(
        preferences.getString(CHANNEL_KEY, null)
            ?.let { runCatching { ReleaseChannel.valueOf(it) }.getOrNull() }
            ?: ReleaseChannel.STABLE,
    )
    val releaseChannel: StateFlow<ReleaseChannel> = _releaseChannel.asStateFlow()

    init {
        deleteDownloadedApk(updateApkFile)
    }

    @Volatile
    private var operation = 0

    private class CheckHttpException(val code: Int) : IOException()
    private class DownloadHttpException(val code: Int) : IOException()
    private class NoCompatibleApkException : IOException()
    private class InvalidReleaseResponseException : IOException()
    private class NoBetaReleaseException : IOException()
    private class EmptyDownloadException : IOException()
    private class NotEnoughSpaceException(val requiredBytes: Long) : IOException()
    private class DamagedDownloadException(reason: String) : IOException(reason)
    private class InstallException(cause: Throwable) : IOException(cause)

    private fun failureFor(error: Throwable, checking: Boolean): Failure = when (error) {
        is CheckHttpException -> Failure.CheckHttp(error.code)
        is DownloadHttpException -> Failure.DownloadHttp(error.code)
        is NoCompatibleApkException -> Failure.NoCompatibleApk
        is InvalidReleaseResponseException -> Failure.InvalidReleaseResponse
        is NoBetaReleaseException -> Failure.NoBetaRelease
        is EmptyDownloadException -> Failure.EmptyDownload
        is NotEnoughSpaceException -> Failure.NotEnoughSpace(error.requiredBytes)
        is DamagedDownloadException -> Failure.DamagedDownload
        else -> if (checking) Failure.CheckNetwork else Failure.DownloadNetwork
    }

    val currentVersion: String = CoreBuildInfo.versionName

    fun setReleaseChannel(channel: ReleaseChannel) {
        if (_releaseChannel.value == channel) return
        _releaseChannel.value = channel
        preferences.edit().putString(CHANNEL_KEY, channel.name).apply()
        if (_state.value is State.Downloading) return
        operation++
        _state.value = State.Idle
    }

    fun check() {
        if (_state.value is State.Checking || _state.value is State.Downloading) return
        val checkId = ++operation
        val channel = _releaseChannel.value
        _state.value = State.Checking
        scope.launch {
            runCatching {
                val info = fetchReleaseInfo(channel)
                if (checkId != operation) return@runCatching
                settings.recordUpdateCheck(System.currentTimeMillis())
                val hasUpdate = isNewer(info.version, currentVersion) ||
                    (channel == ReleaseChannel.BETAS && isBetaForInstalledStable(info.version, currentVersion))
                _state.value = when {
                    hasUpdate -> State.Available(info)
                    isNewer(currentVersion, info.version) -> State.Failed(Failure.SelectedReleaseOlder(info.version))
                    else -> State.UpToDate
                }
            }.onFailure { error ->
                if (checkId != operation) return@onFailure
                Log.w(TAG, "update check failed: ${error.message}", error)
                _state.value = State.Failed(failureFor(error, checking = true))
            }
        }
    }

    private suspend fun fetchReleaseInfo(channel: ReleaseChannel): UpdateInfo {
        val repo = CoreBuildInfo.releaseRepo
        val wantX86 = android.os.Build.SUPPORTED_ABIS.firstOrNull() == "x86_64"
        return try {
            fetchReleaseFromApi(repo, channel, wantX86)
        } catch (error: CheckHttpException) {
            if (error.code == 403 || error.code == 429) {
                Log.i(TAG, "GitHub API returned HTTP ${error.code} — falling back to web release endpoints")
                fetchReleaseFromWeb(repo, channel, wantX86)
            } else {
                throw error
            }
        }
    }

    private suspend fun fetchReleaseFromApi(
        repo: String,
        channel: ReleaseChannel,
        wantX86: Boolean,
    ): UpdateInfo {
        val url = when (channel) {
            ReleaseChannel.STABLE -> "https://api.github.com/repos/$repo/releases/latest"
            ReleaseChannel.BETAS -> "https://api.github.com/repos/$repo/releases?per_page=100"
        }
        val cacheKey = "${CACHE_BODY_PREFIX}${channel.name}"
        val etagKey = "${CACHE_ETAG_PREFIX}${channel.name}"
        val cachedBody = preferences.getString(cacheKey, null)
        val cachedEtag = preferences.getString(etagKey, null)
        val requestBuilder = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "OwnTV")
        if (!cachedBody.isNullOrBlank() && !cachedEtag.isNullOrBlank()) {
            requestBuilder.header("If-None-Match", cachedEtag)
        }
        val body = releaseBody(requestBuilder.build(), cacheKey, etagKey, cachedBody)
        val release = when (channel) {
            ReleaseChannel.STABLE -> runCatching { JSONObject(body) }
                .getOrElse { throw InvalidReleaseResponseException() }
            ReleaseChannel.BETAS -> {
                val releases = runCatching { JSONArray(body) }
                    .getOrElse { throw InvalidReleaseResponseException() }
                (0 until releases.length())
                    .asSequence()
                    .mapNotNull(releases::optJSONObject)
                    .firstOrNull { it.optBoolean("prerelease") }
                    ?: throw NoBetaReleaseException()
            }
        }
        val version = release.optString("tag_name")
            .removePrefix("v")
            .takeIf { it.isNotBlank() && parseVersion(it) != null }
            ?: throw InvalidReleaseResponseException()
        val notes = release.optString("body").take(16_000)
        val assets = release.optJSONArray("assets") ?: throw InvalidReleaseResponseException()
        val apkUrl = (0 until assets.length())
            .asSequence()
            .mapNotNull(assets::optJSONObject)
            .mapNotNull { asset ->
                val name = asset.optString("name")
                val assetUrl = asset.optString("browser_download_url")
                if (!name.endsWith(".apk") || assetUrl.isBlank()) return@mapNotNull null
                val isX86 = name.contains("x86_64", ignoreCase = true)
                if (isX86 == wantX86) assetUrl else null
            }
            .firstOrNull()
            ?: throw NoCompatibleApkException()
        return UpdateInfo(version, notes, apkUrl)
    }

    private suspend fun fetchReleaseFromWeb(
        repo: String,
        channel: ReleaseChannel,
        wantX86: Boolean,
    ): UpdateInfo {
        val atomBody = runCatching {
            webGet("https://github.com/$repo/releases.atom")
        }.getOrNull()
        val atomEntries = atomBody?.let { parseAtomEntries(it) }.orEmpty()
        val tagName = when (channel) {
            ReleaseChannel.STABLE -> {
                val redirectUrl = resolveRedirectLocation("https://github.com/$repo/releases/latest")
                val tagFromRedirect = redirectUrl.substringAfter("/releases/tag/", "")
                    .substringBefore('?')
                    .substringBefore('#')
                    .trim()
                tagFromRedirect.takeIf { it.isNotBlank() && parseVersion(it) != null }
                    ?: atomEntries.firstOrNull {
                        val v = parseVersion(it.tag)
                        v != null && v.prerelease == null
                    }?.tag
                    ?: throw InvalidReleaseResponseException()
            }
            ReleaseChannel.BETAS -> {
                atomEntries.firstOrNull {
                    val v = parseVersion(it.tag)
                    v != null && v.prerelease != null
                }?.tag ?: throw NoBetaReleaseException()
            }
        }
        val version = tagName.removePrefix("v")
            .takeIf { it.isNotBlank() && parseVersion(it) != null }
            ?: throw InvalidReleaseResponseException()
        val expandedAssets = webGet("https://github.com/$repo/releases/expanded_assets/$tagName")
        val apkHrefs = APK_HREF_REGEX.findAll(expandedAssets)
            .mapNotNull { it.groupValues.getOrNull(1) }
            .distinct()
            .toList()
        val apkHref = apkHrefs.firstOrNull { href ->
            val fileName = href.substringAfterLast('/')
            val isX86 = fileName.contains("x86_64", ignoreCase = true)
            isX86 == wantX86
        } ?: throw NoCompatibleApkException()
        val apkUrl = if (apkHref.startsWith("http")) apkHref else "https://github.com$apkHref"
        val notes = atomEntries.firstOrNull { it.tag == tagName }?.notes?.take(16_000).orEmpty()
        return UpdateInfo(version, notes, apkUrl)
    }

    private data class AtomReleaseEntry(val tag: String, val notes: String)

    private fun parseAtomEntries(xml: String): List<AtomReleaseEntry> {
        return ATOM_ENTRY_REGEX.findAll(xml).mapNotNull { entryMatch ->
            val block = entryMatch.groupValues.getOrNull(1) ?: return@mapNotNull null
            val tag = ATOM_TAG_REGEX.find(block)?.groupValues?.getOrNull(1)?.trim() ?: return@mapNotNull null
            val rawHtml = ATOM_CONTENT_REGEX.find(block)?.groupValues?.getOrNull(1).orEmpty()
            val decoded = HtmlCompat.fromHtml(rawHtml, HtmlCompat.FROM_HTML_MODE_LEGACY).toString()
            val notes = HtmlCompat.fromHtml(decoded, HtmlCompat.FROM_HTML_MODE_LEGACY).toString().trim()
            AtomReleaseEntry(tag = tag, notes = notes)
        }.toList()
    }

    private suspend fun resolveRedirectLocation(url: String): String {
        val noRedirectClient = client.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "OwnTV")
            .build()
        noRedirectClient.newCall(request).execute().use { response ->
            val location = response.header("Location")
            if (!location.isNullOrBlank()) return location
            if (!response.isSuccessful) throw CheckHttpException(response.code)
            return response.request.url.toString()
        }
    }

    private suspend fun webGet(url: String): String {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "OwnTV")
            .build()
        return releaseBody(request)
    }

    private suspend fun releaseBody(
        request: Request,
        cacheBodyKey: String? = null,
        cacheEtagKey: String? = null,
        cachedBody: String? = null,
    ): String {
        var attempt = 0
        while (true) {
            val result = client.newCall(request).execute().use { response ->
                val code = response.code
                val retryAfter = response.header("Retry-After")
                val etag = response.header("ETag")
                when {
                    code == 304 && !cachedBody.isNullOrBlank() -> Triple(code, retryAfter, cachedBody)
                    response.isSuccessful -> {
                        val text = response.body.string()
                        if (cacheBodyKey != null && cacheEtagKey != null && !etag.isNullOrBlank()) {
                            preferences.edit()
                                .putString(cacheBodyKey, text)
                                .putString(cacheEtagKey, etag)
                                .apply()
                        }
                        Triple(code, retryAfter, text)
                    }
                    else -> Triple(code, retryAfter, null)
                }
            }
            val (code, retryAfter, body) = result
            if (body != null) return body
            val wait = checkRetryDelayMs(code, retryAfter, attempt) ?: throw CheckHttpException(code)
            Log.i(TAG, "update check got HTTP $code — asking again in $wait ms")
            delay(wait)
            attempt++
        }
    }

    fun downloadAndInstall() {
        val info = (_state.value as? State.Available)?.info ?: return
        val downloadId = ++operation
        _state.value = State.Downloading(0)
        scope.launch {
            runCatching {
                val dir = File(context.filesDir, "updates").apply { mkdirs() }
                val out = updateApkFile
                deleteDownloadedApk(out)
                val request = Request.Builder().url(info.apkUrl).header("User-Agent", "OwnTV").build()
                try {
                    client.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) throw DownloadHttpException(response.code)
                        val body = response.body
                        val total = body.contentLength()
                        if (total > 0 && dir.usableSpace < total * 2) throw NotEnoughSpaceException(total * 2)
                        var copied = 0L
                        body.byteStream().use { input ->
                            out.outputStream().use { output ->
                                val buffer = ByteArray(64 * 1024)
                                while (true) {
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    output.write(buffer, 0, count)
                                    copied += count
                                    if (total > 0 && downloadId == operation) {
                                        _state.value = State.Downloading((copied * 100 / total).toInt())
                                    }
                                }
                            }
                        }
                        if (copied == 0L) throw EmptyDownloadException()
                        if (total > 0 && copied != total) {
                            throw DamagedDownloadException("truncated: got $copied of $total bytes")
                        }
                    }
                    verifyApk(out)
                    install(out)
                } catch (error: Throwable) {
                    deleteDownloadedApk(out)
                    throw error
                }
                if (downloadId == operation) _state.value = State.Available(info)
            }.onFailure { error ->
                if (downloadId != operation) return@onFailure
                Log.w(TAG, "update download failed: ${error.message}", error)
                val failure = if (error is InstallException) Failure.Install else failureFor(error, checking = false)
                _state.value = State.Failed(failure, retryInfo = info)
            }
        }
    }

    private fun verifyApk(apk: File) {
        val info = context.packageManager.getPackageArchiveInfo(apk.absolutePath, 0)
            ?: throw DamagedDownloadException("unparseable APK (${apk.length()} bytes)")
        if (info.packageName != context.packageName) {
            throw DamagedDownloadException("wrong package ${info.packageName}")
        }
    }

    private fun install(apk: File) {
        registerInstallReceiver()
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        val sessionId = try {
            installer.createSession(params)
        } catch (error: IOException) {
            throw InstallException(error)
        }
        installer.openSession(sessionId).use { session ->
            session.openWrite(SESSION_ENTRY, 0, apk.length()).use { output ->
                apk.inputStream().use { it.copyTo(output) }
                session.fsync(output)
            }
            val intent = Intent(INSTALL_STATUS_ACTION).setPackage(context.packageName)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            session.commit(PendingIntent.getBroadcast(context, 0, intent, flags).intentSender)
        }
        // The installer session has its own copy after commit, so release our copy immediately.
        deleteDownloadedApk(apk)
    }

    private var installReceiverRegistered = false

    private fun registerInstallReceiver() {
        if (installReceiverRegistered) return
        installReceiverRegistered = true
        ContextCompat.registerReceiver(
            context,
            installStatusReceiver,
            IntentFilter(INSTALL_STATUS_ACTION),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    private val installStatusReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
            val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
            when (status) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                    confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { confirm?.let { context.startActivity(it) } }
                        .onFailure { _state.value = State.Failed(Failure.Install) }
                }
                PackageInstaller.STATUS_SUCCESS -> Log.i(TAG, "update installed")
                PackageInstaller.STATUS_FAILURE_ABORTED -> Log.i(TAG, "install cancelled by user")
                else -> {
                    Log.w(TAG, "install refused status=$status message=$message")
                    _state.value = State.Failed(Failure.InstallRejected(message?.takeIf { it.isNotBlank() }))
                }
            }
        }
    }

    fun retry() {
        val failed = _state.value as? State.Failed ?: return
        val info = failed.retryInfo
        if (info != null && failed.failure !is Failure.CheckHttp && failed.failure !is Failure.NoCompatibleApk &&
            failed.failure !is Failure.InvalidReleaseResponse && failed.failure !is Failure.NoBetaRelease &&
            failed.failure !is Failure.CheckNetwork
        ) {
            _state.value = State.Available(info)
            downloadAndInstall()
        } else {
            check()
        }
    }

    fun reset() {
        if (_state.value !is State.Downloading) _state.value = State.Idle
    }

    private data class ParsedVersion(val core: List<Long>, val prerelease: List<String>?)

    private val updateApkFile: File
        get() = File(File(context.filesDir, "updates"), "owntv-update.apk")

    private fun deleteDownloadedApk(apk: File) {
        if (apk.exists() && !apk.delete()) {
            Log.w(TAG, "could not delete downloaded update APK")
        }
    }

    private fun parseVersion(version: String): ParsedVersion? {
        val normalized = version.removePrefix("v").substringBefore('+')
        val parts = normalized.split('-', limit = 2)
        val core = parts[0].split('.').map { it.toLongOrNull() ?: return null }
        if (core.isEmpty()) return null
        val prerelease = parts.getOrNull(1)?.split('.')?.takeIf { it.isNotEmpty() }
        return ParsedVersion(core, prerelease)
    }

    private fun isNewer(remote: String, local: String): Boolean {
        val remoteVersion = parseVersion(remote) ?: return false
        val localVersion = parseVersion(local) ?: return false
        for (index in 0 until maxOf(remoteVersion.core.size, localVersion.core.size)) {
            val remotePart = remoteVersion.core.getOrElse(index) { 0L }
            val localPart = localVersion.core.getOrElse(index) { 0L }
            if (remotePart != localPart) return remotePart > localPart
        }
        val remotePre = remoteVersion.prerelease
        val localPre = localVersion.prerelease
        if (remotePre == null || localPre == null) return remotePre == null && localPre != null
        for (index in 0 until maxOf(remotePre.size, localPre.size)) {
            val remotePart = remotePre.getOrNull(index) ?: return false
            val localPart = localPre.getOrNull(index) ?: return true
            val remoteNumber = remotePart.toLongOrNull()
            val localNumber = localPart.toLongOrNull()
            val comparison = when {
                remoteNumber != null && localNumber != null -> remoteNumber.compareTo(localNumber)
                remoteNumber != null -> -1
                localNumber != null -> 1
                else -> remotePart.compareTo(localPart)
            }
            if (comparison != 0) return comparison > 0
        }
        return false
    }

    private fun isBetaForInstalledStable(remote: String, local: String): Boolean {
        val remoteVersion = parseVersion(remote) ?: return false
        val localVersion = parseVersion(local) ?: return false
        if (remoteVersion.prerelease == null || localVersion.prerelease != null) return false
        for (index in 0 until maxOf(remoteVersion.core.size, localVersion.core.size)) {
            if (remoteVersion.core.getOrElse(index) { 0L } != localVersion.core.getOrElse(index) { 0L }) {
                return false
            }
        }
        return true
    }

    companion object {
        private const val TAG = "UpdateManager"
        private const val PREFERENCES = "app_update_preferences"
        private const val CHANNEL_KEY = "release_channel"
        private const val CACHE_BODY_PREFIX = "release_cache_body_"
        private const val CACHE_ETAG_PREFIX = "release_cache_etag_"
        private val APK_HREF_REGEX = Regex("href=\"([^\"]+/releases/download/[^\"]+\\.apk)\"")
        private val ATOM_ENTRY_REGEX = Regex("<entry>(.*?)</entry>", setOf(RegexOption.DOT_MATCHES_ALL))
        private val ATOM_TAG_REGEX = Regex("/releases/tag/([^\"<]+)")
        private val ATOM_CONTENT_REGEX = Regex("<content[^>]*>(.*?)</content>", setOf(RegexOption.DOT_MATCHES_ALL))
        private const val SESSION_ENTRY = "owntv-update"
        private const val INSTALL_STATUS_ACTION = "tv.own.owntv.UPDATE_INSTALL_STATUS"
        private const val CHECK_RETRIES = 2
        private const val CHECK_RETRY_BASE_MS = 1_500L
        private const val CHECK_RETRY_MAX_MS = 10_000L

        private fun checkRetryDelayMs(code: Int, retryAfter: String?, attempt: Int): Long? {
            if (code !in 500..599 || attempt >= CHECK_RETRIES) return null
            val asked = retryAfter?.trim()?.toLongOrNull()?.takeIf { it >= 0 }?.times(1_000)
            return (asked ?: (CHECK_RETRY_BASE_MS * (attempt + 1))).coerceAtMost(CHECK_RETRY_MAX_MS)
        }
    }
}
