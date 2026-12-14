package com.srvmanager.app.terminal

import com.srvmanager.app.Graph
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Реестр интерактивных терминальных сессий на уровне приложения.
 * Позволяет сессиям переживать сворачивание приложения, переходы между экранами
 * и управлять жизненным циклом [TerminalForegroundService].
 */
object TerminalSessionManager {
    private val sessions = ConcurrentHashMap<String, TerminalSession>()

    fun sessionKey(serverId: String, initialCommand: String?): String =
        if (initialCommand.isNullOrBlank()) serverId else "$serverId:${UUID.randomUUID()}"

    /** Возвращает существующую сессию сервера (для обычного терминала) или создаёт новую. */
    fun acquire(serverId: String, initialCommand: String?): TerminalSession {
        if (!initialCommand.isNullOrBlank()) {
            val key = sessionKey(serverId, initialCommand)
            val created = TerminalSession(serverId = serverId, sessionKey = key, initialCommand = initialCommand)
            sessions[key] = created
            syncService()
            return created
        }
        val existing = sessions[serverId]
        if (existing != null && !existing.isReleased) {
            syncService()
            return existing
        }
        val created = TerminalSession(serverId = serverId, sessionKey = serverId, initialCommand = null)
        sessions[serverId] = created
        syncService()
        return created
    }

    fun closeSession(key: String) {
        val removed = sessions.remove(key)
        removed?.closeInternal()
        syncService()
    }

    fun closeForServer(serverId: String) {
        val keys = sessions.entries.filter { it.value.serverId == serverId }.map { it.key }
        keys.forEach { k -> sessions.remove(k)?.closeInternal() }
        syncService()
    }

    fun closeAll() {
        val all = sessions.values.toList()
        sessions.clear()
        all.forEach { it.closeInternal() }
        syncService()
    }

    fun activeLabels(): List<String> = sessions.values
        .filter { it.isKeepAliveNeeded }
        .map { s -> Graph.repo.server(s.serverId)?.displayName ?: s.serverId }
        .distinct()

    internal fun notifyStatusChanged() {
        syncService()
    }

    private fun syncService() {
        val hasActive = sessions.values.any { it.isKeepAliveNeeded }
        TerminalForegroundService.sync(Graph.app, hasActive)
    }
}
