package com.porth.shell

import org.json.JSONObject

/** Confined to the bridge worker. Only BEGIN may introduce a transaction token. */
internal class DatabaseSession(private val database: DatabaseManager) {
    private var owner: String? = null

    fun query(sql: String, params: String?, mode: String, raw: Boolean, token: String?): String {
        val begin = sql.trim().trimEnd(';').substringBefore(' ').equals("begin", ignoreCase = true)
        val accepted = if (begin) owner == null && !token.isNullOrBlank() else token == owner
        if (!accepted) return JSONObject()
            .put("code", "CLOSED")
            .put("error", "Transaction is no longer active")
            .toString()

        val result = if (raw) database.queryRaw(sql, params, mode) else database.query(sql, params, mode)
        owner = token.takeIf { database.inTransaction() }
        return result
    }

    fun reset(token: String? = owner) {
        if (token != owner) return
        database.resetTransaction()
        owner = null
    }
}
