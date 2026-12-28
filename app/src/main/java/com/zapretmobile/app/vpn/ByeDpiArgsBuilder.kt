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

        var hasAnyPrecedingGroup = false

        // Group 0: Block QUIC (UDP port 443) cleanly while keeping DNS (53) and Discord Voice UDP intact
        if (settings.blockQuic) {
            args.addAll(listOf("-K", "u", "-V", "443", "-0"))
            hasAnyPrecedingGroup = true
        }

        val excludeHosts = syncManager.compiledExcludeHostsFile
        val excludeIpset = syncManager.compiledIpsetExcludeFile
        val includeHosts = syncManager.compiledIncludeHostsFile
        val includeIpset = syncManager.compiledIpsetAllFile

        if (settings.filterMode != FilterMode.ALL_NO_LISTS) {
            // Passthrough group for Flowseal + user domain excludes
            if (isNonEmptyFile(excludeHosts)) {
                if (hasAnyPrecedingGroup) args.addAll(listOf("-A", "n"))
                args.addAll(listOf("-H", excludeHosts.absolutePath))
                hasAnyPrecedingGroup = true
            }
            // Passthrough group for private / excluded IP ranges
            if (isNonEmptyFile(excludeIpset)) {
                if (hasAnyPrecedingGroup) args.addAll(listOf("-A", "n"))
                args.addAll(listOf("-j", excludeIpset.absolutePath))
                hasAnyPrecedingGroup = true
            }
        }

        when (settings.filterMode) {
            FilterMode.FLOWSEAL_LISTS_ONLY -> {
                val hasHosts = isNonEmptyFile(includeHosts)
                val hasIpset = settings.useFlowsealIpset && isNonEmptyFile(includeIpset)

                if (hasHosts) {
                    if (hasAnyPrecedingGroup) args.addAll(listOf("-A", "n"))
                    args.addAll(listOf("-H", includeHosts.absolutePath))
                    args.addAll(strategyTokens)
                    hasAnyPrecedingGroup = true
                }
                if (hasIpset) {
                    if (hasAnyPrecedingGroup) args.addAll(listOf("-A", "n"))
                    args.addAll(listOf("-j", includeIpset.absolutePath))
                    args.addAll(extractFirstGroupTokens(strategyTokens))
                    hasAnyPrecedingGroup = true
                }
                if (!hasHosts && !hasIpset) {
                    if (hasAnyPrecedingGroup) args.addAll(listOf("-A", "n"))
                    args.addAll(strategyTokens)
                }
            }

            FilterMode.ALL_EXCEPT_EXCLUDES,
            FilterMode.ALL_NO_LISTS -> {
                if (hasAnyPrecedingGroup) args.addAll(listOf("-A", "n"))
                args.addAll(strategyTokens)
            }
        }

        return args.toTypedArray()
    }

    /**
     * Builds minimal ciadpi argv for StrategyTester probing on an ephemeral localhost port.
     * Applies the candidate strategy unconditionally so test domains always exercise that strategy.
     */
    fun buildTesterArgs(
        listenHost: String,
        listenPort: Int,
        strategyArgs: String,
        enableIpv6: Boolean,
        blockQuic: Boolean
    ): Array<String> {
        val args = mutableListOf<String>()
        args.addAll(listOf("-i", listenHost, "-p", listenPort.toString(), "-x", "0", "-c", "64"))
        if (!enableIpv6) {
            args.add("-X")
        }
        if (blockQuic) {
            args.addAll(listOf("-K", "u", "-V", "443", "-0", "-A", "n"))
        }
        val tokens = tokenize(strategyArgs)
        args.addAll(tokens)
        return args.toTypedArray()
    }

    /**
     * Extracts tokens belonging to the first desync group (before any -A / --auto separator)
     * so they can be reused cleanly for a secondary ipset group.
     */
    private fun extractFirstGroupTokens(tokens: List<String>): List<String> {
        val out = mutableListOf<String>()
        for (tok in tokens) {
            if (tok == "-A" || tok.startsWith("-A") || tok == "--auto" || tok.startsWith("--auto=")) {
                break
            }
            out.add(tok)
        }
        return out.ifEmpty { tokens }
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
