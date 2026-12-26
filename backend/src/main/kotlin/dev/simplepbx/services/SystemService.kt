package dev.simplepbx.services

import dev.simplepbx.asterisk.AmiGateway
import dev.simplepbx.domain.DiagnosticsDto

class SystemService(private val ami: AmiGateway) {
    suspend fun getDiagnostics(): DiagnosticsDto {
        if (!ami.connected.value) {
            return DiagnosticsDto(
                amiConnected = false,
                asteriskVersion = "Unavailable (AMI disconnected)",
                uptime = "",
                pjsipEndpointsSummary = "",
                pjsipRegistrationsSummary = "",
                modulesSummary = "",
            )
        }
        // Strictly fixed read-only CLI commands — never accept user input here
        val version = runCatching { ami.sendCommand("core show version").trim() }.getOrDefault("Unknown")
        val uptime = runCatching { ami.sendCommand("core show uptime").trim() }.getOrDefault("")
        val endpoints = runCatching { ami.sendCommand("pjsip show endpoints").trim() }.getOrDefault("")
        val regs = runCatching { ami.sendCommand("pjsip show registrations").trim() }.getOrDefault("")
        val modules = runCatching { ami.sendCommand("module show").trim() }.getOrDefault("")
        return DiagnosticsDto(
            amiConnected = true,
            asteriskVersion = version,
            uptime = uptime,
            pjsipEndpointsSummary = endpoints,
            pjsipRegistrationsSummary = regs,
            modulesSummary = modules,
        )
    }
}
