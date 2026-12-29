package com.zapretmobile.app.vpn

import com.zapretmobile.app.data.FilterMode
import com.zapretmobile.app.data.UserSettings
import com.zapretmobile.app.sync.FlowsealSyncManager
import java.io.File

object ByeDpiArgsBuilder {

    /**
     * Tokenizes a CLI argument string supporting single and double quotes.
     */
    fun tokenize(commandLine: String): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var inSingle = false
        var inDouble = false
        var escaped = false

        for (ch in commandLine) {
            when {
                escaped -> {
                    current.append(ch)
                    escaped = false
                }
                ch == '\\' && !inSingle -> {
                    escaped = true
                }
                ch == '\'' && !inDouble -> {
                    inSingle = !inSingle
                }
                ch == '"' && !inSingle -> {
                    inDouble = !inDouble
                }
                ch.isWhitespace() && !inSingle && !inDouble -> {
                    if (current.isNotEmpty()) {
                        result.add(current.toString())
                        current.setLength(0)
                    }
                }
                else -> current.append(ch)
            }
        }
        if (current.isNotEmpty()) {
            result.add(current.toString())
        }
        return result
    }

    /**
     * Builds the full ciadpi argv array for main VPN operation, honoring:
     * - Listening loopback IP/port
     * - IPv6 toggle (-X when disabled)
     * - QUIC UDP/443 blocking (-K u -V 443 -0)
     * - Flowseal exclude hosts, exclude ipset, include hosts, and optional ipset-all
     * - Selected or manual desync strategy flags (including multi-group -A strategies)
     */
    fun buildVpnArgs(
        listenHost: String,
        listenPort: Int,
        settings: UserSettings,
        syncManager: FlowsealSyncManager,
        debugLevel: Int = 1
    ): Array<String> {
        val args = mutableListOf<String>()
        args.addAll(listOf("-i", listenHost, "-p", listenPort.toString(), "-x", debugLevel.toString()))
        if (!settings.enableIpv6) {
            args.add("-X")
        }

        val strategyTokens = tokenize(settings.activeStrategyArgs).ifEmpty {
            listOf("-r1+s", "-s1+s", "-Mh,d")
        }

        val groups = mutableListOf<List<String>>()
        if (settings.blockQuic) groups += listOf("-K", "u", "-V", "443", "-0")
        // A UDP datagram has no HTTP Host / TLS SNI. Keep DNS out of -a profiles.
        groups += listOf("-K", "u", "-V", "53")
        if (settings.filterMode != FilterMode.ALL_NO_LISTS) {
            syncManager.compiledExcludeHostsFile.takeIf(::isNonEmptyFile)?.let {
                groups += listOf("-H", it.absolutePath)
            }
            syncManager.compiledIpsetExcludeFile.takeIf(::isNonEmptyFile)?.let {
                groups += listOf("-j", it.absolutePath)
            }
        }

        // An independent group goes AFTER exclusions, BEFORE general profiles.
        // Never merge this -H with a Flowseal file, which would widen it to every site.
        settings.videoProfile?.let { profile ->
            if (videoAllowed(settings, syncManager)) groups += tokenize(profile.args)
        }

        if (settings.filterMode == FilterMode.FLOWSEAL_LISTS_ONLY) {
            syncManager.compiledIncludeHostsFile.takeIf(::isNonEmptyFile)?.let {
                groups += scopedStrategy(strategyTokens, "-H", it)
            }
            if (settings.useFlowsealIpset) {
                syncManager.compiledIpsetAllFile.takeIf(::isNonEmptyFile)?.let {
                    groups += scopedStrategy(strategyTokens, "-j", it)
                }
            }
            // No includes means passthrough. Never widen a missing list to all hosts.
        } else {
            groups += strategyTokens
        }
        groups.forEachIndexed { index, group ->
            if (index > 0) args.addAll(listOf("-A", "n"))
            args.addAll(group)
        }
        return args.toTypedArray()
    }

    fun buildProxyArgs(port: Int, settings: UserSettings, syncManager: FlowsealSyncManager): Array<String> {
        // Only built-in presets can configure the private SOCKS backend.
        // Never allow custom listener, bind, proxy or UDP options in service mode.
        val local = settings.copy(useCustomArgs = false, blockQuic = false)
        return arrayOf("-U") + buildVpnArgs("127.0.0.1", port, local, syncManager)
    }

    /** -A starts a new group. Its filters are not inherited from the previous group. */
    internal fun scopedStrategy(tokens: List<String>, option: String, file: File): List<String> {
        val scope = listOf(option, file.absolutePath)
        return buildList {
            addAll(scope)
            var i = 0
            while (i < tokens.size) {
                val token = tokens[i++]
                add(token)
                when {
                    token == "-A" || token == "--auto" -> {
                        require(i < tokens.size) { "Укажите условие после $token" }
                        add(tokens[i++])
                        addAll(scope)
                    }
                    token.startsWith("-A") || token.startsWith("--auto=") -> addAll(scope)
                }
            }
        }
    }

    internal fun videoAllowed(settings: UserSettings, syncManager: FlowsealSyncManager): Boolean {
        if (settings.filterMode == FilterMode.ALL_NO_LISTS) return true
        fun listsVideo(file: File) = isNonEmptyFile(file) && file.useLines { lines ->
            lines.any { it.trim().equals("googlevideo.com", ignoreCase = true) }
        }
        return !listsVideo(syncManager.compiledExcludeHostsFile) &&
            (settings.filterMode != FilterMode.FLOWSEAL_LISTS_ONLY || listsVideo(syncManager.compiledIncludeHostsFile))
    }

    private fun isNonEmptyFile(file: File): Boolean =
        file.exists() && file.isFile && file.length() > 0L

    /**
     * Builds YAML configuration for heiher/hev-socks5-tunnel.
     */
    fun buildHevTunnelConfigYaml(
        socksHost: String,
        socksPort: Int,
        enableIpv6: Boolean,
        logFilePath: String,
        mtu: Int = 8500
    ): String {
        val sb = StringBuilder()
        sb.appendLine("tunnel:")
        sb.appendLine("  name: tun0")
        sb.appendLine("  mtu: $mtu")
        sb.appendLine("  multi-queue: false")
        sb.appendLine("  ipv4: 198.18.0.1")
        if (enableIpv6) {
            sb.appendLine("  ipv6: 'fc00::1'")
        }
        sb.appendLine("socks5:")
        sb.appendLine("  port: $socksPort")
        sb.appendLine("  address: $socksHost")
        sb.appendLine("  udp: 'udp'")
        sb.appendLine("misc:")
        sb.appendLine("  task-stack-size: 81920")
        sb.appendLine("  connect-timeout: 5000")
        sb.appendLine("  tcp-read-write-timeout: 300000")
        sb.appendLine("  udp-new-timeout: 10000")
        sb.appendLine("  udp-read-write-timeout: 60000")
        sb.appendLine("  log-file: '$logFilePath'")
        sb.appendLine("  log-level: info")
        return sb.toString()
    }
}
