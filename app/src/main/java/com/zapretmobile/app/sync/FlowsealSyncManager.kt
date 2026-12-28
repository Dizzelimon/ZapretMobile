package com.zapretmobile.app.sync

import android.content.Context
import com.zapretmobile.app.data.AppLogger
import com.zapretmobile.app.data.AppSettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.InetAddress
import java.util.concurrent.TimeUnit

data class FlowsealListInfo(
    val fileName: String,
    val title: String,
    val entryCount: Int,
    val sizeBytes: Long
)

sealed class SyncResult {
    data class Updated(val commitSha: String, val commitDate: String, val filesUpdated: Int) : SyncResult()
    data class UpToDate(val commitSha: String) : SyncResult()
    data class Error(val message: String) : SyncResult()
}

class FlowsealSyncManager(
    private val context: Context,
    private val settingsRepo: AppSettingsRepository
) {
    companion object {
        private const val TAG = "SYNC"
        private const val REPO = "Flowseal/zapret-discord-youtube"
        private const val BRANCH = "main"
        private const val API_COMMIT_URL = "https://api.github.com/repos/$REPO/commits/$BRANCH"
        private const val API_LISTS_URL = "https://api.github.com/repos/$REPO/contents/lists?ref=$BRANCH"
        private const val RAW_BASE = "https://raw.githubusercontent.com/$REPO/$BRANCH"
        private const val RAW_IPSET_SERVICE = "$RAW_BASE/.service/ipset-service.txt"
        private const val RAW_VERSION = "$RAW_BASE/.service/version.txt"

        private val DEFAULT_FILES = listOf(
            "list-general.txt",
            "list-google.txt",
            "list-exclude.txt",
            "ipset-exclude.txt",
            "ipset-all.txt"
        )

        private val DOMAIN_REGEX = Regex("^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)+$")
        private val syncMutex = Mutex()
    }

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .callTimeout(45, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    private val rootDir: File get() = File(context.filesDir, "flowseal")
    private val rawDir: File get() = File(rootDir, "raw")
    private val compiledDir: File get() = File(rootDir, "compiled")

    val compiledIncludeHostsFile: File get() = File(compiledDir, "include-hosts.txt")
    val compiledExcludeHostsFile: File get() = File(compiledDir, "exclude-hosts.txt")
    val compiledIpsetExcludeFile: File get() = File(compiledDir, "ipset-exclude.txt")
    val compiledIpsetAllFile: File get() = File(compiledDir, "ipset-all.txt")

    suspend fun ensureBundledListsExtracted() = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            rawDir.mkdirs()
            compiledDir.mkdirs()

            var extractedAny = false
            for (name in DEFAULT_FILES) {
                val target = File(rawDir, name)
                if (!target.exists() || target.length() == 0L) {
                    runCatching {
                        context.assets.open("flowseal/$name").use { input ->
                            val content = input.readBytes()
                            if (content.isNotEmpty()) {
                                writeAtomically(target, content)
                                extractedAny = true
                            }
                        }
                    }.onFailure {
                        AppLogger.e(TAG, "Не удалось распаковать встроенный список $name", it)
                    }
                }
            }

            val current = settingsRepo.getSnapshot()
            if (current.flowsealCommitSha.isBlank()) {
                runCatching {
                    val metaStr = context.assets.open("flowseal/metadata.json").bufferedReader().use { it.readText() }
                    val json = JSONObject(metaStr)
                    settingsRepo.updateFlowsealMetadata(
                        commitSha = json.optString("commitSha", ""),
                        commitDate = json.optString("commitDate", ""),
                        version = json.optString("version", ""),
                        lastSyncMillis = current.flowsealLastSyncMillis,
                        commitEtag = "",
                        listsEtag = ""
                    )
                }
            }

            if (extractedAny || !compiledIncludeHostsFile.exists() || !compiledExcludeHostsFile.exists()) {
                val snap = settingsRepo.getSnapshot()
                rebuildCompiledListsInternal(snap.customIncludeDomains, snap.customExcludeDomains)
                if (extractedAny) {
                    AppLogger.i(TAG, "Встроенные списки Flowseal распакованы и готовы к работе")
                }
            }
        }
    }

    suspend fun rebuildCompiledLists(customInclude: String, customExclude: String) = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            rebuildCompiledListsInternal(customInclude, customExclude)
        }
    }

    suspend fun syncFromGitHub(force: Boolean = false): SyncResult = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            rawDir.mkdirs()
            compiledDir.mkdirs()
            AppLogger.i(TAG, "Проверка обновлений Flowseal/$REPO ($BRANCH)...")

            val snapshot = settingsRepo.getSnapshot()
            var newCommitSha = snapshot.flowsealCommitSha
            var newCommitDate = snapshot.flowsealCommitDate
            var newCommitEtag = snapshot.flowsealCommitEtag
            var newListsEtag = snapshot.flowsealListsEtag
            var newVersion = snapshot.flowsealVersion

            // 1. Check latest commit SHA via GitHub API with ETag caching
            try {
                val reqBuilder = Request.Builder()
                    .url(API_COMMIT_URL)
                    .header("User-Agent", "ZapretMobile/1.0")
                    .header("Accept", "application/vnd.github+json")
                if (!force && snapshot.flowsealCommitEtag.isNotBlank()) {
                    reqBuilder.header("If-None-Match", snapshot.flowsealCommitEtag)
                }
                httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                    when (resp.code) {
                        304 -> {
                            AppLogger.i(TAG, "Списки Flowseal уже актуальны (HTTP 304, ${snapshot.shortCommitSha})")
                            settingsRepo.updateFlowsealMetadata(
                                commitSha = snapshot.flowsealCommitSha,
                                commitDate = snapshot.flowsealCommitDate,
                                version = snapshot.flowsealVersion,
                                lastSyncMillis = System.currentTimeMillis(),
                                commitEtag = snapshot.flowsealCommitEtag,
                                listsEtag = snapshot.flowsealListsEtag
                            )
                            return@withLock SyncResult.UpToDate(snapshot.flowsealCommitSha)
                        }
                        200 -> {
                            newCommitEtag = resp.header("ETag").orEmpty()
                            val body = resp.body?.string().orEmpty()
                            val json = JSONObject(body)
                            newCommitSha = json.optString("sha", newCommitSha)
                            val commitObj = json.optJSONObject("commit")
                            val committer = commitObj?.optJSONObject("committer") ?: commitObj?.optJSONObject("author")
                            newCommitDate = committer?.optString("date", newCommitDate) ?: newCommitDate
                            if (!force && newCommitSha.isNotBlank() && newCommitSha == snapshot.flowsealCommitSha) {
                                AppLogger.i(TAG, "Списки Flowseal уже на последнем коммите (${newCommitSha.take(7)})")
                                settingsRepo.updateFlowsealMetadata(
                                    commitSha = newCommitSha,
                                    commitDate = newCommitDate,
                                    version = newVersion,
                                    lastSyncMillis = System.currentTimeMillis(),
                                    commitEtag = newCommitEtag,
                                    listsEtag = newListsEtag
                                )
                                return@withLock SyncResult.UpToDate(newCommitSha)
                            }
                        }
                        403, 429 -> {
                            AppLogger.w(TAG, "Лимит GitHub API (${resp.code}); скачиваем сырые файлы напрямую через raw.githubusercontent.com")
                        }
                        else -> {
                            AppLogger.w(TAG, "GitHub API commits вернул HTTP ${resp.code}, переходим к прямому скачиванию")
                        }
                    }
                }
            } catch (e: Exception) {
                AppLogger.w(TAG, "Не удалось проверить commit SHA (${e.message}), пробуем скачать raw-списки")
            }

            // 2. Discover files in lists/ via GitHub API (with fallback to known DEFAULT_FILES)
            val discoveredUrls = linkedMapOf<String, String>()
            try {
                val listReqBuilder = Request.Builder()
                    .url(API_LISTS_URL)
                    .header("User-Agent", "ZapretMobile/1.0")
                    .header("Accept", "application/vnd.github+json")
                if (!force && snapshot.flowsealListsEtag.isNotBlank()) {
                    listReqBuilder.header("If-None-Match", snapshot.flowsealListsEtag)
                }
                httpClient.newCall(listReqBuilder.build()).execute().use { resp ->
                    if (resp.code == 200) {
                        newListsEtag = resp.header("ETag").orEmpty()
                        val arr = JSONArray(resp.body?.string().orEmpty())
                        for (i in 0 until arr.length()) {
                            val item = arr.getJSONObject(i)
                            val name = item.optString("name", "")
                            val type = item.optString("type", "")
                            val dl = item.optString("download_url", "")
                            if (type == "file" && name.endsWith(".txt") && dl.isNotBlank()) {
                                discoveredUrls[name] = dl
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                AppLogger.w(TAG, "API списка файлов недоступен (${e.message}), используем стандартный набор")
            }

            if (discoveredUrls.isEmpty()) {
                for (name in DEFAULT_FILES) {
                    discoveredUrls[name] = "$RAW_BASE/lists/$name"
                }
            }

            // 3. Download each raw list atomically
            var updatedCount = 0
            val errors = mutableListOf<String>()

            for ((name, url) in discoveredUrls) {
                try {
                    val content = downloadText(url)
                    if (content == null) {
                        errors.add("$name: ошибка загрузки")
                        continue
                    }

                    // Special handling: Flowseal's lists/ipset-all.txt contains placeholder 203.0.113.113/32
                    // while real full ipset is maintained at .service/ipset-service.txt (and lists/ipset-all.txt.backup)
                    val finalContent = if (name == "ipset-all.txt") {
                        val validLines = normalizeIpLines(content)
                        val isPlaceholder = validLines.size <= 2 && validLines.all { it.startsWith("203.0.113.") }
                        if (isPlaceholder || validLines.isEmpty()) {
                            AppLogger.i(TAG, "lists/ipset-all.txt содержит заглушку, загружаем полный .service/ipset-service.txt")
                            val serviceIpset = downloadText(RAW_IPSET_SERVICE)
                                ?: downloadText("$RAW_BASE/lists/ipset-all.txt.backup")
                            if (serviceIpset != null && normalizeIpLines(serviceIpset).size > 10) {
                                serviceIpset
                            } else {
                                AppLogger.w(TAG, "Полный ipset-service.txt недоступен, сохраняем предыдущую копию ipset-all.txt")
                                continue
                            }
                        } else {
                            content
                        }
                    } else {
                        content
                    }

                    val normalizedCheck = if (name.startsWith("ipset")) {
                        normalizeIpLines(finalContent)
                    } else {
                        normalizeDomainLines(finalContent)
                    }

                    if (normalizedCheck.isEmpty()) {
                        AppLogger.w(TAG, "Пропущен пустой список $name (сохранена предыдущая копия)")
                        continue
                    }

                    writeAtomically(File(rawDir, name), finalContent.toByteArray(Charsets.UTF_8))
                    updatedCount++
                    AppLogger.i(TAG, "Обновлён $name (${normalizedCheck.size} записей)")
                } catch (e: Exception) {
                    errors.add("$name: ${e.message}")
                    AppLogger.e(TAG, "Ошибка загрузки $name", e)
                }
            }

            // Optional version fetch (.service/version.txt)
            runCatching {
                downloadText(RAW_VERSION)?.trim()?.takeIf { it.isNotBlank() && it.length < 32 }?.let {
                    newVersion = it
                }
            }

            if (updatedCount == 0) {
                val msg = errors.firstOrNull() ?: "Не удалось загрузить ни одного списка Flowseal (проверьте интернет)"
                return@withLock SyncResult.Error(msg)
            }

            val latestSettings = settingsRepo.getSnapshot()
            rebuildCompiledListsInternal(latestSettings.customIncludeDomains, latestSettings.customExcludeDomains)

            settingsRepo.updateFlowsealMetadata(
                commitSha = newCommitSha,
                commitDate = newCommitDate,
                version = newVersion,
                lastSyncMillis = System.currentTimeMillis(),
                commitEtag = newCommitEtag,
                listsEtag = newListsEtag
            )

            val shortSha = if (newCommitSha.length >= 7) newCommitSha.take(7) else newCommitSha.ifBlank { "latest" }
            AppLogger.i(TAG, "Синхронизация Flowseal завершена: $updatedCount файлов, коммит $shortSha")
            SyncResult.Updated(newCommitSha, newCommitDate, updatedCount)
        }
    }

    private fun downloadText(url: String): String? {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "ZapretMobile/1.0")
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            return resp.body?.string()
        }
    }

    private fun rebuildCompiledListsInternal(customInclude: String, customExclude: String) {
        compiledDir.mkdirs()

        // 1. Exclude hosts: Flowseal list-exclude.txt + user excludes
        val excludeSet = LinkedHashSet<String>()
        readRawText("list-exclude.txt")?.let { excludeSet.addAll(normalizeDomainLines(it)) }
        excludeSet.addAll(normalizeDomainLines(customExclude))

        // 2. Include hosts: Flowseal list-general.txt + list-google.txt + any other list-*.txt (except exclude) + user includes
        val includeSet = LinkedHashSet<String>()
        rawDir.listFiles { f ->
            f.isFile && f.name.startsWith("list-") && f.name.endsWith(".txt") && !f.name.contains("exclude")
        }?.sortedBy { it.name }?.forEach { file ->
            includeSet.addAll(normalizeDomainLines(file.readText(Charsets.UTF_8)))
        }
        includeSet.addAll(normalizeDomainLines(customInclude))
        // User-explicitly included domains should not be blocked by default excludes,
        // while Flowseal excludes remove overlaps from Flowseal includes
        val userIncludeNormalized = normalizeDomainLines(customInclude).toSet()
        excludeSet.removeAll(userIncludeNormalized)
        includeSet.removeAll(excludeSet)

        // 3. IPSet exclude
        val ipExcludeSet = LinkedHashSet<String>()
        readRawText("ipset-exclude.txt")?.let { ipExcludeSet.addAll(normalizeIpLines(it)) }

        // 4. IPSet all
        val ipAllSet = LinkedHashSet<String>()
        readRawText("ipset-all.txt")?.let { ipAllSet.addAll(normalizeIpLines(it)) }
        ipAllSet.removeAll(ipExcludeSet)

        writeAtomically(compiledExcludeHostsFile, excludeSet.joinToString("\n").toByteArray(Charsets.UTF_8))
        writeAtomically(compiledIncludeHostsFile, includeSet.joinToString("\n").toByteArray(Charsets.UTF_8))
        writeAtomically(compiledIpsetExcludeFile, ipExcludeSet.joinToString("\n").toByteArray(Charsets.UTF_8))
        writeAtomically(compiledIpsetAllFile, ipAllSet.joinToString("\n").toByteArray(Charsets.UTF_8))

        AppLogger.i(
            TAG,
            "Скомпилированы правила ciadpi: домены=${includeSet.size}, исключения=${excludeSet.size}, ipset=${ipAllSet.size}, ip-искл=${ipExcludeSet.size}"
        )
    }

    private fun readRawText(fileName: String): String? {
        val f = File(rawDir, fileName)
        return if (f.exists() && f.length() > 0L) f.readText(Charsets.UTF_8) else null
    }

    private fun writeAtomically(target: File, bytes: ByteArray) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp")
        FileOutputStream(tmp).use { fos ->
            fos.write(bytes)
            fos.flush()
            runCatching { fos.fd.sync() }
        }
        if (target.exists() && !target.delete()) {
            // Fallback overwrite if rename over existing fails on filesystem
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
            return
        }
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }

    fun normalizeDomainLines(raw: String): List<String> {
        val out = LinkedHashSet<String>()
        for (line in raw.lineSequence()) {
            var s = line.replace("\r", "").trim()
            if (s.isEmpty() || s.startsWith("#") || s.startsWith("//") || s.startsWith(";")) continue
            // Strip inline comments
            val hashIdx = s.indexOf('#')
            if (hashIdx >= 0) s = s.substring(0, hashIdx).trim()
            // Strip zapret2 exact-match prefix '^' and wildcard prefixes
            s = s.trimStart('^', '.', '*').trimEnd('.').lowercase()
            // Strip scheme/path if user pasted a URL
            if (s.startsWith("https://")) s = s.removePrefix("https://")
            if (s.startsWith("http://")) s = s.removePrefix("http://")
            val slash = s.indexOf('/')
            if (slash > 0) s = s.substring(0, slash)
            if (DOMAIN_REGEX.matches(s)) {
                out.add(s)
            }
        }
        return out.toList()
    }

    fun normalizeIpLines(raw: String): List<String> {
        val out = LinkedHashSet<String>()
        for (line in raw.lineSequence()) {
            var s = line.replace("\r", "").trim()
            if (s.isEmpty() || s.startsWith("#") || s.startsWith("//") || s.startsWith(";")) continue
            val hashIdx = s.indexOf('#')
            if (hashIdx >= 0) s = s.substring(0, hashIdx).trim()
            if (isValidIpOrCidr(s)) {
                out.add(s)
            }
        }
        return out.toList()
    }

    private fun isValidIpOrCidr(entry: String): Boolean {
        val parts = entry.split('/')
        if (parts.size > 2) return false
        val ipStr = parts[0]
        if (ipStr.isEmpty()) return false
        val isV6 = ipStr.contains(':')
        if (!isV6 && !ipStr.all { it.isDigit() || it == '.' }) return false
        if (isV6 && !ipStr.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' }) return false
        if (parts.size == 2) {
            val prefix = parts[1].toIntOrNull() ?: return false
            val max = if (isV6) 128 else 32
            if (prefix !in 1..max) return false
        }
        return runCatching { InetAddress.getByName(ipStr) != null }.getOrDefault(false)
    }

    suspend fun getListSummaries(): List<FlowsealListInfo> = withContext(Dispatchers.IO) {
        val titles = mapOf(
            "list-general.txt" to "Общий список (Discord, Cloudflare и др.)",
            "list-google.txt" to "YouTube / Google",
            "list-exclude.txt" to "Исключения доменов (банки, РФ-сервисы)",
            "ipset-exclude.txt" to "Исключения IP (локальные сети)",
            "ipset-all.txt" to "IP-подсети Flowseal (ipset-all)"
        )
        val files = rawDir.listFiles { f -> f.isFile && f.name.endsWith(".txt") }
            ?.sortedBy { DEFAULT_FILES.indexOf(it.name).let { idx -> if (idx >= 0) idx else 99 } }
            ?: emptyList()

        files.map { file ->
            val content = runCatching { file.readText(Charsets.UTF_8) }.getOrDefault("")
            val count = if (file.name.startsWith("ipset")) {
                normalizeIpLines(content).size
            } else {
                normalizeDomainLines(content).size
            }
            FlowsealListInfo(
                fileName = file.name,
                title = titles[file.name] ?: file.name,
                entryCount = count,
                sizeBytes = file.length()
            )
        }
    }

    suspend fun readListPreview(fileName: String, maxLines: Int = 250): List<String> = withContext(Dispatchers.IO) {
        val file = File(rawDir, fileName)
        if (!file.exists()) return@withContext emptyList()
        val lines = mutableListOf<String>()
        file.bufferedReader(Charsets.UTF_8).use { reader ->
            var line = reader.readLine()
            while (line != null && lines.size < maxLines) {
                val trimmed = line.trim()
                if (trimmed.isNotEmpty()) lines.add(trimmed)
                line = reader.readLine()
            }
        }
        lines
    }

    suspend fun getDefaultTestDomains(): List<String> = withContext(Dispatchers.IO) {
        val preferred = listOf(
            "youtube.com",
            "googlevideo.com",
            "i.ytimg.com",
            "discord.com",
            "gateway.discord.gg",
            "cdn.discordapp.com",
            "cloudflare-ech.com"
        )
        val fromFlowseal = LinkedHashSet<String>()
        readRawText("list-google.txt")?.let { fromFlowseal.addAll(normalizeDomainLines(it)) }
        readRawText("list-general.txt")?.let { fromFlowseal.addAll(normalizeDomainLines(it)) }

        val result = LinkedHashSet<String>()
        for (p in preferred) {
            if (p in fromFlowseal || p == "i.ytimg.com" || p == "gateway.discord.gg" || p == "cdn.discordapp.com") {
                result.add(p)
            }
        }
        if (result.size < 6) {
            for (d in fromFlowseal) {
                if (!d.startsWith("dns.") && !d.startsWith("doh.")) {
                    result.add(d)
                    if (result.size >= 7) break
                }
            }
        }
        result.toList()
    }
}
